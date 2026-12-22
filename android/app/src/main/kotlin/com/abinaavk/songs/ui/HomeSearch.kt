package com.abinaavk.songs.ui

import com.abinaavk.songs.core.Fmt
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DownloadForOffline
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.LibraryMusic
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.SystemUpdate
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.platform.LocalContext
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.focus.focusRequester
import androidx.compose.foundation.border
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.abinaavk.songs.BuildConfig
import com.abinaavk.songs.core.Album
import com.abinaavk.songs.core.Artist
import com.abinaavk.songs.core.Compat
import com.abinaavk.songs.core.HomeCard
import com.abinaavk.songs.core.Playlist
import com.abinaavk.songs.core.Shelf
import com.abinaavk.songs.core.SongsJson
import com.abinaavk.songs.core.Track
import kotlinx.coroutines.delay

private val KINDS = listOf("all" to "All", "tracks" to "Songs", "albums" to "Albums", "mixes" to "Mixes", "playlists" to "Playlists", "artists" to "Artists")

/** A Home shelf with its items decoded once (decoding JSON while drawing made scrolling stutter). */
private sealed interface Row2 { val shelf: Shelf }
private data class TrackShelf(override val shelf: Shelf, val tracks: List<Track>) : Row2
private data class AlbumShelf(override val shelf: Shelf, val albums: List<Album>) : Row2
private data class ArtistShelf(override val shelf: Shelf, val artists: List<Artist>) : Row2
private data class CardShelf(override val shelf: Shelf, val cards: List<HomeCard>) : Row2

private fun homeGreeting(name: String?): String {
    val h = java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY)
    val part = when (h) { in 5..11 -> "Good morning"; in 12..16 -> "Good afternoon"; else -> "Good evening" }
    return name?.ifBlank { null }?.let { "$part, $it" } ?: part
}

private fun decode(s: Shelf): Row2? = runCatching {
    when (s.kind) {
        "tracks" -> TrackShelf(s, s.tracks())
        "albums" -> AlbumShelf(s, s.albums())
        "artists" -> ArtistShelf(s, s.artists())
        else -> CardShelf(s, s.cards())
    }
}.getOrNull()

