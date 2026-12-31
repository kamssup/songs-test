package com.abinaavk.songs.core

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import kotlin.math.abs

/** A link a Chromecast can play without signing in (routes/cast.py). */
@Serializable
data class CastLink(val url: String = "", val type: String = "audio/mpeg", val cover: String? = null)

@Serializable
data class CastLinks(val links: Map<String, CastLink> = emptyMap(), val refused: Map<String, String> = emptyMap())

/** One song as sent to the receiver. [key] comes back in every [CastStatus], so a late status about an older song is known. */
data class CastItem(val key: String, val track: Track, val url: String, val type: String, val cover: String?)

enum class CastState { IDLE, BUFFERING, PLAYING, PAUSED }
enum class CastIdle { NONE, FINISHED, ERROR, STOPPED }
data class CastStatus(val key: String?, val state: CastState, val idle: CastIdle = CastIdle.NONE)

/** The connected Chromecast or speaker (Google's Cast SDK on the phone, a fake in tests). Same thread as [PlayerSync]. */
interface CastRemote {
    /** Plays [items] in order, the first from [positionMs]. */
    fun load(items: List<CastItem>, positionMs: Long, autoplay: Boolean)
    /** What follows the current song, instead of whatever followed it before. */
    fun setNext(item: CastItem?)
    fun play()
    fun pause()
    fun seek(ms: Long)
    fun stop()
    fun position(): Long
    /** The speaker's own volume, 0 to 1. */
    fun setVolume(volume: Float)
}

/**
 * Plays on a Chromecast. For the server and every other device this phone is still the one playing: only the sound
 * comes out elsewhere, so the queue, remote control, history and Jams work as they do on the phone.
 *
 * The receiver holds the current song and the next one, so the next starts by itself even if this phone is asleep.
 */
