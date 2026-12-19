package com.abinaavk.songs.ui

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.DownloadDone
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.FavoriteBorder
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.LibraryMusic
import androidx.compose.material.icons.rounded.RemoveCircleOutline
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.abinaavk.songs.core.ApiException
import com.abinaavk.songs.core.Fmt
import com.abinaavk.songs.core.HomeCard
import com.abinaavk.songs.core.PlayContext
import com.abinaavk.songs.core.Track
import com.abinaavk.songs.graph
import kotlinx.coroutines.launch

private val LIB_TABS = listOf("playlists" to "Playlists", "albums" to "Albums", "artists" to "Artists", "songs" to "Songs")

@Composable
fun LibraryScreen(initialTab: String?) {
    val app = LocalApp.current
    val online by app.graph.online.collectAsState()
    var tab by rememberSaveable { mutableStateOf(initialTab?.takeIf { t -> LIB_TABS.any { it.first == t } } ?: if (online) "playlists" else "songs") }
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for ((k, label) in LIB_TABS) Pill(label, tab == k) { tab = k }
        }
        when (tab) {
            "playlists" -> PlaylistsTab()
            "albums" -> {
                val l = rememberLoad("albums") { app.graph.api.albums(limit = 500, sort = "title").items }
                LoadBox(l) { list ->
                    if (list.isEmpty()) EmptyState(Icons.Rounded.LibraryMusic, "No albums yet", "Albums show up here once songs are added.")
                    else LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(vertical = 4.dp)) {
                        items(list, key = { it.id }) { a ->
                            ListRow(a.title, listOfNotNull("Album", a.album_artist?.ifBlank { null } ?: a.artist?.name).joinToString(" • "), onClick = { app.go("album/${a.id}") }) {
                                Cover(a.cover_id, a.id.toString(), it, size = 150, corner = 4.dp, label = a.title)
                            }
                        }
                    }
                }
            }
            "artists" -> {
                val l = rememberLoad("artists") { app.graph.api.artists(limit = 500).items }
                LoadBox(l) { list ->
                    if (list.isEmpty()) EmptyState(Icons.Rounded.LibraryMusic, "No artists yet", "Artists show up here once songs are added.")
                    else LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(vertical = 4.dp)) {
                        items(list, key = { it.id }) { a ->
                            ListRow(a.name, "Artist", onClick = { app.go("artist/${a.id}") }) {
                                Cover(a.image_id, "artist${a.id}", it, size = 150, corner = 100.dp, label = a.name)
                            }
                        }
                    }
                }
            }
            else -> if (online) AllSongsList(header = null) else OfflineSongs()
        }
    }
    if (app.newPlaylist) NewPlaylistDialog(onDone = { app.newPlaylist = false })
}

@Composable
private fun PlaylistsTab() {
    val app = LocalApp.current
    val e = LocalEcho.current
    val saved by app.graph.downloads.songs.collectAsState()
    val downloaded = remember(saved) { saved.values.count { it.done } }
    val l = rememberLoad("playlists") { app.graph.api.playlists() }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(vertical = 4.dp)) {
        item(key = "liked") {
            ListRow("Liked Songs", "Playlist", onClick = { app.go("liked") }) {
                IconTile(Icons.Rounded.Favorite, listOf(Color(0xFF5B3FD9), Color(0xFFB7A6F5)), it, corner = 4.dp)
            }
        }
        item(key = "all") {
            ListRow("All songs", "Every song on Songs", onClick = { app.go("songs") }) {
                IconTile(Icons.Rounded.LibraryMusic, listOf(e.accent, e.mustard), it, corner = 4.dp)
            }
        }
        item(key = "downloads") {
            ListRow("Downloaded", Fmt.count(downloaded, "song") + " on this phone", onClick = { app.tab("downloads") }) {
                IconTile(Icons.Rounded.DownloadDone, listOf(e.teal, Color(0xFF6FB7A8)), it, corner = 4.dp)
            }
        }
        items(l.value.orEmpty(), key = { it.id }) { p ->
            ListRow(p.name, listOfNotNull(if (p.is_smart) "Smart playlist" else "Playlist", p.owner_name?.takeIf { !p.mine }, Fmt.count(p.track_count, "song")).joinToString(" • "),
                onClick = { app.go("playlist/${p.id}") }) {
                Cover(p.cover_id, "pl${p.id}", it, size = 150, corner = 4.dp, label = p.name)
            }
        }
        (l.state as? Load.Err)?.let { err -> item { ErrorState(err.message, err.offline, l.reload) } }
    }
}

