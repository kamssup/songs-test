package com.abinaavk.songs.playback

import android.content.Context
import android.net.Uri
import android.net.wifi.WifiManager
import android.os.Looper
import android.os.PowerManager
import androidx.core.content.ContextCompat
import androidx.core.content.getSystemService
import androidx.media3.common.C
import androidx.media3.common.DeviceInfo
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.SimpleBasePlayer
import androidx.mediarouter.media.MediaRouteSelector
import androidx.mediarouter.media.MediaRouter
import com.abinaavk.songs.AppGraph
import com.abinaavk.songs.SongsApp
import com.abinaavk.songs.core.CastEngine
import com.abinaavk.songs.core.CastIdle
import com.abinaavk.songs.core.CastItem
import com.abinaavk.songs.core.CastRemote
import com.abinaavk.songs.core.CastState
import com.abinaavk.songs.core.CastStatus
import com.abinaavk.songs.core.Track
import com.google.android.gms.cast.Cast
import com.google.android.gms.cast.CastMediaControlIntent
import com.google.android.gms.cast.CastStatusCodes
import com.google.android.gms.cast.MediaInfo
import com.google.android.gms.cast.MediaLoadRequestData
import com.google.android.gms.cast.MediaMetadata
import com.google.android.gms.cast.MediaQueueData
import com.google.android.gms.cast.MediaQueueItem
import com.google.android.gms.cast.MediaStatus
import com.google.android.gms.cast.framework.CastContext
import com.google.android.gms.cast.framework.CastOptions
import com.google.android.gms.cast.framework.CastSession
import com.google.android.gms.cast.framework.OptionsProvider
import com.google.android.gms.cast.framework.SessionManagerListener
import com.google.android.gms.cast.framework.SessionProvider
import com.google.android.gms.cast.framework.media.CastMediaOptions
import com.google.android.gms.cast.framework.media.RemoteMediaClient
import com.google.android.gms.common.images.WebImage
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import org.json.JSONObject

/** Read by Google's Cast library (named in the manifest). Songs shows its own notification, so the library's is off. */
class SongsCastOptions : OptionsProvider {
    override fun getCastOptions(context: Context): CastOptions = CastOptions.Builder()
        .setReceiverApplicationId(CastMediaControlIntent.DEFAULT_MEDIA_RECEIVER_APPLICATION_ID)
        .setStopReceiverApplicationWhenEndingSession(true)
        .setCastMediaOptions(CastMediaOptions.Builder().setMediaSessionEnabled(false).setNotificationOptions(null).build())
        .build()
    override fun getAdditionalSessionProviders(context: Context): List<SessionProvider>? = null
}

/** What the Connect sheet shows about speakers and TVs. */
data class CastUi(
    val speakers: List<Speaker> = emptyList(),
    val connected: String? = null,
    val connecting: String? = null,
) {
    data class Speaker(val id: String, val name: String, val tv: Boolean)
}

/**
 * Finds Chromecasts and Google speakers, connects to one, and hands its messages to [engine].
 *
 * Google's library is started the first time the Connect sheet opens, or at app start when a speaker was connected
 * last time. On a phone without Google Play services it doesn't start, and no speakers are offered.
 */
class CastHub(private val app: SongsApp, private val graph: AppGraph, onStartPlaying: () -> Unit) {
    private val _ui = MutableStateFlow(CastUi())
    val ui: StateFlow<CastUi> = _ui.asStateFlow()
    /** The sound goes to a speaker (true) or comes back (false). */
    var onSwitch: (Boolean) -> Unit = {}
    var onChange: () -> Unit = {}

    private val remote = Remote()
    val engine = CastEngine(remote, { graph.api.castLinks(it) }, { graph.api.url(it).toString() }, graph.scope, onStartPlaying)
        .also { it.onUnreachable = { graph.toast("${_ui.value.connected ?: "The speaker"} can't open songs from your server.") } }

    private var context: CastContext? = null
    private var starting = false
    private var looking = false
    private val router by lazy { MediaRouter.getInstance(app) }
    private var selector: MediaRouteSelector? = null
    private var session: CastSession? = null
    private var beat: Job? = null