@Composable
fun HomeScreen() {
    val app = LocalApp.current
    val home = rememberLoad("home") { app.graph.api.home() }
    val user by app.graph.user.collectAsState()
    var kind by rememberSaveable { mutableStateOf("all") }
    val saved by app.graph.downloads.songs.collectAsState()
    val downloaded = remember(saved) { saved.values.count { it.done } }
    val data = home.value
    val rows = remember(data) { data?.shelves?.mapNotNull { decode(it) }.orEmpty() }
    // every cover Home shows, fetched ahead in one go
    val hctx = LocalContext.current
    LaunchedEffect(rows) {
        prefetchCovers(hctx, rows.flatMap { r ->
            when (r) {
                is TrackShelf -> r.tracks.take(5).map { it.cover_id }
                is AlbumShelf -> r.albums.map { it.cover_id }
                is ArtistShelf -> r.artists.map { it.image_id }
                is CardShelf -> r.cards.flatMap { c -> listOf(c.cover_id) + c.cover_ids }
                else -> emptyList()
            }
        }, max = 120)
    }
    LazyColumn(Modifier.fillMaxSize().testTag("home-list"), contentPadding = PaddingValues(bottom = 24.dp)) {
        item { UpdateBanner() }
        item { CompatBanner() }
        item(key = "greet") {
            val e = LocalEcho.current
            // The server's greeting has the name in it ("Good evening, Abinaav"); until it comes, the time of day.
            Text(data?.greeting?.ifBlank { null } ?: homeGreeting(user?.display_name), color = e.text, fontSize = 30.sp, fontWeight = FontWeight.Bold,
                letterSpacing = (-0.8).sp, lineHeight = 34.sp, modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 10.dp).testTag("greeting"))
        }
        when (val s = home.state) {
            Load.Loading -> item { LoadBox(home) {} }
            is Load.Err -> item { ErrorState(s.message, s.offline, home.reload) }
            is Load.Ok -> {
                val shelves = s.value.shelves
                val kinds = KINDS.filter { (k, _) -> k == "all" || shelves.any { it.kind == k } }
                if (kinds.size > 2) item(key = "kinds") {
                    Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        for ((k, label) in kinds) Pill(label, kind == k) { kind = k }
                    }
                }
                if (kind == "all") item(key = "quick") { QuickGrid(rows, downloaded) }
                if (shelves.isEmpty()) item {
                    EmptyState(Icons.Rounded.Search, "Your library is empty",
                        if (user?.isAdmin == true) "Upload songs on the website to get started." else "No music has been published yet.")
                }
                for (r in rows.filter { kind == "all" || it.shelf.kind == kind }) {
                    when (r) {
                        is TrackShelf -> {
                            item(key = "h-${r.shelf.id}") { SectionTitle(r.shelf.title) }
                            itemsIndexed(r.tracks.take(if (kind == "tracks") 50 else 5), key = { i, t -> "${r.shelf.id}-$i-${t.id}" }) { i, t ->
                                TrackRow(t, onClick = { app.sync?.playTracks(r.tracks, i) })
                            }
                        }
                        else -> item(key = "h-${r.shelf.id}") {
                            SectionTitle(r.shelf.title)
                            LazyRow(contentPadding = PaddingValues(horizontal = 10.dp)) {
                                when (r) {
                                    is AlbumShelf -> items(r.albums, key = { it.id }) { AlbumCard(it) }
                                    is ArtistShelf -> items(r.artists, key = { it.id }) { ArtistCard(it) }
                                    is CardShelf -> if (r.shelf.kind == "mixes") items(r.cards, key = { it.id }) { MixCard(it) }
                                        else items(r.cards, key = { it.id + (it.type ?: "") }) { PlaylistCard(it) }
                                    else -> {}
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

/** The two-column grid of shortcuts at the top of Home: Liked Songs, All songs, Downloaded, and recent albums and playlists. */
@Composable
private fun QuickGrid(rows: List<Row2>, downloaded: Int) {
    val app = LocalApp.current
    val e = LocalEcho.current
    val tiles = remember(rows, downloaded) {
        val list = mutableListOf<Pair<String, String>>() // title to route
        list += "Liked Songs" to "liked"
        list += "All songs" to "songs"
        if (downloaded > 0) list += "Downloaded" to "downloads"
        rows.filterIsInstance<CardShelf>().flatMap { it.cards }.forEach { c ->
            val route = cardRoute(c) ?: return@forEach
            if (list.none { it.second == route }) list += c.label to route
        }
        rows.filterIsInstance<AlbumShelf>().flatMap { it.albums }.forEach { a -> if (list.none { it.second == "album/${a.id}" }) list += a.title to "album/${a.id}" }
        list.take(8)
    }
    val covers = remember(rows) {
        val m = mutableMapOf<String, @Composable (Modifier) -> Unit>()
        rows.filterIsInstance<CardShelf>().flatMap { it.cards }.forEach { c ->
            cardRoute(c)?.let { r -> m[r] = { mod -> if (c.cover_ids.isNotEmpty()) MosaicCover(c.cover_ids, c.id, mod, corner = 0.dp, label = c.label) else Cover(c.cover_id, "pl${c.id}", mod, corner = 0.dp, label = c.label) } }
        }
        rows.filterIsInstance<AlbumShelf>().flatMap { it.albums }.forEach { a -> m["album/${a.id}"] = { mod -> Cover(a.cover_id, a.id.toString(), mod, corner = 0.dp, label = a.title) } }
        m
    }
    Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        for (pair in tiles.chunked(2)) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                for ((title, route) in pair) {
                    QuickTile(title, onClick = { app.go(route) }, modifier = Modifier.weight(1f)) { m ->
                        when (route) {
                            "liked" -> IconTile(Icons.Rounded.Favorite, listOf(e.mustard, e.accent), m, corner = 0.dp)
                            "songs" -> IconTile(Icons.Rounded.LibraryMusic, listOf(Color(0xFFFF9F1C), e.accent), m, corner = 0.dp)
                            "downloads" -> IconTile(Icons.Rounded.DownloadForOffline, listOf(e.teal, Color(0xFF3D8BFF)), m, corner = 0.dp)
                            else -> (covers[route] ?: { mm -> Cover(null, route, mm, corner = 0.dp, label = title) })(m)
                        }
                    }
                }
                if (pair.size == 1) Spacer(Modifier.weight(1f))
            }
        }
    }
}

private fun cardRoute(p: HomeCard): String? = when {
    p.type == "library" || p.id == "all" -> "songs"
    p.type == "likes" || p.id == "liked" -> "liked"
    p.type == "downloads" || p.id == "downloads" -> "downloads"
    p.type == "mix" || p.id.contains(':') -> "mix/${AppUi.enc(p.id)}"
    p.id.toLongOrNull() != null -> "playlist/${p.id}"
    else -> null
}

/** "A new version of Songs is ready" with an Update button. */
@Composable
fun UpdateBanner() {
    val app = LocalApp.current
    val e = LocalEcho.current
    val st by app.graph.updater.state.collectAsState()
    val rel = st.release
    if (!st.available || rel == null) return
    Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp).fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(e.elev).padding(16.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Rounded.SystemUpdate, null, tint = e.mustard)
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text("Songs ${rel.version_name.ifBlank { rel.version_code.toString() }} is ready", color = e.text, style = MaterialTheme.typography.titleSmall)
                if (rel.notes.isNotBlank()) Text(rel.notes, color = e.muted, style = MaterialTheme.typography.bodySmall, maxLines = 3, overflow = TextOverflow.Ellipsis)
            }
        }
        Spacer(Modifier.height(10.dp))
        if (st.downloading) {
            LinearProgressIndicator(progress = { st.progress }, modifier = Modifier.fillMaxWidth(), color = e.mustard, trackColor = e.elev2)
        } else Button(onClick = { app.graph.updater.install() }, colors = ButtonDefaults.buttonColors(containerColor = e.mustard, contentColor = e.mustardInk)) { Text("Update") }
        st.error?.let { Text(it, color = e.danger, style = MaterialTheme.typography.bodySmall) }
    }
}