class CastEngine(
    private val remote: CastRemote,
    private val links: suspend (List<Long>) -> CastLinks,
    /** Makes a link from the server into a full address. */
    private val address: (String) -> String,
    private val scope: CoroutineScope,
    private val onStartPlaying: () -> Unit = {},
    private val clock: () -> Long = System::currentTimeMillis,
) : AudioEngine {
    var events: EngineEvents? = null
    /** The volume was changed on the speaker itself (or it just connected): 0 to 1. */
    var onVolume: (Float) -> Unit = {}
    /** Not one song has played since connecting: the speaker can't open this server's address, or the server is from before casting. */
    var onUnreachable: () -> Unit = {}

    override var track: Track? = null
        private set
    override val playing: Boolean get() = track != null && want
    override var advancedAt: Long = 0
        private set

    private var want = false
    private var key: String? = null
    private var next: Pair<String, Upcoming>? = null
    /** Songs that were next once and were replaced: if one starts anyway, the change came too late. */
    private val replaced = HashSet<String>()
    private var seq = 0L
    private var gen = 0
    private var nextGen = 0
    /** Links are being fetched, or a try again is waiting: play, pause and seek apply once the song is sent. */
    private var preparing = false
    private var at = 0L
    private var atSince = 0L
    /** The receiver has let go of the song (ended, stopped or failed): Play sends it again. */
    private var gone = false
    private var ended = false
    /** The receiver has done the last play or pause asked here, so a different state now was asked elsewhere. */
    private var settled = false
    private var failures = 0
    private var everPlayed = false
    private var lastState = CastState.IDLE
    private var job: Job? = null

    /** A new connection: forget what the last speaker did. */
    fun reset() {
        clear()
        volume = null; volumeAt = 0; everPlayed = false
    }

    private fun clear() {
        gen++; nextGen++
        job?.cancel()
        track = null; key = null; next = null; replaced.clear()
        want = false; preparing = false; gone = false; ended = false; settled = false; failures = 0
        lastState = CastState.IDLE
    }

    override fun position(): Long {
        if (track == null) return 0
        if (preparing || gone) return at
        // the receiver takes a moment to say it moved
        if (clock() - atSince < SETTLE_MS) return at + if (lastState == CastState.PLAYING) clock() - atSince else 0
        return remote.position().coerceAtLeast(0)
    }

    private fun moveTo(ms: Long) { at = ms.coerceAtLeast(0); atSince = clock() }

    override fun load(track: Track, positionMs: Long, autoplay: Boolean) {
        failures = 0
        want = autoplay
        send(track, positionMs)
        if (autoplay) onStartPlaying()
    }

    private fun send(t: Track, positionMs: Long, wait: Long = 0) {
        val g = ++gen
        nextGen++
        track = t
        key = null; next = null; replaced.clear()
        moveTo(positionMs)
        preparing = true; gone = false; ended = false; settled = false
        events?.onAudible(false)
        events?.onBuffering(true)
        job?.cancel()
        job = scope.launch {
            var tries = 0
            if (wait > 0) delay(wait)
            while (true) {
                val up = events?.peek()
                val got = try { links(listOfNotNull(t.id, up?.track?.id).distinct()) } catch (e: ApiException) {
                    if (g != gen) return@launch
                    if (e.isAuth) { failed(t, "auth"); return@launch }
                    // a server from before casting: no song will play, so stop here instead of skipping through them
                    if (e.status == 404 || e.status == 405) { preparing = false; giveUp(at); return@launch }
                    if (!e.isNetwork && !e.isPassing) { failed(t, "other"); return@launch }
                    if (++tries >= 2) events?.onWeak(true)
                    delay(minOf(15_000L, 1_000L shl minOf(tries - 1, 4)))
                    if (g != gen) return@launch
                    continue
                }
                if (g != gen) return@launch
                if (tries > 0) events?.onWeak(false)
                val first = item(t, got) ?: run { failed(t, got.refused[t.id.toString()] ?: "missing"); return@launch }
                val second = up?.let { item(it.track, got) }
                key = first.key
                next = if (up != null && second != null) second.key to up else null
                preparing = false
                atSince = clock()
                remote.load(listOfNotNull(first, second), at, want)
                // the queue may have changed while the links were on their way
                if (events?.peek()?.qid != up?.qid) upcomingChanged()
                return@launch
            }
        }
    }

    private fun failed(t: Track, why: String) {
        preparing = false; gone = true
        events?.onBuffering(false)
        events?.onWeak(false)
        events?.onUnplayable(t, why)
    }

    private fun item(t: Track, got: CastLinks): CastItem? = got.links[t.id.toString()]?.let { l ->
        CastItem("${t.id}-${++seq}", t, address(l.url), l.type, l.cover?.let(address))
    }

    override fun play() {
        val t = track ?: return
        want = true
        settled = false
        if (gone) { failures = 0; send(t, if (ended) 0 else at) } else if (!preparing) remote.play()
        onStartPlaying()
    }

    override fun pause() {
        want = false
        settled = false
        if (track != null && !preparing && !gone) { at = position(); remote.pause() }
    }

    override fun seek(ms: Long) {
        if (track == null) return
        val live = !preparing && !gone
        ended = false
        moveTo(ms)
        if (live) remote.seek(at)
    }

    override fun stop() {
        val had = track != null
        clear()
        if (had) { remote.stop(); events?.onAudible(false); events?.onBuffering(false) }
    }

    override fun upcomingChanged() {
        val t = track ?: return
        if (preparing || gone || key == null) return   // the next song is asked for when this one is sent
        val up = events?.peek()
        val now = next
        if (up == null) {
            nextGen++
            if (now != null) { replaced.add(now.first); next = null; remote.setNext(null) }
            return
        }
        if (now != null && now.second.qid == up.qid && now.second.track.id == up.track.id) { next = now.first to up; nextGen++; return }
        val g = ++nextGen
        if (now != null) { replaced.add(now.first); next = null; remote.setNext(null) }
        scope.launch {
            // without a link the song still follows: it is asked for again when this one ends
            val got = runCatching { links(listOf(up.track.id)) }.getOrNull() ?: return@launch
            if (g != nextGen || track?.id != t.id) return@launch
            val it = item(up.track, got) ?: return@launch
            next = it.key to up
            remote.setNext(it)
        }
    }

    // ------------------------------------------------------------------ what the receiver says
    fun onStatus(s: CastStatus) {
        if (track == null || preparing || s.key == null) return
        if (s.key != key) {
            if (s.state != CastState.PLAYING && s.state != CastState.BUFFERING) return
            if (s.key == next?.first) moveOn() else { if (s.key in replaced) moveOnCold(); return }
        }
        val before = lastState
        lastState = s.state
        when (s.state) {
            CastState.IDLE -> { idle(s.idle); return }
            CastState.BUFFERING -> { if (before != CastState.BUFFERING) events?.onAudible(false); events?.onBuffering(true); return }
            CastState.PLAYING -> {
                everPlayed = true; failures = 0
                if (before != CastState.PLAYING) { events?.onBuffering(false); events?.onAudible(true) }
            }
            CastState.PAUSED -> if (before != CastState.PAUSED) { events?.onBuffering(false); events?.onAudible(false) }
        }
        val on = s.state == CastState.PLAYING
        if (on == want) settled = true
        else if (settled) {   // a tap on the speaker, or "Hey Google, pause"
            want = on
            if (!on) at = position()
            events?.onPlayState(on, true)
        }
    }

    private fun idle(why: CastIdle) {
        val t = track ?: return
        if (gone) return
        events?.onAudible(false)
        when (why) {
            CastIdle.NONE -> Unit
            CastIdle.FINISHED -> if (events?.peek() != null) moveOnCold() else {
                gone = true; ended = true; at = t.duration_ms
                events?.onBuffering(false)
                events?.onEnded(t)
            }
            // stopped from Google Home or by another app's cast
            CastIdle.STOPPED -> {
                gone = true
                at = lastHeard
                events?.onBuffering(false)
                if (want) { want = false; events?.onPlayState(false, true) }
            }
            CastIdle.ERROR -> {
                // Most often the link ran out during a long pause: a new one carries on from the same place.
                if (++failures <= RETRIES) send(t, lastHeard, 500L * failures)
                else if (everPlayed) failed(t, "format")
                else giveUp(lastHeard)
            }
        }
    }

    /** Nothing will play on this speaker: pause at the song instead of skipping it. */
    private fun giveUp(position: Long) {
        gone = true; at = position; want = false
        events?.onBuffering(false)
        events?.onPlayState(false, true)
        onUnreachable()
    }

    /** Where the song was when the receiver last had it: an idle receiver reports 0. */
    private var lastHeard = 0L

    /** Called about once a second while connected. */
    fun onProgress() {
        if (track != null && !gone) lastHeard = position()
    }

    /** The receiver started the next song by itself. */
    private fun moveOn() {
        val (k, up) = next ?: return
        val from = track
        val committed = events?.commit()
        val to = if (committed != null && committed.qid == up.qid) committed else up.copy(index = committed?.index ?: -1, fromQid = committed?.fromQid)
        track = up.track; key = k; next = null
        replaced.clear()
        lastState = CastState.IDLE; lastHeard = 0
        moveTo(0)
        advancedAt = clock()
        events?.onAdvance(from, to)
        upcomingChanged()
    }

    /** The song ended and what follows it isn't on the receiver. */
    private fun moveOnCold() {
        val from = track
        val to = events?.commit() ?: return
        advancedAt = clock()
        want = true; lastHeard = 0
        send(to.track, 0)
        events?.onAdvance(from, to)
    }

    // ------------------------------------------------------------------ volume
    private var volume: Float? = null
    private var volumeAt = 0L

    /**
     * The first volume after connecting is this phone's own and must not reach the speaker: a phone at 100% would
     * make it shout. The slider takes over the speaker's volume instead ([onVolume]), and changes from then on count.
     */
    override fun setVolume(volume: Float) {
        val v = volume.coerceIn(0f, 1f)
        val was = this.volume ?: return
        if (abs(was - v) < 0.005f) return
        this.volume = v; volumeAt = clock()
        remote.setVolume(v)
    }

    fun onRemoteVolume(v: Float) {
        val was = volume
        if (was != null && (abs(was - v) < 0.015f || clock() - volumeAt < SETTLE_MS)) return
        volume = Math.round(v * 100) / 100f
        onVolume(v)
    }

    private companion object {
        const val SETTLE_MS = 1_500L
        const val RETRIES = 2
    }
}

