package com.abinaavk.songs.core

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.Response
import okhttp3.sse.EventSource
import okhttp3.sse.EventSourceListener
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToLong

/** The next song the engine should preload or move to. */
/** The next song. [fromQid]: on a move, the entry that ended, named before the index moved (a song may be queued twice in a row). */
data class Upcoming(val track: Track, val index: Int, val qid: String, val fromQid: String? = null)

/**
 * What [PlayerSync] needs from the thing that makes sound (ExoPlayer on Android, a fake in tests).
 * Every call happens on the sync's single thread (the Android main thread).
 */
interface AudioEngine {
    /** The song loaded right now, or null. */
    val track: Track?
    val playing: Boolean
    /** Wall-clock ms of the last automatic move to the next song (0 if never). */
    val advancedAt: Long
    fun position(): Long
    fun load(track: Track, positionMs: Long, autoplay: Boolean)
    fun play()
    fun pause()
    fun seek(ms: Long)
    fun stop()
    fun setVolume(volume: Float)
    /** The queue changed: ask [PlayerSync.peek] again for the song to preload. */
    fun upcomingChanged()
}

/** What the engine reports back. [PlayerSync] implements it. */
interface EngineEvents {
    fun peek(): Upcoming?
    fun commit(): Upcoming?
    /** The engine moved on by itself from [from] to [to] (gapless). */
    fun onAdvance(from: Track?, to: Upcoming)
    /** The last song ended and nothing came next. */
    fun onEnded(track: Track)
    /** why: "missing", "format", "auth" or "network". */
    fun onUnplayable(track: Track, why: String)
    /** The player started or stopped. external = paused by the phone (headphones out, a call, another app). */
    fun onPlayState(playing: Boolean, external: Boolean)
    fun onBuffering(buffering: Boolean)
    /** The audio is heard (true) or not (paused, loading, ended). Used to count time listened. */
    fun onAudible(audible: Boolean) {}
    /** The connection is too weak for the song right now: the engine keeps trying (true), or the song is playing again. */
    fun onWeak(weak: Boolean) {}
}

/** Tells the sync which songs are saved on this phone (for playing while offline). */
fun interface OfflineIndex {
    fun isDownloaded(trackId: Long): Boolean
    /** Whether songs can still stream although the server doesn't answer commands (a weak connection, not none). */
    fun canStream(): Boolean = false
}

data class SyncUi(
    val deviceId: String? = null,
    val deviceName: String = "",
    val connected: Boolean = false,
    val state: PlayerState? = null,
    val devices: List<Device> = emptyList(),
    /** Offline: this phone plays downloaded songs on its own until the server is back. */
    val local: Boolean = false,
    val ready: Boolean = false,
    val buffering: Boolean = false,
    /** The connection is too weak for the song right now; it carries on as soon as it loads. */
    val weak: Boolean = false,
    val skewMs: Long = 0,
    val sleep: SleepTimer? = null,
    /** The Jam (listen together) this person is in, or null. */
    val jam: JamInfo? = null,
) {
    val isActive: Boolean get() = state != null && deviceId != null && state.active_device_id == deviceId
    val activeDevice: Device? get() = state?.let { s -> (s.devices.ifEmpty { devices }).firstOrNull { it.id == s.active_device_id } }
    /** In a Jam where only the host controls playback, guests can't pause, skip or seek (the server answers 403). */
    val canControl: Boolean get() = jam?.can_control ?: true
}

sealed class SyncEvent {
    data class Message(val text: String, val error: Boolean = false) : SyncEvent()
    data object SignedOut : SyncEvent()
    /**
     * Something changed on another device (or this one) that screens show: [kind] is "likes", "playlists", "settings",
     * "profile" or "catalog". A like carries the song and its new state. [fromHere] is true when this device made it.
     */
    data class Library(val kind: String, val trackId: Long? = null, val liked: Boolean? = null, val fromHere: Boolean = false) : SyncEvent()
}

/**
 * Spotify-Connect-style device sync, a port of frontend/src/player/sync.js. The server holds the authoritative
 * playback state; only the active device plays audio. Other devices are remote controls.
 *
 * All methods must be called from the [scope]'s thread, which must be single threaded (the Android main thread).
 */
