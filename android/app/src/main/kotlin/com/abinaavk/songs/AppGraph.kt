package com.abinaavk.songs

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.os.Build
import androidx.core.content.getSystemService
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ProcessLifecycleOwner
import com.abinaavk.songs.core.ApiException
import com.abinaavk.songs.core.AuthConfig
import com.abinaavk.songs.core.FileResponseCache
import com.abinaavk.songs.core.PersistentCookieJar
import com.abinaavk.songs.core.RecentSearches
import com.abinaavk.songs.core.SongsApi
import com.abinaavk.songs.core.SongsJson
import com.abinaavk.songs.core.SyncEvent
import com.abinaavk.songs.core.Track
import com.abinaavk.songs.core.User
import com.abinaavk.songs.core.normalizeServerUrl
import com.abinaavk.songs.download.Downloads
import com.abinaavk.songs.playback.PlayerHolder
import com.abinaavk.songs.update.Updater
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import androidx.compose.runtime.mutableStateMapOf
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit

/** App-wide objects: one HTTP client, the server connection, the player, downloads and the updater. */
class AppGraph(val app: SongsApp) {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    val prefs = PrefsStore(app.getSharedPreferences("songs", Context.MODE_PRIVATE))
    val cookies = PersistentCookieJar(prefs)
    val settings = AppSettings(prefs)

    val userAgent = "SongsAndroid/${BuildConfig.VERSION_NAME} (Android ${Build.VERSION.RELEASE}; ${Build.MANUFACTURER} ${Build.MODEL})"

    val http: OkHttpClient = OkHttpClient.Builder()
        .cookieJar(cookies)
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .addInterceptor { chain -> chain.proceed(chain.request().newBuilder().header("User-Agent", userAgent).build()) }
        .build()

    private val _server = MutableStateFlow(initialServer())

    /**
     * Release builds always use songs.abinaavk.com. Version 1.0.0 let people type an address (often the old
     * songs.gaiasentinel.online) and 1.1.0 kept it, so a phone that still has another address saved moves to
     * the built-in one. Its login cookie belongs to the old address, so the person signs in again once.
     * Debug builds keep a saved address so tests can point the app at a test server.
     */
    private fun initialServer(): HttpUrl? {
        val builtIn = BuildConfig.DEFAULT_SERVER.toHttpUrlOrNull()
        val saved = prefs.get(KEY_SERVER)?.toHttpUrlOrNull()
        if (BuildConfig.DEBUG || saved == null || saved == builtIn) return saved ?: builtIn
        prefs.put(KEY_SERVER, null)
        cookies.clear()
        prefs.put(KEY_USER, null)
        return builtIn
    }
    val server: StateFlow<HttpUrl?> = _server.asStateFlow()

    /** The API of the chosen server (a placeholder address until one is chosen). */
    @Volatile var api: SongsApi = SongsApi(_server.value ?: PLACEHOLDER, http)
        private set

    private val _user = MutableStateFlow(prefs.get(KEY_USER)?.let { runCatching { SongsJson.decodeFromString(User.serializer(), it) }.getOrNull() })
    /** The signed-in person, remembered so the app opens (and plays downloads) without a connection. */
    val user: StateFlow<User?> = _user.asStateFlow()

    private val _config = MutableStateFlow<AuthConfig?>(null)
    val config: StateFlow<AuthConfig?> = _config.asStateFlow()

    private val _network = MutableStateFlow(true)
    /** Whether the phone has a connection. */
    val network: StateFlow<Boolean> = _network.asStateFlow()
    /** Whether songs can stream: a connection, and offline mode off. Rows gray out songs that can't play. */
    val online: StateFlow<Boolean> = combine(_network, settings.values.map { it.offlineMode }) { net, off -> net && !off }
        .stateIn(scope, SharingStarted.Eagerly, true)

