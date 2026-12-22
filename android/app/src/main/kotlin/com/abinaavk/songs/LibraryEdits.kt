package com.abinaavk.songs

import com.abinaavk.songs.core.ApiException
import com.abinaavk.songs.core.Outbox
import com.abinaavk.songs.core.Playlist
import com.abinaavk.songs.core.Track
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * Every change to the library made in the app goes through here, offline first: it is kept on the phone
 * ([Outbox], one per account), shows at once, and is sent to the server straight away when there is a connection, or
 * later when the connection is back (or good again). Nothing is lost when the connection is weak or gone.
 */
class LibraryEdits(private val graph: AppGraph) {
    @Volatile private var box: Outbox? = null
    private val _waiting = MutableStateFlow(0)
    /** Changes waiting for the server (shown in Settings > Data saving and offline). */
    val waiting: StateFlow<Int> = _waiting.asStateFlow()
    private var told = false
    private var retry: Job? = null

    /** The signed-in account's list (null when signed out). Each account keeps its own. */
    fun attach(userId: Long?) {
        val b = userId?.let { Outbox(graph.prefs, "outbox.$it") }
        box = b
        graph.api.outbox = b
        _waiting.value = b?.size ?: 0
        if (b != null && !b.isEmpty) syncSoon(2_000)
    }

    /** The API object changed (another server): it reads through the same list. */
    fun reattach() { graph.api.outbox = box }

    private fun change(f: (Outbox) -> Unit) {
        val b = box ?: return
        f(b)
        _waiting.value = b.size
        graph.libraryChanged()
        graph.scope.launch { sync() }
    }

    fun like(t: Track, liked: Boolean) = change { it.like(t, liked) }

    /** A new playlist with [tracks]; returns its id: the server's when it could be made at once, else one on this phone. */
    suspend fun createPlaylist(name: String, tracks: List<Track> = emptyList()): Long {
        val b = box ?: throw ApiException(401, "signed_out", "Sign in first.")
        val id = b.createPlaylist(name, tracks)
        _waiting.value = b.size
        graph.libraryChanged()
        sync()
        // made on the server already: open the real playlist
        return graph.api.outbox?.rewrite("api/playlists/$id")?.substringAfterLast('/')?.toLongOrNull() ?: id
    }

    fun rename(id: Long, name: String) = change { it.rename(id, name) }
    fun setPublic(id: Long, on: Boolean) = change { it.setPublic(id, on) }
    fun addTracks(id: Long, tracks: List<Track>) = change { it.addTracks(id, tracks) }
    fun removeEntry(id: Long, entry: String) = change { it.removeEntry(id, entry) }
    fun removeEntries(id: Long, entries: List<String>) = change { b -> entries.forEach { b.removeEntry(id, it) } }
    fun move(id: Long, entry: String, before: String?, after: String?) = change { it.move(id, entry, before, after) }
    fun delete(id: Long) = change { it.delete(id) }
    fun setSaved(p: Playlist, on: Boolean) = change { it.setSaved(p, on) }

    /** Sends what is waiting; says once when changes are kept for later, and when they reached the server. */
    suspend fun sync() {
        val b = box ?: return
        if (b.isEmpty) { _waiting.value = 0; return }
        val r = try { b.flush(graph.api) } catch (e: ApiException) { if (e.isAuth) graph.sessionEnded(); return }
        _waiting.value = r.waiting
        r.refused.distinct().forEach { graph.toast(it) }
        if (r.sent > 0 || r.refused.isNotEmpty()) {
            graph.libraryChanged()
            graph.downloads.likesChanged()
        }
        if (r.waiting > 0) {
            if (!told) { told = true; graph.toast("Saved on this phone. It syncs when the connection is back.") }
            syncSoon(30_000)
        } else {
            if (told && r.sent > 0) graph.toast("Changes made offline are synced")
            told = false
        }
    }

    /** Tries again in a while (and whenever the connection comes back, see [AppGraph]). */
    fun syncSoon(ms: Long = 1_500) {
        retry?.cancel()
        retry = graph.scope.launch { delay(ms); sync() }
    }
}