class PlayerSync(
    private val api: SongsApi,
    private val engine: AudioEngine,
    private val scope: CoroutineScope,
    private val store: KeyValueStore,
    private val offline: OfflineIndex,
    private val defaultDeviceName: String,
    private val deviceType: String,
    private val clock: () -> Long = System::currentTimeMillis,
    /** False during a private session: plays from this device aren't sent to the server's history. */
    private val recordPlays: () -> Boolean = { true },
) : EngineEvents {
    private val _ui = MutableStateFlow(SyncUi())
    val ui: StateFlow<SyncUi> = _ui.asStateFlow()
    private val _events = MutableSharedFlow<SyncEvent>(extraBufferCapacity = 32)
    val events: SharedFlow<SyncEvent> = _events.asSharedFlow()

    private val ps get() = _ui.value
    private fun set(f: (SyncUi) -> SyncUi) { _ui.value = f(_ui.value) }
    private fun say(text: String, error: Boolean = false) { _events.tryEmit(SyncEvent.Message(text, error)) }

    private var started = false
    private var generation = 0
    private var es: EventSource? = null
    private var attempt = 0
    private var lastEvent = 0L
    private var timers: Job? = null
    private var reconnectJob: Job? = null
    private var leaveLocalJob: Job? = null
    private var sleepJob: Job? = null
    private var leaving = false
    /** Heartbeats and progress reports are numbered within this app start ([reportSession]), so the server can drop one
     *  that arrives after a newer one instead of moving the position back. */
    private val reportSession = java.util.UUID.randomUUID().toString().replace("-", "").take(16)
    private val reportSeq = java.util.concurrent.atomic.AtomicLong(0)
    private var lastTrackLogged: Track? = null
    private var skips = 0
    private var remoteTarget: String? = null
    private var volumeScale = 1f
    private val known = HashMap<Long, Track>()
    private val logged = HashSet<String>()
    private val meter = ListenMeter(clock)
    private var audible = false
    /** A play the meter closed on its own (the engine changed song before telling us); logPlay can still use it. */
    private var healed: Listen? = null

    /** Keeps the listening meter on the song the engine has and running only while it's heard. */
    private fun meterTick() {
        val id = engine.track?.id
        if (meter.currentTrackId != id) meter.begin(id)?.let { healed = it }
        if (audible) meter.run() else meter.stop()
    }

    /** Starts counting a new play of [track]; returns what the previous play was worth. */
    private fun newPlay(track: Track?): Listen? {
        val done = meter.begin(track?.id)
        if (audible) meter.run()
        return done
    }
    private var localSeq = 0
    /** Commands go to the server one at a time, in the order they were made (fast taps must not overtake). */
    private val cmdLock = Mutex()

    val isActive: Boolean get() = ps.isActive
    private fun nowServer(): Long = clock() + ps.skewMs
    private fun nowServerSec(): Double = nowServer() / 1000.0

    // ------------------------------------------------------------------ lifecycle
    fun start() {
        if (started) return
        started = true
        val gen = ++generation
        scope.launch {
            try {
                register()
                if (gen != generation) return@launch
                connect()
                resync()
                refreshJam()
            } catch (e: ApiException) {
                if (gen != generation) return@launch
                when {
                    e.isNetwork -> { enterLocal(); return@launch }
                    e.isAuth -> { started = false; _events.tryEmit(SyncEvent.SignedOut); return@launch }
                    else -> { started = false; say(e.message, true); return@launch }
                }
            }
            if (gen != generation) return@launch
            set { it.copy(ready = true) }
            startTimers()
        }
    }

    fun stop() {
        if (!started) return
        started = false
        generation++
        reconnectJob?.cancel(); leaveLocalJob?.cancel(); timers?.cancel(); sleepJob?.cancel()
        timers = null
        es?.cancel(); es = null
        remoteTarget = null
        known.clear(); logged.clear()
        engine.stop()
        val id = ps.deviceId
        if (id != null) scope.launch { runCatching { api.heartbeat(id, null, null) } }
        set { it.copy(state = null, connected = false, ready = false, devices = emptyList(), local = false, buffering = false, sleep = null, jam = null) }
    }

    /** Called when the app comes to the front: pick up anything that changed while it was away. */
    fun onForeground() {
        if (!started) return
        if (ps.local) scope.launch { tryLeaveLocal() } else {
            if (es == null) connect()
            scope.launch { resync(); refreshJam() }
        }
    }

    /** Called when the network comes back. */
    fun onNetworkAvailable() {
        if (!started) return
        if (ps.local) scope.launch { tryLeaveLocal() } else if (es == null) connect()
    }

    private suspend fun register(): String {
        val name = store.get(KEY_NAME) ?: defaultDeviceName
        val id = store.get(KEY_ID)
        val r = api.registerDevice(id, name, deviceType)
        val did = r.device_id.ifBlank { id ?: throw ApiException(500, "bad_response", "The server didn't give this phone a device id.") }
        store.put(KEY_ID, did)
        set { it.copy(deviceId = did, deviceName = r.name ?: name) }
        api.deviceId = did
        return did
    }

    suspend fun resync() {
        if (!started || ps.local) return
        val gen = generation
        try {
            val s = api.playerState()
            if (gen == generation) applyState(s)
        } catch (e: ApiException) {
            if (e.isAuth) _events.tryEmit(SyncEvent.SignedOut)
        }
    }

    // ------------------------------------------------------------------ Jam (listen together)
    private fun setJam(info: JamInfo?) {
        val j = info?.takeIf { it.active && it.code.isNotBlank() }
        val old = ps.jam
        if (j != null && old != null && j.code == old.code && j.version < old.version) return
        set { it.copy(jam = j) }
    }

    /** Reads the Jam from the server (at start and after reconnecting; changes then come as "jam" events). */
    suspend fun refreshJam() {
        if (!started || ps.local) return
        val gen = generation
        try {
            val j = api.jam()
            if (gen == generation) setJam(j)
        } catch (e: ApiException) {
            if (e.isAuth) _events.tryEmit(SyncEvent.SignedOut)
            // 404 from a server without Jam: nothing to show.
            else if (e.status == 404 && gen == generation) setJam(null)
        }
    }

    /** Starts a Jam from the queue, playing here. Throws [ApiException] with a message to show. */
    suspend fun startJam(): JamInfo = jamCall { api.startJam(ps.deviceId) }

    /** Joins the Jam with [code]. Throws [ApiException] (bad code, no such Jam, full, too many tries). */
    suspend fun joinJam(code: String): JamInfo = jamCall { api.joinJam(ps.deviceId, code.trim().uppercase()) }

    /** Leaves the Jam. The song and queue stay, back on this person's own player. */
    suspend fun leaveJam(): JamInfo = jamCall { api.leaveJam() }

    /** Host only: let everyone control playback, or only the host. */
    suspend fun setJamControl(everyone: Boolean): JamInfo = jamCall { api.setJamControl(if (everyone) "everyone" else "host") }

    private suspend fun jamCall(f: suspend () -> JamInfo): JamInfo {
        if (ps.local) throw ApiException(0, "network", "You're offline. A Jam needs a connection.")
        val gen = generation
        val j = try { f() } catch (e: ApiException) {
            if (e.isAuth) _events.tryEmit(SyncEvent.SignedOut)
            throw e
        }
        if (gen == generation) {
            setJam(j)
            resync()   // the server copied the Jam's queue and song into this player (or gave it back)
        }
        return j
    }

    // ------------------------------------------------------------------ realtime
    private fun connect() {
        val id = ps.deviceId ?: return
        if (!started) return
        reconnectJob?.cancel()
        es?.cancel()
        lastEvent = clock()
        var source: EventSource? = null
        val listener = object : EventSourceListener() {
            override fun onOpen(eventSource: EventSource, response: Response) {
                scope.launch {
                    if (es !== eventSource) return@launch
                    attempt = 0
                    set { it.copy(connected = true) }
                    resync()
                    refreshJam()
                }
            }

            override fun onEvent(eventSource: EventSource, id: String?, type: String?, data: String) {
                scope.launch {
                    if (es !== eventSource) return@launch
                    lastEvent = clock()
                    handleEvent(type ?: "message", data)
                }
            }

            override fun onClosed(eventSource: EventSource) = dropped(eventSource, null)
            override fun onFailure(eventSource: EventSource, t: Throwable?, response: Response?) = dropped(eventSource, response?.code)

            private fun dropped(eventSource: EventSource, code: Int?) {
                scope.launch {
                    if (es !== eventSource) return@launch
                    es = null
                    set { it.copy(connected = false) }
                    if (!started || ps.local) return@launch
                    if (code == 401) { _events.tryEmit(SyncEvent.SignedOut); return@launch }
                    val wait = SyncMath.backoffMs(attempt++, 1000, 20000)
                    reconnectJob = scope.launch {
                        delay(wait)
                        if (!started || ps.local) return@launch
                        try { register() } catch (e: ApiException) {
                            if (e.isAuth) { _events.tryEmit(SyncEvent.SignedOut); return@launch }
                        }
                        connect()
                    }
                }
            }
        }
        source = api.realtime(id, listener)
        es = source
    }

    private fun handleEvent(type: String, data: String) {
        when (type) {
            "state" -> runCatching { SongsJson.decodeFromString(PlayerState.serializer(), data) }.getOrNull()?.let { applyState(it) }
            "devices" -> {
                val list = runCatching {
                    val el = SongsJson.parseToJsonElement(data)
                    val arr = (el as? JsonArray) ?: (el.jsonObject["devices"] as? JsonArray) ?: JsonArray(emptyList())
                    arr.map { SongsJson.decodeFromJsonElement(Device.serializer(), it) }
                }.getOrNull() ?: return
                set { it.copy(devices = list, state = it.state?.copy(devices = list)) }
            }
            "device_command" -> {
                val o = runCatching { SongsJson.parseToJsonElement(data).jsonObject }.getOrNull() ?: return
                val cmd = (o["cmd"] as? JsonPrimitive)?.content
                val v = ((o["args"] as? JsonObject)?.get("value") as? JsonPrimitive)?.doubleOrNull
                    ?: (o["value"] as? JsonPrimitive)?.doubleOrNull
                if (cmd == "volume" && v != null && isActive) applyVolume(v.toInt())
            }
            "jam" -> JamInfo.parse(data)?.let { setJam(it) }
            "toast" -> {
                val text = runCatching {
                    val o = SongsJson.parseToJsonElement(data)
                    if (o is JsonObject) ((o["message"] ?: o["text"]) as? JsonPrimitive)?.content else (o as? JsonPrimitive)?.content
                }.getOrNull()
                if (!text.isNullOrBlank()) say(text)
            }
            "library" -> {
                val o = runCatching { SongsJson.parseToJsonElement(data).jsonObject }.getOrNull() ?: return
                val kind = (o["kind"] as? JsonPrimitive)?.content ?: return
                val tid = (o["track_id"] as? JsonPrimitive)?.content?.toLongOrNull()
                val liked = (o["liked"] as? JsonPrimitive)?.content?.toBooleanStrictOrNull()
                val from = (o["device_id"] as? JsonPrimitive)?.content
                _events.tryEmit(SyncEvent.Library(kind, tid, liked, fromHere = from != null && from == ps.deviceId))
            }
            "ping" -> {
                val ts = runCatching { SongsJson.parseToJsonElement(data).jsonObject["ts"]?.jsonPrimitive?.doubleOrNull }.getOrNull() ?: return
                val sk = SyncMath.tsToMs(ts) - clock()
                if (abs(sk) < 300_000) set { it.copy(skewMs = (it.skewMs * 0.6 + sk * 0.4).roundToLong()) }
            }
        }
    }

    private fun startTimers() {
        timers?.cancel()
        timers = scope.launch {
            launch {
                while (isActive) {
                    delay(8000)
                    if (ps.local || !started) continue
                    val id = ps.deviceId ?: continue
                    try {
                        if (this@PlayerSync.isActive) {
                            val t = engine.track
                            val cur = ps.state?.let { s -> s.queue.getOrNull(s.queue_index) }
                            val qid = cur?.takeIf { t != null && it.track.id == t.id && it.qid.isNotEmpty() }?.let { qidValue(it.qid) }
                            api.heartbeat(id, engine.position(), engine.playing, t?.id, qid, ps.state?.control_id,
                                          reportSession, reportSeq.incrementAndGet())
                        } else api.heartbeat(id, null, null)
                    } catch (e: ApiException) {
                        when {
                            e.status == 404 -> runCatching { register(); connect() }
                            e.isAuth -> _events.tryEmit(SyncEvent.SignedOut)
                        }
                    }
                }
            }
            launch {
                while (isActive) {
                    delay(5000)
                    if (!ps.local && this@PlayerSync.isActive && engine.playing) reportNow(routine = true)
                }
            }
            launch {
                while (isActive) {
                    delay(5000)
                    if (!ps.local && started && es != null && clock() - lastEvent > 30_000) {
                        es?.cancel(); es = null
                        set { it.copy(connected = false) }
                        connect()
                    }
                }
            }
        }
    }

    // ------------------------------------------------------------------ state
    fun applyState(s: PlayerState, local: Boolean = false) {
        if (s.unchanged) return    // a short "nothing changed" answer carries no queue
        val old = ps.state
        if (!local && old != null && s.version < old.version) return
        set { it.copy(state = s, devices = s.devices.ifEmpty { it.devices }) }
        remember(s.queue.map { it.track })
        reconcile(old, s)
    }

    private fun patchState(f: (PlayerState) -> PlayerState) {
        val s = ps.state ?: return
        val n = f(s)
        set { it.copy(state = n) }
        // The song the player has lined up next depends on these. The server's answer won't redo it: by then this
        // phone's state already matches, so reconcile() sees nothing change (Repeat One kept the old next song; Next
        // lined up the song it had just started, picked before the move).
        if (n.queue != s.queue || n.queue_index != s.queue_index || n.repeat != s.repeat) engine.upcomingChanged()
    }

    /**
     * A song this phone started before the server knew: tapped here (startHere), or the next one after a song ended
     * (onAdvance). Until the server shows it, states from before must not stop it or switch back. The answer to the
     * request that told the server ends the wait ([release]), whatever it says.
     */
    private class Pending(val id: Long, val at: Long, /** The state when a song ended here; null for a tap. */ val base: PlayerState?)
    private var pending: Pending? = null

    /** Another device did something after the song ended here (skip, seek, pause, moved playback): that one counts. */
    private fun commandedSince(base: PlayerState?, s: PlayerState): Boolean = base != null && (
        s.active_device_id != base.active_device_id ||
            (s.control_id ?: 0) > (base.control_id ?: 0) || (s.seek_id ?: 0) > (base.seek_id ?: 0))

    /** The server answered the request that started [p]: apply the answer, or the newer state that came before it. */
    private fun release(p: Pending?, answer: PlayerState?) {
        val held = p != null && pending === p
        if (held) pending = null
        val before = ps.state
        answer?.let { applyState(it) }
        if (held && before != null && ps.state === before) reconcile(before, before)
    }
    /** The state version when this phone was paused here; until the server shows a newer state, it can't resume us. */
    private var pausedHere: Long? = null
    private var pauseResentAt = 0L

    private fun reconcile(old: PlayerState?, s: PlayerState) {
        val me = ps.deviceId ?: return
        pending?.let { p ->
            val shown = s.track?.id == p.id && s.active_device_id == me
            if (!shown && clock() - p.at < PENDING_MS && !commandedSince(p.base, s)) return
            pending = null
        }
        if (s.active_device_id != me) {
            if (engine.track != null) engine.stop()
            return
        }
        val dev = s.devices.firstOrNull { it.id == me }
        applyVolume(dev?.volume ?: s.volume)
        val t = s.track
        if (t == null) { if (engine.track != null) engine.stop(); return }
        val now = clock()
        val expected = SyncMath.livePosition(s, now, ps.skewMs)
        val et = engine.track
        if (et == null || et.id != t.id) {
            val done = newPlay(t)
            if (et != null) logPlay(et, done, false)
            engine.load(t, if (s.is_playing) expected else s.position_ms, s.is_playing)
            return
        }
        val paused = pausedHere
        if (!s.is_playing || (paused != null && s.version > paused)) pausedHere = null
        if (s.is_playing && !engine.playing) {
            if (paused != null && s.version <= paused) {
                // The server hasn't heard that this phone was paused (the connection dropped): tell it again rather
                // than start the music by itself.
                if (clock() - pauseResentAt > 5000) { pauseResentAt = clock(); scope.launch { cmd("pause") } }
            } else engine.play()
        }
        else if (!s.is_playing && engine.playing) engine.pause()
        val local = engine.position()
        val want = if (s.is_playing) expected else s.position_ms
        if (SyncMath.shouldSeek(old, s, local, want, ps.buffering)) engine.seek(want)
        if (old == null || old.queue != s.queue || old.queue_index != s.queue_index || old.repeat != s.repeat) engine.upcomingChanged()
    }

    private fun applyVolume(v: Int) {
        engine.setVolume((v.coerceIn(0, 100) / 100f) * volumeScale)
    }

    // ------------------------------------------------------------------ engine provider
    private fun upcomingIndex(s: PlayerState): Int? {
        val q = s.queue
        val idx = s.queue_index
        if (!ps.local) return SyncMath.peekNextIndex(q.size, idx, s.repeat)
        if (s.repeat == "one" && playable(q.getOrNull(idx)?.track)) return idx
        for (off in 1..q.size) {
            var i = idx + off
            if (i >= q.size) {
                if (s.repeat != "all") return null
                i %= q.size
            }
            if (playable(q[i].track)) return i
        }
        return null
    }

    override fun peek(): Upcoming? {
        if (ps.sleep is SleepTimer.EndOfTrack) return null
        val s = ps.state ?: return null
        if (s.queue_index < 0) return null
        val i = upcomingIndex(s) ?: return null
        val e = s.queue.getOrNull(i) ?: return null
        return Upcoming(e.track, i, e.qid)
    }

    override fun commit(): Upcoming? {
        val from = ps.state?.let { it.queue.getOrNull(it.queue_index)?.qid }
        val u = peek()?.copy(fromQid = from) ?: return null
        patchState { it.copy(queue_index = u.index, track = u.track, position_ms = 0, server_ts = nowServerSec(), is_playing = true) }
        return u
    }

    override fun onAdvance(from: Track?, to: Upcoming) {
        val prev = from ?: lastTrackLogged
        val done = newPlay(to.track)
        if (prev != null) logPlay(prev, done, true)
        lastTrackLogged = to.track
        skips = 0
        if (ps.local) return
        // Keep playing the song we moved on to while the server catches up: on a slow connection its older state
        // (still showing the song that ended) used to arrive late and send the phone back to that song.
        val mine = Pending(to.track.id, clock(), ps.state)
        pending = mine
        val body = withQid(buildJsonObject {
            put("track_id", prev?.id ?: to.track.id)
            put("position_ms", 0)
            put("is_playing", true)
            put("ended", true)
            put("next_qid", qidValue(to.qid))
            put("queue_index", to.index)
            to.fromQid?.takeIf { it.isNotEmpty() }?.let { put("qid", qidValue(it)) }
        })
        val id = ps.deviceId ?: return
        val gen = generation
        scope.launch {
            // the server must hear that the song moved on; try again on a dropped connection
            for (attempt in 0 until 4) {
                val r = runCatching { api.command(id, "report", body) }
                if (r.isSuccess) {
                    // When the server didn't follow this song's end (a pause, seek or skip from another device came
                    // first), this phone goes back to the server's song.
                    if (gen == generation) release(mine, r.getOrNull())
                    return@launch
                }
                val e = r.exceptionOrNull()
                if (e is ApiException && !e.isNetwork) return@launch
                delay(1500L * (attempt + 1))
                if (gen != generation || engine.track?.id != to.track.id) return@launch
            }
        }
    }

    override fun onEnded(track: Track) {
        meter.stop()
        logPlay(track, meter.current(), true)
        if (ps.sleep is SleepTimer.EndOfTrack) {
            set { it.copy(sleep = null) }
            if (ps.local) { setLocal { it.copy(is_playing = false, position_ms = track.duration_ms) }; return }
            // Move the server to the next song, then pause there, so Play later starts the next song.
            scope.launch {
                val id = ps.deviceId ?: return@launch
                runCatching { api.command(id, "report", reportBody(track.id, track.duration_ms, true, ended = true))?.let { applyState(it) } }
                cmd("pause")
                say("Sleep timer: playback stopped")
            }
            return
        }
        if (ps.local) { setLocal { it.copy(is_playing = false, position_ms = track.duration_ms) }; return }
        reportNow(reportBody(track.id, track.duration_ms, false, ended = true))
    }

    override fun onUnplayable(track: Track, why: String) {
        if (why == "auth") { say("You were signed out. Sign in again to keep listening.", true); _events.tryEmit(SyncEvent.SignedOut); return }
        say(unplayableMessage(track, why), true)
        if (++skips <= 5) scope.launch { cmd("next") } else {
            skips = 0
            scope.launch { cmd("pause") }
            say("Several songs in a row could not play, so playback stopped.", true)
        }
    }

    override fun onPlayState(playing: Boolean, external: Boolean) {
        if (playing) {
            // resumed on the speaker itself while casting
            if (external && isActive && ps.state?.is_playing == false) play()
            return
        }
        // The phone paused us: show it as paused everywhere so nothing restarts the song by surprise.
        val s = ps.state ?: return
        if (external && isActive && s.is_playing) {
            pausedHere = s.version
            val pos = engine.position()
            patchState { it.copy(is_playing = false, position_ms = pos, server_ts = nowServerSec()) }
            scope.launch { cmd("pause") }
        }
    }

    override fun onBuffering(buffering: Boolean) = set { it.copy(buffering = buffering) }

    override fun onWeak(weak: Boolean) {
        if (weak == ps.weak) return
        set { it.copy(weak = weak) }
        if (weak) say("Weak connection. The song carries on as soon as it loads.")
    }

    override fun onAudible(audible: Boolean) { this.audible = audible; meterTick() }

    // ------------------------------------------------------------------ history and reports
    /** Adds a play to history with the time really heard ([Listen]), once per play. */
    private fun logPlay(track: Track, measured: Listen?, completed: Boolean) {
        val played = measured?.takeIf { it.trackId == track.id } ?: healed?.takeIf { it.trackId == track.id } ?: return
        healed = null
        val ms = if (track.duration_ms > 0) minOf(played.ms, track.duration_ms) else played.ms
        if (!SyncMath.countsAsPlay(track, played.ms)) return
        if (!recordPlays()) return
        if (!logged.add("${track.id}:${played.occ}")) return
        if (logged.size > 500) logged.clear()
        scope.launch { runCatching { api.history(track.id, max(0, ms), completed) } }
    }

    /** Names the queue entry a report is about, so a late report about one play of a song queued twice can't move the other. */
    private fun withQid(body0: JsonObject): JsonObject {
        // the last seek, pause or resume this phone has seen: the server ignores a report made before a newer one
        val ctl = ps.state?.control_id
        val stamped = JsonObject(body0 + mapOf("rs" to JsonPrimitive(reportSession), "seq" to JsonPrimitive(reportSeq.incrementAndGet())))
        val body = if (ctl != null && !stamped.containsKey("control_id")) JsonObject(stamped + ("control_id" to JsonPrimitive(ctl))) else stamped
        if (body.containsKey("qid")) return body
        val s = ps.state ?: return body
        val cur = s.queue.getOrNull(s.queue_index) ?: return body
        val tid = body["track_id"]?.let { (it as? JsonPrimitive)?.content?.toLongOrNull() } ?: return body
        if (cur.track.id != tid || cur.qid.isEmpty()) return body
        return JsonObject(body + ("qid" to qidValue(cur.qid)))
    }

    private fun reportBody(trackId: Long, pos: Long, playing: Boolean, ended: Boolean = false) = buildJsonObject {
        put("track_id", trackId); put("position_ms", pos); put("is_playing", playing)
        if (ended) put("ended", true)
    }

    /**
     * Tells the server where this phone is in the song. A [routine] report (the one every 5 seconds) names the state
     * version this phone has, and the server then answers in a few bytes when nothing changed, instead of sending the
     * whole queue back every time (about 100 MB an hour of mobile data with a 300-song queue).
     */
    fun reportNow(extra: JsonObject? = null, routine: Boolean = false) {
        val id = ps.deviceId ?: return
        if (!started || !isActive || ps.local) return
        val gen = generation
        val t = engine.track
        val known = ps.state?.version
        val base = buildJsonObject {
            put("position_ms", engine.position()); put("is_playing", engine.playing)
            if (t != null) put("track_id", t.id)
            if (routine && extra == null && known != null) put("known_version", known)
        }
        val body = withQid(JsonObject(base + (extra ?: JsonObject(emptyMap()))))
        scope.launch {
            runCatching { api.command(id, "report", body) }.getOrNull()?.let { if (gen == generation && !it.unchanged) applyState(it) }
        }
    }

    // ------------------------------------------------------------------ commands
    /** Sends a player command. Offline (or when the server can't be reached) it runs on this phone instead. */
    suspend fun cmd(name: String, args: JsonObject = JsonObject(emptyMap()), offlineArgs: LocalArgs? = null): PlayerState? = cmd(name, args, offlineArgs, null)

    private suspend fun cmd(name: String, args: JsonObject, offlineArgs: LocalArgs?, started: Pending?): PlayerState? {
        if (!this.started) return null
        if (ps.local) return localCmd(name, offlineArgs ?: LocalArgs.from(args))
        val gen = generation
        val id = ps.deviceId ?: run { say("The player is still starting. Try again in a moment."); return null }
        return try {
            val r = cmdLock.withLock { api.command(id, name, args) }
            if (gen != generation) return null
            release(started, r)
            r
        } catch (e: ApiException) {
            if (gen != generation) return null
            pending = null
            when {
                e.isNetwork -> { enterLocal(); localCmd(name, offlineArgs ?: LocalArgs.from(args)) }
                e.isAuth -> { _events.tryEmit(SyncEvent.SignedOut); null }
                else -> { say(e.message, true); resync(); null }
            }
        }
    }

    private fun optimistic(f: (PlayerState) -> PlayerState) {
        patchState { f(it).copy(server_ts = nowServerSec()) }
        ps.state?.let { reconcile(it, it) }
    }

    val livePlaying: Boolean get() = ps.state?.let { it.track != null && it.is_playing } == true

    fun togglePlay() {
        val s = ps.state ?: return
        if (s.track == null) return
        scope.launch {
            if (!ps.local) {
                if (s.active_device_id == null) { resumeHere(); return@launch }
                val act = (s.devices.ifEmpty { ps.devices }).firstOrNull { it.id == s.active_device_id }
                if (s.active_device_id != ps.deviceId && act != null && !act.online) { resumeHere(); return@launch }
            }
            val playing = livePlaying
            pausedHere = if (playing && isActive) s.version else null
            if (isActive) { val pos = engine.position(); optimistic { it.copy(is_playing = !playing, position_ms = pos) } }
            else patchState { it.copy(is_playing = !playing) }
            cmd(if (playing) "pause" else "resume")
        }
    }

    fun play() { if (!livePlaying) togglePlay() }
    fun pause() { if (livePlaying) togglePlay() }

    fun next() {
        // When this phone plays, start the next song here at once; the server is told and catches up.
        val u = if (isActive && !ps.local && ps.jam == null && ps.state?.repeat != "one") peek() else null
        val mine = if (u != null) startHere(u.track, ps.deviceId) else null
        if (u != null) {
            patchState { it.copy(queue_index = u.index, track = u.track, position_ms = 0, server_ts = nowServerSec(), is_playing = true) }
        }
        scope.launch { cmd("next", JsonObject(emptyMap()), null, mine) }
    }

    fun prev() {
        if (isActive && engine.position() > 3000) { seekTo(0); return }
        scope.launch { cmd("prev") }
    }

    fun seekTo(ms: Long) {
        val s = ps.state ?: return
        val t = s.track ?: return
        val target = ms.coerceIn(0, if (t.duration_ms > 0) t.duration_ms else ms.coerceAtLeast(0))
        if (isActive) engine.seek(target)
        patchState { it.copy(position_ms = target, server_ts = nowServerSec()) }
        scope.launch { cmd("seek", buildJsonObject { put("position_ms", target) }) }
    }

    fun seekBy(delta: Long) = seekTo(currentPosition() + delta)

    fun setVolume(v: Int, targetId: String? = null) {
        val vol = v.coerceIn(0, 100)
        val s = ps.state
        val tgt = targetId ?: s?.active_device_id ?: ps.deviceId ?: return
        if (s != null) {
            val devices = s.devices.map { if (it.id == tgt) it.copy(volume = vol) else it }
            patchState { it.copy(devices = devices, volume = if (tgt == it.active_device_id) vol else it.volume) }
            set { it.copy(devices = devices) }
            if (tgt == ps.deviceId && isActive) applyVolume(vol)
        }
        // Volume keys pressed quickly send one change, with the last value.
        volumeJob?.cancel()
        volumeJob = scope.launch {
            delay(120)
            cmd("volume", buildJsonObject { put("value", vol); put("target_device_id", tgt) })
        }
    }
    private var volumeJob: Job? = null

    /** The device playing, when it isn't this phone and is connected: the hardware volume keys turn it up or down. */
    fun remoteDevice(): Device? {
        val s = ps.state ?: return null
        if (ps.local || s.active_device_id == null || s.active_device_id == ps.deviceId) return null
        return s.devices.firstOrNull { it.id == s.active_device_id && it.online }
    }

    /** Turns the playing device up or down by [delta] (out of 100). Returns that device and its new volume, or null
     *  when this phone is the one playing. */
    fun nudgeRemoteVolume(delta: Int): Pair<Device, Int>? {
        val d = remoteDevice() ?: return null
        val v = ((d.volume ?: ps.state?.volume ?: 60) + delta).coerceIn(0, 100)
        setVolume(v, d.id)
        return d to v
    }

    fun deviceVolume(): Int {
        val s = ps.state ?: return 60
        val d = s.devices.firstOrNull { it.id == s.active_device_id } ?: s.devices.firstOrNull { it.id == ps.deviceId }
        return d?.volume ?: s.volume
    }

    /** The shuffle switch: on, then off. (A player left in Smart Shuffle by an older app counts as on.) Returns the new mode. */
    fun cycleShuffle(): String {
        val mode = if ((ps.state?.shuffleMode ?: "off") == "off") "on" else "off"
        if (!ps.local) patchState { it.copy(shuffle = mode != "off", shuffle_mode = mode) }
        scope.launch { cmd("shuffle", buildJsonObject { put("mode", mode); put("value", mode != "off") }) }
        return mode
    }

    fun toggleShuffle() { cycleShuffle() }

    fun cycleRepeat() {
        val cur = ps.state?.repeat ?: "off"
        val v = when (cur) { "off" -> "all"; "all" -> "one"; else -> "off" }
        patchState { it.copy(repeat = v) }
        scope.launch { cmd("repeat", buildJsonObject { put("value", v) }) }
    }

    fun removeFromQueue(qid: String) { scope.launch { cmd("queue_remove", buildJsonObject { put("qid", qidValue(qid)) }, LocalArgs(qid = qid)) } }

    fun moveInQueue(qid: String, toIndex: Int) {
        val s = ps.state
        if (s != null) {
            val from = s.queue.indexOfFirst { it.qid == qid }
            if (from >= 0) {
                val q = s.queue.toMutableList()
                val x = q.removeAt(from)
                q.add(toIndex.coerceIn(0, q.size), x)
                val cur = s.queue.getOrNull(s.queue_index)?.qid
                patchState { it.copy(queue = q, queue_index = max(0, q.indexOfFirst { e -> e.qid == cur })) }
            }
        }
        scope.launch { cmd("queue_move", buildJsonObject { put("qid", qidValue(qid)); put("to_index", toIndex) }, LocalArgs(qid = qid, toIndex = toIndex)) }
    }

    /** Plays a song from "Up next" right away (moves it to the front, then skips to it), like the website. */
    fun jumpTo(qid: String) {
        val s = ps.state ?: return
        val i = s.queue.indexOfFirst { it.qid == qid }
        if (i < 0) return
        val to = s.queue_index + 1
        scope.launch {
            if (i != to) {
                val q = s.queue.toMutableList()
                val x = q.removeAt(i)
                q.add(to.coerceIn(0, q.size), x)
                val cur = s.queue.getOrNull(s.queue_index)?.qid
                patchState { it.copy(queue = q, queue_index = max(0, q.indexOfFirst { e -> e.qid == cur })) }
                cmd("queue_move", buildJsonObject { put("qid", qidValue(qid)); put("to_index", to) }, LocalArgs(qid = qid, toIndex = to)) ?: return@launch
            }
            cmd("next")
        }
    }

    /** Clears what comes next; with [addedOnly], only the songs someone added ("Clear queue"), and the list carries on. */
    fun clearQueue(addedOnly: Boolean = false) {
        if (addedOnly && !ps.local) patchState { st ->
            st.copy(queue = st.queue.take(st.queue_index + 1) + st.queue.drop(st.queue_index + 1).filter { it.source != "queue" })
        }
        scope.launch { cmd("queue_clear", if (addedOnly) buildJsonObject { put("added_only", true) } else JsonObject(emptyMap())) }
    }

    fun addToQueue(tracks: List<Track>, playNext: Boolean = false) {
        if (tracks.isEmpty()) return
        remember(tracks)
        val ids = tracks.map { it.id }
        scope.launch {
            val r = cmd("queue_add", buildJsonObject { put("track_ids", ids.toJson()); put("next", playNext) }, LocalArgs(trackIds = ids, next = playNext))
            if (r != null) say(if (playNext) "Playing next" else "Added to queue")
        }
    }

    /** Where a new "play" goes: the device this phone picked while it is the one playing, else null for "the device
     *  playing now" (a song picked here changes the music there), else here. */
    private fun playTarget(): String? {
        val s = ps.state
        val rt = remoteTarget
        if (rt != null && s != null && s.active_device_id == rt) {
            val d = (s.devices.ifEmpty { ps.devices }).firstOrNull { it.id == rt }
            if (d == null || d.online) return rt
        }
        if (rt != null && s != null && s.active_device_id != rt) remoteTarget = null
        if (s != null && s.is_playing && s.track != null && remoteDevice() != null) return null
        return ps.deviceId
    }

    /** With follow_active the server keeps the music where it plays, or plays here if that device just went away. */
    private fun JsonObjectBuilder.putTarget(target: String?) {
        if (target != null) put("target_device_id", target) else put("follow_active", true)
    }

    /** Starts the tapped song on this phone straight away, while the server is told. Skipped when another device
     *  plays, in a Jam (the server decides there) and when the song is not known. */
    private fun startHere(track: Track?, target: String?): Pending? {
        val me = ps.deviceId
        if (track == null || me == null || target != me || ps.jam != null) return null
        engine.track?.let { if (it.id != track.id) logPlay(it, newPlay(track), false) }
        val p = Pending(track.id, clock(), null)
        pending = p
        engine.load(track, 0, true)
        return p
    }

    fun playTracks(tracks: List<Track>, index: Int = 0, context: PlayContext? = null) {
        if (tracks.isEmpty()) return
        remember(tracks)
        val offlineArgs = LocalArgs(trackIds = tracks.map { it.id }, index = index, context = context)
        scope.launch {
            if (ps.local) { localCmd("play", offlineArgs); return@launch }
            val target = playTarget()
            val mine = startHere(tracks.getOrNull(index), target)
            if (context != null && context.id.isNotEmpty() && context.type.isNotEmpty()) {
                cmd("play", buildJsonObject {
                    putTarget(target)
                    put("context", ctxJson(context)); put("index", index)
                }, offlineArgs, mine)
                return@launch
            }
            val (lo, hi) = SyncMath.playWindow(tracks.size, index)
            cmd("play", buildJsonObject {
                putTarget(target)
                put("track_ids", tracks.subList(lo, hi).map { it.id }.toJson()); put("index", index - lo)
            }, offlineArgs, mine)
        }
    }

    /** Plays an album, playlist, artist, Liked Songs, All songs, a genre or a mix by reference. */
    fun playContext(context: PlayContext, index: Int = 0, tracks: List<Track> = emptyList()) {
        remember(tracks)
        val offlineArgs = LocalArgs(trackIds = tracks.map { it.id }, index = index, context = context)
        scope.launch {
            if (ps.local) { localCmd("play", offlineArgs); return@launch }
            val target = playTarget()
            val mine = startHere(tracks.getOrNull(index), target)
            cmd("play", buildJsonObject {
                putTarget(target)
                put("context", ctxJson(context)); put("index", index)
            }, offlineArgs, mine)
        }
    }

    fun shuffleContext(context: PlayContext, tracks: List<Track> = emptyList()) {
        remember(tracks)
        val offlineArgs = LocalArgs(trackIds = tracks.map { it.id }, shuffle = true, context = context)
        scope.launch {
            if (ps.local) { localCmd("play", offlineArgs); return@launch }
            cmd("play", buildJsonObject {
                putTarget(playTarget())
                put("context", ctxJson(context)); put("shuffle", true)
            }, offlineArgs)
        }
    }

    fun shuffleTracks(tracks: List<Track>) {
        if (tracks.isEmpty()) return
        remember(tracks)
        val ids = tracks.map { it.id }
        val offlineArgs = LocalArgs(trackIds = ids, shuffle = true)
        scope.launch {
            if (ps.local) { localCmd("play", offlineArgs); return@launch }
            cmd("play", buildJsonObject {
                putTarget(playTarget())
                put("track_ids", ids.toJson()); put("shuffle", true)
            }, offlineArgs)
        }
    }

    fun transferTo(id: String) {
        remoteTarget = if (id != ps.deviceId) id else null
        scope.launch { cmd("transfer", buildJsonObject { put("target_device_id", id) }) }
    }

    suspend fun resumeHere() {
        val me = ps.deviceId ?: return
        remoteTarget = null
        cmd("transfer", buildJsonObject { put("target_device_id", me) })
        cmd("resume", buildJsonObject { put("target_device_id", me) })
    }

    fun renameDevice(name: String) {
        val n = name.trim().take(60)
        if (n.isEmpty()) return
        store.put(KEY_NAME, n)
        set { it.copy(deviceName = n) }
        val id = ps.deviceId ?: return
        scope.launch { try { api.renameDevice(id, n) } catch (e: ApiException) { say(e.message, true) } }
    }

    fun currentPosition(): Long {
        val s = ps.state ?: return 0
        if (isActive && engine.track != null) return engine.position()
        return SyncMath.livePosition(s, clock(), ps.skewMs)
    }

    // ------------------------------------------------------------------ sleep timer
    fun setSleep(minutes: Int?, endOfTrack: Boolean = false) {
        sleepJob?.cancel()
        volumeScale = 1f
        ps.state?.let { s -> if (isActive) applyVolume(deviceVolume().let { v -> s.devices.firstOrNull { d -> d.id == ps.deviceId }?.volume ?: v }) }
        val timer: SleepTimer? = when {
            endOfTrack -> SleepTimer.EndOfTrack
            minutes != null && minutes > 0 -> SleepTimer.At(clock() + minutes * 60_000L, minutes)
            else -> null
        }
        set { it.copy(sleep = timer) }
        engine.upcomingChanged()
        when (timer) {
            null -> say("Sleep timer off")
            SleepTimer.EndOfTrack -> say("Sleep timer: after this song")
            is SleepTimer.At -> {
                say("Sleep timer: $minutes minutes")
                sleepJob = scope.launch {
                    while (isActive) {
                        val left = timer.atMs - clock()
                        if (left <= 0) break
                        // fade out over the last 10 seconds
                        val scale = if (left > 10_000) 1f else (left / 10_000f).coerceIn(0f, 1f)
                        if (scale != volumeScale) { volumeScale = scale; if (this@PlayerSync.isActive) applyVolume(deviceVolume()) }
                        delay(if (left > 11_000) left - 10_000 else 250)
                    }
                    set { it.copy(sleep = null) }
                    cmd("pause")
                    volumeScale = 1f
                    if (this@PlayerSync.isActive) applyVolume(deviceVolume())
                    say("Sleep timer: playback stopped")
                }
            }
        }
    }

    // ------------------------------------------------------------------ offline (local) playback
    private fun remember(list: List<Track>) { for (t in list) if (t.id != 0L) known[t.id] = t }
    // offline: saved songs only; with a weak connection (the server doesn't answer, songs still stream) every song
    private fun playable(t: Track?): Boolean = t != null && (offline.isDownloaded(t.id) || engine.track?.id == t.id || offline.canStream())
    // source: "context" for the list's songs, "queue" for songs added to the queue (the same words the server uses)
    private fun entry(t: Track, source: String = "context", o: Int? = null) = QueueEntry("local-${clock().toString(36)}-${localSeq++}", t, source, o)

    private fun emptyState(me: String) = PlayerState(active_device_id = me, server_ts = nowServerSec(), volume = 70)

    private fun enterLocal() {
        if (ps.local) return
        reconnectJob?.cancel()
        es?.cancel(); es = null
        val me = ps.deviceId ?: store.get(KEY_ID) ?: "this-device"
        val old = ps.state
        val mine = old != null && old.active_device_id == me
        val st = old?.copy(
            active_device_id = me,
            is_playing = mine && old.is_playing,
            position_ms = if (mine && engine.track != null) engine.position() else old.position_ms,
            server_ts = nowServerSec(),
        ) ?: emptyState(me)
        val dev = Device(me, ps.deviceName.ifBlank { defaultDeviceName }, deviceType, true, st.volume, true)
        // Offline, this phone plays on its own: it isn't in step with a Jam until it's back (then the Jam is read again).
        set { it.copy(local = true, deviceId = me, state = st.copy(devices = listOf(dev)), devices = listOf(dev), connected = false, ready = true, jam = null) }
        say(if (offline.canStream()) "Weak connection. Music keeps playing on this phone and syncs when the connection is better."
            else "You're offline. Songs saved on this phone keep playing.")
        if (timers == null) startTimers()
        scheduleLeaveLocal()
    }

    private fun scheduleLeaveLocal() {
        leaveLocalJob?.cancel()
        leaveLocalJob = scope.launch {
            while (isActive && ps.local) {
                delay(15_000)
                tryLeaveLocal()
            }
        }
    }

    /** Back online: hand the offline queue and position to the server, then carry on as usual. */
    private suspend fun tryLeaveLocal() {
        if (!started || !ps.local || leaving) return
        val gen = generation
        leaving = true
        try {
            val me = register()
            if (gen != generation) return
            val s = ps.state
            var handoff: PlayerState? = null
            if (s?.track != null && s.queue.isNotEmpty() && s.is_playing && engine.playing) {
                // music played on this phone while offline: carry on with it here
                handoff = api.command(me, "play", buildJsonObject {
                    put("target_device_id", me); put("keep_order", true)
                    put("track_ids", s.queue.map { it.track.id }.toJson())
                    put("index", max(0, s.queue_index))
                    put("position_ms", if (engine.track != null) engine.position() else s.position_ms)
                    // which songs were added to the queue, each song's place in its list, and repeat and shuffle
                    put("sources", JsonArray(s.queue.map { JsonPrimitive(if (it.source == "queue") "queue" else "context") }))
                    put("orders", JsonArray(s.queue.map { e -> e.o?.let { JsonPrimitive(it) } ?: JsonNull }))
                    put("repeat", s.repeat)
                    put("shuffle_mode", s.shuffle_mode ?: if (s.shuffle) "on" else "off")
                })
            } else {
                // nothing playing here: follow the server, and never let it start this phone by surprise
                handoff = api.playerState()
                if (handoff.active_device_id == me && handoff.is_playing) handoff = api.command(me, "pause") ?: handoff
            }
            if (gen != generation) return
            set { it.copy(local = false) }
            leaveLocalJob?.cancel()
            handoff?.let { applyState(it, local = true) }
            connect()
            resync()
            say("Back online")
        } catch (e: ApiException) {
            if (gen == generation && ps.local) {
                val local = ps.state
                val id = ps.deviceId
                if (local != null && id != null && local.active_device_id != id) {
                    val devices = local.devices.map { it.copy(id = id) }
                    set { it.copy(state = local.copy(active_device_id = id, devices = devices), devices = devices) }
                }
                if (e.isAuth) _events.tryEmit(SyncEvent.SignedOut)
            }
        } finally {
            leaving = false
        }
    }

    private fun setLocal(f: (PlayerState) -> PlayerState): PlayerState {
        val old = ps.state ?: emptyState(ps.deviceId ?: "this-device")
        val next = f(old).copy(server_ts = nowServerSec())
        set { it.copy(state = next) }
        reconcile(old, next)
        return next
    }

    private fun localCmd(name: String, a: LocalArgs): PlayerState? {
        val s = ps.state ?: emptyState(ps.deviceId ?: "this-device")
        val q = s.queue
        val idx = s.queue_index
        fun pos() = if (engine.track != null) engine.position() else s.position_ms
        fun go(i: Int?): PlayerState? = if (i == null || i !in q.indices) null else setLocal {
            it.copy(queue_index = i, track = q[i].track, position_ms = 0, is_playing = true)
        }
        fun step(dir: Int): Int? {
            for (k in 1..q.size) {
                var i = idx + dir * k
                if (s.repeat == "all") i = ((i % q.size) + q.size) % q.size else if (i < 0 || i >= q.size) return null
                if (playable(q[i].track)) return i
            }
            return null
        }
        return when (name) {
            "play" -> {
                // Keep each song's place in the list as asked, so the picked occurrence plays even when songs
                // before it (or duplicates of it) aren't on this phone.
                val raw = a.trackIds.map { known[it] }
                if (raw.all { it == null }) { say("You're offline. Play a downloaded song, or one you played lately."); return null }
                val keep = raw.withIndex().filter { (_, t) -> t != null && playable(t) }
                if (keep.isEmpty()) { say("That song isn't saved on this phone, so it can't play offline."); return null }
                val list = keep.map { it.value!! }
                val picked = (a.index ?: 0).coerceIn(0, raw.size - 1)
                var i = keep.indexOfFirst { it.index >= picked }
                val gone = i < 0 || keep[i].index != picked
                if (i < 0) i = keep.size - 1
                val order = list.mapIndexed { k, t -> entry(t, "context", k) }
                if (a.shuffle) {
                    val first = if (a.index != null) i else list.indices.random()
                    val mixed = listOf(order[first]) + order.filterIndexed { k, _ -> k != first }.shuffled()
                    setLocal { it.copy(queue = mixed, queue_index = 0, track = mixed[0].track, position_ms = 0, is_playing = true, shuffle = true, shuffle_mode = "on", context = a.context) }
                } else {
                    setLocal { it.copy(queue = order, queue_index = i, track = list[i], position_ms = if (gone) 0 else a.positionMs ?: 0, is_playing = true, context = a.context) }
                }
            }
            "pause" -> setLocal { it.copy(is_playing = false, position_ms = pos()) }
            "resume" -> if (s.track != null) setLocal { it.copy(is_playing = true, position_ms = pos()) } else null
            "toggle" -> if (s.track != null) setLocal { it.copy(is_playing = !s.is_playing, position_ms = pos()) } else null
            "next" -> step(1)?.let { go(it) } ?: run { setLocal { it.copy(is_playing = false) }; null }
            "prev" -> step(-1)?.let { go(it) } ?: setLocal { it.copy(position_ms = 0) }
            "seek" -> setLocal { it.copy(position_ms = a.positionMs ?: 0) }
            "volume" -> {
                val v = a.value ?: s.volume
                applyVolume(v)
                setLocal { it.copy(volume = v, devices = it.devices.map { d -> d.copy(volume = v) }) }
            }
            "shuffle" -> {
                // offline there are no suggestions, so Smart Shuffle shuffles the downloaded songs
                val mode = a.mode ?: if (a.value == 1) "on" else "off"
                val was = s.shuffleMode != "off"
                val head = q.take(idx + 1)
                val tail = q.drop(idx + 1)
                val added = tail.filter { it.source == "queue" }
                val rest = tail.filter { it.source != "queue" }
                if (mode != "off" && !was && q.size > 2) {
                    // like the server: songs someone added stay next, in their order; the rest is mixed
                    setLocal { it.copy(shuffle = true, shuffle_mode = mode, queue = head + added + rest.shuffled()) }
                } else if (mode == "off" && was && q.size > 2) {
                    // back to the list's own order from the playing song on
                    val at = q.getOrNull(idx)?.o ?: -1
                    val after = rest.filter { (it.o ?: 0) > at }.sortedBy { it.o ?: 0 }
                    val before = rest.filter { (it.o ?: 0) <= at }.sortedBy { it.o ?: 0 }
                    setLocal { it.copy(shuffle = false, shuffle_mode = "off", queue = head + added + after + before) }
                } else setLocal { it.copy(shuffle = mode != "off", shuffle_mode = mode) }
            }
            "repeat" -> setLocal { it.copy(repeat = a.repeat ?: "off") }
            "queue_add" -> {
                val add = a.trackIds.mapNotNull { known[it] }.filter { playable(it) }.map { entry(it, "queue") }
                if (add.isEmpty()) { say("Only songs saved on this phone can be queued while offline."); return null }
                // like the server: after the playing song and songs added earlier, before the rest of the list
                var at = idx + 1
                if (!a.next) while (at < q.size && q[at].source == "queue") at++
                setLocal { it.copy(queue = q.subList(0, at.coerceIn(0, q.size)) + add + q.subList(at.coerceIn(0, q.size), q.size)) }
            }
            "queue_remove" -> {
                val at = q.indexOfFirst { it.qid == a.qid }
                if (at < 0 || at == idx) return null
                setLocal { it.copy(queue = q.filter { e -> e.qid != a.qid }, queue_index = if (at < idx) idx - 1 else idx) }
            }
            "queue_move" -> {
                val from = q.indexOfFirst { it.qid == a.qid }
                if (from < 0) return null
                val n = q.toMutableList(); val x = n.removeAt(from); n.add((a.toIndex ?: 0).coerceIn(0, n.size), x)
                val cur = q.getOrNull(idx)?.qid
                setLocal { it.copy(queue = n, queue_index = max(0, n.indexOfFirst { e -> e.qid == cur })) }
            }
            "queue_clear" -> if (a.addedOnly) setLocal { it.copy(queue = q.take(idx + 1) + q.drop(idx + 1).filter { e -> e.source != "queue" }) } else setLocal { it.copy(queue = listOfNotNull(q.getOrNull(idx)), queue_index = if (q.getOrNull(idx) != null) 0 else -1) }
            "transfer" -> { say("You're offline, so playback stays on this phone."); null }
            else -> null
        }
    }

    companion object {
        const val KEY_ID = "device.id"
        const val KEY_NAME = "device.name"
        const val PENDING_MS = 12000L

        private val KIND = mapOf("mp3" to "MP3", "flac" to "FLAC", "alac" to "Apple Lossless (ALAC)", "aac" to "AAC",
            "opus" to "Opus", "vorbis" to "Ogg Vorbis", "pcm" to "WAV/AIFF")

        fun unplayableMessage(t: Track, why: String): String {
            val name = if (t.title.isNotBlank()) "\"${t.title}\"" else "This song"
            return when (why) {
                "missing" -> "$name is missing its audio file on the server. Skipping."
                "format" -> "This phone can't play $name. Skipping."
                "network" -> "Couldn't load $name. Check your connection. Skipping."
                else -> "Could not play $name. Skipping."
            }
        }

        private fun ctxJson(c: PlayContext) = buildJsonObject {
            put("type", c.type)
            put("id", c.id.toLongOrNull()?.let { JsonPrimitive(it) } ?: JsonPrimitive(c.id))
            c.title?.let { put("title", it) }
        }

        private fun qidValue(q: String): JsonPrimitive = q.toLongOrNull()?.let { JsonPrimitive(it) } ?: JsonPrimitive(q)
        private fun List<Long>.toJson() = JsonArray(map { JsonPrimitive(it) })
    }
}