@Composable
fun NewPlaylistDialog(onDone: () -> Unit) {
    val app = LocalApp.current
    var name by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDone,
        title = { Text("New playlist") },
        text = { OutlinedTextField(name, { name = it.take(100) }, label = { Text("Name") }, singleLine = true) },
        confirmButton = {
            TextButton(enabled = name.isNotBlank(), onClick = {
                val n = name.trim(); onDone()
                app.graph.scope.launch {
                    try { val p = app.graph.api.createPlaylist(n); app.graph.libraryChanged(); app.go("playlist/${p.id}") }
                    catch (e: ApiException) { app.graph.toast(e.message) }
                }
            }) { Text("Create") }
        },
        dismissButton = { TextButton(onClick = onDone) { Text("Cancel") } },
    )
}

// ---------------------------------------------------------------------- all songs
/** Pages through /api/tracks A to Z, loading more near the end of the list. */
class PagedSongs(private val load: suspend (offset: Int) -> com.abinaavk.songs.core.Paged<Track>) {
    val items = mutableStateListOf<Track>()
    var total by mutableStateOf(-1)
    var error by mutableStateOf<ApiException?>(null)
    var loading by mutableStateOf(false)

    suspend fun more() {
        if (loading || (total >= 0 && items.size >= total)) return
        loading = true
        try {
            val p = load(items.size)
            total = p.total
            items.addAll(p.items)
            if (p.items.isEmpty()) total = items.size
            error = null
        } catch (e: ApiException) { error = e } finally { loading = false }
    }
}

/** Every song, A to Z. Offline, songs that aren't downloaded are grayed out (they can't play without a connection). */
@Composable
fun AllSongsList(header: (@Composable () -> Unit)?, state: LazyListState = rememberLazyListState()) {
    val app = LocalApp.current
    val e = LocalEcho.current
    val saved by app.graph.downloads.songs.collectAsState()
    val version by app.graph.libraryVersion.collectAsState()
    val paged = remember(version) { PagedSongs { app.graph.api.tracks(offset = it, limit = 200, sort = "title", order = "asc") } }
    LaunchedEffect(paged) { paged.more() }
    // Remember the list so Library can show every song (grayed where not downloaded) when offline.
    LaunchedEffect(paged.items.size, paged.total) {
        if (paged.total >= 0 && paged.items.size >= paged.total) SongListCache.save(app.graph.app, paged.items.toList())
    }
    val nearEnd by remember { derivedStateOf { (state.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0) > paged.items.size - 30 } }
    LaunchedEffect(nearEnd, paged.items.size) { if (nearEnd) paged.more() }
    LazyColumn(Modifier.fillMaxSize(), state = state, contentPadding = PaddingValues(bottom = 24.dp)) {
        if (header != null) item { header() }
        itemsIndexed(paged.items, key = { i, t -> "$i-${t.id}" }) { i, t ->
            TrackRow(t, onClick = { app.sync?.playContext(PlayContext("library", "all", "All songs"), i, paged.items) })
        }
        if (paged.total == 0) item { EmptyState(Icons.Rounded.LibraryMusic, "No songs yet", "Published songs will show up here.") }
        paged.error?.let { err -> item { ErrorState(err.message, err.isNetwork, { app.graph.scope.launch { paged.more() } }) } }
        if (paged.loading) item { LinearProgressIndicator(Modifier.fillMaxWidth().padding(16.dp)) }
    }
}

/** Offline: every song the phone last saw, A to Z, with the ones not downloaded grayed out (they can't play). */
@Composable
fun OfflineSongs() {
    val app = LocalApp.current
    val e = LocalEcho.current
    val saved by app.graph.downloads.songs.collectAsState()
    val downloaded = saved.values.filter { it.done }.map { it.track }
    val cached = remember { SongListCache.load(app.graph.app) }
    val all = (cached + downloaded.filter { d -> cached.none { it.id == d.id } }).sortedBy { it.title.lowercase() }
    val playable = all.filter { saved[it.id]?.done == true }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 24.dp)) {
        item {
            Text(
                when {
                    playable.isEmpty() -> "You're offline. Songs you download play without a connection."
                    all.size > playable.size -> "You're offline. ${Fmt.count(playable.size, "downloaded song")} can play; the grayed-out ones need a connection."
                    else -> "You're offline. These ${Fmt.count(playable.size, "downloaded song")} play without a connection."
                },
                style = MaterialTheme.typography.bodySmall, color = e.muted, modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
            )
        }
        itemsIndexed(all, key = { _, t -> t.id }) { _, t ->
            TrackRow(t, onClick = { app.sync?.playTracks(playable, maxOf(0, playable.indexOfFirst { it.id == t.id })) })
        }
    }
}