    private val wake by lazy {
        app.getSystemService<PowerManager>()!!.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "songs:cast").apply { setReferenceCounted(false) }
    }
    @Suppress("DEPRECATION")   // the newer modes only count while the app is in front
    private val wifi by lazy {
        app.getSystemService<WifiManager>()!!.createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "songs:cast").apply { setReferenceCounted(false) }
    }

    init { if (graph.prefs.get(KEY_ON) != null) start() }

    private fun start() {
        if (context != null || starting) return
        starting = true
        runCatching {
            val main = ContextCompat.getMainExecutor(app)
            CastContext.getSharedInstance(app) { it.run() }
                .addOnSuccessListener(main) { c -> starting = false; runCatching { ready(c) }.onFailure { off(it) } }
                .addOnFailureListener(main) { off(it) }
        }.onFailure { off(it) }
    }

    private fun off(why: Throwable) {
        starting = false
        android.util.Log.i("Songs", "Casting isn't available on this phone: ${why.message}")
    }

    private fun ready(c: CastContext) {
        context = c
        selector = c.mergedSelector
        c.sessionManager.addSessionManagerListener(sessions, CastSession::class.java)
        c.sessionManager.currentCastSession?.takeIf { it.isConnected }?.let { attach(it, false) }
        if (looking) scan(true)
    }

    // ------------------------------------------------------------------ finding speakers
    /** The Connect sheet opened (true) or closed. Searching the network costs battery, so only while it is open. */
    fun look(on: Boolean) {
        looking = on
        if (on) start()
        scan(on)
    }

    private fun scan(on: Boolean) {
        val s = selector ?: return
        if (on) { router.addCallback(s, routes, MediaRouter.CALLBACK_FLAG_REQUEST_DISCOVERY); listRoutes() }
        else if (session == null) router.removeCallback(routes)
        else router.addCallback(s, routes, 0)
    }

    private val routes = object : MediaRouter.Callback() {
        override fun onRouteAdded(router: MediaRouter, route: MediaRouter.RouteInfo) = listRoutes()
        override fun onRouteRemoved(router: MediaRouter, route: MediaRouter.RouteInfo) = listRoutes()
        override fun onRouteChanged(router: MediaRouter, route: MediaRouter.RouteInfo) = listRoutes()
    }

    private fun listRoutes() {
        val s = selector ?: return
        val found = router.routes.filter { !it.isDefault && it.isEnabled && it.matchesSelector(s) }
            .map { CastUi.Speaker(it.id, it.name, it.deviceType == MediaRouter.RouteInfo.DEVICE_TYPE_TV) }
            .sortedBy { it.name.lowercase() }
        _ui.value = _ui.value.copy(speakers = found)
    }

    fun connect(speaker: CastUi.Speaker) {
        val r = router.routes.firstOrNull { it.id == speaker.id } ?: return
        _ui.value = _ui.value.copy(connecting = speaker.name)
        router.selectRoute(r)
    }

    fun disconnect() {
        runCatching { context?.sessionManager?.endCurrentSession(true) }
        detach()
    }

    // ------------------------------------------------------------------ the connection
    private val sessions = object : SessionManagerListener<CastSession> {
        override fun onSessionStarting(s: CastSession) = Unit
        override fun onSessionStarted(s: CastSession, id: String) = attach(s, true)
        override fun onSessionStartFailed(s: CastSession, error: Int) {
            val name = _ui.value.connecting ?: s.castDevice?.friendlyName ?: "the speaker"
            _ui.value = _ui.value.copy(connecting = null)
            if (error != CastStatusCodes.CANCELED) graph.toast("Couldn't connect to $name.")
        }
        override fun onSessionResuming(s: CastSession, id: String) = Unit
        override fun onSessionResumed(s: CastSession, wasSuspended: Boolean) {
            // Wi-Fi dropped for a moment: the same connection goes on, and the song with it
            if (wasSuspended && session === s) { remote.client = s.remoteMediaClient; runCatching { s.remoteMediaClient?.requestStatus() } }
            else attach(s, false)
        }
        override fun onSessionResumeFailed(s: CastSession, error: Int) = detach()
        override fun onSessionSuspended(s: CastSession, reason: Int) = Unit
        override fun onSessionEnding(s: CastSession) = Unit
        override fun onSessionEnded(s: CastSession, error: Int) = detach()
    }

    private val volume = object : Cast.Listener() {
        override fun onVolumeChanged() { readVolume() }
    }
    private fun readVolume() { runCatching { session?.volume }.getOrNull()?.let { engine.onRemoteVolume(it.toFloat()); onChange() } }

    private fun attach(s: CastSession, picked: Boolean) {
        if (session === s) return
        session = s
        graph.prefs.put(KEY_ON, "1")
        _ui.value = _ui.value.copy(connected = s.castDevice?.friendlyName ?: "Speaker", connecting = null)
        engine.reset()
        remote.client = s.remoteMediaClient
        s.addCastListener(volume)
        onSwitch(true)
        readVolume()
        // the speaker was picked while another device played: the music is meant to come here
        if (picked) graph.player.sync?.let { if (it.ui.value.state?.track != null && !it.isActive) graph.scope.launch { it.resumeHere() } }
        beat?.cancel()
        beat = graph.scope.launch { while (true) { engine.onProgress(); hold(engine.playing); delay(1_000) } }
    }

    private fun detach() {
        val s = session
        _ui.value = _ui.value.copy(connecting = null)
        if (s == null) return
        session = null
        beat?.cancel()
        hold(false)
        runCatching { s.removeCastListener(volume) }
        graph.prefs.put(KEY_ON, null)
        _ui.value = _ui.value.copy(connected = null)
        onSwitch(false)
        remote.client = null
        if (!looking && selector != null) router.removeCallback(routes)
    }

    /** ExoPlayer keeps the phone awake for its own sound; here the phone must still report progress and send the next song. */
    private fun hold(on: Boolean) = runCatching {
        if (on == wake.isHeld) return@runCatching
        if (on) { wake.acquire(); wifi.acquire() } else { wake.release(); wifi.release() }
    }

    /** The [CastEngine]'s view of Google's library. */
    private inner class Remote : CastRemote {
        var client: RemoteMediaClient? = null
            set(v) {
                if (field === v) return
                field?.unregisterCallback(callback)
                field = v
                lastKey = null; want = null; busy = false
                v?.registerCallback(callback)
            }
        private var lastKey: String? = null
        private var want: CastItem? = null
        /** A change to the receiver's queue is under way. */
        private var busy = false

        private val callback = object : RemoteMediaClient.Callback() {
            override fun onStatusUpdated() = status()
            override fun onQueueStatusUpdated() = fixQueue()
        }

        private fun status() {
            val st = client?.mediaStatus ?: return
            val key = keyOf(st.mediaInfo)
            // someone else's music: ours was stopped
            if (key == null && st.mediaInfo != null && st.playerState != MediaStatus.PLAYER_STATE_IDLE) {
                lastKey?.let { engine.onStatus(CastStatus(it, CastState.IDLE, CastIdle.STOPPED)) }
                onChange()
                return
            }
            if (key != null) lastKey = key
            val state = when (st.playerState) {
                MediaStatus.PLAYER_STATE_PLAYING -> CastState.PLAYING
                MediaStatus.PLAYER_STATE_PAUSED -> CastState.PAUSED
                MediaStatus.PLAYER_STATE_BUFFERING, MediaStatus.PLAYER_STATE_LOADING -> CastState.BUFFERING
                MediaStatus.PLAYER_STATE_IDLE -> CastState.IDLE
                else -> return
            }
            val idle = when (st.idleReason) {
                MediaStatus.IDLE_REASON_FINISHED -> CastIdle.FINISHED
                MediaStatus.IDLE_REASON_ERROR -> CastIdle.ERROR
                MediaStatus.IDLE_REASON_CANCELED -> CastIdle.STOPPED
                else -> CastIdle.NONE   // interrupted: by the next song sent here
            }
            engine.onStatus(CastStatus(key ?: lastKey, state, if (state == CastState.IDLE) idle else CastIdle.NONE))
            fixQueue()
            onChange()
        }

        private fun keyOf(m: MediaInfo?): String? = m?.customData?.optString("songs")?.takeIf { it.isNotEmpty() }

        private fun media(i: CastItem): MediaQueueItem {
            val t = i.track
            val meta = MediaMetadata(MediaMetadata.MEDIA_TYPE_MUSIC_TRACK).apply {
                putString(MediaMetadata.KEY_TITLE, t.title)
                putString(MediaMetadata.KEY_ARTIST, t.artistNames)
                t.album?.title?.let { putString(MediaMetadata.KEY_ALBUM_TITLE, it) }
                i.cover?.let { addImage(WebImage(Uri.parse(it))) }
            }
            val info = MediaInfo.Builder(i.url).setStreamType(MediaInfo.STREAM_TYPE_BUFFERED).setContentType(i.type).setMetadata(meta)
                .setCustomData(JSONObject().put("songs", i.key))
            if (t.duration_ms > 0) info.setStreamDuration(t.duration_ms)
            return MediaQueueItem.Builder(info.build()).setAutoplay(true).setPreloadTime(20.0).build()
        }

        override fun load(items: List<CastItem>, positionMs: Long, autoplay: Boolean) {
            want = items.getOrNull(1)
            busy = false
            val key = items[0].key
            val queue = MediaQueueData.Builder().setItems(items.map(::media)).setStartIndex(0).setStartTime(positionMs).build()
            client?.load(MediaLoadRequestData.Builder().setQueueData(queue).setAutoplay(autoplay).setCurrentTime(positionMs).build())
                ?.setResultCallback { r ->
                    val code = r.status.statusCode
                    // replaced or cancelled: another song was asked for meanwhile
                    if (!r.status.isSuccess && code != CastStatusCodes.REPLACED && code != CastStatusCodes.CANCELED)
                        engine.onStatus(CastStatus(key, CastState.IDLE, CastIdle.ERROR))
                }
        }

        override fun setNext(item: CastItem?) { want = item; fixQueue() }

        /** Makes the receiver's queue the current song and [want], one change at a time (its item numbers come with a delay). */
        private fun fixQueue() {
            val c = client ?: return
            val st = c.mediaStatus ?: return
            if (busy || st.playerState == MediaStatus.PLAYER_STATE_IDLE || keyOf(st.mediaInfo) == null) return
            val rest = st.queueItems.filter { it.itemId != st.currentItemId }
            val w = want
            if (w != null && keyOf(st.mediaInfo) == w.key) return   // it has just started: the engine names the one after it next
            val extra = rest.filter { keyOf(it.media) != w?.key }.map { it.itemId }.toIntArray()
            val change = when {
                extra.isNotEmpty() -> c.queueRemoveItems(extra, null)
                w != null && rest.none { keyOf(it.media) == w.key } -> c.queueInsertItems(arrayOf(media(w)), MediaQueueItem.INVALID_ITEM_ID, null)
                else -> return
            }
            busy = true
            change.setResultCallback { r -> busy = false; if (r.status.isSuccess) fixQueue() }
        }

        override fun play() { client?.play() }
        override fun pause() { client?.pause() }
        override fun seek(ms: Long) { client?.seek(com.google.android.gms.cast.MediaSeekOptions.Builder().setPosition(ms).build()) }
        override fun stop() { want = null; client?.stop() }
        override fun position(): Long = client?.approximateStreamPosition ?: 0
        override fun setVolume(volume: Float) { runCatching { session?.volume = volume.toDouble() } }
    }

    private companion object { const val KEY_ON = "cast.on" }
}

