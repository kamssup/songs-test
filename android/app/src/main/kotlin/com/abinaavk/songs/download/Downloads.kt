@file:OptIn(androidx.media3.common.util.UnstableApi::class)

package com.abinaavk.songs.download

import android.app.Notification
import android.net.Uri
import androidx.media3.database.StandaloneDatabaseProvider
import androidx.media3.datasource.cache.NoOpCacheEvictor
import androidx.media3.datasource.cache.SimpleCache
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.offline.Download
import androidx.media3.exoplayer.offline.DownloadManager
import androidx.media3.exoplayer.offline.DownloadNotificationHelper
import androidx.media3.exoplayer.offline.DownloadRequest
import androidx.media3.exoplayer.offline.DownloadService
import androidx.media3.exoplayer.scheduler.Requirements
import androidx.media3.exoplayer.scheduler.Scheduler
import coil.imageLoader
import coil.request.CachePolicy
import coil.request.ImageRequest
import com.abinaavk.songs.AppGraph
import com.abinaavk.songs.R
import com.abinaavk.songs.SongsApp
import com.abinaavk.songs.core.OfflineIndex
import com.abinaavk.songs.core.SongsJson
import com.abinaavk.songs.core.Track
import com.abinaavk.songs.graph
import com.abinaavk.songs.playback.PlayerHolder
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.io.File
import java.util.concurrent.Executors

/** A song saved on this phone (or on its way). */
data class SavedSong(val track: Track, val state: Int, val bytes: Long, val percent: Float, val updatedAt: Long) {
    val done: Boolean get() = state == Download.STATE_COMPLETED
    val failed: Boolean get() = state == Download.STATE_FAILED
    val pending: Boolean get() = state == Download.STATE_QUEUED || state == Download.STATE_DOWNLOADING || state == Download.STATE_RESTARTING
}

/**
 * Offline downloads with Media3's download manager. Songs are stored in a private cache that is never trimmed
 * (only deleting a download frees space), keyed by song id so a download plays at any stream quality.
 */
class Downloads(private val app: SongsApp, private val graph: AppGraph) : OfflineIndex {
    private val db = StandaloneDatabaseProvider(app)
    val cache = SimpleCache(File(app.filesDir, "downloads"), NoOpCacheEvictor(), db)

    val manager: DownloadManager by lazy {
        DownloadManager(app, db, cache, OkHttpDataSource.Factory(graph.http), Executors.newFixedThreadPool(2)).apply {
            maxParallelDownloads = 2
            requirements = requirementsFor(graph.settings.current.wifiOnlyDownloads)
            addListener(object : DownloadManager.Listener {
                override fun onDownloadChanged(downloadManager: DownloadManager, download: Download, finalException: Exception?) = refresh()
                override fun onDownloadRemoved(downloadManager: DownloadManager, download: Download) = refresh()
                override fun onInitialized(downloadManager: DownloadManager) = refresh()
            })
        }
    }

    private val _songs = MutableStateFlow<Map<Long, SavedSong>>(emptyMap())
    /** Every saved or saving song by id. */
    val songs: StateFlow<Map<Long, SavedSong>> = _songs.asStateFlow()

    init {
        graph.scope.launch {
            manager.resumeDownloads()
            refresh()
            graph.settings.values.collect { manager.requirements = requirementsFor(it.wifiOnlyDownloads) }
        }
    }

    private fun requirementsFor(wifiOnly: Boolean) = Requirements(if (wifiOnly) Requirements.NETWORK_UNMETERED else Requirements.NETWORK)

    override fun isDownloaded(trackId: Long): Boolean = _songs.value[trackId]?.done == true

    fun refresh() {
        val out = HashMap<Long, SavedSong>()
        runCatching {
            manager.downloadIndex.getDownloads().use { c ->
                while (c.moveToNext()) {
                    val d = c.download
                    val t = runCatching { SongsJson.decodeFromString(Track.serializer(), String(d.request.data, Charsets.UTF_8)) }.getOrNull() ?: continue
                    out[t.id] = SavedSong(t, d.state, d.bytesDownloaded, d.percentDownloaded, d.updateTimeMs)
                }
            }
        }
        _songs.value = out
    }

    fun totalBytes(): Long = runCatching { cache.cacheSpace }.getOrDefault(0)

    fun download(tracks: List<Track>) {
        val q = graph.player.quality().let { if (it == "low") "normal" else it }
        var added = 0
        for (t in tracks) {
            if (_songs.value[t.id]?.let { it.done || it.pending } == true) continue
            val req = DownloadRequest.Builder(id(t.id), Uri.parse(graph.api.streamUrl(t.id, q)))
                .setCustomCacheKey(PlayerHolder.cacheKey(t.id))
                .setData(SongsJson.encodeToString(Track.serializer(), t).toByteArray(Charsets.UTF_8))
                .build()
            DownloadService.sendAddDownload(app, SongsDownloadService::class.java, req, false)
            added++
            // keep the cover for offline use
            graph.api.coverUrl(t.cover_id, 300)?.let { url ->
                app.imageLoader.enqueue(ImageRequest.Builder(app).data(url).memoryCachePolicy(CachePolicy.DISABLED).build())
            }
        }
        if (added > 0) graph.toast(if (added == 1) "Downloading" else "Downloading $added songs")
    }

    fun remove(trackIds: Collection<Long>) {
        for (id in trackIds) DownloadService.sendRemoveDownload(app, SongsDownloadService::class.java, id(id), false)
    }

    fun removeAll() = DownloadService.sendRemoveAllDownloads(app, SongsDownloadService::class.java, false)

    private fun id(trackId: Long) = "track-$trackId"
}

/** Runs downloads in the background with a progress notification. */
class SongsDownloadService : DownloadService(
    NOTIFICATION_ID, DEFAULT_FOREGROUND_NOTIFICATION_UPDATE_INTERVAL, SongsApp.CHANNEL_TRANSFERS, R.string.channel_transfers, 0,
) {
    private val helper by lazy { DownloadNotificationHelper(this, SongsApp.CHANNEL_TRANSFERS) }

    override fun getDownloadManager(): DownloadManager = graph.downloads.manager

    override fun getScheduler(): Scheduler? = null

    override fun getForegroundNotification(downloads: MutableList<Download>, notMetRequirements: Int): Notification {
        val msg = when {
            notMetRequirements and Requirements.NETWORK_UNMETERED != 0 -> "Waiting for Wi-Fi"
            notMetRequirements and Requirements.NETWORK != 0 -> "Waiting for a connection"
            else -> "Saving ${downloads.size} ${if (downloads.size == 1) "song" else "songs"} for offline"
        }
        return helper.buildProgressNotification(this, R.drawable.ic_stat_songs, null, msg, downloads, notMetRequirements)
    }

    companion object { const val NOTIFICATION_ID = 41 }
}
