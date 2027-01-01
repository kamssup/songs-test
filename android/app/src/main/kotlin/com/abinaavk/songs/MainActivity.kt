package com.abinaavk.songs

import android.Manifest
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.graphics.toArgb
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.abinaavk.songs.core.ApiException
import com.abinaavk.songs.core.JamCode
import com.abinaavk.songs.playback.PlaybackService
import com.abinaavk.songs.ui.SongsRoot
import com.abinaavk.songs.ui.SongsTheme
import com.google.common.util.concurrent.ListenableFuture
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    private var controller: ListenableFuture<MediaController>? = null

    /** Things that came in from outside (notification taps, Google sign-in) for the screens to act on. */
    val incoming = MutableSharedFlow<Incoming>(replay = 1, extraBufferCapacity = 4)

    /**
     * A Jam invite link that was opened (https://songs.abinaavk.com/jam/ABC234 or songs://jam/ABC234): its code, until
     * the person joins or says no. Kept apart from [incoming] so it waits through signing in.
     */
    val pendingJam = MutableStateFlow<String?>(null)

    /** A shared song (https://songs.abinaavk.com/track/12) or a collaborative playlist invite
     *  (https://songs.abinaavk.com/playlist/join/CODE) that was opened, until it is shown. */
    val pendingLink = MutableStateFlow<SharedLink?>(null)

    sealed class SharedLink {
        data class Song(val id: Long) : SharedLink()
        data class JoinPlaylist(val code: String) : SharedLink()
    }

    sealed class Incoming {
        data object OpenPlayer : Incoming()
        data class SignInError(val message: String) : Incoming()
    }

    private val notifPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.auto(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.auto(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT),
        )
        super.onCreate(savedInstanceState)
        setContent {
            val settings by graph.settings.values.collectAsState()
            SongsTheme(settings.theme) {
                // The window behind the app (seen under the see-through navigation bar) takes the app's own colour.
                val bg = com.abinaavk.songs.ui.LocalEcho.current.bg
                androidx.compose.runtime.SideEffect { window.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(bg.toArgb())) }
                SongsRoot(this)
            }
        }
        handle(intent)
    }

    /** While another device or a speaker plays, the volume keys turn that up or down instead of this phone. */
    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        if (remoteVolumeKey(keyCode)) { graph.remoteVolumeKey(keyCode == KeyEvent.KEYCODE_VOLUME_UP); return true }
        return super.onKeyDown(keyCode, event)
    }

    override fun onKeyUp(keyCode: Int, event: KeyEvent): Boolean =
        remoteVolumeKey(keyCode) || super.onKeyUp(keyCode, event)

    private fun remoteVolumeKey(code: Int) =
        (code == KeyEvent.KEYCODE_VOLUME_UP || code == KeyEvent.KEYCODE_VOLUME_DOWN) &&
            (graph.player.sync?.remoteDevice() != null || graph.player.cast.ui.value.connected != null)

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handle(intent)
    }

    override fun onStart() {
        super.onStart()
        // Connecting a controller starts the media service, which keeps playback going in the background.
        controller = MediaController.Builder(this, SessionToken(this, ComponentName(this, PlaybackService::class.java))).buildAsync()
    }

    override fun onStop() {
        controller?.let { MediaController.releaseFuture(it) }
        controller = null
        super.onStop()
    }

    fun askNotificationPermission() {
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED &&
            graph.prefs.get("asked.notifications") == null
        ) {
            graph.prefs.put("asked.notifications", "1")
            notifPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    /** Whether Android lets Songs run without battery limits (music and syncing aren't cut off in the background). */
    fun backgroundAllowed(): Boolean = runCatching {
        getSystemService(android.os.PowerManager::class.java)?.isIgnoringBatteryOptimizations(packageName) == true
    }.getOrDefault(true)

    /**
     * Asks Android, once, to let Songs keep playing and syncing in the background without battery limits: some phones
     * stop streaming apps after a while on a weak connection. Asked after the first song plays, so the reason is clear.
     */
    fun askBackgroundPermission(force: Boolean = false) {
        if (backgroundAllowed() || (!force && graph.prefs.get("asked.battery") != null)) return
        graph.prefs.put("asked.battery", "1")
        @android.annotation.SuppressLint("BatteryLife")
        val i = Intent(android.provider.Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, android.net.Uri.parse("package:$packageName"))
        runCatching { startActivity(i) }.onFailure {
            runCatching { startActivity(Intent(android.provider.Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)) }
        }
    }

    /** Whether Android's Data Saver blocks Songs from using data in the background. */
    fun backgroundDataBlocked(): Boolean = runCatching {
        getSystemService(android.net.ConnectivityManager::class.java)?.restrictBackgroundStatus == android.net.ConnectivityManager.RESTRICT_BACKGROUND_STATUS_ENABLED
    }.getOrDefault(false)

    /** Opens Android's page to let Songs use data in the background while Data Saver is on. */
    fun openBackgroundDataSettings() {
        runCatching { startActivity(Intent(android.provider.Settings.ACTION_IGNORE_BACKGROUND_DATA_RESTRICTIONS_SETTINGS, android.net.Uri.parse("package:$packageName"))) }
    }

    private fun handle(intent: Intent?) {
        intent ?: return
        if (intent.getBooleanExtra(EXTRA_OPEN_PLAYER, false)) {
            intent.removeExtra(EXTRA_OPEN_PLAYER)
            incoming.tryEmit(Incoming.OpenPlayer)
        }
        val data = intent.data
        if (intent.action == Intent.ACTION_VIEW && data != null && data.host == "auth") {
            setIntent(Intent(this, MainActivity::class.java))
            finishGoogleSignIn(data)
            return
        }
        if (intent.action == Intent.ACTION_VIEW && data != null && data.scheme == "https") {
            val parts = data.pathSegments.orEmpty()
            val link = when {
                parts.size >= 2 && parts[0] == "track" -> parts[1].toLongOrNull()?.let { SharedLink.Song(it) }
                parts.size >= 3 && parts[0] == "playlist" && parts[1] == "join" -> parts[2].takeIf { it.matches(Regex("[A-Za-z0-9]{4,40}")) }?.let { SharedLink.JoinPlaylist(it.uppercase()) }
                else -> null
            }
            if (link != null) { setIntent(Intent(this, MainActivity::class.java)); pendingLink.value = link; return }
        }
        if (intent.action == Intent.ACTION_VIEW && data != null) {
            val code = JamCode.fromLink(data.toString())
            setIntent(Intent(this, MainActivity::class.java))
            if (code != null) pendingJam.value = code
            else if (data.toString().contains("/jam")) graph.toast("That Jam link doesn't look right. Ask for a new one, or type the code in Jam.")
            else graph.toast("Songs can't open that link here. It opens on the website.")
        }
    }


    private fun finishGoogleSignIn(data: Uri) {
        val error = data.getQueryParameter("error")
        val code = data.getQueryParameter("code")
        val verifier = GoogleSignIn.takeVerifier(this)
        if (error != null || code == null || verifier == null) {
            incoming.tryEmit(Incoming.SignInError(GoogleSignIn.errorMessage(error ?: "expired")))
            return
        }
        lifecycleScope.launch {
            try {
                val user = graph.api.appLoginExchange(code, verifier, graph.prefs.get("device.name") ?: "${Build.MANUFACTURER} ${Build.MODEL}")
                if (user != null) graph.signedIn(user) else incoming.emit(Incoming.SignInError(GoogleSignIn.errorMessage(null)))
            } catch (e: ApiException) {
                incoming.emit(Incoming.SignInError(e.message))
            }
        }
    }

    companion object {
        const val EXTRA_OPEN_PLAYER = "open_player"
    }
}