/** Says when the server and this app are out of step. */
@Composable
private fun CompatBanner() {
    val app = LocalApp.current
    val e = LocalEcho.current
    val cfg by app.graph.config.collectAsState()
    val c = cfg ?: return
    val msg = when (Compat.check(c, BuildConfig.VERSION_CODE)) {
        Compat.Status.SERVER_TOO_OLD -> "The Songs server is older than this app. Music plays, but app updates need the server updated too."
        Compat.Status.APP_TOO_OLD -> "The server needs a newer version of this app. Update it from the banner above or in Settings."
        Compat.Status.OK -> return
    }
    Text(msg, color = e.text, style = MaterialTheme.typography.bodySmall,
        modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp).fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(e.elev).padding(12.dp))
}

// ---------------------------------------------------------------------- cards
@Composable
fun AlbumCard(a: Album, onOpen: () -> Unit = {}) {
    val app = LocalApp.current
    SquareCard(a.title, a.album_artist?.ifBlank { null } ?: a.artist?.name, onClick = { onOpen(); app.go("album/${a.id}") }) {
        Cover(a.cover_id, a.id.toString(), it, corner = 6.dp, label = a.title)
    }
}

@Composable
fun ArtistCard(a: Artist, onOpen: () -> Unit = {}) {
    val app = LocalApp.current
    SquareCard(a.name, "Artist", onClick = { onOpen(); app.go("artist/${a.id}") }) {
        Cover(a.image_id, "artist${a.id}", it.clip(CircleShape), corner = 200.dp, label = a.name)
    }
}

@Composable
fun MixCard(m: HomeCard) {
    val app = LocalApp.current
    SquareCard(m.label, Fmt.count(m.track_count, "song"), onClick = { app.go("mix/${AppUi.enc(m.id)}") }) {
        Box(it) {
            MosaicCover(m.cover_ids, m.id, Modifier.fillMaxSize(), corner = 6.dp, label = m.label)
            Box(Modifier.fillMaxSize().clip(RoundedCornerShape(6.dp)).background((parseColor(m.color) ?: hashColor(m.id)).copy(alpha = 0.3f)))
            Text(m.label, color = Color.White, fontWeight = FontWeight.Bold, fontSize = 15.sp, maxLines = 2, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.align(Alignment.BottomStart).padding(8.dp).clip(RoundedCornerShape(4.dp)).background(Color(0x99000000)).padding(horizontal = 6.dp, vertical = 2.dp))
        }
    }
}

