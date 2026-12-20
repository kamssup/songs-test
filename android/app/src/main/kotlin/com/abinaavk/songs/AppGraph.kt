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
import com.abinaavk.songs.core.PersistentCookieJar
import com.abinaavk.songs.core.SongsApi
import com.abinaavk.songs.core.SongsJson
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

    /** Bumped when likes or playlists change, so open screens reload. */
    val libraryVersion = MutableStateFlow(0)
    fun libraryChanged() { libraryVersion.value++ }

    val downloads = Downloads(app, this)
    val player = PlayerHolder(app, this)

    /** The song playing and whether it is playing. Changes far less often than [PlayerHolder.ui], so song rows watch this. */
    val nowPlaying: StateFlow<PlayingNow> = player.ui
        .map { PlayingNow(it.state?.track?.id, it.state?.is_playing == true) }
        .distinctUntilChanged()
        .stateIn(scope, SharingStarted.Eagerly, PlayingNow(null, false))
    val updater = Updater(app, this)

    init {
        watchNetwork()
        ProcessLifecycleOwner.get().lifecycle.addObserver(object : DefaultLifecycleObserver {
            override fun onStart(owner: LifecycleOwner) {
                player.sync?.onForeground()
                if (_user.value != null) {
                    refreshConfig()
                    updater.checkSoon()
                }
            }
        })
        if (_user.value != null) player.start()
    }

    /** Sets the server. Returns false when the address can't be a server address. */
    fun setServer(input: String): Boolean {
        val url = normalizeServerUrl(input) ?: return false
        if (url != _server.value) {
            prefs.put(KEY_SERVER, url.toString())
            _server.value = url
            api = SongsApi(url, http)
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

    fun signedIn(user: User) {
        prefs.put(KEY_USER, SongsJson.encodeToString(User.serializer(), user))
        _user.value = user
        player.start()
        refreshConfig()
        updater.checkSoon()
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
        cookies.clear()
        prefs.put(KEY_USER, null)
        _user.value = null
    }

    /** Saves the Autoplay switch in the account settings the website shares (the server reads it). */
    fun setAutoplay(on: Boolean) {
        settings.setAutoplay(on)
        scope.launch {
            try { api.patchSettings(mapOf("autoplay" to JsonPrimitive(on))) } catch (e: ApiException) { toast(e.message) }
        }
    }

    suspend fun loadServerSettings() {
        runCatching { api.settings() }.getOrNull()?.let { s ->
            (s["autoplay"] as? JsonPrimitive)?.content?.let { settings.setAutoplay(it != "false") }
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
                    }
                }
                override fun onLost(network: Network) {
                    scope.launch { _network.value = cm.activeNetwork != null }
                }
            })
        }
    }

    companion object {
        const val KEY_SERVER = "server.url"
        const val KEY_USER = "account.user"
        private val PLACEHOLDER = "https://songs.invalid/".toHttpUrl()
    }
}

data class PlayingNow(val trackId: Long?, val playing: Boolean)