/** The last full list of songs, kept on the phone for the offline Library. */
object SongListCache {
    private fun file(ctx: android.content.Context) = java.io.File(ctx.filesDir, "all-songs.json")
    private val ser = kotlinx.serialization.builtins.ListSerializer(Track.serializer())

    fun save(ctx: android.content.Context, list: List<Track>) {
        runCatching { file(ctx).writeText(com.abinaavk.songs.core.SongsJson.encodeToString(ser, list)) }
    }

    fun load(ctx: android.content.Context): List<Track> =
        runCatching { com.abinaavk.songs.core.SongsJson.decodeFromString(ser, file(ctx).readText()) }.getOrDefault(emptyList())
}

// ---------------------------------------------------------------------- downloads
@Composable
fun DownloadsScreen() {
    val app = LocalApp.current
    val e = LocalEcho.current
    val saved by app.graph.downloads.songs.collectAsState()
    val done = saved.values.filter { it.done }.sortedByDescending { it.updatedAt }
    val pending = saved.values.filter { it.pending }
    val failed = saved.values.filter { it.failed }
    val tracks = done.map { it.track }
    var confirmAll by remember { mutableStateOf(false) }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 24.dp)) {
        item {
            Column(Modifier.padding(horizontal = 16.dp, vertical = 4.dp)) {
                Text(
                    if (done.isEmpty()) "Download songs, albums or playlists to play them without a connection."
                    else "${Fmt.count(done.size, "song")} on this phone · ${Fmt.bytes(done.sumOf { it.bytes })}",
                    style = MaterialTheme.typography.bodyMedium, color = e.muted,
                )
            }
            if (done.isNotEmpty()) PlayShuffle(
                onPlay = { app.sync?.playTracks(tracks, 0) },
                onShuffle = { app.sync?.shuffleTracks(tracks) },
                extra = { IconButton(onClick = { confirmAll = true }) { Icon(Icons.Rounded.Delete, "Remove all downloads", tint = e.muted) } },
            )
        }
        if (pending.isNotEmpty()) {
            item { SectionTitle("Downloading", small = "${pending.size}") }
            items(pending, key = { "p" + it.track.id }) { s ->
                Column {
                    TrackRow(s.track, onClick = {}, trailing = {
                        IconButton(onClick = { app.graph.downloads.remove(listOf(s.track.id)) }) { Icon(Icons.Rounded.RemoveCircleOutline, "Cancel") }
                    })
                    if (s.percent > 0) LinearProgressIndicator(progress = { s.percent / 100f }, modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp))
                }
            }
        }
        if (failed.isNotEmpty()) {
            item { SectionTitle("Didn't download", small = "${failed.size}") }
            items(failed, key = { "f" + it.track.id }) { s ->
                TrackRow(s.track, onClick = {}, subtitle = "Couldn't download. Tap to try again.", trailing = {
                    IconButton(onClick = { app.graph.downloads.remove(listOf(s.track.id)); app.graph.downloads.download(listOf(s.track)) }) { Icon(Icons.Rounded.Download, "Try again") }
                })
            }
        }
        if (done.isNotEmpty()) item { SectionTitle("On this phone") }
        itemsIndexed(tracks, key = { _, t -> "d" + t.id }) { i, t -> TrackRow(t, onClick = { app.sync?.playTracks(tracks, i) }) }
        if (saved.isEmpty()) item { EmptyState(Icons.Rounded.Download, "Nothing downloaded yet", "Open a song's menu, or an album or playlist, and pick Download.") }
    }
    if (confirmAll) AlertDialog(
        onDismissRequest = { confirmAll = false },
        title = { Text("Remove all downloads?") },
        text = { Text("The ${Fmt.count(done.size, "song")} on this phone will need a connection to play again.") },
        confirmButton = { TextButton(onClick = { confirmAll = false; app.graph.downloads.removeAll() }) { Text("Remove all") } },
        dismissButton = { TextButton(onClick = { confirmAll = false }) { Text("Cancel") } },
    )
}