@Composable
fun PlaylistCard(p: HomeCard, onOpen: () -> Unit = {}) {
    val app = LocalApp.current
    val route = cardRoute(p)
    SquareCard(p.label, Fmt.count(p.track_count, "song"), onClick = { onOpen(); route?.let { app.go(it) } }) {
        if (p.cover_ids.isNotEmpty()) MosaicCover(p.cover_ids, p.id, it, corner = 6.dp, label = p.label) else Cover(p.cover_id, "pl${p.id}", it, corner = 6.dp, label = p.label)
    }
}

fun Playlist.asCard() = HomeCard(id = id.toString(), type = "playlist", name = name, track_count = track_count, cover_id = cover_id)

// ---------------------------------------------------------------------- search
@Composable
fun SearchScreen() {
    val app = LocalApp.current
    var q by rememberSaveable { mutableStateOf("") }
    var debounced by rememberSaveable { mutableStateOf("") }
    LaunchedEffect(q) { delay(250); debounced = q.trim() }
    val genres = rememberLoad("genres") { app.graph.api.genres() }
    val results = rememberLoad("search", debounced) { if (debounced.isEmpty()) null else app.graph.api.search(debounced) }
    val recent by app.graph.recentSearches.collectAsState()
    val keyboard = LocalSoftwareKeyboardController.current
    val field = remember { androidx.compose.ui.focus.FocusRequester() }
    // Home's search field opens this tab ready to type.
    LaunchedEffect(app.focusSearch) {
        if (app.focusSearch) { delay(60); runCatching { field.requestFocus() }; keyboard?.show(); app.focusSearch = false }
    }
    // A search is remembered when it's submitted, or when one of its results is opened.
    fun saveSearch() { if (debounced.isNotEmpty()) app.graph.addRecentSearch(debounced) }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 24.dp)) {
        item {
            val e = LocalEcho.current
            // The same outlined field as the website's search.
            TextField(
                q, { q = it }, singleLine = true,
                placeholder = { Text("Search your library", color = e.muted, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                leadingIcon = { Icon(Icons.Rounded.Search, null, tint = e.muted) },
                trailingIcon = { if (q.isNotEmpty()) IconButton(onClick = { q = "" }) { Icon(Icons.Rounded.Close, "Clear", tint = e.text) } },
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = {
                    val text = q.trim()
                    if (text.isNotEmpty()) { debounced = text; app.graph.addRecentSearch(text) }
                    keyboard?.hide()
                }),
                shape = CircleShape,
                colors = TextFieldDefaults.colors(
                    focusedContainerColor = Color.Transparent, unfocusedContainerColor = Color.Transparent,
                    focusedTextColor = e.text, unfocusedTextColor = e.text, cursorColor = e.text,
                    focusedIndicatorColor = Color.Transparent, unfocusedIndicatorColor = Color.Transparent,
                ),
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp).fillMaxWidth()
                    .border(2.dp, e.text.copy(alpha = 0.9f), CircleShape).focusRequester(field).testTag("search-field"),
            )
        }
        if (q.isEmpty() && recent.isNotEmpty()) {
            item(key = "recent-title") {
                SectionTitle("Recent searches", action = {
                    TextButton(onClick = { app.graph.clearRecentSearches() }, modifier = Modifier.testTag("recent-clear")) { Text("Clear", color = LocalEcho.current.muted) }
                })
            }
            items(recent, key = { "recent-$it" }) { term -> RecentSearchRow(term, onClick = { q = term; debounced = term; app.graph.addRecentSearch(term) }, onRemove = { app.graph.removeRecentSearch(term) }) }
        }
        if (debounced.isEmpty()) {
            item { SectionTitle("Browse all") }
            val list = genres.value.orEmpty()
            items(list.chunked(2)) { pair ->
                Row(Modifier.padding(horizontal = 16.dp, vertical = 5.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    for (g in pair) GenreTile(g.name, parseColor(g.color) ?: hashColor(g.name), Modifier.weight(1f)) { app.go("genre/${AppUi.enc(g.name)}") }
                    if (pair.size == 1) Spacer(Modifier.weight(1f))
                }
            }
        } else when (val s = results.state) {
            Load.Loading -> item { LoadBox(results) {} }
            is Load.Err -> item { ErrorState(s.message, s.offline, results.reload) }
            is Load.Ok -> {
                val r = s.value ?: return@LazyColumn
                if (r.songs.isEmpty() && r.albums.isEmpty() && r.artists.isEmpty() && r.playlists.isEmpty()) item {
                    EmptyState(Icons.Rounded.Search, "No results for \"$debounced\"", "Check the spelling, or try fewer words.")
                }
                r.top?.let { top ->
                    if (top.type == "track") item {
                        val t = remember(top) { runCatching { SongsJson.decodeFromJsonElement(Track.serializer(), top.item) }.getOrNull() }
                        if (t != null) { SectionTitle("Top result"); TrackRow(t, onClick = { saveSearch(); app.sync?.playTracks(listOf(t), 0) }) }
                    }
                }
                if (r.songs.isNotEmpty()) {
                    item { SectionTitle("Songs") }
                    itemsIndexed(r.songs, key = { i, t -> "s$i-${t.id}" }) { i, t -> TrackRow(t, onClick = { saveSearch(); app.sync?.playTracks(r.songs, i) }) }
                }
                if (r.artists.isNotEmpty()) item {
                    SectionTitle("Artists")
                    LazyRow(contentPadding = PaddingValues(horizontal = 10.dp)) { items(r.artists, key = { it.id }) { ArtistCard(it, onOpen = ::saveSearch) } }
                }
                if (r.albums.isNotEmpty()) item {
                    SectionTitle("Albums")
                    LazyRow(contentPadding = PaddingValues(horizontal = 10.dp)) { items(r.albums, key = { it.id }) { AlbumCard(it, onOpen = ::saveSearch) } }
                }
                if (r.playlists.isNotEmpty()) item {
                    SectionTitle("Playlists")
                    LazyRow(contentPadding = PaddingValues(horizontal = 10.dp)) { items(r.playlists, key = { it.id }) { PlaylistCard(it.asCard(), onOpen = ::saveSearch) } }
                }
            }
        }
    }
}

