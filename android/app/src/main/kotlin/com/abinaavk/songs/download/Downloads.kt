package com.abinaavk.songs.download

import android.app.Notification
import android.net.Uri
import androidx.media3.database.StandaloneDatabaseProvider
import androidx.media3.datasource.cache.ContentMetadata
import androidx.media3.datasource.cache.LeastRecentlyUsedCacheEvictor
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
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.drop
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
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

    /** Songs streamed lately, and the next songs in the queue saved ahead ([com.abinaavk.songs.playback.PlayerHolder]),
     *  kept on the phone up to 2 GB (the oldest go first, never more than a quarter of the free space), so a song
     *  played again starts at once with no data and plays with no connection. Downloads stay in [cache], never trimmed. */
    val streamCache = SimpleCache(File(app.filesDir, "played"), LeastRecentlyUsedCacheEvictor(playedLimit), db)

    /** How much the songs played lately may take on this phone (shown in Settings). */
    val playedLimit: Long get() = playedLimitFor()

    private fun playedLimitFor(): Long {
        val free = runCatching { app.filesDir.usableSpace }.getOrDefault(0L)
        return minOf(2048L * 1024 * 1024, maxOf(512L * 1024 * 1024, free / 4))
    }

    init {
        // 1.6 kept played songs in the cache folder, which Android may empty; they now live with the app's files.
        runCatching { File(app.cacheDir, "stream").takeIf { it.exists() }?.let { SimpleCache.delete(it, null); it.deleteRecursively() } }
    }

    private val _played = MutableStateFlow<Map<Long, String>>(emptyMap())
    /** Songs played whole lately and kept on the phone, by id, with the address they were kept under. They play
     *  with no connection, just like downloads. */
    val played: StateFlow<Map<Long, String>> = _played.asStateFlow()

    /** Looks through the played-songs store for songs kept whole. Cheap: it reads the store's index, not the files. */
    fun refreshPlayed() {
        graph.scope.launch(kotlinx.coroutines.Dispatchers.IO) {
            val out = HashMap<Long, Pair<Int, String>>()
            runCatching {
                for (key in streamCache.keys) {
                    val uri = key.removePrefix("stream:")
                    val m = PLAYED_RE.find(uri) ?: continue
                    val id = m.groupValues[1].toLongOrNull() ?: continue
                    val len = ContentMetadata.getContentLength(streamCache.getContentMetadata(key))
                    if (len <= 0 || streamCache.getCachedBytes(key, 0, len) < len) continue
                    val rank = qualityRank(Uri.parse(uri).getQueryParameter("quality"))
                    if ((out[id]?.first ?: -1) < rank) out[id] = rank to uri
                }
            }
            _played.value = out.mapValues { it.value.second }
        }
    }

    /** The address of a kept copy of this song to play from: any copy when there's no connection, otherwise one at
     *  least as good as [quality]. Null streams it from the server. */
    fun playedUri(trackId: Long, quality: String, online: Boolean, version: String? = null): String? {
        val uri = _played.value[trackId] ?: return null
        if (!online) return uri
        val u = Uri.parse(uri)
        if (version != null && u.getQueryParameter("v") != version) return null    // the song's file changed since
        return uri.takeIf { qualityRank(u.getQueryParameter("quality")) >= qualityRank(quality) }
    }

    /** A download that finished; only those play from the downloads store. */
    fun isFullyDownloaded(trackId: Long): Boolean = _songs.value[trackId]?.done == true

    /**
     * Downloads belong to the account that made them. When someone else signs in on this phone, the last account's
     * downloads (which can include songs only that account may hear) are removed; the same account signing back in
     * keeps them. Returns true when another account's downloads were removed.
     */
    fun claimFor(userId: Long, trusted: Boolean = false): Claim {
        val owner = graph.prefs.get(KEY_OWNER)?.toLongOrNull()
        if (owner == userId) return Claim.SAME
        // No owner recorded: downloads from before 1.7. They go to this account only when it is the one that was
        // signed in when the update first started ([trusted]); otherwise nobody can say whose they are.
        // The list in memory may not have loaded yet on a cold start, so ask the stored downloads themselves.
        // When they can't be read, whose they are stays unknown: this account doesn't take them, nothing starts,
        // and a later start doesn't count as trusted until a check could read them.
        val trust = trusted && graph.prefs.get(KEY_UNVERIFIED) == null
        val stored = if (owner == null && !trust) storedCount() else null
        if (owner == null && !trust && stored == null) {
            graph.prefs.put(KEY_UNVERIFIED, "1")
            return Claim.UNKNOWN
        }
        graph.prefs.put(KEY_UNVERIFIED, null)
        graph.prefs.put(KEY_OWNER, userId.toString())
        if (owner == null && (trust || stored == 0)) return Claim.SAME
        if (_songs.value.isEmpty()) refresh()
        generation++
        _auto.value = emptySet()
        graph.prefs.put(KEY_AUTO, null)
        graph.prefs.put(KEY_AUTO_PAUSED, null)   // the last account's automatic downloads never start for this one
        val had = _songs.value.isNotEmpty()
        if (had) removeAll()
        forgetPlayed()
        return if (had) Claim.OTHER_REMOVED else Claim.OTHER
    }

    /** What [claimFor] found: the same account, another account's downloads (removed, or there were none), or
     *  UNKNOWN when the stored downloads couldn't be read yet (ask again later). */
    enum class Claim { SAME, OTHER, OTHER_REMOVED, UNKNOWN }

    /** On sign-out: nothing downloads by itself until someone signs in again. The downloads stay for that account. */
    fun signedOut() {
        generation++
        _auto.value = emptySet()
        graph.prefs.put(KEY_AUTO_PAUSED, graph.prefs.get(KEY_AUTO))
        graph.prefs.put(KEY_AUTO, null)
        forgetPlayed()
    }

    /** The same account signed back in: its automatic downloads carry on. */
    fun resumeAuto() {
        val paused = graph.prefs.get(KEY_AUTO_PAUSED) ?: return
        graph.prefs.put(KEY_AUTO_PAUSED, null)
        if (_auto.value.isNotEmpty()) return
        _auto.value = paused.split(',').filter { it.isNotBlank() }.toSet()
        graph.prefs.put(KEY_AUTO, paused)
    }

    /** Forgets the songs kept from playing (on sign-out: they belong to that account). */
    fun forgetPlayed() {
        _played.value = emptyMap()
        graph.scope.launch(kotlinx.coroutines.Dispatchers.IO) {
            runCatching { for (key in streamCache.keys.toList()) streamCache.removeResource(key) }
        }
    }

    /** Whether the song plays without a connection: downloaded, or played whole lately. */
    fun onPhone(trackId: Long): Boolean = isDownloaded(trackId)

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

    /** Newer song details than the ones saved with each download (a song renamed on the server, say). */
    private var fresh: Map<Long, Track> = runCatching {
        graph.prefs.get(KEY_FRESH)?.let { SongsJson.decodeFromString(MapSerializer(Long.serializer(), Track.serializer()), it) }
    }.getOrNull() ?: emptyMap()
    private var namesChecked = false

    init {
        graph.scope.launch {
            manager.resumeDownloads()
            refresh()
            delay(4000)
            refreshDetails()
            syncAuto()
        }
        // New songs in an auto-downloaded playlist download soon after the library changes.
        graph.scope.launch {
            graph.libraryVersion.drop(1).collectLatest { delay(3000); syncAuto() }
        }
        graph.scope.launch {
            graph.settings.values.collect { manager.requirements = requirementsFor(it.wifiOnlyDownloads) }
        }
    }

    /**
     * Fetches the current title, artist and cover of every downloaded song, once per app run. A download keeps the
     * details it had when it was saved, so a song tidied up later (a raw file name turned into a clean title)
     * would otherwise keep its old name here.
     */
    fun refreshDetails(force: Boolean = false) {
        if ((namesChecked && !force) || !graph.online.value || graph.user.value == null) return
        namesChecked = true
        val ids = _songs.value.keys.toList()
        if (ids.isEmpty()) return
        graph.scope.launch {
            val out = HashMap(fresh)
            // one request per 500 songs (1.6 asked once per song, at every start)
            runCatching { graph.api.tracksByIds(ids) }.getOrNull()?.forEach { out[it.id] = it }
            out.keys.retainAll(ids.toSet())
            fresh = out
            graph.prefs.put(KEY_FRESH, SongsJson.encodeToString(MapSerializer(Long.serializer(), Track.serializer()), out))
            refresh()
        }
    }

    private fun requirementsFor(wifiOnly: Boolean) = Requirements(if (wifiOnly) Requirements.NETWORK_UNMETERED else Requirements.NETWORK)

    /** Playable with no connection: downloaded, or played whole lately and still kept. */
    override fun isDownloaded(trackId: Long): Boolean = _songs.value[trackId]?.done == true || trackId in _played.value

    /** The phone has a working internet connection (Android checked it), and offline mode is off: songs can stream even
     *  when the Songs server is slow to answer the player's commands. */
    override fun canStream(): Boolean {
        if (graph.settings.current.offlineMode) return false
        val cm = app.getSystemService(android.net.ConnectivityManager::class.java) ?: return false
        val caps = runCatching { cm.getNetworkCapabilities(cm.activeNetwork) }.getOrNull() ?: return false
        return caps.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_VALIDATED)
    }

    /** How many downloads the phone has stored, read from the downloads store (not the list in memory); null when it can't be read. */
    private fun storedCount(): Int? = runCatching { manager.downloadIndex.getDownloads().use { it.count } }.getOrNull()

    fun refresh() {
        val out = HashMap<Long, SavedSong>()
        runCatching {
            manager.downloadIndex.getDownloads().use { c ->
                while (c.moveToNext()) {
                    val d = c.download
                    val t = runCatching { SongsJson.decodeFromString(Track.serializer(), String(d.request.data, Charsets.UTF_8)) }.getOrNull() ?: continue
                    out[t.id] = SavedSong(fresh[t.id]?.let { f -> f.copy(entry_id = null) } ?: t, d.state, d.bytesDownloaded, d.percentDownloaded, d.updateTimeMs)
                }
            }
        }
        _songs.value = out
    }

    fun totalBytes(): Long = runCatching { cache.cacheSpace }.getOrDefault(0)
    fun playedBytes(): Long = runCatching { streamCache.cacheSpace }.getOrDefault(0)

    // ------------------------------------------------------------------ auto-download
    private val _auto = MutableStateFlow(graph.prefs.get(KEY_AUTO)?.split(',')?.filter { it.isNotBlank() }?.toSet() ?: emptySet())
    /** Playlists that download their songs by themselves: "liked" or "playlist:<id>". */
    val auto: StateFlow<Set<String>> = _auto.asStateFlow()

    /** Turns auto-download on or off for a playlist ([key] is "liked" or "playlist:<id>"). On downloads its songs now. */
    fun setAuto(key: String, on: Boolean, tracks: List<Track> = emptyList()) {
        val next = if (on) _auto.value + key else _auto.value - key
        _auto.value = next
        graph.prefs.put(KEY_AUTO, next.joinToString(","))
        if (on) { if (tracks.isNotEmpty()) download(tracks) else syncAuto() }
    }

    fun likesChanged() { if ("liked" in _auto.value) graph.scope.launch { delay(1500); syncAuto() } }

    /** Downloads songs that were added to auto-download playlists since they were last checked. */
    fun syncAuto() {
        val keys = _auto.value
        val who = graph.user.value?.id
        if (keys.isEmpty() || !graph.online.value || who == null) return
        val gen = generation
        graph.scope.launch {
            val want = LinkedHashMap<Long, Track>()
            for (k in keys) {
                val list = runCatching {
                    when {
                        k == "liked" -> graph.api.allLikes()
                        k.startsWith("playlist:") -> graph.api.playlist(k.removePrefix("playlist:").toLong()).tracks
                        else -> emptyList()
                    }
                }.getOrNull() ?: continue
                // turned off meanwhile: not this list's songs
                if (k in _auto.value) for (t in list) want[t.id] = t
            }
            // cleared, signed out or another account signed in while the lists loaded: start nothing
            if (gen != generation || graph.user.value?.id != who || _auto.value.isEmpty()) return@launch
            val missing = want.values.filter { t -> _songs.value[t.id]?.let { it.done || it.pending } != true }
            if (missing.isNotEmpty()) download(missing, quiet = true)
        }
    }

    fun download(tracks: List<Track>, quiet: Boolean = false) {
        val q = graph.settings.current.let { if (it.dataSaver) "normal" else it.downloadQuality }
        var added = 0
        for (t in tracks) {
            if (_songs.value[t.id]?.let { it.done || it.pending } == true) continue
            // the small Opus copies when the server has them: a third of the space of a 320 kbps MP3
            val req = DownloadRequest.Builder(id(t.id), Uri.parse(graph.api.streamUrl(t.id, q, graph.player.format(), t.audio_v)))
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
        if (added > 0 && !quiet) graph.toast(if (added == 1) "Downloading" else "Downloading $added songs")
    }

    fun remove(trackIds: Collection<Long>) {
        for (id in trackIds) DownloadService.sendRemoveDownload(app, SongsDownloadService::class.java, id(id), false)
    }

    /** Removes every download and turns automatic downloads off, so the songs don't come back by themselves. */
    fun removeAll() {
        generation++
        _auto.value = emptySet()
        graph.prefs.put(KEY_AUTO, null)
        DownloadService.sendRemoveAllDownloads(app, SongsDownloadService::class.java, false)
    }

    private fun id(trackId: Long) = "track-$trackId"

    /** Raised by Remove all, sign-out and a new account: lists still loading for automatic downloads are then dropped. */
    @Volatile private var generation = 0

    companion object {
        private const val KEY_FRESH = "downloads.fresh"
        private const val KEY_AUTO = "downloads.auto"
        private const val KEY_AUTO_PAUSED = "downloads.autoPaused"
        private const val KEY_OWNER = "downloads.owner"
        private const val KEY_UNVERIFIED = "downloads.ownerUnverified"
        private val PLAYED_RE = Regex("/api/tracks/(\\d+)/stream")
        private fun qualityRank(q: String?) = when (q) { "low" -> 0; "normal" -> 1; "high", null -> 2; "original" -> 3; else -> 1 }
    }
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
