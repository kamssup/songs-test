package com.abinaavk.songs.ui

import androidx.compose.material3.OutlinedButton
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.material.icons.rounded.CloudOff
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.offset
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material.icons.rounded.Shuffle
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.clickable
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.material.icons.automirrored.rounded.Sort
import androidx.compose.material.icons.automirrored.rounded.ViewList
import androidx.compose.material.icons.rounded.GridView
import androidx.compose.material.icons.automirrored.rounded.Logout
import androidx.compose.material.icons.rounded.Groups
import androidx.compose.material.icons.rounded.Checklist
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.DownloadForOffline
import androidx.compose.material.icons.rounded.DragHandle
import androidx.compose.material.icons.rounded.SwapVert
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.zIndex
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
import androidx.compose.material.icons.rounded.AddCircleOutline
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Public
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
import androidx.compose.ui.focus.focusRequester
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

/** One thing on a Library tab, drawn as a row (list view) or a tile (grid view). */
private class LibEntry(val key: String, val title: String, val sub: String, val open: () -> Unit, val autoKey: String? = null, val art: @Composable (Modifier) -> Unit)

/** A small saved choice for this phone, like the Library's view or sort. */
@Composable
private fun rememberUiPref(key: String, default: String): androidx.compose.runtime.MutableState<String> {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val prefs = remember { ctx.getSharedPreferences("ui", android.content.Context.MODE_PRIVATE) }
    val state = remember(key) { mutableStateOf(prefs.getString(key, default) ?: default) }
    LaunchedEffect(state.value) { prefs.edit().putString(key, state.value).apply() }
    return state
}

@Composable
private fun LibEntries(list: List<LibEntry>, grid: Boolean, header: (@Composable () -> Unit)? = null) {
    val autoSet by LocalApp.current.graph.downloads.auto.collectAsState()
    if (grid) androidx.compose.foundation.lazy.grid.LazyVerticalGrid(
        androidx.compose.foundation.lazy.grid.GridCells.Adaptive(150.dp), Modifier.fillMaxSize().testTag("lib-grid"),
        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
    ) {
        if (header != null) item(span = { androidx.compose.foundation.lazy.grid.GridItemSpan(maxLineSpan) }) { header() }
        items(list.size, key = { list[it].key }) { i -> val x = list[i]; SquareCard(x.title, x.sub, x.open, Modifier.fillMaxWidth()) { m -> x.art(m) } }
    } else LazyColumn(Modifier.fillMaxSize().testTag("lib-list"), contentPadding = PaddingValues(vertical = 4.dp)) {
        if (header != null) item { header() }
        items(list, key = { it.key }) { x -> ListRow(x.title, x.sub, onClick = x.open, downloaded = x.autoKey != null && x.autoKey in autoSet) { m -> x.art(m) } }
    }
}

@Composable
fun LibraryScreen(initialTab: String?) {
    val app = LocalApp.current
    val e = LocalEcho.current
    val online by app.graph.online.collectAsState()
    var tab by rememberSaveable { mutableStateOf(initialTab?.takeIf { t -> LIB_TABS.any { it.first == t } } ?: if (online) "playlists" else "songs") }
    var view by rememberUiPref("lib.view", "list")
    val grid = view == "grid" && tab != "songs"
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp, top = 6.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Row(Modifier.weight(1f).horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                for ((k, label) in LIB_TABS) Pill(label, tab == k) { tab = k }
            }
            if (tab != "songs") IconButton(onClick = { view = if (grid) "list" else "grid" }, modifier = Modifier.testTag("lib-view")) {
                Icon(if (grid) Icons.AutoMirrored.Rounded.ViewList else Icons.Rounded.GridView, if (grid) "Show as a list" else "Show as a grid", tint = e.text)
            }
        }
        when (tab) {
            "playlists" -> PlaylistsTab(grid)
            "albums" -> {
                val l = rememberLoad("albums") { app.graph.api.allAlbums() }
                LoadBox(l) { list ->
                    if (list.isEmpty()) EmptyState(Icons.Rounded.LibraryMusic, "No albums yet", "Albums show up here once songs are added.")
                    else LibEntries(list.map { a ->
                        LibEntry("a${a.id}", a.title, listOfNotNull("Album", a.album_artist?.ifBlank { null } ?: a.artist?.name).joinToString(" • "), { app.go("album/${a.id}") }) {
                            Cover(a.cover_id, a.id.toString(), it, size = 300, corner = 8.dp, label = a.title)
                        }
                    }, grid)
                }
            }
            "artists" -> {
                val l = rememberLoad("artists") { app.graph.api.allArtists() }
                LoadBox(l) { list ->
                    if (list.isEmpty()) EmptyState(Icons.Rounded.LibraryMusic, "No artists yet", "Artists show up here once songs are added.")
                    else LibEntries(list.map { a ->
                        LibEntry("r${a.id}", a.name, "Artist", { app.go("artist/${a.id}") }) {
                            Cover(a.image_id, "artist${a.id}", it, size = 300, corner = 100.dp, label = a.name)
                        }
                    }, grid)
                }
            }
            else -> if (online) AllSongsList(header = null) else OfflineSongs()
        }
    }
    if (app.newPlaylist) NewPlaylistDialog(onDone = { app.newPlaylist = false })
}

@Composable
private fun PlaylistsTab(grid: Boolean) {
    val app = LocalApp.current
    val e = LocalEcho.current
    val saved by app.graph.downloads.songs.collectAsState()
    val downloaded = remember(saved) { saved.values.count { it.done } }
    val l = rememberLoad("playlists") { app.graph.api.playlists() }
    var filter by rememberUiPref("lib.filter", "all")
    var sort by rememberUiPref("lib.sort", "recent")
    val all = l.value.orEmpty()
    val shown = remember(all, filter, sort) {
        all.filter { p -> when (filter) { "mine" -> p.mine; "collab" -> p.collaborative; "saved" -> p.saved; else -> true } }
            .let { ps -> when (sort) { "name" -> ps.sortedBy { it.name.lowercase() }; "creator" -> ps.sortedWith(compareBy({ !it.mine }, { it.owner_name.orEmpty().lowercase() }, { it.name.lowercase() })); else -> ps.sortedByDescending { it.updated_at } } }
    }
    val entries = buildList {
        if (filter == "all") {
            add(LibEntry("liked", "Liked Songs", "Playlist", { app.go("liked") }, autoKey = "liked") { IconTile(Icons.Rounded.Favorite, modifier = it, corner = 8.dp) })
            add(LibEntry("all", "All songs", "Every song on Songs", { app.go("songs") }) { IconTile(Icons.Rounded.LibraryMusic, modifier = it, corner = 8.dp) })
            add(LibEntry("downloads", "Downloaded", Fmt.count(downloaded, "song") + " on this phone", { app.go("downloads") }) { IconTile(Icons.Rounded.DownloadDone, modifier = it, corner = 8.dp) })
        }
        for (p in shown) add(LibEntry("p${p.id}", p.name,
            listOfNotNull(when { p.local -> "Playlist · waiting to sync"; p.featured -> "Songs pick"; p.is_smart -> "Smart playlist"; p.collaborative -> "Collaborative"; else -> "Playlist" },
                p.owner_name?.takeIf { !p.mine && !p.featured }, Fmt.count(p.track_count, "song")).joinToString(" • "),
            { app.go("playlist/${p.id}") }, autoKey = if (p.id > 0) "playlist:${p.id}" else null) { Cover(p.cover_id, "pl${p.id}", it, size = 300, corner = 8.dp, label = p.name) })
    }
    val header: @Composable () -> Unit = {
        Column {
            Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = if (grid) 6.dp else 16.dp, vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                for ((k, label) in listOf("all" to "All", "mine" to "By you", "saved" to "Saved", "collab" to "Collaborative")) Pill(label, filter == k) { filter = k }
            }
            Row(Modifier.padding(horizontal = if (grid) 0.dp else 8.dp), verticalAlignment = Alignment.CenterVertically) {
                var open by remember { mutableStateOf(false) }
                Box {
                    TextButton(onClick = { open = true }, modifier = Modifier.testTag("lib-sort")) {
                        Icon(Icons.AutoMirrored.Rounded.Sort, null, tint = e.text, modifier = Modifier.size(18.dp)); Spacer(Modifier.width(6.dp))
                        Text(when (sort) { "name" -> "Alphabetical"; "creator" -> "Creator"; else -> "Recents" }, color = e.text)
                    }
                    androidx.compose.material3.DropdownMenu(open, { open = false }, containerColor = e.panel) {
                        for ((k, label) in listOf("recent" to "Recents", "name" to "Alphabetical", "creator" to "Creator"))
                            androidx.compose.material3.DropdownMenuItem({ Text(label, color = e.text) }, { sort = k; open = false },
                                trailingIcon = { if (sort == k) Icon(Icons.Rounded.Check, null, tint = e.text) })
                    }
                }
            }
            (l.state as? Load.Err)?.let { err -> ErrorState(err.message, err.offline, l.reload) }
            if (filter != "all" && shown.isEmpty() && l.value != null) Text(when (filter) { "mine" -> "You haven't made a playlist yet."; "saved" -> "Playlists you add from Home (Songs picks and other people's public playlists) show here."; else -> "No collaborative playlists yet. Open one of yours and tap the people button to invite friends." },
                color = e.muted, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(16.dp))
        }
    }
    LibEntries(entries, grid, header)
}