// ---------------------------------------------------------------------- collection pages
@Composable
fun CollectionHeader(
    title: String,
    subtitle: String,
    tracks: List<Track>,
    onPlay: () -> Unit,
    onShuffle: () -> Unit,
    cover: @Composable (Modifier) -> Unit,
    kicker: String? = null,
    actions: (@Composable () -> Unit)? = null,
    tint: Color? = null,
    coverId: Long? = null,
) {
    val app = LocalApp.current
    val e = LocalEcho.current
    val savedState = app.graph.downloads.songs.collectAsState()
    val allSaved by remember(tracks) { derivedStateOf { tracks.isNotEmpty() && tracks.all { savedState.value[it.id]?.done == true } } }
    val base = rememberCoverColor(coverId, tint ?: hashColor(title))
    Column(Modifier.fillMaxWidth().background(Brush.verticalGradient(listOf(lerp(base, e.bg, 0.35f), e.bg)))) {
        Box(Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 16.dp), contentAlignment = Alignment.Center) {
            cover(Modifier.size(220.dp).shadow(18.dp, RoundedCornerShape(6.dp)))
        }
        Column(Modifier.padding(horizontal = 16.dp)) {
            Text(title, style = MaterialTheme.typography.headlineMedium, color = e.text, maxLines = 3, overflow = TextOverflow.Ellipsis)
            Spacer(Modifier.height(4.dp))
            Text(listOfNotNull(kicker, subtitle.ifBlank { null }).joinToString(" • "), style = MaterialTheme.typography.bodySmall, color = e.muted,
                maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        if (tracks.isNotEmpty()) PlayShuffle(onPlay, onShuffle, extra = {
            IconButton(onClick = {
                if (allSaved) app.graph.downloads.remove(tracks.map { it.id }) else app.graph.downloads.download(tracks)
            }) {
                Icon(if (allSaved) Icons.Rounded.DownloadDone else Icons.Rounded.Download, if (allSaved) "Remove downloads" else "Download all",
                    tint = if (allSaved) e.accent else e.muted, modifier = Modifier.size(28.dp))
            }
            actions?.invoke()
        })
    }
}

private fun summary(tracks: List<Track>, extra: String? = null): String =
    listOfNotNull(extra, Fmt.count(tracks.size, "song"), Fmt.longDuration(tracks.sumOf { it.duration_ms }).takeIf { tracks.isNotEmpty() }).joinToString(" · ")

@Composable
fun AlbumScreen(id: Long) {
    val app = LocalApp.current
    val l = rememberLoad("album", id) { app.graph.api.album(id) }
    LoadBox(l) { d ->
        val tracks = d.tracks
        val ctx = PlayContext("album", id.toString(), d.album.title)
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 24.dp)) {
            item {
                CollectionHeader(d.album.title, summary(tracks, listOfNotNull(d.album.album_artist?.ifBlank { null } ?: d.album.artist?.name, d.album.year?.toString()).joinToString(" · ").ifBlank { null }),
                    tracks, { app.sync?.playContext(ctx, 0, tracks) }, { app.sync?.shuffleContext(ctx, tracks) },
                    { Cover(d.album.cover_id, id.toString(), it, size = 600, corner = 6.dp, label = d.album.title) }, kicker = "Album", coverId = d.album.cover_id)
            }
            val multiDisc = d.discs.size > 1
            var i = 0
            for (disc in d.discs) {
                if (multiDisc) item(key = "disc${disc.disc_no}") { SectionTitle("Disc ${disc.disc_no}") }
                for (t in disc.tracks) {
                    val index = i++
                    item(key = "t$index-${t.id}") { TrackRow(t, onClick = { app.sync?.playContext(ctx, index, tracks) }, number = t.track_no ?: (index + 1), showCover = false) }
                }
            }
        }
    }
}