    private val _messages = MutableSharedFlow<String>(extraBufferCapacity = 16)
    val messages: SharedFlow<String> = _messages.asSharedFlow()
    /** The last message shown (also written to the log, tag "Songs"). */
    @Volatile var lastMessage: String? = null
        private set
    fun toast(text: String) {
        lastMessage = text
        android.util.Log.i("Songs", text)
        _messages.tryEmit(text)
    }

    /** The other device's volume after a press of the phone's volume keys, for the on-screen pill. */
    data class RemoteVolume(val device: String, val volume: Int, val at: Long = System.nanoTime())
    val remoteVolume = MutableStateFlow<RemoteVolume?>(null)

    /** The volume keys turn the playing device up or down when it's another device or a speaker. True when they did. */
    fun remoteVolumeKey(up: Boolean): Boolean {
        val speaker = player.cast.ui.value.connected
        val s = player.sync
        if (speaker != null && s != null && s.remoteDevice() == null) {
            val v = (s.deviceVolume() + if (up) 6 else -6).coerceIn(0, 100)
            s.setVolume(v)
            remoteVolume.value = RemoteVolume(speaker, v)
            return true
        }
        val (d, v) = s?.nudgeRemoteVolume(if (up) 6 else -6) ?: return false
        remoteVolume.value = RemoteVolume(d.name, v)
        return true
    }

    /** Bumped when likes or playlists change, so open screens reload. */
    val libraryVersion = MutableStateFlow(0)
    fun libraryChanged() { libraryVersion.value++ }
    private var soonJob: Job? = null
    /** Like [libraryChanged], once for a burst of changes. */
    fun libraryChangedSoon(ms: Long = 400) { soonJob?.cancel(); soonJob = scope.launch { delay(ms); libraryChanged() } }

    /**
     * Likes changed since the lists last loaded (song id to liked), on this phone or on another device, so every
     * heart shows the change at once.
     */
    val likes = mutableStateMapOf<Long, Boolean>()

    /** Bumped whenever [likes] changes, for code outside the screens (the notification's heart). */
    val likeVersion = MutableStateFlow(0)

    fun isLiked(t: Track): Boolean = likes[t.id] ?: t.liked

    /**
     * Likes or unlikes a song, offline first: kept on the phone and sent when there is a connection ([LibraryEdits]).
     * [quiet] skips the message, for the notification's heart (its icon shows the change).
     */
    fun like(t: Track, liked: Boolean, quiet: Boolean = false) {
        likes[t.id] = liked
        likeVersion.value++
        edits.like(t, liked)
        downloads.likesChanged()
        if (!quiet) toast(if (liked) "Added to Liked Songs" else "Removed from Liked Songs")
    }

    /** Likes and playlist changes, offline first (kept on the phone until the server has them). */
    val edits = LibraryEdits(this)

    val downloads = Downloads(app, this)
    /** The phone's copy of the library (playlists, all songs, lyrics), kept whole for offline. */
    val offlineCopy = OfflineCopy(this)
    val player = PlayerHolder(app, this)

    /** The song playing and whether it is playing. Changes far less often than [PlayerHolder.ui], so song rows watch this. */
    val nowPlaying: StateFlow<PlayingNow> = player.ui
        .map { PlayingNow(it.state?.track?.id, it.state?.is_playing == true) }
        .distinctUntilChanged()
        .stateIn(scope, SharingStarted.Eagerly, PlayingNow(null, false))
    val updater = Updater(app, this)

    /** The song playing, or the last one played (kept across restarts): its cover colour paints the playing row and
     *  the playlist pages. The song is the only colour in the app. */
    data class NowSong(val coverId: Long?, val color: String?, val key: String)
    val nowSong = MutableStateFlow(prefs.get(KEY_NOW_SONG)?.split('|')?.takeIf { it.size == 3 }?.let {
        NowSong(it[0].toLongOrNull(), it[1].ifBlank { null }, it[2])
    })

