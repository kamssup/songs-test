package com.abinaavk.songs.ui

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
private class LibEntry(val key: String, val title: String, val sub: String, val open: () -> Unit, val art: @Composable (Modifier) -> Unit)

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
    if (grid) androidx.compose.foundation.lazy.grid.LazyVerticalGrid(
        androidx.compose.foundation.lazy.grid.GridCells.Adaptive(150.dp), Modifier.fillMaxSize().testTag("lib-grid"),
        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
    ) {
        if (header != null) item(span = { androidx.compose.foundation.lazy.grid.GridItemSpan(maxLineSpan) }) { header() }
        items(list.size, key = { list[it].key }) { i -> val x = list[i]; SquareCard(x.title, x.sub, x.open, Modifier.fillMaxWidth()) { m -> x.art(m) } }
    } else LazyColumn(Modifier.fillMaxSize().testTag("lib-list"), contentPadding = PaddingValues(vertical = 4.dp)) {
        if (header != null) item { header() }
        items(list, key = { it.key }) { x -> ListRow(x.title, x.sub, onClick = x.open) { m -> x.art(m) } }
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
                val l = rememberLoad("albums") { app.graph.api.albums(limit = 500, sort = "title").items }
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
                val l = rememberLoad("artists") { app.graph.api.artists(limit = 500).items }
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
        all.filter { p -> when (filter) { "mine" -> p.mine; "collab" -> p.collaborative; else -> true } }
            .let { ps -> when (sort) { "name" -> ps.sortedBy { it.name.lowercase() }; "creator" -> ps.sortedWith(compareBy({ !it.mine }, { it.owner_name.orEmpty().lowercase() }, { it.name.lowercase() })); else -> ps.sortedByDescending { it.updated_at } } }
    }
    val entries = buildList {
        if (filter == "all") {
            add(LibEntry("liked", "Liked Songs", "Playlist", { app.go("liked") }) { IconTile(Icons.Rounded.Favorite, listOf(e.mustard, e.accent), it, corner = 8.dp) })
            add(LibEntry("all", "All songs", "Every song on Songs", { app.go("songs") }) { IconTile(Icons.Rounded.LibraryMusic, listOf(Color(0xFFFF9F1C), e.accent), it, corner = 8.dp) })
            add(LibEntry("downloads", "Downloaded", Fmt.count(downloaded, "song") + " on this phone", { app.go("downloads") }) { IconTile(Icons.Rounded.DownloadDone, listOf(e.teal, Color(0xFF3D8BFF)), it, corner = 8.dp) })
        }
        for (p in shown) add(LibEntry("p${p.id}", p.name,
            listOfNotNull(if (p.is_smart) "Smart playlist" else if (p.collaborative) "Collaborative" else "Playlist", p.owner_name?.takeIf { !p.mine }, Fmt.count(p.track_count, "song")).joinToString(" • "),
            { app.go("playlist/${p.id}") }) { Cover(p.cover_id, "pl${p.id}", it, size = 300, corner = 8.dp, label = p.name) })
    }
    val header: @Composable () -> Unit = {
        Column {
            Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = if (grid) 6.dp else 16.dp, vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                for ((k, label) in listOf("all" to "All", "mine" to "By you", "collab" to "Collaborative")) Pill(label, filter == k) { filter = k }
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
                                trailingIcon = { if (sort == k) Icon(Icons.Rounded.Check, null, tint = e.mustard) })
                    }
                }
            }
            (l.state as? Load.Err)?.let { err -> ErrorState(err.message, err.offline, l.reload) }
            if (filter != "all" && shown.isEmpty() && l.value != null) Text(if (filter == "mine") "You haven't made a playlist yet." else "No collaborative playlists yet. Open one of yours and tap the people button to invite friends.",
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
    /** "liked" or "playlist:<id>": the download button then turns auto-download on and off for this playlist. */
    autoKey: String? = null,
) {
    val app = LocalApp.current
    val e = LocalEcho.current
    val savedState = app.graph.downloads.songs.collectAsState()
    val autoSet by app.graph.downloads.auto.collectAsState()
    val autoOn = autoKey != null && autoKey in autoSet
    val allSaved by remember(tracks) { derivedStateOf { tracks.isNotEmpty() && tracks.all { savedState.value[it.id]?.done == true } } }
    val base = rememberCoverColor(coverId, tint ?: hashColor(title))
    // The page takes the cover's colour: a bright wash at the top that fades into the background.
    Column(Modifier.fillMaxWidth().background(Brush.verticalGradient(0f to lerp(base, e.bg, if (e.dark) 0.1f else 0.35f), 0.75f to lerp(base, e.bg, 0.75f), 1f to e.bg))) {
        Box(Modifier.fillMaxWidth().padding(top = 12.dp, bottom = 18.dp), contentAlignment = Alignment.Center) {
            cover(Modifier.size(228.dp).shadow(24.dp, RoundedCornerShape(16.dp), ambientColor = base, spotColor = base))
        }
        Column(Modifier.padding(horizontal = 16.dp)) {
            Text(title, style = MaterialTheme.typography.headlineMedium, color = e.text, maxLines = 3, overflow = TextOverflow.Ellipsis)
            Spacer(Modifier.height(4.dp))
            Text(listOfNotNull(kicker, subtitle.ifBlank { null }).joinToString(" • "), style = MaterialTheme.typography.bodySmall, color = e.muted,
                maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        if (tracks.isNotEmpty()) PlayShuffle(onPlay, onShuffle, extra = {
            if (autoKey != null) IconButton(onClick = {
                if (autoOn) {
                    app.graph.downloads.setAuto(autoKey, false)
                    app.graph.downloads.remove(tracks.map { it.id })
                    app.graph.toast("Downloads removed. Auto-download is off.")
                } else {
                    app.graph.downloads.setAuto(autoKey, true, tracks)
                    app.graph.toast("Downloading. Songs you add later download by themselves.")
                }
            }, modifier = Modifier.testTag("auto-download")) {
                Icon(if (autoOn) Icons.Rounded.DownloadForOffline else Icons.Rounded.Download, if (autoOn) "Turn off auto-download" else "Download and keep in sync",
                    tint = if (autoOn) e.accent else e.muted, modifier = Modifier.size(28.dp))
            } else IconButton(onClick = {
                if (allSaved) app.graph.downloads.remove(tracks.map { it.id }) else app.graph.downloads.download(tracks)
            }) {
                Icon(if (allSaved) Icons.Rounded.DownloadDone else Icons.Rounded.Download, if (allSaved) "Remove downloads" else "Download all",
                    tint = if (allSaved) e.accent else e.muted, modifier = Modifier.size(28.dp))
            }
            actions?.invoke()
        })
    }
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
                    text = { Text(label, color = if (k == key) e.mustard else e.text) },
                    trailingIcon = { if (k == key) Icon(Icons.Rounded.Check, null, tint = e.mustard) },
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
        app.graph.scope.launch {
            try { app.graph.api.movePlaylistEntry(playlistId, entry, before, after) } catch (ex: ApiException) { app.graph.toast(ex.message) }
        }
    }
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp, top = 4.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("Drag songs by the handle to change the order", style = MaterialTheme.typography.bodySmall, color = e.muted, modifier = Modifier.weight(1f))
            TextButton(onClick = onDone, modifier = Modifier.testTag("order-done")) { Text("Done", color = e.mustard, fontWeight = FontWeight.Bold) }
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
    LoadBox(l) { d ->
        val tracks = d.tracks
        PrefetchCovers(tracks)
        val ctx = PlayContext("album", id.toString(), d.album.title)
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 24.dp)) {
            item {
                CollectionHeader(d.album.title, summary(tracks, listOfNotNull(d.album.album_artist?.ifBlank { null } ?: d.album.artist?.name, d.album.year?.toString()).joinToString(" · ").ifBlank { null }),
                    tracks, { app.sync?.playContext(ctx, 0, tracks) }, { app.sync?.shuffleContext(ctx, tracks) },
                    { Cover(d.album.cover_id, id.toString(), it, size = 600, corner = 16.dp, label = d.album.title) }, kicker = "Album", coverId = d.album.cover_id)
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
    var ordering by remember { mutableStateOf(false) }
    var sort by rememberSaveable(id) { mutableStateOf("default") }
    var find by rememberSaveable(id) { mutableStateOf("") }
    var selecting by rememberSaveable(id) { mutableStateOf(false) }
    var picked by remember(id) { mutableStateOf(setOf<String>()) }
    var inviting by remember { mutableStateOf(false) }
    var leaving by remember { mutableStateOf(false) }
    BackHandler(enabled = selecting) { selecting = false; picked = emptySet() }
    LoadBox(l) { d ->
        val p = d.playlist
        val tracks = d.tracks
        PrefetchCovers(tracks)
        val q = find.trim().lowercase()
        val found = remember(tracks, q) {
            if (q.isEmpty()) tracks else tracks.filter { t -> listOf(t.title, artistLine(t), t.album?.title.orEmpty()).any { it.lowercase().contains(q) } }
        }
        val shown = remember(found, sort) { sortTracks(found, sort) }
        val ctx = PlayContext("playlist", id.toString(), p.name)
        // the owner, or someone who joined this collaborative playlist
        val canEdit = p.can_edit_songs ?: (p.mine && !p.is_smart)
        fun keyOf(t: com.abinaavk.songs.core.Track, i: Int) = t.entry_id ?: "i$i"
        if (ordering) { OrderEditor(app, id, tracks) { ordering = false; app.graph.libraryChanged() }; return@LoadBox }
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 24.dp)) {
            item {
                CollectionHeader(p.name, summary(tracks, p.owner_name?.takeIf { !p.mine }), tracks,
                    { app.sync?.playContext(ctx, 0, tracks) }, { app.sync?.shuffleContext(ctx, tracks) },
                    { MosaicCover(tracks.mapNotNull { it.cover_id }.distinct().take(4).let { c -> if (p.cover_id != null) listOf(p.cover_id!!) else c }, "pl$id", it, corner = 16.dp, label = p.name) },
                    kicker = if (p.is_smart) "Smart playlist" else if (p.collaborative) "Collaborative playlist" else "Playlist",
                    autoKey = "playlist:$id",
                    actions = {
                        if ((p.mine && !p.is_smart) || p.member) IconButton(onClick = { inviting = true }, modifier = Modifier.testTag("playlist-invite")) {
                            Icon(Icons.Rounded.Groups, if (p.collaborative) "Invite people" else "Make collaborative")
                        }
                        if (p.mine) {
                            IconButton(onClick = { renaming = true }) { Icon(Icons.Rounded.Edit, "Rename playlist") }
                            IconButton(onClick = { deleting = true }) { Icon(Icons.Rounded.Delete, "Delete playlist") }
                        }
                        if (p.member) IconButton(onClick = { leaving = true }) { Icon(Icons.AutoMirrored.Rounded.Logout, "Leave playlist") }
                    })
                if (!p.description.isNullOrBlank()) Text(p.description.orEmpty(), style = MaterialTheme.typography.bodyMedium, color = LocalEcho.current.muted, modifier = Modifier.padding(horizontal = 16.dp))
                if (tracks.size > 1 && !selecting) {
                    FindField(find, { find = it }, "Find in playlist", Modifier.padding(horizontal = 16.dp, vertical = 4.dp).testTag("playlist-find"))
                    SortRow(sort, "Custom order", { sort = it }, extra = {
                        if (canEdit && q.isEmpty()) TextButton(onClick = { sort = "default"; ordering = true }, modifier = Modifier.testTag("edit-order")) {
                            Icon(Icons.Rounded.SwapVert, null, tint = LocalEcho.current.text, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Order", color = LocalEcho.current.text)
                        }
                        TextButton(onClick = { selecting = true }, modifier = Modifier.testTag("playlist-select")) {
                            Icon(Icons.Rounded.Checklist, null, tint = LocalEcho.current.text, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Select", color = LocalEcho.current.text)
                        }
                    })
                }
                if (selecting) {
                    val chosen = shown.filterIndexed { i, t -> keyOf(t, i) in picked }
                    SelectBar(count = picked.size, allPicked = picked.size == shown.size,
                        onAll = { picked = if (picked.size == shown.size) emptySet() else shown.mapIndexed { i, t -> keyOf(t, i) }.toSet() },
                        onDone = { selecting = false; picked = emptySet() },
                        actions = listOfNotNull(
                            "Add to playlist" to { app.addToPlaylist = chosen },
                            "Add to queue" to { app.sync?.addToQueue(chosen); app.graph.toast("Added ${chosen.size} songs to the queue") },
                            if (canEdit) "Remove" to {
                                app.graph.scope.launch {
                                    try {
                                        for (t in chosen) t.entry_id?.let { app.graph.api.removeFromPlaylist(id, it) }
                                        app.graph.toast("Removed ${chosen.size} songs"); app.graph.libraryChanged()
                                    } catch (e: ApiException) { app.graph.toast(e.message); app.graph.libraryChanged() }
                                }
                                picked = emptySet()
                            } else null,
                        ))
                }
                if (q.isNotEmpty() && found.isEmpty()) Text("No songs here match \"$find\".", color = LocalEcho.current.muted, modifier = Modifier.padding(16.dp))
            }
            if (tracks.isEmpty()) item { EmptyState(Icons.Rounded.LibraryMusic, "This playlist is empty", "Add songs from any song's menu.") }
            itemsIndexed(shown, key = { i, t -> "e${t.entry_id ?: i}" }) { i, t ->
                val extras = if (canEdit && t.entry_id != null) listOf(MenuExtra("Remove from this playlist", Icons.Rounded.RemoveCircleOutline) {
                    app.graph.scope.launch {
                        try { app.graph.api.removeFromPlaylist(id, t.entry_id!!); app.graph.libraryChanged() } catch (e: ApiException) { app.graph.toast(e.message) }
                    }
                }) else emptyList()
                if (selecting) {
                    val k = keyOf(t, i)
                    SelectableRow(t, k in picked, { picked = if (k in picked) picked - k else picked + k }, Modifier.animateItem())
                } else TrackRow(t, onClick = { if (q.isEmpty()) playSorted(app, ctx, shown, tracks, sort, i) else app.sync?.playTracks(shown, i) }, menuExtras = extras, modifier = Modifier.animateItem())
            }
        }
        if (inviting) CollaborateDialog(app, p, onClose = { inviting = false }, onChanged = { app.graph.libraryChanged() })
        if (leaving) AlertDialog(
            onDismissRequest = { leaving = false },
            title = { Text("Leave ${p.name}?") },
            text = { Text("It leaves your library and you can't add songs to it any more, unless you're invited again.") },
            confirmButton = { TextButton(onClick = {
                leaving = false
                app.graph.scope.launch { try { app.graph.api.leavePlaylist(id); app.graph.libraryChanged(); app.back() } catch (e: ApiException) { app.graph.toast(e.message) } }
            }) { Text("Leave") } },
            dismissButton = { TextButton(onClick = { leaving = false }) { Text("Cancel") } },
        )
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
                    try { app.graph.api.deletePlaylist(id); app.graph.libraryChanged(); app.back() } catch (e: ApiException) { app.graph.toast(e.message) }
                }
            }) { Text("Delete") } },
            dismissButton = { TextButton(onClick = { deleting = false }) { Text("Cancel") } },
        )
    }
}