@Composable
fun ArtistScreen(id: Long) {
    val app = LocalApp.current
    val l = rememberLoad("artist", id) { app.graph.api.artist(id) }
    LoadBox(l) { d ->
        val ctx = PlayContext("artist", id.toString(), d.artist.name)
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 24.dp)) {
            item {
                CollectionHeader(d.artist.name, Fmt.count(d.artist.track_count, "song"), d.top_tracks,
                    { app.sync?.playContext(ctx, 0, d.top_tracks) }, { app.sync?.shuffleContext(ctx, d.top_tracks) },
                    { Cover(d.artist.image_id, "artist$id", it, size = 600, corner = 200.dp, label = d.artist.name) }, kicker = "Artist", coverId = d.artist.image_id)
                if (!d.artist.bio.isNullOrBlank()) Text(d.artist.bio.orEmpty(), style = MaterialTheme.typography.bodyMedium, color = LocalEcho.current.muted, modifier = Modifier.padding(horizontal = 16.dp))
            }
            if (d.top_tracks.isNotEmpty()) item { SectionTitle("Popular") }
            itemsIndexed(d.top_tracks, key = { i, t -> "t$i-${t.id}" }) { i, t -> TrackRow(t, onClick = { app.sync?.playContext(ctx, i, d.top_tracks) }) }
            if (d.albums.isNotEmpty()) item {
                SectionTitle("Albums")
                androidx.compose.foundation.lazy.LazyRow(contentPadding = PaddingValues(horizontal = 10.dp)) { items(d.albums, key = { it.id }) { AlbumCard(it) } }
            }
            if (d.appears_on.isNotEmpty()) item {
                SectionTitle("Appears on")
                androidx.compose.foundation.lazy.LazyRow(contentPadding = PaddingValues(horizontal = 10.dp)) { items(d.appears_on, key = { it.id }) { AlbumCard(it) } }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun PlaylistScreen(id: Long) {
    val app = LocalApp.current
    val l = rememberLoad("playlist", id) { app.graph.api.playlist(id) }
    var renaming by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf(false) }
    LoadBox(l) { d ->
        val p = d.playlist
        val tracks = d.tracks
        val ctx = PlayContext("playlist", id.toString(), p.name)
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 24.dp)) {
            item {
                CollectionHeader(p.name, summary(tracks, p.owner_name?.takeIf { !p.mine }), tracks,
                    { app.sync?.playContext(ctx, 0, tracks) }, { app.sync?.shuffleContext(ctx, tracks) },
                    { MosaicCover(tracks.mapNotNull { it.cover_id }.distinct().take(4).let { c -> if (p.cover_id != null) listOf(p.cover_id!!) else c }, "pl$id", it, corner = 6.dp, label = p.name) },
                    kicker = if (p.is_smart) "Smart playlist" else "Playlist",
                    actions = {
                        if (p.mine) {
                            IconButton(onClick = { renaming = true }) { Icon(Icons.Rounded.Edit, "Rename playlist") }
                            IconButton(onClick = { deleting = true }) { Icon(Icons.Rounded.Delete, "Delete playlist") }
                        }
                    })
                if (!p.description.isNullOrBlank()) Text(p.description.orEmpty(), style = MaterialTheme.typography.bodyMedium, color = LocalEcho.current.muted, modifier = Modifier.padding(horizontal = 16.dp))
            }
            if (tracks.isEmpty()) item { EmptyState(Icons.Rounded.LibraryMusic, "This playlist is empty", "Add songs from any song's menu.") }
            itemsIndexed(tracks, key = { i, t -> "e${t.entry_id ?: i}" }) { i, t ->
                val extras = if (p.mine && !p.is_smart && t.entry_id != null) listOf(MenuExtra("Remove from this playlist", Icons.Rounded.RemoveCircleOutline) {
                    app.graph.scope.launch {
                        try { app.graph.api.removeFromPlaylist(id, t.entry_id!!); app.graph.libraryChanged() } catch (e: ApiException) { app.graph.toast(e.message) }
                    }
                }) else emptyList()
                TrackRow(t, onClick = { app.sync?.playContext(ctx, i, tracks) }, trailing = {
                    IconButton(onClick = { app.trackMenu(t, extras) }) { Icon(Icons.Rounded.MoreVert, "More for ${t.title}") }
                })
            }
        }
        if (renaming) {
            var name by remember { mutableStateOf(p.name) }
            AlertDialog(
                onDismissRequest = { renaming = false },
                title = { Text("Rename playlist") },
                text = { OutlinedTextField(name, { name = it.take(100) }, singleLine = true) },
                confirmButton = { TextButton(enabled = name.isNotBlank(), onClick = {
                    renaming = false
                    app.graph.scope.launch { try { app.graph.api.renamePlaylist(id, name.trim(), null); app.graph.libraryChanged() } catch (e: ApiException) { app.graph.toast(e.message) } }
                }) { Text("Save") } },
                dismissButton = { TextButton(onClick = { renaming = false }) { Text("Cancel") } },
            )
        }
        if (deleting) AlertDialog(
            onDismissRequest = { deleting = false },
            title = { Text("Delete ${p.name}?") },
            text = { Text("The playlist is deleted for good. The songs stay in the library.") },
            confirmButton = { TextButton(onClick = {
                deleting = false
                app.graph.scope.launch {
                    try { app.graph.api.deletePlaylist(id); app.graph.libraryChanged(); app.nav.popBackStack() } catch (e: ApiException) { app.graph.toast(e.message) }
                }
            }) { Text("Delete") } },
            dismissButton = { TextButton(onClick = { deleting = false }) { Text("Cancel") } },
        )
    }
}

