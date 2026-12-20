package com.abinaavk.songs.update

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import com.abinaavk.songs.AppGraph
import com.abinaavk.songs.BuildConfig
import com.abinaavk.songs.SongsApp
import com.abinaavk.songs.core.AndroidRelease
import com.abinaavk.songs.core.ApiException
import com.abinaavk.songs.core.Compat
import com.abinaavk.songs.core.await
import com.abinaavk.songs.graph
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.Request
import java.io.File
import java.io.IOException
import java.security.MessageDigest

/**
 * Keeps the app up to date from the person's own Songs server (see android/README.md, "Updates"):
 *  1. GET /api/app/android says which version the server holds.
 *  2. A newer one is downloaded, its size and SHA-256 checked, and its signing key compared with this app's.
 *  3. Android's installer takes over and asks the person to confirm. The same key is what lets it install
 *     over this version and keep downloads and sign-in.
 */
class Updater(private val app: SongsApp, private val graph: AppGraph) {
    data class State(
        val release: AndroidRelease? = null,
        val available: Boolean = false,
        val checking: Boolean = false,
        val downloading: Boolean = false,
        val progress: Float = 0f,
        val error: String? = null,
        val needsPermission: Boolean = false,
        val lastCheckMs: Long = 0,
    )

    private val _state = MutableStateFlow(State(lastCheckMs = graph.prefs.get("update.last")?.toLongOrNull() ?: 0))
    val state: StateFlow<State> = _state.asStateFlow()

    /** Test builds have their own package name, so they never take the release APK. */
    val supported: Boolean get() = !BuildConfig.DEBUG

    fun checkSoon() {
        if (!supported || !graph.settings.current.checkUpdates) return
        // each time the app comes to the front, at most every 15 minutes (it was every 6 hours, so a new version waited)
        if (System.currentTimeMillis() - _state.value.lastCheckMs < 15 * 60_000L && _state.value.release != null) return
        graph.scope.launch { check(manual = false) }
    }

    suspend fun check(manual: Boolean) {
        if (!supported) { if (manual) graph.toast("Test builds don't update themselves. Install the release APK."); return }
        _state.value = _state.value.copy(checking = true, error = null)
        try {
            val rel = graph.api.androidRelease()
            val now = System.currentTimeMillis()
            graph.prefs.put("update.last", now.toString())
            val available = Compat.updateAvailable(rel, BuildConfig.VERSION_CODE)
            _state.value = _state.value.copy(release = rel, available = available, checking = false, lastCheckMs = now)
            if (manual && !available) graph.toast(if (rel == null) "Your server doesn't have the app yet." else "Songs is up to date.")
        } catch (e: ApiException) {
            _state.value = _state.value.copy(checking = false, error = if (manual) e.message else null)
            if (manual) graph.toast(e.message)
        }
    }

    /** Downloads, checks and installs the newer version. */
    fun install() {
        val rel = _state.value.release ?: return
        if (_state.value.downloading) return
        if (!app.packageManager.canRequestPackageInstalls()) {
            _state.value = _state.value.copy(needsPermission = true)
            return
        }
        _state.value = _state.value.copy(downloading = true, progress = 0f, error = null, needsPermission = false)
        graph.scope.launch {
            try {
                val file = download(rel)
                withContext(Dispatchers.IO) { verify(file, rel) }
                withContext(Dispatchers.IO) { startInstall(file) }
                _state.value = _state.value.copy(downloading = false, progress = 1f)
            } catch (e: Exception) {
                val msg = when (e) {
                    is ApiException -> e.message
                    is UpdateProblem -> e.message
                    else -> "The update couldn't be downloaded. Try again."
                }
                _state.value = _state.value.copy(downloading = false, error = msg)
                graph.toast(msg ?: "The update failed.")
            }
        }
    }

    /** The settings screen where Android lets Songs install updates. */
    fun permissionIntent(): Intent =
        Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${app.packageName}"))

    fun permissionHandled() { _state.value = _state.value.copy(needsPermission = false) }

    private suspend fun download(rel: AndroidRelease): File = withContext(Dispatchers.IO) { downloadIo(rel) }

