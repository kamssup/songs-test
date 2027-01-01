package com.abinaavk.songs.playback

import android.content.Intent
import android.media.audiofx.AudioEffect
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.ChannelMixingAudioProcessor
import androidx.media3.common.audio.ChannelMixingMatrix
import androidx.media3.exoplayer.Renderer
import androidx.media3.exoplayer.RenderersFactory
import androidx.media3.exoplayer.audio.DefaultAudioSink
import androidx.media3.exoplayer.audio.MediaCodecAudioRenderer
import androidx.media3.exoplayer.mediacodec.MediaCodecSelector
import kotlinx.coroutines.delay
import android.content.res.Configuration
import android.net.ConnectivityManager
import android.net.Uri
import android.os.Build
import androidx.core.content.getSystemService
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.ForwardingPlayer
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.datasource.HttpDataSource
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.upstream.DefaultBandwidthMeter
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ProcessLifecycleOwner
import com.abinaavk.songs.AppGraph
import com.abinaavk.songs.SongsApp
import com.abinaavk.songs.core.AudioEngine
import com.abinaavk.songs.core.EngineEvents
import com.abinaavk.songs.core.OutputSwitch
import com.abinaavk.songs.core.PlayerSync
import com.abinaavk.songs.core.SyncEvent
import com.abinaavk.songs.core.SyncUi
import com.abinaavk.songs.core.Track
import com.abinaavk.songs.core.Upcoming
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/** Owns the ExoPlayer (for the life of the app) and the device sync (while signed in). */
class PlayerHolder(private val app: SongsApp, private val graph: AppGraph) {
    private val upstream = OkHttpDataSource.Factory(graph.http)

    /**
     * Mixes left and right into both ears when Mono audio is on. A new setting applies from the next song
     * (the audio pipeline picks up the mix when it is set up for a song).
     */
    private val mixer = ChannelMixingAudioProcessor().also { applyMono(it, graph.settings.current.monoAudio) }

    /** An audio-only player (no video or text renderers), with the mono mixer in its audio chain. */
    private val renderers = RenderersFactory { handler, _, audioListener, _, _ ->
        val sink = DefaultAudioSink.Builder(app).setAudioProcessors(arrayOf<AudioProcessor>(mixer)).build()
        arrayOf<Renderer>(MediaCodecAudioRenderer(app, MediaCodecSelector.DEFAULT, handler, audioListener, sink))
    }