@Composable
fun LikedScreen() {
    val app = LocalApp.current
    val l = rememberLoad("liked") { app.graph.api.likes().items }
    val e = LocalEcho.current
    LoadBox(l) { tracks ->
        val ctx = PlayContext("likes", "liked", "Liked Songs")
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 24.dp)) {
            item {
                CollectionHeader("Liked Songs", summary(tracks), tracks, { app.sync?.playContext(ctx, 0, tracks) }, { app.sync?.shuffleContext(ctx, tracks) },
                    { IconTile(Icons.Rounded.Favorite, listOf(Color(0xFF5B3FD9), Color(0xFFB7A6F5)), it, corner = 6.dp) }, kicker = "Playlist", tint = Color(0xFF5B3FD9))
            }
            if (tracks.isEmpty()) item { EmptyState(Icons.Rounded.FavoriteBorder, "No liked songs yet", "Tap the heart on any song to save it here.") }
            itemsIndexed(tracks, key = { i, t -> "l$i-${t.id}" }) { i, t -> TrackRow(t, onClick = { app.sync?.playContext(ctx, i, tracks) }) }
        }
    }
}

@Composable
fun AllSongsScreen() {
    val app = LocalApp.current
    val e = LocalEcho.current
    val online by app.graph.online.collectAsState()
    if (!online) { OfflineSongs(); return }
    val ctx = PlayContext("library", "all", "All songs")
    AllSongsList(header = {
        CollectionHeader("All songs", "Every song, A to Z", emptyList(), {}, {},
            { IconTile(Icons.Rounded.LibraryMusic, listOf(e.accent, e.mustard), it, corner = 6.dp) }, kicker = "Library", tint = e.accent)
        PlayShuffle({ app.sync?.playContext(ctx, 0) }, { app.sync?.shuffleContext(ctx) })
    })
}

@Composable
fun GenreScreen(name: String) {
    val app = LocalApp.current
    val l = rememberLoad("genre", name) { app.graph.api.genre(name) }
    LoadBox(l) { d ->
        val ctx = PlayContext("genre", name, d.name.ifBlank { name })
        val tracks = d.items
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 24.dp)) {
            item {
                CollectionHeader(d.name.ifBlank { name }, summary(tracks), tracks, { app.sync?.playContext(ctx, 0, tracks) }, { app.sync?.shuffleContext(ctx, tracks) },
                    { IconTile(Icons.Rounded.LibraryMusic, listOf(parseColor(d.color) ?: hashColor(name), lerp(parseColor(d.color) ?: hashColor(name), Color.Black, 0.4f)), it, corner = 6.dp) }, kicker = "Genre", tint = parseColor(d.color) ?: hashColor(name))
            }
            itemsIndexed(tracks, key = { i, t -> "g$i-${t.id}" }) { i, t -> TrackRow(t, onClick = { app.sync?.playContext(ctx, i, tracks) }) }
        }
    }
}

@Composable
fun MixScreen(id: String) {
    val app = LocalApp.current
    val l = rememberLoad("mix", id) { app.graph.api.mix(id) }
    val title = id.substringAfter(':').let { if (id.startsWith("decade:")) "${it}s Mix" else "$it Mix" }
    LoadBox(l) { tracks ->
        val ctx = PlayContext("mix", id, title)
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 24.dp)) {
            item {
                CollectionHeader(title, summary(tracks), tracks, { app.sync?.playContext(ctx, 0, tracks) }, { app.sync?.shuffleContext(ctx, tracks) },
                    { MosaicCover(tracks.mapNotNull { it.cover_id }.distinct().take(4), id, it, corner = 6.dp, label = title) }, kicker = "Made for you", coverId = tracks.firstOrNull()?.cover_id)
            }
            itemsIndexed(tracks, key = { i, t -> "m$i-${t.id}" }) { i, t -> TrackRow(t, onClick = { app.sync?.playContext(ctx, i, tracks) }) }
        }
    }
}