/** "My playlist #3": the next free default name, so a new playlist never starts nameless. */
fun defaultPlaylistName(lists: List<com.abinaavk.songs.core.Playlist>): String {
    val re = Regex("""My playlist #(\d+)""")
    val used = lists.mapNotNull { re.matchEntire(it.name.trim())?.groupValues?.get(1)?.toIntOrNull() }
    return "My playlist #${(used.maxOrNull() ?: 0) + 1}"
}

@Composable
fun NewPlaylistDialog(onDone: () -> Unit) {
    val app = LocalApp.current
    var name by remember { mutableStateOf(androidx.compose.ui.text.input.TextFieldValue("")) }
    var typed by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        val n = defaultPlaylistName(runCatching { app.graph.api.playlists() }.getOrDefault(emptyList()))
        // the default name is selected, so typing replaces it
        if (!typed) name = androidx.compose.ui.text.input.TextFieldValue(n, androidx.compose.ui.text.TextRange(0, n.length))
    }
    val focus = remember { androidx.compose.ui.focus.FocusRequester() }
    LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
    AlertDialog(
        onDismissRequest = onDone,
        title = { Text("New playlist") },
        text = { OutlinedTextField(name, { typed = true; name = it.copy(text = it.text.take(100)) }, label = { Text("Name") }, singleLine = true,
            modifier = Modifier.focusRequester(focus).testTag("new-playlist-name")) },
        confirmButton = {
            TextButton(onClick = {
                val n = name.text.trim().ifBlank { "My playlist" }; onDone()
                app.graph.scope.launch {
                    // offline first: made on the phone at once and on the server when there is a connection
                    try { val id = app.graph.edits.createPlaylist(n); app.go("playlist/$id") }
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
    // keyed by the list: a library refresh makes a new one, and the old size would stop it loading more
    val nearEnd by remember(paged, state) { derivedStateOf { (state.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0) > paged.items.size - 30 } }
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

/** The songs the phone knows with no connection: the last full list of songs (kept by [com.abinaavk.songs.OfflineCopy]),
 *  plus anything downloaded, A to Z, and the ones that play offline (downloaded or kept from playing lately). */
@Composable
private fun rememberOfflineSongs(): Pair<List<Track>, List<Track>> {
    val app = LocalApp.current
    val saved by app.graph.downloads.songs.collectAsState()
    val played by app.graph.downloads.played.collectAsState()
    val cached = remember { SongListCache.load(app.graph.app) }
    return remember(saved, played, cached) {
        val downloaded = saved.values.filter { it.done }.map { it.track }
        val ids = cached.mapTo(HashSet()) { it.id }
        val all = (cached + downloaded.filter { it.id !in ids }).sortedBy { it.title.lowercase() }
        all to all.filter { saved[it.id]?.done == true || it.id in played }
    }
}

/** Offline: every song the phone last saw, A to Z, with the ones that can't play without a connection grayed out. */
@Composable
fun OfflineSongs() {
    val app = LocalApp.current
    val e = LocalEcho.current
    val (all, playable) = rememberOfflineSongs()
    if (playable.isEmpty() && all.isEmpty()) { OfflineCentered(); return }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 24.dp)) {
        item {
            Text(
                when {
                    playable.isEmpty() -> "You're offline. Songs you download or play play without a connection."
                    all.size > playable.size -> "You're offline. ${Fmt.count(playable.size, "song")} on this phone can play; the grayed-out ones need a connection."
                    else -> "You're offline. These ${Fmt.count(playable.size, "song")} play without a connection."
                },
                style = MaterialTheme.typography.bodySmall, color = e.muted, modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
            )
        }
        itemsIndexed(all, key = { _, t -> t.id }) { _, t ->
            TrackRow(t, onClick = { app.sync?.playTracks(playable, maxOf(0, playable.indexOfFirst { it.id == t.id })) })
        }
    }
}

/** All songs with no connection: the same page as online (cover, back, play and shuffle), with the songs the phone knows. */
@Composable
private fun OfflineAllSongs() {
    val app = LocalApp.current
    val e = LocalEcho.current
    val (all, playable) = rememberOfflineSongs()
    val coverIds = remember(all.size) { mosaicOf(playable.ifEmpty { all }.take(40)) }
    CollectionPage("All songs", coverId = coverIds.firstOrNull(), tint = e.elev2, followSong = true) {
        item {
            CollectionHeader("All songs", "${Fmt.count(playable.size, "song")} play offline" + if (all.size > playable.size) " · ${Fmt.count(all.size, "song")} in all" else "",
                playable, { app.sync?.playTracks(playable, 0) }, { app.sync?.shuffleTracks(playable) },
                { m -> MosaicCover(coverIds, "all", m, corner = 12.dp, label = "All songs") }, kicker = "Library · offline", tint = e.elev2,
                coverId = coverIds.firstOrNull(), followSong = true, canPlay = playable.isNotEmpty())
        }
        if (all.isEmpty()) item { OfflineCentered() }
        itemsIndexed(all, key = { _, t -> t.id }) { _, t ->
            TrackRow(t, onClick = { app.sync?.playTracks(playable, maxOf(0, playable.indexOfFirst { it.id == t.id })) })
        }
    }
}

/** No connection and nothing on the phone for this page: one calm message in the middle of the screen. */
@Composable
fun OfflineCentered() {
    val app = LocalApp.current
    Box(Modifier.fillMaxWidth().fillMaxHeight().defaultMinSize(minHeight = 420.dp), contentAlignment = Alignment.Center) {
        EmptyState(Icons.Rounded.CloudOff, "You're offline",
            "Songs you download or play lately still play, and playlists and lyrics are kept on this phone. The rest comes back with the connection.") {
            OutlinedButton(onClick = { app.go("downloads") }) { Text("Open Downloads", color = LocalEcho.current.text) }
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

    /** On sign-out: the list belongs to that account. */
    fun clear(ctx: android.content.Context) { runCatching { file(ctx).delete() } }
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
    var sort by rememberSaveable { mutableStateOf("default") }
    val tracks = sortTracks(done.map { it.track }, sort)
    var confirmAll by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { app.graph.downloads.refreshDetails() }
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
        if (done.isNotEmpty()) item {
            SectionTitle("On this phone")
            if (done.size > 1) SortRow(sort, "Recently downloaded", { sort = it })
        }
        itemsIndexed(tracks, key = { _, t -> "d" + t.id }) { i, t -> TrackRow(t, onClick = { app.sync?.playTracks(tracks, i) }, modifier = Modifier.animateItem()) }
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
/** The find, sort and select state of a page of songs. */
@androidx.compose.runtime.Stable
class ListTools(defaultSort: String = "default") {
    var sort by mutableStateOf(defaultSort)
    var find by mutableStateOf("")
    var finding by mutableStateOf(false)
    var selecting by mutableStateOf(false)
    var picked by mutableStateOf(setOf<String>())
    val query: String get() = find.trim().lowercase()
    fun endSelect() { selecting = false; picked = emptySet() }
    fun endFind() { finding = false; find = "" }

    /** The songs that match the find text, in the chosen order. */
    fun apply(tracks: List<Track>): List<Track> {
        val q = query
        val found = if (q.isEmpty()) tracks else tracks.filter { t -> listOf(t.title, artistLine(t), t.album?.title.orEmpty()).any { it.lowercase().contains(q) } }
        return sortTracks(found, sort)
    }
}

/** A page's [ListTools]. Back closes picking songs, then finding, before it leaves the page. */
@Composable
fun rememberListTools(key: Any?, defaultSort: String = "default"): ListTools {
    val t = remember(key) { ListTools(defaultSort) }
    BackHandler(enabled = t.selecting || t.finding) { if (t.selecting) t.endSelect() else t.endFind() }
    return t
}

/**
 * A page for a list of songs (playlist, album, Liked Songs...). It runs under the status bar with its own slim top
 * bar: just Back over the cover at first, then, once the cover scrolls away, the page's title on its colour.
 */
@Composable
fun CollectionPage(
    title: String,
    coverId: Long? = null,
    tint: Color? = null,
    state: LazyListState = rememberLazyListState(),
    /** Playlist pages take the colour of the song playing (or the last one played) instead of their cover's. */
    followSong: Boolean = false,
    content: androidx.compose.foundation.lazy.LazyListScope.() -> Unit,
) {
    val app = LocalApp.current
    val e = LocalEcho.current
    val base = if (followSong) rememberNowColor() else rememberCoverColor(coverId, tint ?: hashColor(title))
    val density = LocalDensity.current
    val fadeAt = with(density) { 240.dp.toPx() }
    val shown by remember { derivedStateOf { if (state.firstVisibleItemIndex > 0) 1f else (state.firstVisibleItemScrollOffset / fadeAt).coerceIn(0f, 1f) } }
    Box(Modifier.fillMaxSize()) {
        LazyColumn(Modifier.fillMaxSize(), state = state, contentPadding = PaddingValues(bottom = 24.dp), content = content)
        Row(
            Modifier.fillMaxWidth().background(lerp(base, e.bg, if (e.dark) 0.6f else 0.78f).copy(alpha = shown))
                .statusBarsPadding().height(56.dp).padding(start = 4.dp, end = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = { app.back() }, modifier = Modifier.testTag("back")) {
                Box(Modifier.size(36.dp).clip(CircleShape).background(Color.Black.copy(alpha = 0.22f * (1f - shown))), contentAlignment = Alignment.Center) {
                    Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Back", tint = e.text)
                }
            }
            Spacer(Modifier.width(8.dp))
            Text(title, style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold), color = e.text.copy(alpha = shown),
                maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
        }
    }
}

/** The covers to show for a list: the first four different ones as a 2x2 grid, or one when there are fewer. */
fun mosaicOf(tracks: List<Track>, own: Long? = null): List<Long> =
    own?.let { listOf(it) } ?: tracks.mapNotNull { it.cover_id }.distinct().take(4)

@Composable
fun CollectionHeader(
    title: String,
    subtitle: String,
    tracks: List<Track>,
    onPlay: () -> Unit,
    onShuffle: () -> Unit,
    cover: @Composable (Modifier) -> Unit,
    kicker: String? = null,
    tint: Color? = null,
    coverId: Long? = null,
    /** "liked" or "playlist:<id>": the download button then turns auto-download on and off for this playlist. */
    autoKey: String? = null,
    /** Find, sort and select for this page; without it those buttons are left out. */
    tools: ListTools? = null,
    defaultSortLabel: String = "Custom order",
    sortOptions: List<Pair<String, String>>? = null,
    findHint: String = "Find in this list",
    /** In place of downloading [tracks] (All songs, which loads in pages). */
    onDownload: (() -> Unit)? = null,
    canPlay: Boolean = tracks.isNotEmpty(),
    /** More things to do with the page, in its ⋮ menu. */
    menu: List<MenuExtra> = emptyList(),
    /** Playlist pages: the colour of the song playing (or the last one played). */
    followSong: Boolean = false,
    /** Someone else's playlist: whether it is in Your Library (null: no add button), and the button's action. */
    saved: Boolean? = null,
    onSave: () -> Unit = {},
    /** What Play starts here: while it is the thing playing, the round button shows Pause and pauses it. */
    context: PlayContext? = null,
    /** A playlist's description, under the title and count. */
    description: String? = null,
) {
    val app = LocalApp.current
    val e = LocalEcho.current
    val playerUi by app.graph.player.ui.collectAsState()
    val playingHere = context != null && playerUi.state?.is_playing == true &&
        playerUi.state?.context?.let { it.type == context.type && it.id == context.id } == true
    val savedState = app.graph.downloads.songs.collectAsState()
    val autoSet by app.graph.downloads.auto.collectAsState()
    val autoOn = autoKey != null && autoKey in autoSet
    val allSaved by remember(tracks) { derivedStateOf { tracks.isNotEmpty() && tracks.all { savedState.value[it.id]?.done == true } } }
    val base = if (followSong) rememberNowColor() else rememberCoverColor(coverId, tint ?: hashColor(title))
    // The page takes the cover's colour: a wash from the very top (under the status bar) that fades into the background.
    Column(Modifier.fillMaxWidth().background(Brush.verticalGradient(0f to lerp(base, e.bg, if (e.dark) 0.25f else 0.45f), 0.8f to lerp(base, e.bg, 0.85f), 1f to e.bg))) {
        Spacer(Modifier.statusBarsPadding().height(52.dp))
        Box(Modifier.fillMaxWidth().padding(bottom = 16.dp), contentAlignment = Alignment.Center) {
            cover(Modifier.size(196.dp).shadow(20.dp, RoundedCornerShape(12.dp), ambientColor = base, spotColor = base))
        }
        Column(Modifier.padding(horizontal = 16.dp)) {
            Text(title, style = MaterialTheme.typography.headlineSmall.copy(fontWeight = FontWeight.Bold, fontSize = 24.sp), color = e.text,
                maxLines = 2, overflow = TextOverflow.Ellipsis)
            Spacer(Modifier.height(4.dp))
            Text(listOfNotNull(kicker, subtitle.ifBlank { null }).joinToString(" • "), style = MaterialTheme.typography.bodySmall, color = e.muted,
                maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (!description.isNullOrBlank()) Text(description, style = MaterialTheme.typography.bodyMedium, color = e.muted,
                modifier = Modifier.padding(top = 6.dp), maxLines = 4, overflow = TextOverflow.Ellipsis)
        }
        // Download and ⋮ on the left, shuffle and play on the right; under them, named buttons for sort, find and select.
        Row(Modifier.fillMaxWidth().padding(start = 4.dp, end = 16.dp, top = 4.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            if (saved != null) IconButton(onClick = onSave, modifier = Modifier.testTag("save-playlist")) {
                Icon(if (saved) Icons.Rounded.CheckCircle else Icons.Rounded.AddCircleOutline,
                    if (saved) "Remove from Your Library" else "Add to Your Library", tint = if (saved) e.text else e.muted, modifier = Modifier.size(28.dp))
            }
            if (onDownload != null) IconButton(onClick = onDownload, modifier = Modifier.testTag("download-all")) {
                Icon(Icons.Rounded.Download, "Download all", tint = e.muted, modifier = Modifier.size(26.dp))
            } else if (tracks.isNotEmpty() && autoKey != null) IconButton(onClick = {
                if (autoOn) {
                    val n = tracks.count { savedState.value[it.id]?.done == true }
                    askFirst("Remove downloads of $title?", "${if (n == 1) "The downloaded song" else "The $n downloaded songs"} of $title will be removed from this phone and won't play offline, and new songs stop downloading by themselves. $title itself is not changed.", "Remove downloads") {
                        app.graph.downloads.setAuto(autoKey, false)
                        app.graph.downloads.remove(tracks.map { it.id })
                        app.graph.toast("Downloads removed. Auto-download is off.")
                    }
                } else {
                    app.graph.downloads.setAuto(autoKey, true, tracks)
                    app.graph.toast("Downloading. Songs you add later download by themselves.")
                }
            }, modifier = Modifier.testTag("auto-download")) {
                Icon(if (autoOn) Icons.Rounded.DownloadForOffline else Icons.Rounded.Download, if (autoOn) "Turn off auto-download" else "Download and keep in sync",
                    tint = if (autoOn) e.text else e.muted, modifier = Modifier.size(26.dp))
            } else if (tracks.isNotEmpty()) IconButton(onClick = {
                if (allSaved) askFirst("Remove downloads of $title?", "${if (tracks.size == 1) "The downloaded song" else "The ${tracks.size} downloaded songs"} of $title will be removed from this phone and won't play offline. $title itself is not changed.", "Remove downloads") {
                    app.graph.downloads.remove(tracks.map { it.id })
                    app.graph.toast("Downloads removed")
                } else app.graph.downloads.download(tracks)
            }) {
                Icon(if (allSaved) Icons.Rounded.DownloadDone else Icons.Rounded.Download, if (allSaved) "Remove downloads" else "Download all",
                    tint = if (allSaved) e.text else e.muted, modifier = Modifier.size(26.dp))
            }
            if (menu.isNotEmpty()) Box {
                var open by remember { mutableStateOf(false) }
                IconButton(onClick = { open = true }, modifier = Modifier.testTag("page-menu")) { Icon(Icons.Rounded.MoreVert, "More", tint = e.muted) }
                DropdownMenu(open, onDismissRequest = { open = false }, containerColor = e.panel) {
                    for (m in menu) DropdownMenuItem(
                        text = { Text(m.label, color = e.text) },
                        leadingIcon = { Icon(m.icon, null, tint = e.muted) },
                        onClick = { open = false; m.run() },
                    )
                }
            }
            Spacer(Modifier.weight(1f))
            if (canPlay) {
                // Shuffle is a switch: Play starts at a random song while it is on, in order while it is off.
                val shuffleOn = rememberShuffleOn(app)
                ShuffleSwitch(shuffleOn, { toggleShuffle(app) }, Modifier.testTag("shuffle-switch"), size = 44.dp)
                Spacer(Modifier.width(12.dp))
                PlayButton({ if (playingHere) app.sync?.pause() else if (shuffleOn) onShuffle() else onPlay() }, size = 52.dp, playing = playingHere,
                    description = if (playingHere) "Pause" else if (shuffleOn) "Play in shuffle" else "Play")
            }
        }
        if (tools != null && canPlay) Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            SortButton(tools.sort, defaultSortLabel, sortOptions) { tools.sort = it }
            ActionPill(Icons.Rounded.Search, "Find", tools.finding, { if (tools.finding) tools.endFind() else { tools.endSelect(); tools.finding = true } },
                Modifier.testTag("find"), description = "Find in this list")
            ActionPill(Icons.Rounded.Checklist, "Select", tools.selecting, { if (tools.selecting) tools.endSelect() else { tools.endFind(); tools.selecting = true } },
                Modifier.testTag("select"), description = "Select songs")
        }
        if (tools?.finding == true) FindField(tools.find, { tools.find = it }, findHint, Modifier.padding(horizontal = 16.dp, vertical = 4.dp).testTag("list-find"))
    }
}

/** A named button in a page's row of list tools (Sort, Find, Select); tinted while it's on. */
@Composable
fun ActionPill(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, active: Boolean, onClick: () -> Unit,
               modifier: Modifier = Modifier, description: String = label) {
    val e = LocalEcho.current
    val fg = e.text
    Row(
        modifier.clip(CircleShape).background(if (active) e.text.copy(alpha = 0.2f) else e.elev).clickable(onClick = onClick)
            .semantics(mergeDescendants = true) { contentDescription = description; role = androidx.compose.ui.semantics.Role.Button }
            .padding(horizontal = 14.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, null, tint = fg, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(6.dp))
        Text(label, color = fg, style = MaterialTheme.typography.labelLarge, maxLines = 1)
    }
}

/** The sort button in a page's action row; tinted when the list isn't in its own order. */
@Composable
fun SortButton(key: String, defaultLabel: String, options: List<Pair<String, String>>? = null, onChange: (String) -> Unit) {
    val e = LocalEcho.current
    var open by remember { mutableStateOf(false) }
    val opts = options ?: listOf("default" to defaultLabel, "reverse" to "$defaultLabel, reversed", "title" to "Title", "artist" to "Artist", "album" to "Album", "duration" to "Length")
    Box {
        val current = opts.firstOrNull { it.first == key }?.second ?: defaultLabel
        val sorted = key != opts.first().first
        // "Sort" in the list's own order; the order's name once another is picked, so the page says how it's sorted
        ActionPill(Icons.AutoMirrored.Rounded.Sort, if (sorted) current else "Sort", sorted, { open = true },
            Modifier.testTag("sort"), description = "Sort: $current")
        DropdownMenu(open, onDismissRequest = { open = false }, containerColor = e.panel) {
            Text("Sort by", color = e.muted, style = MaterialTheme.typography.labelMedium, modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp))
            for ((k, label) in opts) DropdownMenuItem(
                text = { Text(label, color = e.text, fontWeight = if (k == key) FontWeight.Bold else null) },
                trailingIcon = { if (k == key) Icon(Icons.Rounded.Check, null, tint = e.text) },
                onClick = { open = false; onChange(k) },
            )
        }
    }
}

/** The bar shown while picking songs from [shown], with the usual actions and any of the page's own. */
@Composable
fun ListSelectBar(app: AppUi, tools: ListTools, shown: List<Track>, keyOf: (Track, Int) -> String, extra: List<Pair<String, (List<Track>) -> Unit>> = emptyList()) {
    val chosen = shown.filterIndexed { i, t -> keyOf(t, i) in tools.picked }
    SelectBar(count = tools.picked.size, allPicked = shown.isNotEmpty() && tools.picked.size == shown.size,
        onAll = { tools.picked = if (tools.picked.size == shown.size) emptySet() else shown.mapIndexed { i, t -> keyOf(t, i) }.toSet() },
        onDone = { tools.endSelect() },
        // every action clears the picks afterwards (as on the website), so a second tap can't add the songs twice
        actions = (listOf<Pair<String, (List<Track>) -> Unit>>(
            "Add to playlist" to { ts -> app.addToPlaylist = ts },
            "Add to queue" to { ts -> app.sync?.addToQueue(ts); app.graph.toast("Added ${Fmt.count(ts.size, "song")} to the queue") },
            "Download" to { ts -> app.graph.downloads.download(ts); app.graph.toast("Downloading ${Fmt.count(ts.size, "song")}") },
        ) + extra).map { (label, run) -> label to { run(chosen); tools.picked = emptySet() } })
}

/** A song row on a collection page: a check box while picking, otherwise a normal row. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun androidx.compose.foundation.lazy.LazyItemScope.ListRow(
    tools: ListTools, t: Track, key: String, onPlay: () -> Unit,
    number: Int? = null, showCover: Boolean = true, menuExtras: List<MenuExtra> = emptyList(),
) {
    if (tools.selecting) SelectableRow(t, key in tools.picked, { tools.picked = if (key in tools.picked) tools.picked - key else tools.picked + key }, Modifier.animateItem())
    else TrackRow(t, onClick = onPlay, number = number, showCover = showCover, menuExtras = menuExtras, modifier = Modifier.animateItem())
}

// ---------------------------------------------------------------------- sorting
/** How a list of songs is sorted; "default" is the list's own order (a playlist's custom order, say). */
fun sortTracks(list: List<Track>, key: String): List<Track> = when (key) {
    "title" -> list.sortedBy { it.title.lowercase() }
    "artist" -> list.sortedWith(compareBy<Track> { artistLine(it).lowercase().ifBlank { "\uFFFF" } }.thenBy { it.title.lowercase() })
    "album" -> list.sortedWith(compareBy<Track> { it.album?.title?.lowercase() ?: "\uFFFF" }.thenBy { it.disc_no ?: 0 }.thenBy { it.track_no ?: 0 })
    "duration" -> list.sortedBy { it.duration_ms }
    "reverse" -> list.reversed()
    else -> list
}

/** The sort button above a song list. [defaultLabel] names the list's own order. */
@Composable
fun SortRow(key: String, defaultLabel: String, onChange: (String) -> Unit, modifier: Modifier = Modifier, extra: (@Composable () -> Unit)? = null) {
    val e = LocalEcho.current
    var open by remember { mutableStateOf(false) }
    val options = listOf("default" to defaultLabel, "reverse" to "$defaultLabel, reversed", "title" to "Title", "artist" to "Artist", "album" to "Album", "duration" to "Length")
    Row(modifier.fillMaxWidth().padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Box {
            Row(
                Modifier.clip(CircleShape).clickable { open = true }.padding(horizontal = 10.dp, vertical = 8.dp).testTag("sort"),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Icons.AutoMirrored.Rounded.Sort, null, tint = e.text, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text(options.firstOrNull { it.first == key }?.second ?: defaultLabel, style = MaterialTheme.typography.labelLarge, color = e.text)
            }
            DropdownMenu(open, onDismissRequest = { open = false }, containerColor = e.panel) {
                for ((k, label) in options) DropdownMenuItem(
                    text = { Text(label, color = e.text, fontWeight = if (k == key) FontWeight.Bold else null) },
                    trailingIcon = { if (k == key) Icon(Icons.Rounded.Check, null, tint = e.text) },
                    onClick = { open = false; onChange(k) },
                )
            }
        }
        Spacer(Modifier.weight(1f))
        extra?.invoke()
    }
}

/** Plays a sorted list: the server's context when it's the list's own order, otherwise the songs as shown. */
private fun playSorted(app: AppUi, ctx: PlayContext, sorted: List<Track>, all: List<Track>, sort: String, index: Int) {
    if (sort == "default") app.sync?.playContext(ctx, index, all) else app.sync?.playTracks(sorted, index)
}

// ---------------------------------------------------------------------- reordering
/**
 * Drag songs by their handle to reorder the playlist. Each drop is saved on the server straight away
 * (as "put this entry before that one"), so leaving halfway keeps what was moved.
 */
@Composable
private fun OrderEditor(app: AppUi, playlistId: Long, tracks: List<Track>, onDone: () -> Unit) {
    val e = LocalEcho.current
    val list = remember(tracks) { mutableStateListOf<Track>().apply { addAll(tracks.filter { it.entry_id != null }) } }
    var dragKey by remember { mutableStateOf<String?>(null) }
    var dragY by remember { mutableFloatStateOf(0f) }
    val rowPx = with(LocalDensity.current) { 64.dp.toPx() }
    BackHandler(onBack = onDone)
    fun save(entry: String) {
        val i = list.indexOfFirst { it.entry_id == entry }
        if (i < 0) return
        val before = list.getOrNull(i + 1)?.entry_id
        val after = if (before == null) list.getOrNull(i - 1)?.entry_id else null
        if (before == null && after == null) return
        app.graph.edits.move(playlistId, entry, before, after)
    }
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp, top = 4.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("Drag songs by the handle to change the order", style = MaterialTheme.typography.bodySmall, color = e.muted, modifier = Modifier.weight(1f))
            TextButton(onClick = onDone, modifier = Modifier.testTag("order-done")) { Text("Done", color = e.text, fontWeight = FontWeight.Bold) }
        }
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 24.dp)) {
            itemsIndexed(list, key = { _, t -> t.entry_id!! }) { _, t ->
                val entry = t.entry_id!!
                val dragging = dragKey == entry
                Row(
                    Modifier
                        .then(if (dragging) Modifier else Modifier.animateItem())
                        .zIndex(if (dragging) 1f else 0f)
                        .graphicsLayer { translationY = if (dragging) dragY else 0f; shadowElevation = if (dragging) 16f else 0f }
                        .fillMaxWidth().height(64.dp)
                        .background(if (dragging) e.elev2 else e.bg)
                        .padding(start = 16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Cover(t.cover_id, (t.album?.id ?: t.id).toString(), Modifier.size(46.dp), size = 120, corner = 8.dp, color = t.color)
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(t.title, style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Medium), color = e.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        val line = artistLine(t)
                        if (line.isNotEmpty()) Text(line, style = MaterialTheme.typography.bodySmall, color = e.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    Box(
                        Modifier.size(56.dp).testTag("handle-$entry").pointerInput(entry) {
                            detectDragGestures(
                                onDragStart = { dragKey = entry; dragY = 0f },
                                onDragEnd = { dragKey = null; dragY = 0f; save(entry) },
                                onDragCancel = { dragKey = null; dragY = 0f },
                            ) { change, amount ->
                                change.consume()
                                dragY += amount.y
                                var i = list.indexOfFirst { it.entry_id == entry }
                                while (dragY > rowPx / 2 && i < list.size - 1) { list.add(i + 1, list.removeAt(i)); i++; dragY -= rowPx }
                                while (dragY < -rowPx / 2 && i > 0) { list.add(i - 1, list.removeAt(i)); i--; dragY += rowPx }
                            }
                        },
                        contentAlignment = Alignment.Center,
                    ) { Icon(Icons.Rounded.DragHandle, "Drag to move ${t.title}", tint = e.muted) }
                }
            }
        }
    }
}

private fun summary(tracks: List<Track>, extra: String? = null): String =
    listOfNotNull(extra, Fmt.count(tracks.size, "song"), Fmt.longDuration(tracks.sumOf { it.duration_ms }).takeIf { tracks.isNotEmpty() }).joinToString(" · ")

@Composable
fun AlbumScreen(id: Long) {
    val app = LocalApp.current
    val l = rememberLoad("album", id) { app.graph.api.album(id) }
    val tools = rememberListTools("album$id")
    LoadBox(l) { d ->
        val tracks = d.tracks
        PrefetchCovers(tracks)
        val ctx = PlayContext("album", id.toString(), d.album.title)
        val plain = tools.sort == "default" && tools.query.isEmpty()
        val shown = remember(tracks, tools.sort, tools.query) { tools.apply(tracks) }
        CollectionPage(d.album.title, coverId = d.album.cover_id) {
            item {
                CollectionHeader(d.album.title, summary(tracks, listOfNotNull(d.album.album_artist?.ifBlank { null } ?: d.album.artist?.name, d.album.year?.toString()).joinToString(" · ").ifBlank { null }),
                    tracks, { playShown(app, tools, ctx, tracks, shown) }, { shuffleShown(app, tools, ctx, tracks, shown) },
                    { Cover(d.album.cover_id, id.toString(), it, size = 600, corner = 12.dp, label = d.album.title) }, kicker = "Album", coverId = d.album.cover_id,
                    context = ctx, tools = tools, defaultSortLabel = "Album order", findHint = "Find in this album")
                if (tools.selecting) ListSelectBar(app, tools, shown, { t, i -> "${t.id}-$i" })
                NoMatch(tools, shown)
            }
            if (plain && !tools.selecting) {
                val multiDisc = d.discs.size > 1
                var i = 0
                for (disc in d.discs) {
                    if (multiDisc) item(key = "disc${disc.disc_no}") { SectionTitle("Disc ${disc.disc_no}") }
                    for (t in disc.tracks) {
                        val index = i++
                        item(key = "t$index-${t.id}") { TrackRow(t, onClick = { app.sync?.playContext(ctx, index, tracks) }, number = t.track_no ?: (index + 1), showCover = false) }
                    }
                }
            } else itemsIndexed(shown, key = { i, t -> "s$i-${t.id}" }) { i, t ->
                ListRow(tools, t, "${t.id}-$i", { app.sync?.playTracks(shown, i) }, showCover = false)
            }
        }
    }
}

/** Header Play and Shuffle follow the list as shown: the whole list in its own order, or only the songs a sort or find shows. */
private fun playShown(app: AppUi, tools: ListTools, ctx: PlayContext, all: List<Track>, shown: List<Track>) {
    if (tools.sort == "default" && tools.query.isEmpty()) app.sync?.playContext(ctx, 0, all)
    else if (shown.isNotEmpty()) app.sync?.playTracks(shown, 0)
}

private fun shuffleShown(app: AppUi, tools: ListTools, ctx: PlayContext, all: List<Track>, shown: List<Track>) {
    if (tools.sort == "default" && tools.query.isEmpty()) app.sync?.shuffleContext(ctx, all)
    else app.sync?.shuffleTracks(shown)
}

@Composable
fun ArtistScreen(id: Long) {
    val app = LocalApp.current
    val l = rememberLoad("artist", id) { app.graph.api.artist(id) }
    val tools = rememberListTools("artist$id")
    LoadBox(l) { d ->
        val ctx = PlayContext("artist", id.toString(), d.artist.name)
        val shown = remember(d.top_tracks, tools.sort, tools.query) { tools.apply(d.top_tracks) }
        CollectionPage(d.artist.name, coverId = d.artist.image_id) {
            item {
                CollectionHeader(d.artist.name, Fmt.count(d.artist.track_count, "song"), d.top_tracks,
                    { playShown(app, tools, ctx, d.top_tracks, shown) }, { shuffleShown(app, tools, ctx, d.top_tracks, shown) },
                    { Cover(d.artist.image_id, "artist$id", it, size = 600, corner = 200.dp, label = d.artist.name) }, kicker = "Artist", coverId = d.artist.image_id,
                    context = ctx, tools = tools, defaultSortLabel = "Most played", findHint = "Find in popular songs")
                if (!d.artist.bio.isNullOrBlank()) Text(d.artist.bio.orEmpty(), style = MaterialTheme.typography.bodyMedium, color = LocalEcho.current.muted,
                    maxLines = 4, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp))
                if (tools.selecting) ListSelectBar(app, tools, shown, { t, i -> "${t.id}-$i" })
            }
            if (d.top_tracks.isNotEmpty()) item { SectionTitle("Popular") }
            itemsIndexed(shown, key = { i, t -> "t$i-${t.id}" }) { i, t ->
                ListRow(tools, t, "${t.id}-$i", { if (tools.sort == "default" && tools.query.isEmpty()) app.sync?.playContext(ctx, i, d.top_tracks) else app.sync?.playTracks(shown, i) })
            }
            if (d.albums.isNotEmpty() && !tools.selecting) item {
                SectionTitle("Albums")
                androidx.compose.foundation.lazy.LazyRow(contentPadding = PaddingValues(horizontal = 10.dp)) { items(d.albums, key = { it.id }) { AlbumCard(it) } }
            }
            if (d.appears_on.isNotEmpty() && !tools.selecting) item {
                SectionTitle("Appears on")
                androidx.compose.foundation.lazy.LazyRow(contentPadding = PaddingValues(horizontal = 10.dp)) { items(d.appears_on, key = { it.id }) { AlbumCard(it) } }
            }
        }
    }
}

/** "No songs here match" while finding, when nothing does. */
@Composable
private fun NoMatch(tools: ListTools, shown: List<Track>) {
    if (tools.query.isNotEmpty() && shown.isEmpty())
        Text("No songs here match \"${tools.find.trim()}\".", color = LocalEcho.current.muted, modifier = Modifier.padding(16.dp))
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun PlaylistScreen(id: Long) {
    val app = LocalApp.current
    val l = rememberLoad("playlist", id) { app.graph.api.playlist(id) }
    var renaming by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf(false) }
    var ordering by remember { mutableStateOf(false) }
    var inviting by remember { mutableStateOf(false) }
    var leaving by remember { mutableStateOf(false) }
    val tools = rememberListTools("playlist$id")
    LoadBox(l) { d ->
        val p = d.playlist
        val tracks = d.tracks
        // a playlist made offline opens on its phone id; once the server has made it, this is the real id
        val pid = if (p.id != 0L) p.id else id
        val local = pid < 0
        PrefetchCovers(tracks)
        val shown = remember(tracks, tools.sort, tools.query) { tools.apply(tracks) }
        val plain = tools.sort == "default" && tools.query.isEmpty() && !local
        val ctx = PlayContext("playlist", pid.toString(), p.name)
        // the owner, or someone who joined this collaborative playlist
        val canEdit = p.can_edit_songs ?: (p.mine && !p.is_smart)
        // someone else's public playlist or a Songs pick: add it to Your Library, or take it out again
        val canSave = !p.mine && !p.member && !local
        fun keyOf(t: com.abinaavk.songs.core.Track, i: Int) = t.entry_id ?: "i$i"
        if (ordering) { OrderEditor(app, pid, tracks) { ordering = false; app.graph.libraryChanged() }; return@LoadBox }
        val menu = buildList {
            if (canSave) add(MenuExtra(if (p.saved) "Remove from Your Library" else "Add to Your Library", if (p.saved) Icons.Rounded.RemoveCircleOutline else Icons.Rounded.AddCircleOutline) {
                app.graph.edits.setSaved(p, !p.saved); app.graph.toast(if (p.saved) "Removed from Your Library" else "Added to Your Library")
            })
            if (canEdit && tracks.size > 1) add(MenuExtra("Change the order", Icons.Rounded.SwapVert) { tools.sort = "default"; tools.endFind(); ordering = true })
            if (((p.mine && !p.is_smart) || p.member) && !local) add(MenuExtra(if (p.collaborative) "Invite people" else "Make collaborative", Icons.Rounded.Groups) { inviting = true })
            if (p.mine) {
                add(MenuExtra(if (p.public) "Make private" else "Make public", if (p.public) Icons.Rounded.Lock else Icons.Rounded.Public) {
                    app.graph.edits.setPublic(pid, !p.public)
                    app.graph.toast(if (p.public) "Private: only you can see it" else "Public: anyone on Songs can find and add it")
                })
                add(MenuExtra("Rename", Icons.Rounded.Edit) { renaming = true })
                add(MenuExtra("Delete playlist", Icons.Rounded.Delete) { deleting = true })
            }
            if (p.member) add(MenuExtra("Leave playlist", Icons.AutoMirrored.Rounded.Logout) { leaving = true })
        }
        CollectionPage(p.name, followSong = true) {
            item {
                CollectionHeader(p.name, summary(tracks, p.owner_name?.takeIf { !p.mine }?.let { "By $it" }), tracks,
                    { if (local) app.sync?.playTracks(shown, 0) else playShown(app, tools, ctx, tracks, shown) },
                    { if (local) app.sync?.shuffleTracks(shown) else shuffleShown(app, tools, ctx, tracks, shown) },
                    { MosaicCover(mosaicOf(tracks, p.cover_id), "pl$pid", it, corner = 12.dp, label = p.name) },
                    kicker = when {
                        local -> "Playlist · on this phone until it syncs"
                        p.featured -> "Songs pick"
                        p.is_smart -> "Smart playlist"
                        p.collaborative -> "Collaborative playlist"
                        p.mine && p.public -> "Public playlist"
                        else -> "Playlist"
                    },
                    followSong = true, description = p.description,
                    saved = if (canSave) p.saved else null,
                    onSave = { app.graph.edits.setSaved(p, !p.saved); app.graph.toast(if (p.saved) "Removed from Your Library" else "Added to Your Library") },
                    autoKey = if (local) null else "playlist:$pid", context = ctx, tools = tools, defaultSortLabel = "Custom order", findHint = "Find in playlist", menu = menu)
                if (p.collaborative && p.members.isNotEmpty()) Row(Modifier.padding(horizontal = 16.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    // who's in it: a row of their pictures
                    for ((k, m) in p.members.take(6).withIndex()) {
                        Avatar(m.name, 28, Modifier.padding(start = if (k == 0) 0.dp else 0.dp).offset(x = (-8 * k).dp)
                            .border(2.dp, LocalEcho.current.bg, CircleShape), avatarId = m.avatar_id)
                    }
                    Text(p.members.joinToString(", ") { it.name }, style = MaterialTheme.typography.bodySmall, color = LocalEcho.current.muted, maxLines = 1,
                        overflow = TextOverflow.Ellipsis, modifier = Modifier.offset(x = (-8 * (p.members.take(6).size - 1) + 8).dp))
                }
                if (tools.selecting) ListSelectBar(app, tools, shown, ::keyOf, extra = if (canEdit) listOf("Remove" to { chosen: List<Track> ->
                    askFirst("Remove ${Fmt.count(chosen.size, "song")}?", "${Fmt.count(chosen.size, "song")} will be taken out of \"${p.name}\".") {
                        app.graph.edits.removeEntries(pid, chosen.mapNotNull { it.entry_id })
                        app.graph.toast("Removed ${Fmt.count(chosen.size, "song")}")
                    }
                }) else emptyList())
                NoMatch(tools, shown)
            }
            if (tracks.isEmpty()) item { EmptyState(Icons.Rounded.LibraryMusic, "This playlist is empty", "Add songs from any song's menu.") }
            itemsIndexed(shown, key = { i, t -> "e${t.entry_id ?: i}" }) { i, t ->
                val extras = if (canEdit && t.entry_id != null) listOf(MenuExtra("Remove from this playlist", Icons.Rounded.RemoveCircleOutline) {
                    askFirst("Remove from this playlist?", "\"${t.title}\" will be taken out of this playlist.") {
                        app.graph.edits.removeEntry(pid, t.entry_id!!)
                    }
                }) else emptyList()
                ListRow(tools, t, keyOf(t, i), { if (plain) playSorted(app, ctx, shown, tracks, tools.sort, i) else app.sync?.playTracks(shown, i) }, menuExtras = extras)
            }
        }
        if (inviting) CollaborateDialog(app, p, onClose = { inviting = false }, onChanged = { app.graph.libraryChanged() })
        if (leaving) AlertDialog(
            onDismissRequest = { leaving = false },
            title = { Text("Leave ${p.name}?") },
            text = { Text("It leaves your library and you can't add songs to it any more, unless you're invited again.") },
            confirmButton = { TextButton(onClick = {
                leaving = false
                app.graph.scope.launch { try { app.graph.api.leavePlaylist(pid); app.graph.libraryChanged(); app.back() } catch (e: ApiException) { app.graph.toast(e.message) } }
            }) { Text("Leave") } },
            dismissButton = { TextButton(onClick = { leaving = false }) { Text("Cancel") } },
        )
        if (renaming) {
            // like New playlist: the keyboard is up and the old name is selected, so typing replaces it
            var field by remember { mutableStateOf(androidx.compose.ui.text.input.TextFieldValue(p.name, androidx.compose.ui.text.TextRange(0, p.name.length))) }
            val name = field.text
            val focus = remember { androidx.compose.ui.focus.FocusRequester() }
            LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
            AlertDialog(
                onDismissRequest = { renaming = false },
                title = { Text("Rename playlist") },
                text = { OutlinedTextField(field, { field = it.copy(text = it.text.take(100)) }, singleLine = true,
                    modifier = Modifier.focusRequester(focus)) },
                confirmButton = { TextButton(enabled = name.isNotBlank(), onClick = {
                    renaming = false
                    app.graph.edits.rename(pid, name.trim())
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
                app.graph.edits.delete(pid)
                app.graph.toast("Playlist deleted")
                app.back()
            }) { Text("Delete") } },
            dismissButton = { TextButton(onClick = { deleting = false }) { Text("Cancel") } },
        )
    }
}

@Composable
fun LikedScreen() {
    val app = LocalApp.current
    val e = LocalEcho.current
    val l = rememberLoad("liked") { app.graph.api.allLikes() }
    val tools = rememberListTools("liked")
    LoadBox(l) { all ->
        // Songs unliked on this phone leave the list at once.
        val tracks = all.filter { app.liked(it) }
        PrefetchCovers(tracks)
        val shown = remember(tracks, tools.sort, tools.query) { tools.apply(tracks) }
        val ctx = PlayContext("likes", "liked", "Liked Songs")
        val coverIds = remember(tracks) { mosaicOf(tracks) }
        CollectionPage("Liked Songs", coverId = coverIds.firstOrNull(), tint = e.elev2, followSong = true) {
            item {
                CollectionHeader("Liked Songs", summary(tracks), tracks, { playShown(app, tools, ctx, tracks, shown) }, { shuffleShown(app, tools, ctx, tracks, shown) },
                    { m -> LikedCover(coverIds, m) }, kicker = "Playlist", tint = e.elev2, coverId = coverIds.firstOrNull(), followSong = true,
                    autoKey = "liked", context = ctx, tools = tools, defaultSortLabel = "Recently added", findHint = "Find in Liked Songs")
                if (tools.selecting) ListSelectBar(app, tools, shown, { t, _ -> "l${t.id}" }, extra = listOf("Unlike" to { chosen: List<Track> ->
                    askFirst("Unlike ${Fmt.count(chosen.size, "song")}?", "${Fmt.count(chosen.size, "song")} will be removed from Liked Songs.", "Unlike") {
                        for (t in chosen) app.like(t, false)
                        app.graph.toast("Removed ${Fmt.count(chosen.size, "song")} from Liked Songs")
                    }
                }))
                NoMatch(tools, shown)
            }
            if (tracks.isEmpty()) item { EmptyState(Icons.Rounded.FavoriteBorder, "No liked songs yet", "Tap the heart on any song to save it here.") }
            itemsIndexed(shown, key = { _, t -> "l${t.id}" }) { i, t ->
                ListRow(tools, t, "l${t.id}", { if (tools.query.isEmpty()) playSorted(app, ctx, shown, tracks, tools.sort, i) else app.sync?.playTracks(shown, i) })
            }
        }
    }
}

/** Liked Songs' cover: the songs' covers as a grid, with a small heart badge so it still reads as Liked Songs. */
@Composable
private fun LikedCover(ids: List<Long>, modifier: Modifier) {
    val e = LocalEcho.current
    if (ids.isEmpty()) { IconTile(Icons.Rounded.Favorite, modifier = modifier, corner = 12.dp); return }
    Box(modifier) {
        MosaicCover(ids, "liked", Modifier.fillMaxSize(), corner = 12.dp, label = "Liked Songs")
        Box(Modifier.align(Alignment.BottomEnd).padding(8.dp).size(36.dp).clip(CircleShape).background(Color(0x8C000000)),
            contentAlignment = Alignment.Center) {
            Icon(Icons.Rounded.Favorite, null, tint = LikeRed, modifier = Modifier.size(20.dp))
        }
    }
}

/** The server's order for each sort of All songs. */
private val ALL_SORTS = mapOf(
    "default" to ("title" to "asc"), "reverse" to ("title" to "desc"), "artist" to ("artist" to "asc"),
    "album" to ("album" to "asc"), "added" to ("added" to "desc"), "duration" to ("duration" to "asc"),
)

@Composable
fun AllSongsScreen() {
    val app = LocalApp.current
    val e = LocalEcho.current
    val online by app.graph.online.collectAsState()
    if (!online) { OfflineAllSongs(); return }
    val tools = rememberListTools("all")
    val version by app.graph.libraryVersion.collectAsState()
    // Finding asks the server, a moment after typing stops.
    var query by remember { mutableStateOf("") }
    LaunchedEffect(tools.query) { kotlinx.coroutines.delay(if (tools.query.isEmpty()) 0 else 300); query = tools.query }
    val paged = remember(version, tools.sort, query) {
        val (s, o) = ALL_SORTS[tools.sort] ?: ("title" to "asc")
        PagedSongs { app.graph.api.tracks(offset = it, limit = 200, sort = s, order = o, q = query.ifEmpty { null }) }
    }
    LaunchedEffect(paged) { paged.more() }
    LaunchedEffect(paged.items.size, paged.total) {
        if (tools.sort == "default" && query.isEmpty() && paged.total >= 0 && paged.items.size >= paged.total) SongListCache.save(app.graph.app, paged.items.toList())
    }
    val state = rememberLazyListState()
    // keyed by the list: a library refresh makes a new one, and the old size would stop it loading more
    val nearEnd by remember(paged, state) { derivedStateOf { (state.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0) > paged.items.size - 30 } }
    LaunchedEffect(nearEnd, paged.items.size) { if (nearEnd) paged.more() }
    val plain = tools.sort == "default" && query.isEmpty()
    val ctx = PlayContext("library", "all", "All songs")
    var confirmDownload by remember { mutableStateOf(false) }
    val coverIds = remember(paged.items.size > 0) { mosaicOf(paged.items.take(40)) }
    CollectionPage("All songs", coverId = coverIds.firstOrNull(), tint = e.elev2, state = state, followSong = true) {
        item {
            CollectionHeader("All songs", if (paged.total >= 0) Fmt.count(paged.total, "song") else "Every song in the library", paged.items,
                { if (plain) app.sync?.playContext(ctx, 0) else app.sync?.playTracks(paged.items, 0) },
                { if (plain) app.sync?.shuffleContext(ctx) else app.sync?.playTracks(paged.items.shuffled(), 0) },
                { m -> MosaicCover(coverIds, "all", m, corner = 12.dp, label = "All songs") }, kicker = "Library", tint = e.elev2, coverId = coverIds.firstOrNull(), followSong = true,
                context = ctx, tools = tools, canPlay = paged.items.isNotEmpty() || tools.query.isNotEmpty(), findHint = "Find in all songs",
                sortOptions = listOf("default" to "Title", "reverse" to "Title, Z to A", "artist" to "Artist", "album" to "Album", "added" to "Recently added", "duration" to "Length"),
                onDownload = { confirmDownload = true })
            if (tools.selecting) ListSelectBar(app, tools, paged.items, { t, i -> "${t.id}-$i" })
            if (query.isNotEmpty() && paged.total == 0) Text("No songs match \"${tools.find.trim()}\".", color = e.muted, modifier = Modifier.padding(16.dp))
        }
        itemsIndexed(paged.items, key = { i, t -> "$i-${t.id}" }) { i, t ->
            ListRow(tools, t, "${t.id}-$i", { if (plain) app.sync?.playContext(ctx, i, paged.items) else app.sync?.playTracks(paged.items, i) })
        }
        if (paged.total == 0 && query.isEmpty()) item { EmptyState(Icons.Rounded.LibraryMusic, "No songs yet", "Published songs will show up here.") }
        paged.error?.let { err -> item { ErrorState(err.message, err.isNetwork, { app.graph.scope.launch { paged.more() } }) } }
        if (paged.loading) item { LinearProgressIndicator(Modifier.fillMaxWidth().padding(16.dp)) }
    }
    if (confirmDownload) AlertDialog(
        onDismissRequest = { confirmDownload = false },
        title = { Text("Download every song?") },
        text = { Text("${Fmt.count(paged.total.coerceAtLeast(paged.items.size), "song")} will download to this phone. They take space until you remove them.") },
        confirmButton = { TextButton(onClick = {
            confirmDownload = false
            app.graph.scope.launch {
                try {
                    val all = mutableListOf<Track>()
                    while (true) {
                        val pg = app.graph.api.tracks(offset = all.size, limit = 500, sort = "title", order = "asc")
                        all += pg.items
                        if (pg.items.isEmpty() || all.size >= pg.total) break
                    }
                    app.graph.downloads.download(all)
                    app.graph.toast("Downloading ${Fmt.count(all.size, "song")}")
                } catch (e: ApiException) { app.graph.toast(e.message) }
            }
        }) { Text("Download") } },
        dismissButton = { TextButton(onClick = { confirmDownload = false }) { Text("Cancel") } },
    )
}

@Composable
fun GenreScreen(name: String) {
    val app = LocalApp.current
    val l = rememberLoad("genre", name) { app.graph.api.genreAll(name) }
    val tools = rememberListTools("genre$name")
    LoadBox(l) { d ->
        val ctx = PlayContext("genre", name, d.name.ifBlank { name })
        val tracks = d.items
        PrefetchCovers(tracks)
        val shown = remember(tracks, tools.sort, tools.query) { tools.apply(tracks) }
        val color = parseColor(d.color) ?: hashColor(name)
        val title = d.name.ifBlank { name }
        CollectionPage(title, tint = color) {
            item {
                CollectionHeader(title, summary(tracks), tracks, { playShown(app, tools, ctx, tracks, shown) }, { shuffleShown(app, tools, ctx, tracks, shown) },
                    { m -> if (tracks.size >= 4) MosaicCover(mosaicOf(tracks), "genre$name", m, corner = 12.dp, label = title)
                        else IconTile(Icons.Rounded.LibraryMusic, modifier = m, corner = 12.dp) },
                    kicker = "Genre", tint = color, context = ctx, tools = tools, defaultSortLabel = "Popular", findHint = "Find in $title")
                if (tools.selecting) ListSelectBar(app, tools, shown, { t, i -> "${t.id}-$i" })
                NoMatch(tools, shown)
            }
            itemsIndexed(shown, key = { i, t -> "g$i-${t.id}" }) { i, t ->
                ListRow(tools, t, "${t.id}-$i", { if (tools.sort == "default" && tools.query.isEmpty()) app.sync?.playContext(ctx, i, tracks) else app.sync?.playTracks(shown, i) })
            }
        }
    }
}

@Composable
fun MixScreen(id: String) {
    val app = LocalApp.current
    val l = rememberLoad("mix", id) { app.graph.api.mix(id) }
    val title = id.substringAfter(':').let { if (id.startsWith("decade:")) "${it}s Mix" else "$it Mix" }
    val tools = rememberListTools("mix$id")
    LoadBox(l) { tracks ->
        PrefetchCovers(tracks)
        val ctx = PlayContext("mix", id, title)
        val shown = remember(tracks, tools.sort, tools.query) { tools.apply(tracks) }
        CollectionPage(title, coverId = tracks.firstOrNull()?.cover_id) {
            item {
                CollectionHeader(title, summary(tracks), tracks, { playShown(app, tools, ctx, tracks, shown) }, { shuffleShown(app, tools, ctx, tracks, shown) },
                    { MosaicCover(mosaicOf(tracks), id, it, corner = 12.dp, label = title) }, kicker = "Made for you", coverId = tracks.firstOrNull()?.cover_id,
                    context = ctx, tools = tools, defaultSortLabel = "Mix order", findHint = "Find in this mix")
                if (tools.selecting) ListSelectBar(app, tools, shown, { t, i -> "${t.id}-$i" })
                NoMatch(tools, shown)
            }
            itemsIndexed(shown, key = { i, t -> "m$i-${t.id}" }) { i, t ->
                ListRow(tools, t, "${t.id}-$i", { if (tools.sort == "default" && tools.query.isEmpty()) app.sync?.playContext(ctx, i, tracks) else app.sync?.playTracks(shown, i) })
            }
        }
    }
}
