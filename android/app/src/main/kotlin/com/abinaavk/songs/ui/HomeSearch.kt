package com.abinaavk.songs.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Shuffle
import androidx.compose.material.icons.rounded.SystemUpdate
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.abinaavk.songs.core.Album
import com.abinaavk.songs.core.Artist
import com.abinaavk.songs.core.Compat
import com.abinaavk.songs.core.HomeCard
import com.abinaavk.songs.core.PlayContext
import com.abinaavk.songs.core.Playlist
import com.abinaavk.songs.core.SongsJson
import com.abinaavk.songs.core.Track
import com.abinaavk.songs.BuildConfig
import kotlinx.coroutines.delay

private val KINDS = listOf("all" to "All", "tracks" to "Songs", "albums" to "Albums", "mixes" to "Mixes", "playlists" to "Playlists", "artists" to "Artists")

@Composable
fun HomeScreen() {
    val app = LocalApp.current
    val home = rememberLoad("home") { app.graph.api.home() }
    val user by app.graph.user.collectAsState()
    var kind by rememberSaveable { mutableStateOf("all") }
    LazyColumn(Modifier.fillMaxSize().testTag("home-list"), contentPadding = PaddingValues(bottom = 24.dp)) {
        item { UpdateBanner() }
        item { CompatBanner() }
        when (val s = home.state) {
            Load.Loading -> item { LoadBox(home) {} }
            is Load.Err -> item { ErrorState(s.message, s.offline, home.reload) }
            is Load.Ok -> {
                val d = s.value
                val all = d.shelves
                item { Feature(d.greeting.ifBlank { "Welcome" }, all) }
                val kinds = KINDS.filter { (k, _) -> k == "all" || all.any { it.kind == k } }
                if (kinds.size > 2) item {
                    Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        for ((k, label) in kinds) Pill(label, kind == k) { kind = k }
                    }
                }
                if (all.isEmpty()) item {
                    EmptyState(Icons.Rounded.Search, "Your library is empty",
                        if (user?.isAdmin == true) "Upload some music to get started." else "No music has been published yet. You can contribute songs from the account menu.")
                }
                for (shelf in all.filter { kind == "all" || it.kind == kind }) {
                    when (shelf.kind) {
                        "tracks" -> {
                            val tracks = shelf.tracks()
                            item(key = "h-${shelf.id}") { SectionTitle(shelf.title, small = "${tracks.size} songs") }
                            itemsIndexed(tracks.take(if (kind == "tracks") 50 else 6), key = { i, t -> "${shelf.id}-$i-${t.id}" }) { i, t ->
                                TrackRow(t, onClick = { app.sync?.playTracks(tracks, i) })
                            }
                        }
                        else -> item(key = "h-${shelf.id}") {
                            SectionTitle(shelf.title)
                            LazyRow(contentPadding = PaddingValues(horizontal = 10.dp)) {
                                when (shelf.kind) {
                                    "albums" -> items(shelf.albums(), key = { it.id }) { AlbumCard(it) }
                                    "artists" -> items(shelf.artists(), key = { it.id }) { ArtistCard(it) }
                                    "mixes" -> items(shelf.cards(), key = { it.id }) { MixCard(it) }
                                    else -> items(shelf.cards(), key = { it.id + (it.type ?: "") }) { PlaylistCard(it) }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

/** The teal "on air" card at the top of Home, like the website. */
@Composable
private fun Feature(greeting: String, shelves: List<com.abinaavk.songs.core.Shelf>) {
    val app = LocalApp.current
    val e = LocalEcho.current
    val album = shelves.firstOrNull { it.id == "jump_back_in" }?.albums()?.firstOrNull()
    val fresh = shelves.firstOrNull { it.id == "recently_added" }?.tracks().orEmpty()
    val t = fresh.firstOrNull()
    Column(
        Modifier.padding(16.dp).fillMaxWidth().clip(RoundedCornerShape(26.dp)).background(e.teal).padding(20.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            when {
                album != null -> Cover(album.cover_id, album.id.toString(), Modifier.size(96.dp), corner = 16.dp, label = album.title)
                t != null -> Cover(t.cover_id, (t.album?.id ?: t.id).toString(), Modifier.size(96.dp), corner = 16.dp)
            }
            Spacer(Modifier.width(16.dp))
            Column(Modifier.weight(1f)) {
                Text(greeting.uppercase(), color = e.kicker, style = MaterialTheme.typography.labelMedium, letterSpacing = 2.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(album?.title ?: if (t != null) "Fresh on the shelf" else "Welcome to Songs", color = e.onFeat,
                    style = MaterialTheme.typography.headlineSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
        }
        Spacer(Modifier.height(12.dp))
        val artist = album?.album_artist?.ifBlank { null } ?: album?.artist?.name
        Text(
            when {
                album != null -> "Pick up where you left off${if (artist != null) " with $artist" else ""}."
                t != null -> "${t.title} by ${t.artistNames} is the newest song here."
                else -> "Your own little radio station. Add music to get it on air."
            },
            color = e.onFeat.copy(alpha = 0.9f), style = MaterialTheme.typography.bodyMedium,
        )
        Spacer(Modifier.height(14.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            if (album != null) {
                FeatButton("Play album", Icons.Rounded.PlayArrow) { app.sync?.playContext(PlayContext("album", album.id.toString(), album.title)) }
                FeatGhost("Open", null) { app.go("album/${album.id}") }
            } else if (t != null) {
                FeatButton("Play what's new", Icons.Rounded.PlayArrow) { app.sync?.playTracks(fresh, 0) }
                FeatGhost("Shuffle all", Icons.Rounded.Shuffle) { app.sync?.shuffleContext(PlayContext("library", "all", "All songs")) }
            }
        }
    }
}

@Composable
private fun FeatButton(text: String, icon: androidx.compose.ui.graphics.vector.ImageVector, onClick: () -> Unit) {
    val e = LocalEcho.current
    Button(onClick = onClick, colors = ButtonDefaults.buttonColors(containerColor = e.mustard, contentColor = e.mustardInk)) {
        Icon(icon, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text(text)
    }
}

@Composable
private fun FeatGhost(text: String, icon: androidx.compose.ui.graphics.vector.ImageVector?, onClick: () -> Unit) {
    val e = LocalEcho.current
    OutlinedButton(onClick = onClick, border = androidx.compose.foundation.BorderStroke(2.dp, e.onFeat)) {
        if (icon != null) { Icon(icon, null, Modifier.size(18.dp), tint = e.onFeat); Spacer(Modifier.width(6.dp)) }
        Text(text, color = e.onFeat)
    }
}

/** "A new version of Songs is ready" with an Update button. */
@Composable
fun UpdateBanner() {
    val app = LocalApp.current
    val e = LocalEcho.current
    val st by app.graph.updater.state.collectAsState()
    val rel = st.release
    if (!st.available || rel == null) return
    Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp).fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(e.mustard).padding(16.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Rounded.SystemUpdate, null, tint = e.mustardInk)
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text("Songs ${rel.version_name.ifBlank { rel.version_code.toString() }} is ready", color = e.mustardInk, style = MaterialTheme.typography.titleSmall)
                if (rel.notes.isNotBlank()) Text(rel.notes, color = e.mustardInk, style = MaterialTheme.typography.bodySmall, maxLines = 3, overflow = TextOverflow.Ellipsis)
            }
        }
        Spacer(Modifier.height(10.dp))
        if (st.downloading) {
            LinearProgressIndicator(progress = { st.progress }, modifier = Modifier.fillMaxWidth(), color = e.text, trackColor = e.mustard.copy(alpha = 0.4f))
        } else Button(onClick = { app.graph.updater.install() }, colors = ButtonDefaults.buttonColors(containerColor = e.text, contentColor = e.bg)) { Text("Update") }
        st.error?.let { Text(it, color = e.mustardInk, style = MaterialTheme.typography.bodySmall) }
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
        Compat.Status.SERVER_TOO_OLD -> "Your Songs server is older than this app. Music plays, but update the server (git pull and restart) for app updates and Google sign-in."
        Compat.Status.APP_TOO_OLD -> "Your server needs a newer version of this app. Update it from the banner above or in Settings."
        Compat.Status.OK -> return
    }
    Text(msg, color = e.text, style = MaterialTheme.typography.bodySmall,
        modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp).fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(e.elev).padding(12.dp))
}

// ---------------------------------------------------------------------- cards
@Composable
fun AlbumCard(a: Album) {
    val app = LocalApp.current
    SquareCard(a.title, a.album_artist?.ifBlank { null } ?: a.artist?.name, onClick = { app.go("album/${a.id}") }) {
        Cover(a.cover_id, a.id.toString(), it, corner = 14.dp, label = a.title)
    }
}

@Composable
fun ArtistCard(a: Artist) {
    val app = LocalApp.current
    SquareCard(a.name, "Artist", onClick = { app.go("artist/${a.id}") }) {
        Cover(a.image_id, "artist${a.id}", it.clip(CircleShape), corner = 200.dp, label = a.name)
    }
}

@Composable
fun MixCard(m: HomeCard) {
    val app = LocalApp.current
    SquareCard(m.label, "${m.track_count} songs", onClick = { app.go("mix/${AppUi.enc(m.id)}") }) {
        Box(it) {
            MosaicCover(m.cover_ids, m.id, Modifier.fillMaxSize(), label = m.label)
            Box(Modifier.fillMaxSize().clip(RoundedCornerShape(12.dp)).background((parseColor(m.color) ?: hashColor(m.id)).copy(alpha = 0.35f)))
        }
    }
}

@Composable
fun PlaylistCard(p: HomeCard) {
    val app = LocalApp.current
    val route = when {
        p.type == "library" || p.id == "all" -> "songs"
        p.type == "likes" || p.id == "liked" -> "liked"
        p.type == "downloads" || p.id == "downloads" -> "downloads"
        p.id.toLongOrNull() != null -> "playlist/${p.id}"
        else -> null
    }
    SquareCard(p.label, "${p.track_count} songs", onClick = { route?.let { if (it == "downloads") app.tab(it) else app.go(it) } }) {
        if (p.cover_ids.isNotEmpty()) MosaicCover(p.cover_ids, p.id, it, label = p.label) else Cover(p.cover_id, "pl${p.id}", it, corner = 12.dp, label = p.label)
    }
}

fun Playlist.asCard() = HomeCard(id = id.toString(), type = "playlist", name = name, track_count = track_count, cover_id = cover_id)

// ---------------------------------------------------------------------- search
@Composable
fun SearchScreen() {
    val app = LocalApp.current
    val e = LocalEcho.current
    var q by rememberSaveable { mutableStateOf("") }
    var debounced by rememberSaveable { mutableStateOf("") }
    LaunchedEffect(q) { delay(250); debounced = q.trim() }
    val genres = rememberLoad("genres") { app.graph.api.genres() }
    val results = rememberLoad(debounced) { if (debounced.isEmpty()) null else app.graph.api.search(debounced) }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 24.dp)) {
        item {
            TextField(
                q, { q = it }, singleLine = true, placeholder = { Text("Find a song, artist or album") },
                leadingIcon = { Icon(Icons.Rounded.Search, null) },
                trailingIcon = { if (q.isNotEmpty()) IconButton(onClick = { q = "" }) { Icon(Icons.Rounded.Close, "Clear") } },
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                shape = CircleShape,
                colors = TextFieldDefaults.colors(focusedContainerColor = e.panel, unfocusedContainerColor = e.panel,
                    focusedIndicatorColor = Color.Transparent, unfocusedIndicatorColor = Color.Transparent),
                modifier = Modifier.padding(16.dp).fillMaxWidth().border(2.dp, e.text, CircleShape),
            )
        }
        if (debounced.isEmpty()) {
            item { SectionTitle("Browse by genre") }
            val list = genres.value.orEmpty()
            items(list.chunked(2)) { pair ->
                Row(Modifier.padding(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    for (g in pair) {
                        Box(
                            Modifier.weight(1f).height(76.dp).padding(vertical = 4.dp).clip(RoundedCornerShape(14.dp))
                                .background(parseColor(g.color) ?: hashColor(g.name)).clickable { app.go("genre/${AppUi.enc(g.name)}") }.padding(12.dp),
                        ) {
                            Text(g.name, color = Color(0xFFF8EFE0), style = MaterialTheme.typography.titleMedium)
                            Text("${g.count} songs", color = Color(0xCCF8EFE0), style = MaterialTheme.typography.bodySmall, modifier = Modifier.align(Alignment.BottomStart))
                        }
                    }
                    if (pair.size == 1) Spacer(Modifier.weight(1f))
                }
            }
        } else when (val s = results.state) {
            Load.Loading -> item { LoadBox(results) {} }
            is Load.Err -> item { ErrorState(s.message, s.offline, results.reload) }
            is Load.Ok -> {
                val r = s.value ?: return@LazyColumn
                if (r.songs.isEmpty() && r.albums.isEmpty() && r.artists.isEmpty() && r.playlists.isEmpty()) item {
                    EmptyState(Icons.Rounded.Search, "No results", "Nothing matches \"$debounced\". Check the spelling or try fewer words.")
                }
                r.top?.let { top ->
                    if (top.type == "track") item {
                        val t = runCatching { SongsJson.decodeFromJsonElement(Track.serializer(), top.item) }.getOrNull()
                        if (t != null) { SectionTitle("Top result"); TrackRow(t, onClick = { app.sync?.playTracks(listOf(t), 0) }) }
                    }
                }
                if (r.songs.isNotEmpty()) {
                    item { SectionTitle("Songs") }
                    itemsIndexed(r.songs, key = { i, t -> "s$i-${t.id}" }) { i, t -> TrackRow(t, onClick = { app.sync?.playTracks(r.songs, i) }) }
                }
                if (r.artists.isNotEmpty()) item {
                    SectionTitle("Artists")
                    LazyRow(contentPadding = PaddingValues(horizontal = 10.dp)) { items(r.artists, key = { it.id }) { ArtistCard(it) } }
                }
                if (r.albums.isNotEmpty()) item {
                    SectionTitle("Albums")
                    LazyRow(contentPadding = PaddingValues(horizontal = 10.dp)) { items(r.albums, key = { it.id }) { AlbumCard(it) } }
                }
                if (r.playlists.isNotEmpty()) item {
                    SectionTitle("Playlists")
                    LazyRow(contentPadding = PaddingValues(horizontal = 10.dp)) { items(r.playlists, key = { it.id }) { PlaylistCard(it.asCard()) } }
                }
            }
        }
    }
}