@Composable
fun LikedScreen() {
    val app = LocalApp.current
    val e = LocalEcho.current
    val l = rememberLoad("liked") { app.graph.api.likes().items }
    var sort by rememberSaveable { mutableStateOf("default") }
    LoadBox(l) { all ->
        // Songs unliked on this phone leave the list at once.
        val tracks = all.filter { app.liked(it) }
        PrefetchCovers(tracks)
        val shown = remember(tracks, sort) { sortTracks(tracks, sort) }
        val ctx = PlayContext("likes", "liked", "Liked Songs")
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 24.dp)) {
            item {
                CollectionHeader("Liked Songs", summary(tracks), tracks, { app.sync?.playContext(ctx, 0, tracks) }, { app.sync?.shuffleContext(ctx, tracks) },
                    { IconTile(Icons.Rounded.Favorite, listOf(e.mustard, e.accent), it, corner = 16.dp) }, kicker = "Playlist", tint = e.mustard,
                    autoKey = "liked")
                if (tracks.size > 1) SortRow(sort, "Recently added", { sort = it })
            }
            if (tracks.isEmpty()) item { EmptyState(Icons.Rounded.FavoriteBorder, "No liked songs yet", "Tap the heart on any song to save it here.") }
            itemsIndexed(shown, key = { _, t -> "l${t.id}" }) { i, t ->
                TrackRow(t, onClick = { playSorted(app, ctx, shown, tracks, sort, i) }, modifier = Modifier.animateItem())
            }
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
            { IconTile(Icons.Rounded.LibraryMusic, listOf(Color(0xFFFF9F1C), e.accent), it, corner = 16.dp) }, kicker = "Library", tint = e.accent)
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
        PrefetchCovers(tracks)
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 24.dp)) {
            item {
                CollectionHeader(d.name.ifBlank { name }, summary(tracks), tracks, { app.sync?.playContext(ctx, 0, tracks) }, { app.sync?.shuffleContext(ctx, tracks) },
                    { IconTile(Icons.Rounded.LibraryMusic, listOf(parseColor(d.color) ?: hashColor(name), lerp(parseColor(d.color) ?: hashColor(name), Color.Black, 0.4f)), it, corner = 16.dp) }, kicker = "Genre", tint = parseColor(d.color) ?: hashColor(name))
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
        PrefetchCovers(tracks)
        val ctx = PlayContext("mix", id, title)
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 24.dp)) {
            item {
                CollectionHeader(title, summary(tracks), tracks, { app.sync?.playContext(ctx, 0, tracks) }, { app.sync?.shuffleContext(ctx, tracks) },
                    { MosaicCover(tracks.mapNotNull { it.cover_id }.distinct().take(4), id, it, corner = 16.dp, label = title) }, kicker = "Made for you", coverId = tracks.firstOrNull()?.cover_id)
            }
            itemsIndexed(tracks, key = { i, t -> "m$i-${t.id}" }) { i, t -> TrackRow(t, onClick = { app.sync?.playContext(ctx, i, tracks) }) }
        }
    }
}