    val exo: ExoPlayer = ExoPlayer.Builder(app, renderers)
        .setMediaSourceFactory(
            DefaultMediaSourceFactory(
                // Downloaded songs play from the download cache. Everything else streams through a small cache of
                // recent songs (keyed by address, so each quality is kept apart), so replays start at once.
                CacheDataSource.Factory()
                    .setCache(graph.downloads.cache)
                    .setUpstreamDataSourceFactory(
                        CacheDataSource.Factory()
                            .setCache(graph.downloads.streamCache)
                            .setCacheKeyFactory { spec -> "stream:" + spec.uri }
                            .setUpstreamDataSourceFactory(upstream)
                            .setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)
                    )
                    .setCacheWriteDataSinkFactory(null)
                    .setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)
            )
                // A weak or dropped connection keeps the song waiting (and the notification up) until it loads again.
                .setLoadErrorHandlingPolicy(PatientLoadPolicy())
        )
        // Start a song once a second is buffered (the default waits for 2.5 s). After a stall, wait for 5 s before
        // going on, so a slow connection gives one short pause instead of stopping and starting every second. Keep up
        // to five minutes ahead, so most songs are loaded whole early and the next one is ready before this one ends.
        .setBandwidthMeter(DefaultBandwidthMeter.getSingletonInstance(app))
        .setLoadControl(
            DefaultLoadControl.Builder()
                .setBufferDurationsMs(30_000, 300_000, 1_000, 5_000)
                .setPrioritizeTimeOverSizeThresholds(true)
                .build()
        )
        .setAudioAttributes(AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MUSIC).build(), true)
        .setHandleAudioBecomingNoisy(true)
        .setWakeMode(C.WAKE_MODE_NETWORK)
        .build()

    val engine = ExoEngine(exo, ::mediaItem) { ensureService() }.also { it.onWeakRetry = { recentStalls = 4 } }

    /** What lock screens, Bluetooth and the notification control: commands go through the sync. */
    private val phoneSession: Player = SessionPlayer(exo, this)

    /** Chromecasts and Google speakers. */
    val cast = CastHub(app, graph) { ensureService() }
    private val castView = CastPlayerView(cast.engine, { mediaItem(it, null) }, { ui.value.buffering }, { sync?.deviceVolume() ?: 0 }, { sync?.setVolume(it) })
    private val castSession: Player = SessionPlayer(castView, this)

    /** Where the sound comes out: this phone, or the speaker it is connected to. The sync talks to this. */
    val output = OutputSwitch(engine, { engine.events = it }, cast.engine, { cast.engine.events = it })
    private val _sessionPlayer = MutableStateFlow(phoneSession)
    val sessionPlayer: StateFlow<Player> = _sessionPlayer.asStateFlow()
    /** This phone's own volume in Songs, put back when the speaker is let go. */
    private var ownVolume: Int? = null

    var sync: PlayerSync? = null
        private set
    private val _ui = MutableStateFlow(SyncUi())
    val ui: StateFlow<SyncUi> = _ui.asStateFlow()
    private var jobs: List<Job> = emptyList()

    init {
        cast.engine.onVolume = { v -> sync?.let { if (it.isActive) it.setVolume((v * 100).roundToInt()) } }
        cast.onChange = { castView.refresh() }
        cast.onSwitch = { on ->
            if (on) {
                ownVolume = sync?.ui?.value?.let { u -> u.state?.devices?.firstOrNull { it.id == u.deviceId }?.volume }
                output.toCast()
            } else {
                output.toPhone()
                ownVolume?.let { v -> sync?.setVolume(v, ui.value.deviceId) }
                ownVolume = null
            }
            castView.refresh()
            _sessionPlayer.value = if (on) castSession else phoneSession
        }
        // count stalls (playing, then waiting for data); each new song forgets one, so a good connection recovers
        exo.addListener(object : Player.Listener {
            private var last = Player.STATE_IDLE
            override fun onPlaybackStateChanged(state: Int) {
                if (last == Player.STATE_READY && state == Player.STATE_BUFFERING && exo.playWhenReady) recentStalls = (recentStalls + 1).coerceAtMost(4)
                last = state
            }
            override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                if (recentStalls > 0) recentStalls--
                graph.downloads.refreshPlayed()   // the song before this one is now kept whole
            }
        })
        exo.skipSilenceEnabled = graph.settings.current.skipSilence
        graph.scope.launch {
            graph.settings.values.collect { v ->
                if (exo.skipSilenceEnabled != v.skipSilence) exo.skipSilenceEnabled = v.skipSilence
                applyMono(mixer, v.monoAudio)
            }
        }
        // Fade between songs: the volume rises over the first seconds of a song and falls over its last ones.
        graph.scope.launch {
            while (true) {
                val sec = graph.settings.current.fadeSeconds
                val f = if (sec <= 0 || engine.track == null) 1f else {
                    val fadeMs = sec * 1000f
                    val pos = exo.currentPosition.toFloat()
                    val dur = exo.duration.takeIf { it > 0 }?.toFloat()
                    val inF = (pos / fadeMs).coerceIn(0f, 1f)
                    val outF = if (dur == null) 1f else ((dur - pos) / fadeMs).coerceIn(0f, 1f)
                    maxOf(0.08f, minOf(inF, outF))
                }
                engine.fade = f
                delay(if (sec > 0 && exo.isPlaying) 80 else 500)
            }
        }
    }

    // ------------------------------------------------------------------ saving the next songs ahead
    private var aheadJob: Job? = null

    /**
     * Saves the next songs in the queue on the phone while this one plays (three on Wi-Fi, one on mobile data, none
     * with data saver), once the current song is loaded whole, so they start at once and keep playing when the
     * connection gets weak or drops. They land in the played-songs store and count as songs on this phone.
     */
    private fun saveAhead() {
        aheadJob?.cancel()
        val s = sync ?: return
        aheadJob = graph.scope.launch {
            delay(3_000)
            val st = s.ui.value
            val state = st.state ?: return@launch
            if (!st.isActive || output.casting || !graph.online.value || graph.settings.current.dataSaver) return@launch
            val metered = app.getSystemService<ConnectivityManager>()?.isActiveNetworkMetered == true
            val n = if (metered) 1 else 3
            val next = state.queue.drop(state.queue_index + 1).take(n).map { it.track }
                .filter { !graph.downloads.isDownloaded(it.id) && it.id != 0L }
            if (next.isEmpty()) return@launch
            // the song playing comes first: wait until it is loaded whole (or 2 minutes)
            var waited = 0
            while (waited < 120 && exo.duration > 0 && exo.bufferedPosition < exo.duration - 1_000) { delay(1_000); waited++ }
            val q = quality()
            val f = format()
            for (t in next) {
                val uri = graph.api.streamUrl(t.id, q, f, t.audio_v)
                val ds = CacheDataSource.Factory().setCache(graph.downloads.streamCache).setCacheKeyFactory { spec -> "stream:" + spec.uri }
                    .setUpstreamDataSourceFactory(upstream).createDataSource()
                val writer = androidx.media3.datasource.cache.CacheWriter(ds, androidx.media3.datasource.DataSpec(Uri.parse(uri)), null, null)
                val done = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                    val job = coroutineContext[Job]
                    val h = job?.invokeOnCompletion { writer.cancel() }
                    try { writer.cache(); true } catch (_: Exception) { false } finally { h?.dispose() }
                }
                if (!done) break
            }
            graph.downloads.refreshPlayed()
        }
    }

    /** Opens the phone's equalizer for this player's sound, if the phone has one. */
    fun equalizerIntent(): Intent = Intent(AudioEffect.ACTION_DISPLAY_AUDIO_EFFECT_CONTROL_PANEL)
        .putExtra(AudioEffect.EXTRA_AUDIO_SESSION, exo.audioSessionId)
        .putExtra(AudioEffect.EXTRA_PACKAGE_NAME, app.packageName)
        .putExtra(AudioEffect.EXTRA_CONTENT_TYPE, AudioEffect.CONTENT_TYPE_MUSIC)

    fun start() {
        if (sync != null) return
        val s = PlayerSync(graph.api, output, graph.scope, graph.prefs, graph.downloads, deviceName(), deviceType(),
            recordPlays = { !graph.settings.current.privateSession })
        output.events = s
        sync = s
        jobs = listOf(
            graph.scope.launch { s.ui.collect { _ui.value = it; if (output.casting) castView.refresh() } },
            // the song or the queue changed: save the next songs ahead
            graph.scope.launch {
                s.ui.map { u -> Triple(u.state?.track?.id, u.state?.queue?.size, u.isActive) }.distinctUntilChanged().collect { saveAhead() }
            },
            graph.scope.launch {
                s.events.collect { e ->
                    when (e) {
                        is SyncEvent.Message -> graph.toast(e.text)
                        SyncEvent.SignedOut -> graph.sessionEnded()
                        is SyncEvent.Library -> graph.onLibraryEvent(e)
                    }
                }
            },
        )
        s.start()
    }

    fun stop() {
        sync?.stop()
        jobs.forEach { it.cancel() }
        jobs = emptyList()
        output.events = null
        sync = null
        _ui.value = SyncUi()
        output.stop()
        cast.disconnect()
    }

    /** How fast songs have been arriving lately (ExoPlayer's own estimate), for choosing a quality. */
    val bandwidth: DefaultBandwidthMeter = DefaultBandwidthMeter.getSingletonInstance(app)

    /** Stalls in the songs played lately; two or more pick the lighter quality for the next songs. */
    @Volatile var recentStalls = 0

    /**
     * The quality to ask for. The chosen setting for Wi-Fi or mobile data, then lighter when the connection is slow:
     * data saver, a measured speed under 400 kbps, or songs stalling lately all pick "low". With the server's
     * streaming copies that is a 48 kbps Opus file, about a seventh of a 320 kbps MP3.
     */
    fun quality(): String {
        val s = graph.settings.current
        if (s.dataSaver) return "low"
        val cm = app.getSystemService<ConnectivityManager>()
        val chosen = if (cm?.isActiveNetworkMetered == true) s.cellQuality else s.wifiQuality
        if (chosen == "original" || chosen == "low") return chosen
        val est = bandwidth.bitrateEstimate
        val slow = (est in 1 until 400_000) || recentStalls >= 2
        return if (slow) "low" else chosen
    }

    /** "opus" when the server makes small streaming copies: much less data for the same song. */
    fun format(): String? = if (graph.config.value?.stream_formats?.contains("opus") == true) "opus" else null

    private fun mediaItem(track: Track, qid: String?): MediaItem {
        val api = graph.api
        val meta = MediaMetadata.Builder()
            .setTitle(track.title)
            .setArtist(track.artistNames)
            .setAlbumTitle(track.album?.title)
            .setArtworkUri(api.coverUrl(track.cover_id, 800)?.let(Uri::parse))
            .setIsPlayable(true)
            .setIsBrowsable(false)
            .build()
        val q = quality()
        // A copy kept from an earlier play needs no data, and is the only way to play with no connection.
        val uri = graph.downloads.playedUri(track.id, q, graph.online.value, track.audio_v) ?: api.streamUrl(track.id, q, format(), track.audio_v)
        val b = MediaItem.Builder()
            .setMediaId("t${track.id}-q${qid ?: "x"}-${seq++}")
            .setUri(uri)
        // Only a finished download plays from the downloads store: a half-downloaded file is in another quality than
        // the stream, and the two must never be joined in one song.
        if (graph.downloads.isFullyDownloaded(track.id)) b.setCustomCacheKey(cacheKey(track.id))
        return b
            .setMediaMetadata(meta)
            .setTag(Entry(track, qid))
            .build()
    }
    private var seq = 0L

    /**
     * Makes sure the media service (notification, lock screen) is running while this phone plays. When another device
     * sends playback here while Songs is in the background, Android may refuse to start the service; playing without it
     * would mean no controls and music the phone can cut off at any moment. So this phone pauses instead and shows a
     * notification that opens Songs to play here.
     */
    private fun ensureService() {
        if (PlaybackService.running) return
        val inFront = ProcessLifecycleOwner.get().lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)
        val started = runCatching { app.startService(Intent(app, PlaybackService::class.java)) }.isSuccess
        if (started || inFront) return
        exo.pause()
        sync?.pause()
        askToOpen()
    }

    private fun askToOpen() {
        val nm = app.getSystemService<android.app.NotificationManager>() ?: return
        val open = android.app.PendingIntent.getActivity(
            app, 7,
            Intent(app, com.abinaavk.songs.MainActivity::class.java).setFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP)
                .putExtra(com.abinaavk.songs.MainActivity.EXTRA_OPEN_PLAYER, true),
            android.app.PendingIntent.FLAG_IMMUTABLE or android.app.PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val n = androidx.core.app.NotificationCompat.Builder(app, com.abinaavk.songs.SongsApp.CHANNEL_PLAYBACK)
            .setSmallIcon(com.abinaavk.songs.R.drawable.ic_stat_songs)
            .setContentTitle("Play on this phone?")
            .setContentText("Another device sent music here. Open Songs to start it.")
            .setContentIntent(open)
            .setAutoCancel(true)
            .setPriority(androidx.core.app.NotificationCompat.PRIORITY_HIGH)
            .build()
        runCatching { nm.notify(REMOTE_PLAY_NOTIFICATION, n) }
    }

    private fun deviceName(): String {
        val maker = Build.MANUFACTURER.replaceFirstChar { it.uppercase() }
        val model = Build.MODEL
        val name = if (model.startsWith(maker, ignoreCase = true)) model else "$maker $model"
        // "motorola edge 70 fusion" reads better as "Motorola Edge 70 Fusion".
        return name.split(' ').joinToString(" ") { w -> if (w.isNotEmpty() && w.all { it.isLowerCase() || it.isDigit() }) w.replaceFirstChar { it.uppercase() } else w }
    }

    private fun deviceType(): String =
        if (app.resources.configuration.smallestScreenWidthDp >= 600 ||
            app.resources.configuration.screenLayout and Configuration.SCREENLAYOUT_SIZE_MASK >= Configuration.SCREENLAYOUT_SIZE_LARGE) "tablet" else "phone"

    companion object {
        private val STEREO = ChannelMixingMatrix.create(2, 2)
        private val MONO_OF_STEREO = ChannelMixingMatrix(2, 2, floatArrayOf(0.5f, 0.5f, 0.5f, 0.5f))
        private val ONE = ChannelMixingMatrix.create(1, 1)

        /** n channels in, n out: unchanged, or (mono) every output the average of all inputs. */
        private fun square(n: Int, mono: Boolean) = ChannelMixingMatrix(n, n, FloatArray(n * n) { i ->
            if (mono) 1f / n else if (i / n == i % n) 1f else 0f
        })

        private fun applyMono(mixer: ChannelMixingAudioProcessor, mono: Boolean) {
            mixer.putChannelMixingMatrix(ONE)
            mixer.putChannelMixingMatrix(if (mono) MONO_OF_STEREO else STEREO)
            // Songs with more channels (5.1 and the like) need a matrix too, or the player refuses to play them.
            for (n in 3..8) mixer.putChannelMixingMatrix(square(n, mono))
        }

        /** The cache key of a song, the same for every quality, so a download serves any stream URL. */
        fun cacheKey(trackId: Long) = "track-$trackId"
        private const val REMOTE_PLAY_NOTIFICATION = 51
    }
}

