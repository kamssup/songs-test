package com.abinaavk.songs

import com.abinaavk.songs.core.ApiException
import com.abinaavk.songs.core.Track
import com.abinaavk.songs.ui.SongListCache
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Keeps the phone's copy of the library whole, so the app opens and works with no connection: Home, Your Library's
 * playlists and every playlist's songs, Liked Songs, the list of all songs, and the lyrics of the songs on the phone
 * (downloaded or played lately) and the liked ones. Runs a little after start, when the connection comes back and
 * after library changes, at most every 20 minutes unless something changed; stops quietly when the connection drops.
 */
class OfflineCopy(private val graph: AppGraph) {
    private var job: Job? = null
    @Volatile private var lastRun = 0L
    @Volatile private var lastVersion = -1

    fun soon(ms: Long = 10_000) {
        job?.cancel()
        job = graph.scope.launch {
            delay(ms)
            runCatching { run() }
        }
    }

    private suspend fun run() {
        if (graph.user.value == null || !graph.online.value) return
        val v = graph.libraryVersion.value
        if (System.currentTimeMillis() - lastRun < 20 * 60_000 && v == lastVersion) return
        lastRun = System.currentTimeMillis()
        lastVersion = v
        val api = graph.api
        try {
            api.home()
            val playlists = api.playlists()
            for (p in playlists.take(MAX_PLAYLISTS)) if (p.id > 0) api.playlist(p.id)
            val liked = api.allLikes()
            // every song, A to Z, for All songs and the Library with no connection
            val all = ArrayList<Track>()
            var off = 0
            while (off < 50_000) {
                val page = api.tracks(offset = off, limit = 500, sort = "title", order = "asc")
                all.addAll(page.items)
                off += page.items.size
                if (page.items.isEmpty() || all.size >= page.total) break
            }
            if (all.isNotEmpty()) SongListCache.save(graph.app, all)
            // lyrics, kept once (they rarely change): songs on the phone first, then liked songs
            val known = (all + liked).associateBy { it.id }
            val onPhone = graph.downloads.songs.value.values.filter { it.done }.map { it.track.id } + graph.downloads.played.value.keys
            val wanted = (onPhone + liked.map { it.id }).distinct().mapNotNull { known[it] ?: graph.downloads.songs.value[it]?.track }
                .filter { it.has_lyrics }.take(MAX_LYRICS)
            val cache = api.cache
            for (t in wanted) {
                if (cache?.get("api/tracks/${t.id}/lyrics") != null) continue
                runCatching { api.lyrics(t.id) }.onFailure { if ((it as? ApiException)?.isNetwork == true) return }
            }
        } catch (e: ApiException) {
            if (e.isAuth) graph.sessionEnded()
            lastRun = 0      // try again next time the connection is there
        }
    }

    companion object {
        private const val MAX_PLAYLISTS = 100
        private const val MAX_LYRICS = 400
    }
}