    /** The waveform seek bar's bars for each song. */
    val waveforms = Waveforms(app.cacheDir.resolve("waveforms")) { api }

    private val _recentSearches = MutableStateFlow(loadRecentSearches())
    /** Recent searches, newest first, shared with the website through the account's settings. */
    val recentSearches: StateFlow<List<String>> = _recentSearches.asStateFlow()

    /** The phone's copy of this account's library reads: screens open from it at once, and it works offline. */
    private fun cacheDir(uid: Long) = java.io.File(app.filesDir, "api-cache/$uid")

    private fun attachCache() {
        // a bigger copy than before (playlists, every playlist's songs, lyrics), so the app works well offline
        api.cache = _user.value?.let { FileResponseCache(cacheDir(it.id), maxBytes = 150L * 1024 * 1024) }
        edits.attach(_user.value?.id)
    }

    init {
        attachCache()
        scope.launch { _user.collect { attachCache() } }
        downloads.refreshPlayed()
        // downloads made before 1.7 belong to the account that is signed in when this version first starts
        _user.value?.let { u -> if (downloads.claimFor(u.id, trusted = true) == Downloads.Claim.UNKNOWN) claimLater(u.id) }
        watchNetwork()
        ProcessLifecycleOwner.get().lifecycle.addObserver(object : DefaultLifecycleObserver {
            override fun onStart(owner: LifecycleOwner) {
                player.sync?.onForeground()
                if (_user.value != null) {
                    refreshConfig()
                    updater.checkSoon()
                    edits.syncSoon(1_000)
                    offlineCopy.soon(15_000)
                    // Changes made on the website while the app was in the background.
                    if (backgroundedAt > 0 && System.currentTimeMillis() - backgroundedAt > 30_000) {
                        libraryChangedSoon()
                        scope.launch { loadServerSettings() }
                    }
                }
            }
            override fun onStop(owner: LifecycleOwner) { backgroundedAt = System.currentTimeMillis() }
        })
        watchSharedSettings()
        scope.launch {
            player.ui.map { it.state?.track }.distinctUntilChanged { a, b -> a?.id == b?.id }.collect { t ->
                if (t == null) return@collect
                val n = NowSong(t.cover_id, t.color, (t.album?.id ?: t.id).toString())
                if (n != nowSong.value) { nowSong.value = n; prefs.put(KEY_NOW_SONG, "${n.coverId ?: ""}|${n.color ?: ""}|${n.key}") }
            }
        }
        if (_user.value != null) { player.start(); offlineCopy.soon(12_000) }
    }

    /** Sets the server. Returns false when the address can't be a server address. */
    fun setServer(input: String): Boolean {
        val url = normalizeServerUrl(input) ?: return false
        if (url != _server.value) {
            prefs.put(KEY_SERVER, url.toString())
            _server.value = url
            api = SongsApi(url, http)
            attachCache()
            _config.value = null
        }
        return true
    }

    suspend fun loadConfig(): AuthConfig {
        val c = api.config()
        _config.value = c
        return c
    }

    fun refreshConfig() = scope.launch { runCatching { loadConfig() } }

    private fun onClaim(c: Downloads.Claim, userId: Long) {
        when (c) {
            Downloads.Claim.SAME -> downloads.resumeAuto()
            Downloads.Claim.OTHER_REMOVED -> toast("Downloads from the last account on this phone were removed.")
            Downloads.Claim.OTHER -> {}
            Downloads.Claim.UNKNOWN -> claimLater(userId)
        }
    }

    /** The stored downloads couldn't be read: check whose they are again in a little while. */
    private fun claimLater(userId: Long) {
        scope.launch {
            repeat(6) {
                delay(10_000)
                if (_user.value?.id != userId) return@launch
                val c = downloads.claimFor(userId)
                if (c != Downloads.Claim.UNKNOWN) { onClaim(c, userId); return@launch }
            }
        }
    }