    private suspend fun downloadIo(rel: AndroidRelease): File {
        val dir = File(app.cacheDir, "updates").apply { mkdirs() }
        dir.listFiles()?.forEach { it.delete() }
        val out = File(dir, "songs-${rel.version_code}.apk")
        val req = Request.Builder().url(graph.api.url(rel.url.ifBlank { "/api/app/android/songs.apk" })).build()
        val res = try { graph.http.newCall(req).await() } catch (e: IOException) {
            throw UpdateProblem("Can't reach your server to download the update.")
        }
        res.use { r ->
            if (!r.isSuccessful) throw UpdateProblem(if (r.code == 401) "Sign in again to update." else "The server couldn't send the update (HTTP ${r.code}).")
            val body = r.body ?: throw UpdateProblem("The server sent an empty update.")
            val total = body.contentLength().takeIf { it > 0 } ?: rel.size
            withContext(Dispatchers.IO) {
                body.byteStream().use { input ->
                    out.outputStream().use { output ->
                        val buf = ByteArray(64 * 1024)
                        var done = 0L
                        var lastShown = 0f
                        while (true) {
                            val n = input.read(buf)
                            if (n < 0) break
                            output.write(buf, 0, n)
                            done += n
                            val p = if (total > 0) (done.toFloat() / total).coerceIn(0f, 1f) else 0f
                            if (p - lastShown >= 0.01f) { lastShown = p; _state.value = _state.value.copy(progress = p) }
                        }
                    }
                }
            }
        }
        return out
    }

    private fun verify(file: File, rel: AndroidRelease) {
        if (rel.size > 0 && file.length() != rel.size) throw UpdateProblem("The update didn't download completely. Try again.")
        val sha = MessageDigest.getInstance("SHA-256").let { md ->
            file.inputStream().use { input ->
                val buf = ByteArray(64 * 1024)
                while (true) { val n = input.read(buf); if (n < 0) break; md.update(buf, 0, n) }
            }
            md.digest().joinToString("") { "%02x".format(it) }
        }
        if (!sha.equals(rel.sha256, ignoreCase = true)) throw UpdateProblem("The update file is damaged (its checksum doesn't match). Try again.")
        val pm = app.packageManager
        @Suppress("DEPRECATION")
        val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) PackageManager.GET_SIGNING_CERTIFICATES else PackageManager.GET_SIGNATURES
        val info = pm.getPackageArchiveInfo(file.path, flags) ?: throw UpdateProblem("The update file isn't a valid app.")
        if (info.packageName != app.packageName) throw UpdateProblem("The update is for a different app.")
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val theirs = info.signingInfo?.apkContentsSigners?.map { sha256(it.toByteArray()) }?.toSet()
            val mine = pm.getPackageInfo(app.packageName, PackageManager.GET_SIGNING_CERTIFICATES).signingInfo?.apkContentsSigners
                ?.map { sha256(it.toByteArray()) }?.toSet()
            if (!theirs.isNullOrEmpty() && !mine.isNullOrEmpty() && theirs != mine) {
                throw UpdateProblem("The update was signed with a different key, so Android can't install it over this version. See the Songs README.")
            }
        }
    }

    private fun startInstall(file: File) {
        val installer = app.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
            setAppPackageName(app.packageName)
            setSize(file.length())
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
        }
        val id = installer.createSession(params)
        installer.openSession(id).use { session ->
            session.openWrite("songs.apk", 0, file.length()).use { out ->
                file.inputStream().use { it.copyTo(out) }
                session.fsync(out)
            }
            val flags = PendingIntent.FLAG_UPDATE_CURRENT or (if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) PendingIntent.FLAG_MUTABLE else 0)
            val pi = PendingIntent.getBroadcast(app, id, Intent(app, InstallReceiver::class.java), flags)
            session.commit(pi.intentSender)
        }
    }

    private fun sha256(b: ByteArray) = MessageDigest.getInstance("SHA-256").digest(b).joinToString("") { "%02x".format(it) }

    class UpdateProblem(message: String) : Exception(message)
}

/** Android's installer reports back here: it may need the person to confirm, or say why it failed. */
class InstallReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                @Suppress("DEPRECATION")
                val confirm = if (Build.VERSION.SDK_INT >= 33) intent.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java)
                else intent.getParcelableExtra(Intent.EXTRA_INTENT)
                confirm?.let { context.startActivity(it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
            }
            PackageInstaller.STATUS_SUCCESS -> Unit
            PackageInstaller.STATUS_FAILURE_ABORTED -> context.graph.toast("Update cancelled.")
            PackageInstaller.STATUS_FAILURE_CONFLICT, PackageInstaller.STATUS_FAILURE_INCOMPATIBLE ->
                context.graph.toast("Android couldn't install the update over this version (different signing key?).")
            PackageInstaller.STATUS_FAILURE_STORAGE -> context.graph.toast("Not enough space to install the update.")
            else -> {
                val msg = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE)
                context.graph.toast("The update didn't install${if (msg.isNullOrBlank()) "." else ": $msg"}")
            }
        }
    }
}