/** A queued song as an ExoPlayer item. */
data class Entry(val track: Track, val qid: String?)

/**
 * The sound side of [PlayerSync]: plays the current song and keeps the next one queued in ExoPlayer so songs
 * follow each other without a gap. ExoPlayer's own playlist never holds more than those two songs.
 */
class ExoEngine(
    private val player: ExoPlayer,
    private val itemFor: (Track, String?) -> MediaItem,
    private val onStartPlaying: () -> Unit,
) : AudioEngine, Player.Listener {
    var events: EngineEvents? = null
    override var track: Track? = null
        private set
    override val playing: Boolean get() = track != null && player.playWhenReady
    override var advancedAt: Long = 0
        private set
    private var networkRetries = 0

    init { player.addListener(this) }

    override fun position(): Long = if (track == null) 0 else player.currentPosition.coerceAtLeast(0)

    override fun load(track: Track, positionMs: Long, autoplay: Boolean) {
        this.track = track
        retryGen++
        if (networkRetries > 0) events?.onWeak(false)
        networkRetries = 0
        val items = mutableListOf(itemFor(track, null))
        events?.peek()?.let { items.add(itemFor(it.track, it.qid)) }
        player.setMediaItems(items, 0, positionMs.coerceAtLeast(0))
        player.playWhenReady = autoplay
        player.prepare()
        if (autoplay) onStartPlaying()
    }

    override fun play() {
        if (track == null) return
        if (player.playbackState == Player.STATE_ENDED) player.seekTo(player.currentMediaItemIndex, 0)
        if (player.playbackState == Player.STATE_IDLE) player.prepare()
        player.play()
        onStartPlaying()
    }

    override fun pause() = player.pause()

    override fun seek(ms: Long) {
        if (track == null || player.mediaItemCount == 0) return
        player.seekTo(player.currentMediaItemIndex, ms.coerceAtLeast(0))
    }

    override fun stop() {
        track = null
        retryGen++
        if (networkRetries > 0) { networkRetries = 0; events?.onWeak(false) }
        player.stop()
        player.clearMediaItems()
    }

    private var baseVolume = 1f
    /** The fade-between-songs factor, set by [PlayerHolder]. */
    var fade: Float = 1f
        set(v) { if (field != v) { field = v; player.volume = baseVolume * v } }

    override fun setVolume(volume: Float) { baseVolume = volume.coerceIn(0f, 1f); player.volume = baseVolume * fade }

    override fun upcomingChanged() {
        if (track == null || player.mediaItemCount == 0) return
        val cur = player.currentMediaItemIndex
        val want: Upcoming? = events?.peek()
        val count = player.mediaItemCount
        if (want == null) {
            if (count > cur + 1) player.removeMediaItems(cur + 1, count)
            return
        }
        val existing = if (cur + 1 < count) player.getMediaItemAt(cur + 1).localConfiguration?.tag as? Entry else null
        if (existing != null && count == cur + 2 && existing.qid == want.qid && existing.track.id == want.track.id) return
        if (count > cur + 1) player.removeMediaItems(cur + 1, count)
        player.addMediaItem(itemFor(want.track, want.qid))
    }

    // ------------------------------------------------------------------ ExoPlayer events
    override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
        if (reason != Player.MEDIA_ITEM_TRANSITION_REASON_AUTO && reason != Player.MEDIA_ITEM_TRANSITION_REASON_REPEAT) return
        val entry = mediaItem?.localConfiguration?.tag as? Entry ?: return
        val from = track
        val committed = events?.commit()
        val to = if (committed != null && committed.qid == entry.qid) committed else Upcoming(entry.track, committed?.index ?: -1, entry.qid ?: "", committed?.fromQid)
        track = entry.track
        advancedAt = System.currentTimeMillis()
        networkRetries = 0
        events?.onAdvance(from, to)
        val idx = player.currentMediaItemIndex
        if (idx > 0) player.removeMediaItems(0, idx)
        upcomingChanged()
    }

    private var stallGen = 0
    override fun onPlaybackStateChanged(playbackState: Int) {
        events?.onBuffering(playbackState == Player.STATE_BUFFERING)
        // still waiting for the song after 8 s: say the connection is weak (it plays on as soon as it loads)
        val gen = ++stallGen
        if (playbackState == Player.STATE_BUFFERING && player.playWhenReady) {
            handler.postDelayed({
                if (gen == stallGen && player.playbackState == Player.STATE_BUFFERING && player.playWhenReady) {
                    events?.onWeak(true)
                    onWeakRetry()
                    lighten()
                }
            }, 8_000)
        } else if (playbackState == Player.STATE_READY && networkRetries == 0) events?.onWeak(false)
        if (playbackState == Player.STATE_ENDED) {
            val t = track ?: return
            events?.onEnded(t)
        }
    }

    override fun onIsPlayingChanged(isPlaying: Boolean) {
        events?.onAudible(isPlaying)
        if (isPlaying && networkRetries > 0) { networkRetries = 0; events?.onWeak(false) }
    }

    override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
        val external = reason == Player.PLAY_WHEN_READY_CHANGE_REASON_AUDIO_FOCUS_LOSS ||
            reason == Player.PLAY_WHEN_READY_CHANGE_REASON_AUDIO_BECOMING_NOISY
        if (!playWhenReady && track != null) events?.onPlayState(false, external)
    }

    override fun onPlayerError(error: PlaybackException) {
        val t = track ?: return
        val why = classify(error)
        if (why == "network" || why == "other") {
            // A weak or dropped connection never skips the song or stops playback: try again from the same place,
            // sooner at first and then up to every 15 s, in the lighter quality after the first tries, for as long as
            // the song is wanted. The player says "Weak connection" meanwhile.
            networkRetries++
            if (why == "other" && networkRetries > 3) { events?.onUnplayable(t, why); return }
            if (networkRetries >= 2) { events?.onWeak(true); onWeakRetry() }
            val wait = minOf(15_000L, 1_000L shl minOf(networkRetries - 1, 4))
            val pos = player.currentPosition
            val gen = ++retryGen
            handler.postDelayed({
                if (gen != retryGen || track?.id != t.id) return@postDelayed
                val idx = player.currentMediaItemIndex
                if (networkRetries >= 2 && idx >= 0 && idx < player.mediaItemCount) {
                    // the lighter quality (or a copy kept on the phone) for the retry
                    val entry = player.getMediaItemAt(idx).localConfiguration?.tag as? Entry
                    player.replaceMediaItem(idx, itemFor(t, entry?.qid))
                    player.seekTo(idx, pos)
                }
                player.prepare()
                if (wantsPlay) player.play()
            }, wait)
            return
        }
        events?.onUnplayable(t, why)
    }

    /**
     * The song has been waiting for data for a while: carry on from the same place in the lighter quality (or from a
     * copy kept on the phone), which a weak connection can keep up with. The next song switches too. Nothing changes
     * when the song already plays the lightest way; the player stays "loading" throughout, so the notification stays.
     */
    private fun lighten() {
        val t = track ?: return
        val idx = player.currentMediaItemIndex
        if (idx < 0 || idx >= player.mediaItemCount) return
        val cur = player.getMediaItemAt(idx)
        val entry = cur.localConfiguration?.tag as? Entry ?: return
        if (entry.track.id != t.id) return
        val lighter = itemFor(t, entry.qid)
        if (lighter.localConfiguration?.uri == cur.localConfiguration?.uri) return
        val pos = player.currentPosition
        player.replaceMediaItem(idx, lighter)
        player.seekTo(idx, pos)
        if (idx + 1 < player.mediaItemCount) {
            val next = player.getMediaItemAt(idx + 1)
            val ne = next.localConfiguration?.tag as? Entry ?: return
            val nl = itemFor(ne.track, ne.qid)
            if (nl.localConfiguration?.uri != next.localConfiguration?.uri) player.replaceMediaItem(idx + 1, nl)
        }
    }

    private val handler = android.os.Handler(android.os.Looper.getMainLooper())
    private var retryGen = 0
    /** Whether playback should carry on once the song loads (false after a pause while waiting). */
    private val wantsPlay: Boolean get() = player.playWhenReady
    /** Set by [PlayerHolder]: count the trouble so the next songs ask for the lighter quality. */
    var onWeakRetry: () -> Unit = {}

    private fun classify(e: PlaybackException): String {
        var c: Throwable? = e.cause
        while (c != null) {
            if (c is HttpDataSource.InvalidResponseCodeException) {
                return when (c.responseCode) { 401 -> "auth"; 404, 410 -> "missing"; else -> "network" }
            }
            c = c.cause
        }
        return when (e.errorCode) {
            PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED,
            PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT,
            PlaybackException.ERROR_CODE_IO_UNSPECIFIED -> "network"
            PlaybackException.ERROR_CODE_IO_FILE_NOT_FOUND,
            PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS -> "missing"
            PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED,
            PlaybackException.ERROR_CODE_PARSING_CONTAINER_MALFORMED,
            PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED,
            PlaybackException.ERROR_CODE_DECODING_FORMAT_EXCEEDS_CAPABILITIES,
            PlaybackException.ERROR_CODE_DECODER_INIT_FAILED -> "format"
            else -> "other"
        }
    }
}

