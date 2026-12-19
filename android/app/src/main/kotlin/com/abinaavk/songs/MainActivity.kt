package com.abinaavk.songs

import android.Manifest
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.abinaavk.songs.core.ApiException
import com.abinaavk.songs.playback.PlaybackService
import com.abinaavk.songs.ui.SongsRoot
import com.abinaavk.songs.ui.SongsTheme
import com.abinaavk.songs.upload.PickedFile
import com.abinaavk.songs.upload.Uploads
import com.google.common.util.concurrent.ListenableFuture
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    private var controller: ListenableFuture<MediaController>? = null

    /** Things that came in from outside (shared files, notification taps) for the screens to act on. */
    val incoming = MutableSharedFlow<Incoming>(replay = 1, extraBufferCapacity = 4)

    sealed class Incoming {
        data class Upload(val files: List<PickedFile>) : Incoming()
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
            SongsTheme(settings.theme) { SongsRoot(this) }
        }
        handle(intent)
    }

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
        if (intent.action == Intent.ACTION_SEND || intent.action == Intent.ACTION_SEND_MULTIPLE) {
            val uris = sharedUris(intent)
            setIntent(Intent(this, MainActivity::class.java))
            if (uris.isNotEmpty()) lifecycleScope.launch {
                val files = Uploads.copyIn(this@MainActivity, uris)
                if (files.isEmpty()) graph.toast("Couldn't read the shared file.") else incoming.emit(Incoming.Upload(files))
            }
        }
    }

    @Suppress("DEPRECATION")
    private fun sharedUris(intent: Intent): List<Uri> = when (intent.action) {
        Intent.ACTION_SEND -> listOfNotNull(
            if (Build.VERSION.SDK_INT >= 33) intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java) else intent.getParcelableExtra(Intent.EXTRA_STREAM)
        )
        else -> (if (Build.VERSION.SDK_INT >= 33) intent.getParcelableArrayListExtra(Intent.EXTRA_STREAM, Uri::class.java)
            else intent.getParcelableArrayListExtra(Intent.EXTRA_STREAM)).orEmpty()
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