/** Arguments for a command run on this phone while offline. */
data class LocalArgs(
    val trackIds: List<Long> = emptyList(),
    val index: Int? = null,
    val positionMs: Long? = null,
    val shuffle: Boolean = false,
    val context: PlayContext? = null,
    val qid: String? = null,
    val toIndex: Int? = null,
    val next: Boolean = false,
    /** volume (0-100), or 1/0 for shuffle on/off */
    val value: Int? = null,
    val repeat: String? = null,
    val mode: String? = null,
    val addedOnly: Boolean = false,
) {
    companion object {
        fun from(a: JsonObject): LocalArgs {
            fun p(k: String) = a[k] as? JsonPrimitive
            val v = p("value")
            return LocalArgs(
                trackIds = (a["track_ids"] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.content?.toLongOrNull() } ?: emptyList(),
                index = p("index")?.content?.toIntOrNull(),
                positionMs = p("position_ms")?.content?.toDoubleOrNull()?.toLong(),
                shuffle = p("shuffle")?.content == "true",
                qid = p("qid")?.content,
                toIndex = p("to_index")?.content?.toIntOrNull(),
                next = p("next")?.content == "true",
                value = when (v?.content) { null -> null; "true" -> 1; "false" -> 0; else -> v.content.toDoubleOrNull()?.toInt() },
                repeat = if (v != null && v.isString) v.content else null,
                mode = p("mode")?.content,
                addedOnly = p("added_only")?.content == "true",
            )
        }
    }
}