/** The player Android's media controls see. Play, pause, skip and seek go to the sync (and so to the server). */
class SessionPlayer(player: Player, private val holder: PlayerHolder) : ForwardingPlayer(player) {
    private val extra = intArrayOf(
        Player.COMMAND_SEEK_TO_NEXT, Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM,
        Player.COMMAND_SEEK_TO_PREVIOUS, Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM,
        Player.COMMAND_PLAY_PAUSE,
    )

    override fun getAvailableCommands(): Player.Commands = super.getAvailableCommands().buildUpon().addAll(*extra).build()
    override fun isCommandAvailable(command: Int): Boolean = command in extra || super.isCommandAvailable(command)

    override fun play() { holder.sync?.play() }
    override fun pause() { holder.sync?.pause() }
    override fun setPlayWhenReady(playWhenReady: Boolean) { if (playWhenReady) play() else pause() }
    override fun seekToNext() { holder.sync?.next() }
    override fun seekToNextMediaItem() { holder.sync?.next() }
    override fun seekToPrevious() { holder.sync?.prev() }
    override fun seekToPreviousMediaItem() { holder.sync?.prev() }
    override fun seekTo(positionMs: Long) { holder.sync?.seekTo(positionMs) }
    override fun seekTo(mediaItemIndex: Int, positionMs: Long) {
        if (mediaItemIndex == currentMediaItemIndex) holder.sync?.seekTo(positionMs) else holder.sync?.next()
    }
    override fun hasNextMediaItem(): Boolean = true
    override fun hasPreviousMediaItem(): Boolean = true
    override fun stop() { holder.sync?.pause() }
}