/** A recent search: tap to search again, or remove it with the cross. */
@Composable
private fun RecentSearchRow(term: String, onClick: () -> Unit, onRemove: () -> Unit) {
    val e = LocalEcho.current
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(start = 16.dp, end = 4.dp, top = 2.dp, bottom = 2.dp).testTag("recent-search"),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(40.dp).clip(CircleShape).background(e.elev), contentAlignment = Alignment.Center) {
            Icon(Icons.Rounded.History, null, tint = e.muted, modifier = Modifier.size(20.dp))
        }
        Spacer(Modifier.width(14.dp))
        Text(term, style = MaterialTheme.typography.bodyLarge, color = e.text, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
        IconButton(onClick = onRemove) { Icon(Icons.Rounded.Close, "Remove $term from recent searches", tint = e.muted) }
    }
}

/** A coloured genre tile with a tilted note in the corner. */
@Composable
private fun GenreTile(name: String, color: Color, modifier: Modifier, onClick: () -> Unit) {
    Box(modifier.height(96.dp).clip(RoundedCornerShape(8.dp)).background(color).clickable(onClick = onClick)) {
        Text(name, color = Color.White, fontWeight = FontWeight.Bold, fontSize = 17.sp, maxLines = 2, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(12.dp).padding(end = 30.dp))
        Box(
            Modifier.align(Alignment.BottomEnd).offset(x = 14.dp, y = 6.dp).size(64.dp).rotate(25f).clip(RoundedCornerShape(6.dp))
                .background(Color.White.copy(alpha = 0.18f)),
            contentAlignment = Alignment.Center,
        ) { Icon(Icons.Rounded.LibraryMusic, null, tint = Color.White.copy(alpha = 0.85f), modifier = Modifier.size(30.dp)) }
    }
}