/** Sends the sound to the phone or to a Chromecast, and moves a song between them. [PlayerSync] sees one engine. */
class OutputSwitch(
    private val phone: AudioEngine, connectPhone: (EngineEvents) -> Unit,
    private val cast: AudioEngine, connectCast: (EngineEvents) -> Unit,
) : AudioEngine {
    var events: EngineEvents? = null
    private var now: AudioEngine = phone
    val casting: Boolean get() = now === cast

    init { connectPhone(Gate(phone)); connectCast(Gate(cast)) }

    /** ExoPlayer reports a stop a moment after it: by then the sound may be elsewhere, and it must not count there. */
    private inner class Gate(private val of: AudioEngine) : EngineEvents {
        private val to: EngineEvents? get() = if (now === of) events else null
        override fun peek() = to?.peek()
        override fun commit() = to?.commit()
        override fun onAdvance(from: Track?, to: Upcoming) { this.to?.onAdvance(from, to) }
        override fun onEnded(track: Track) { to?.onEnded(track) }
        override fun onUnplayable(track: Track, why: String) { to?.onUnplayable(track, why) }
        override fun onPlayState(playing: Boolean, external: Boolean) { to?.onPlayState(playing, external) }
        override fun onBuffering(buffering: Boolean) { to?.onBuffering(buffering) }
        override fun onAudible(audible: Boolean) { to?.onAudible(audible) }
        override fun onWeak(weak: Boolean) { to?.onWeak(weak) }
    }

    /** Carries on with the same song on the Chromecast. */
    fun toCast() = move(cast, keepPlaying = true)

    /** Back to the phone, paused: when a speaker is unplugged the phone must not start playing out loud by itself. */
    fun toPhone() = move(phone, keepPlaying = false)

    private fun move(to: AudioEngine, keepPlaying: Boolean) {
        if (now === to) return
        val t = now.track
        val pos = now.position()
        val was = now.playing
        events?.onAudible(false)
        val from = now
        now = to
        from.stop()
        if (t == null) return
        to.load(t, pos, was && keepPlaying)
        if (was && !keepPlaying) events?.onPlayState(false, true)
    }

    override val track get() = now.track
    override val playing get() = now.playing
    override val advancedAt get() = now.advancedAt
    override fun position() = now.position()
    override fun load(track: Track, positionMs: Long, autoplay: Boolean) = now.load(track, positionMs, autoplay)
    override fun play() = now.play()
    override fun pause() = now.pause()
    override fun seek(ms: Long) = now.seek(ms)
    override fun stop() = now.stop()
    override fun setVolume(volume: Float) = now.setVolume(volume)
    override fun upcomingChanged() = now.upcomingChanged()
}