    fun signedIn(user: User) {
        prefs.put(KEY_USER, SongsJson.encodeToString(User.serializer(), user))
        onClaim(downloads.claimFor(user.id), user.id)
        _user.value = user
        player.start()
        offlineCopy.soon(15_000)
        refreshConfig()
        updater.checkSoon()
    }

    /** The server sent the account back changed (a new name or picture). */
    fun userUpdated(u: User) {
        if (_user.value?.id != u.id) return
        prefs.put(KEY_USER, SongsJson.encodeToString(User.serializer(), u))
        _user.value = u
    }

    /** Re-reads the account from the server; a 401 means the session ended. */
    suspend fun refreshMe() {
        try {
            val u = api.me() ?: return
            prefs.put(KEY_USER, SongsJson.encodeToString(User.serializer(), u))
            _user.value = u
        } catch (e: ApiException) {
            if (e.isAuth) sessionEnded()
        }
    }

    /** The server no longer accepts our session (signed out elsewhere, or expired). */
    fun sessionEnded() {
        if (_user.value == null) return
        clearAccount()
        toast("You were signed out. Sign in again to keep listening.")
    }

    fun signOut() {
        scope.launch {
            runCatching { api.logout() }
            clearAccount()
        }
    }

    private fun clearAccount() {
        player.stop()
        _user.value?.let { u -> runCatching { cacheDir(u.id).deleteRecursively() } }
        downloads.signedOut()
        com.abinaavk.songs.ui.SongListCache.clear(app)
        cookies.clear()
        prefs.put(KEY_USER, null)
        prefs.put(KEY_RECENT, null)
        prefs.put(KEY_RECENT_DIRTY, null)
        _recentSearches.value = emptyList()
        _user.value = null
    }

    // ------------------------------------------------------------------ recent searches
    private fun loadRecentSearches(): List<String> = prefs.get(KEY_RECENT)
        ?.let { runCatching { RecentSearches.fromJson(SongsJson.parseToJsonElement(it)) }.getOrNull() }.orEmpty()

    fun addRecentSearch(query: String) = setRecentSearches(RecentSearches.add(_recentSearches.value, query))
    fun removeRecentSearch(query: String) = setRecentSearches(RecentSearches.remove(_recentSearches.value, query))
    fun clearRecentSearches() = setRecentSearches(emptyList())

    private fun setRecentSearches(list: List<String>) {
        if (list == _recentSearches.value) return
        _recentSearches.value = list
        prefs.put(KEY_RECENT, SongsJson.encodeToString(JsonArray.serializer(), RecentSearches.toJson(list)))
        // Marked until the account has it, so a search made offline isn't replaced by the account's older list.
        prefs.put(KEY_RECENT_DIRTY, "1")
        scope.launch { pushRecentSearches() }
    }

    private suspend fun pushRecentSearches() {
        if (_user.value == null) return
        val list = _recentSearches.value
        try {
            api.patchSettings(mapOf(RecentSearches.KEY to RecentSearches.toJson(list)))
            if (_recentSearches.value == list) prefs.put(KEY_RECENT_DIRTY, null)
        } catch (e: ApiException) {
            if (e.isAuth) sessionEnded()
        }
    }

    /** Saves the Autoplay switch (shared with the website, and the server reads it). */
    fun setAutoplay(on: Boolean) = settings.setAutoplay(on)

    // ------------------------------------------------------------------ live sync with the website
    @Volatile private var backgroundedAt = 0L

    /** The settings the website shares, under the website's names: fade between songs, Autoplay, private session. */
    private data class Shared(val fade: Int, val autoplay: Boolean, val privateUntil: Long)
    private fun AppSettings.Values.shared() = Shared(fadeSeconds, autoplay, privateUntil)
    @Volatile private var lastShared: Shared? = null