/**
 * What the notification, lock screen and headset buttons see while a speaker plays. It only shows the state:
 * [SessionPlayer] wraps it and sends every button to the sync. Being "remote" gives the volume keys the speaker's volume.
 */
class CastPlayerView(
    private val engine: CastEngine,
    private val itemFor: (Track) -> MediaItem,
    private val buffering: () -> Boolean,
    private val volume: () -> Int,
    private val setVolume: (Int) -> Unit,
) : SimpleBasePlayer(Looper.getMainLooper()) {
    private var item: Pair<Long, MediaItem>? = null

    fun refresh() = invalidateState()

    override fun getState(): State {
        val b = State.Builder()
            .setAvailableCommands(Player.Commands.Builder().addAll(
                Player.COMMAND_PLAY_PAUSE, Player.COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM, Player.COMMAND_GET_CURRENT_MEDIA_ITEM,
                Player.COMMAND_GET_TIMELINE, Player.COMMAND_GET_METADATA, Player.COMMAND_GET_DEVICE_VOLUME,
                Player.COMMAND_SET_DEVICE_VOLUME_WITH_FLAGS, Player.COMMAND_ADJUST_DEVICE_VOLUME_WITH_FLAGS, Player.COMMAND_STOP,
            ).build())
            .setDeviceInfo(DeviceInfo.Builder(DeviceInfo.PLAYBACK_TYPE_REMOTE).setMinVolume(0).setMaxVolume(100).build())
            .setDeviceVolume(volume())
        val t = engine.track ?: return b.setPlaybackState(Player.STATE_IDLE).build()
        val m = item?.takeIf { it.first == t.id }?.second ?: itemFor(t).also { item = t.id to it }
        return b
            .setPlaylist(listOf(MediaItemData.Builder(t.id).setMediaItem(m).setMediaMetadata(m.mediaMetadata).setIsSeekable(true)
                .setDurationUs(if (t.duration_ms > 0) t.duration_ms * 1000 else C.TIME_UNSET).build()))
            .setPlaybackState(if (buffering()) Player.STATE_BUFFERING else Player.STATE_READY)
            .setPlayWhenReady(engine.playing, Player.PLAY_WHEN_READY_CHANGE_REASON_REMOTE)
            .setContentPositionMs { engine.position() }
            .build()
    }

    override fun handleSetDeviceVolume(deviceVolume: Int, flags: Int): ListenableFuture<*> = change(deviceVolume)
    override fun handleIncreaseDeviceVolume(flags: Int): ListenableFuture<*> = change(volume() + STEP)
    override fun handleDecreaseDeviceVolume(flags: Int): ListenableFuture<*> = change(volume() - STEP)
    private fun change(v: Int): ListenableFuture<*> { setVolume(v.coerceIn(0, 100)); return Futures.immediateVoidFuture() }

    private companion object { const val STEP = 5 }
}
