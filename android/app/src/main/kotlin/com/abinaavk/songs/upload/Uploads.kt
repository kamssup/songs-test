package com.abinaavk.songs.upload

import android.app.Notification
import android.content.Context
import android.content.pm.ServiceInfo
import android.net.Uri
import android.os.Build
import android.provider.OpenableColumns
import androidx.core.app.NotificationCompat
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.Data
import androidx.work.ExistingWorkPolicy
import androidx.work.ForegroundInfo
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.abinaavk.songs.R
import com.abinaavk.songs.SongsApp
import com.abinaavk.songs.core.ApiException
import com.abinaavk.songs.core.ChunkedUploader
import com.abinaavk.songs.core.SongsJson
import com.abinaavk.songs.core.UploadSource
import com.abinaavk.songs.graph
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import java.io.File
import java.io.InputStream

/** A file picked for upload, copied into the app so the upload can carry on after the app is closed. */
data class PickedFile(val name: String, val size: Long, val file: File)

object Uploads {
    const val TAG = "upload"

    /** Copies picked or shared files into the app's own storage (the other app's permission ends with the screen). */
    suspend fun copyIn(context: Context, uris: List<Uri>): List<PickedFile> = withContext(Dispatchers.IO) {
        val dir = File(context.filesDir, "uploads").apply { mkdirs() }
        uris.mapNotNull { uri ->
            runCatching {
                var name = "song"
                context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                    if (c.moveToFirst()) c.getString(0)?.let { name = it }
                }
                val safe = name.replace(Regex("""[\\/:*?"<>|\u0000-\u001f]"""), "_").take(120)
                val out = File(dir, "${System.currentTimeMillis()}-${safe.hashCode().toUInt()}-$safe")
                context.contentResolver.openInputStream(uri)?.use { input -> out.outputStream().use { input.copyTo(it) } } ?: return@runCatching null
                if (out.length() == 0L) { out.delete(); null } else PickedFile(name, out.length(), out)
            }.getOrNull()
        }
    }

    /** Starts uploading [file]. admin: added to the library at once; otherwise sent as a contribution with [meta]. */
    fun enqueue(context: Context, file: PickedFile, admin: Boolean, meta: JsonObject?) {
        val req = OneTimeWorkRequestBuilder<UploadWorker>()
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .setInputData(workDataOf(
                "path" to file.file.absolutePath, "name" to file.name, "admin" to admin,
                "meta" to meta?.let { SongsJson.encodeToString(JsonObject.serializer(), it) },
            ))
            .addTag(TAG)
            .build()
        WorkManager.getInstance(context).enqueueUniqueWork("upload:${file.file.name}", ExistingWorkPolicy.KEEP, req)
    }

    fun observe(context: Context): Flow<List<WorkInfo>> = WorkManager.getInstance(context).getWorkInfosByTagFlow(TAG)

    fun clearFinished(context: Context) = WorkManager.getInstance(context).pruneWork()

    fun cancel(context: Context, id: java.util.UUID) = WorkManager.getInstance(context).cancelWorkById(id)
}

class UploadWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    private val graph get() = applicationContext.graph

    override suspend fun doWork(): Result {
        val path = inputData.getString("path") ?: return Result.failure()
        val name = inputData.getString("name") ?: "song"
        val admin = inputData.getBoolean("admin", false)
        val meta = inputData.getString("meta")?.let { runCatching { SongsJson.decodeFromString(JsonObject.serializer(), it) }.getOrNull() }
        val file = File(path)
        if (!file.isFile) return Result.failure(workDataOf("name" to name, "error" to "The file is gone. Pick it again."))
        runCatching { setForeground(foreground(name, 0)) }
        val src = object : UploadSource {
            override val name = name
            override val size = file.length()
            override val resumeKey = "${file.name}|${file.length()}"
            override fun open(offset: Long): InputStream = file.inputStream().also { it.skip(offset) }
        }
        val api = graph.api
        val base = if (admin) "api/admin/uploads" else "api/uploads"
        return try {
            var lastPct = -1
            val id = ChunkedUploader(api, graph.prefs).send(src, base, onProgress = { sent ->
                val pct = if (src.size > 0) ((sent * 100) / src.size).toInt() else 0
                if (pct != lastPct) {
                    lastPct = pct
                    setProgressAsync(workDataOf("name" to name, "sent" to sent, "total" to src.size, "stage" to "upload"))
                    runCatching { setForegroundAsync(foreground(name, pct)) }
                }
            })
            setProgress(workDataOf("name" to name, "sent" to src.size, "total" to src.size, "stage" to "process"))
            val result = if (admin) {
                val done = api.finishAdminUpload(id)
                // wait (a little) for the server to read the file, so failures show here
                val jobId = done.job_id
                var state = "queued"
                var error: String? = null
                if (jobId != null) {
                    for (i in 0 until 60) {
                        val j = runCatching { api.job(jobId) }.getOrNull()
                        if (j != null) {
                            state = j.state; error = j.error
                            if (state == "done" || state == "failed" || state == "cancelled") break
                        }
                        delay(2000)
                    }
                }
                if (state == "failed") return Result.failure(workDataOf("name" to name, "error" to (error ?: "The server couldn't read this file.")))
                workDataOf("name" to name, "message" to if (state == "done") "Added to your library" else "Uploaded. The server is still processing it.")
            } else {
                api.finishContribution(id, meta ?: JsonObject(emptyMap()))
                workDataOf("name" to name, "message" to "Sent for review")
            }
            file.delete()
            graph.libraryChanged()
            Result.success(result)
        } catch (e: ApiException) {
            if ((e.isNetwork || e.status >= 500) && runAttemptCount < 5) Result.retry()
            else { file.delete(); Result.failure(workDataOf("name" to name, "error" to e.message)) }
        }
    }

    override suspend fun getForegroundInfo(): ForegroundInfo = foreground(inputData.getString("name") ?: "song", 0)

    private fun foreground(name: String, pct: Int): ForegroundInfo {
        val n: Notification = NotificationCompat.Builder(applicationContext, SongsApp.CHANNEL_TRANSFERS)
            .setSmallIcon(R.drawable.ic_stat_songs)
            .setContentTitle("Uploading $name")
            .setProgress(100, pct, pct <= 0)
            .setOngoing(true)
            .setSilent(true)
            .build()
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) ForegroundInfo(NOTIFICATION_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        else ForegroundInfo(NOTIFICATION_ID, n)
    }

    companion object {
        const val NOTIFICATION_ID = 42
        fun Data.uploadName() = getString("name") ?: "song"
    }
}