    /** Sends a change to a shared setting made on this phone to the account, so the website follows. */
    private fun watchSharedSettings() = scope.launch {
        settings.values.map { it.shared() }.distinctUntilChanged().collect { s ->
            val last = lastShared
            lastShared = s
            if (last == null || s == last || _user.value == null) return@collect
            val patch = buildMap {
                if (s.fade != last.fade) put("crossfade", JsonPrimitive(s.fade))
                if (s.autoplay != last.autoplay) put("autoplay", JsonPrimitive(s.autoplay))
                if (s.privateUntil != last.privateUntil) put("privateUntil", JsonPrimitive(s.privateUntil))
            }
            try { api.patchSettings(patch) } catch (e: ApiException) { if (!e.isNetwork) toast(e.message) }
        }
    }

    /** Reads the shared settings from the account (changed on the website, or on another phone). */
    suspend fun loadServerSettings() {
        val s = runCatching { api.settings() }.getOrNull() ?: return
        val cur = settings.current
        fun num(k: String) = (s[k] as? JsonPrimitive)?.content?.toDoubleOrNull()
        val next = Shared(
            fade = num("crossfade")?.toInt()?.coerceIn(0, 12) ?: cur.fadeSeconds,
            autoplay = (s["autoplay"] as? JsonPrimitive)?.content?.let { it != "false" } ?: cur.autoplay,
            privateUntil = num("privateUntil")?.toLong() ?: cur.privateUntil,
        )
        // Recent searches: the account's list, unless this phone has changes the account hasn't seen yet.
        if (prefs.get(KEY_RECENT_DIRTY) != null) scope.launch { pushRecentSearches() }
        else RecentSearches.fromJson(s[RecentSearches.KEY])?.let { list ->
            if (list != _recentSearches.value) {
                _recentSearches.value = list
                prefs.put(KEY_RECENT, SongsJson.encodeToString(JsonArray.serializer(), RecentSearches.toJson(list)))
            }
        }
        lastShared = next   // so the watcher doesn't send these straight back
        if (next.fade != cur.fadeSeconds) settings.setFadeSeconds(next.fade)
        if (next.autoplay != cur.autoplay) settings.setAutoplay(next.autoplay)
        if (next.privateUntil != cur.privateUntil) settings.setPrivateUntil(next.privateUntil)
    }

    /** A change on another device (or this one), from the realtime stream. */
    fun onLibraryEvent(e: SyncEvent.Library) {
        when (e.kind) {
            "likes" -> if (!e.fromHere) {
                val id = e.trackId
                val liked = e.liked
                if (id != null && liked != null) { likes[id] = liked; likeVersion.value++ }
                libraryChangedSoon(600)
                downloads.likesChanged()
            }
            "playlists", "catalog" -> if (!e.fromHere) libraryChangedSoon()
            "settings" -> if (!e.fromHere) scope.launch { loadServerSettings() }
            "profile" -> scope.launch { refreshMe() }
        }
    }

    private fun watchNetwork() {
        val cm = app.getSystemService<ConnectivityManager>() ?: return
        _network.value = cm.activeNetwork != null
        runCatching {
            cm.registerDefaultNetworkCallback(object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) {
                    scope.launch {
                        _network.value = true
                        player.sync?.onNetworkAvailable()
                        edits.syncSoon(1_500)
                        offlineCopy.soon(20_000)
                    }
                }
                override fun onLost(network: Network) {
                    downloads.refreshPlayed()
                    scope.launch { _network.value = cm.activeNetwork != null }
                }
            })
        }
    }

    companion object {
        const val KEY_SERVER = "server.url"
        const val KEY_USER = "account.user"
        const val KEY_RECENT = "search.recent"
        const val KEY_RECENT_DIRTY = "search.recent.dirty"
        const val KEY_NOW_SONG = "now.song"
        private val PLACEHOLDER = "https://songs.invalid/".toHttpUrl()
    }
}

data class PlayingNow(val trackId: Long?, val playing: Boolean)
