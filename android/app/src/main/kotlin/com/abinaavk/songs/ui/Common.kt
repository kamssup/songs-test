package com.abinaavk.songs.ui

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CloudOff
import androidx.compose.material.icons.rounded.DownloadDone
import androidx.compose.material.icons.rounded.Downloading
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Shuffle
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.SubcomposeAsyncImage
import com.abinaavk.songs.core.ApiException
import com.abinaavk.songs.core.Fmt
import com.abinaavk.songs.core.Track
import com.abinaavk.songs.graph

// ---------------------------------------------------------------------- loading
sealed interface Load<out T> {
    data object Loading : Load<Nothing>
    data class Ok<T>(val value: T) : Load<T>
    data class Err(val message: String, val offline: Boolean) : Load<Nothing>
}

class Loader<T>(val state: Load<T>, val reload: () -> Unit) {
    val value: T? get() = (state as? Load.Ok<T>)?.value
}

/** Loads data for a screen; reloads when [keys] change, when the library changes, or on [Loader.reload]. */
@Composable
fun <T> rememberLoad(vararg keys: Any?, block: suspend () -> T): Loader<T> {
    val graph = LocalContext.current.graph
    val libVersion by graph.libraryVersion.collectAsState()
    var tick by remember { mutableIntStateOf(0) }
    var state by remember(*keys) { mutableStateOf<Load<T>>(Load.Loading) }
    LaunchedEffect(*keys, tick, libVersion) {
        if (state !is Load.Ok) state = Load.Loading
        state = try {
            Load.Ok(block())
        } catch (e: ApiException) {
            if (e.isAuth) graph.sessionEnded()
            Load.Err(e.message, e.isNetwork)
        }
    }
    return Loader(state) { tick++ }
}

@Composable
fun <T> LoadBox(loader: Loader<T>, modifier: Modifier = Modifier, content: @Composable (T) -> Unit) {
    when (val s = loader.state) {
        Load.Loading -> Box(modifier.fillMaxWidth().padding(48.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
        is Load.Err -> ErrorState(s.message, s.offline, loader.reload, modifier)
        is Load.Ok -> content(s.value)
    }
}

@Composable
fun ErrorState(message: String, offline: Boolean, retry: () -> Unit, modifier: Modifier = Modifier) {
    EmptyState(
        icon = if (offline) Icons.Rounded.CloudOff else Icons.Rounded.WarningAmber,
        title = if (offline) "You're offline" else "Something went wrong",
        text = if (offline) "Downloaded songs still play. Open Downloads, or try again when you're back online." else message,
        modifier = modifier,
    ) { OutlinedButton(onClick = retry) { Text("Try again") } }
}

@Composable
fun EmptyState(icon: ImageVector, title: String, text: String, modifier: Modifier = Modifier, action: (@Composable () -> Unit)? = null) {
    val e = LocalEcho.current
    Column(modifier.fillMaxWidth().padding(horizontal = 32.dp, vertical = 48.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Icon(icon, null, tint = e.muted, modifier = Modifier.size(44.dp))
        Spacer(Modifier.height(12.dp))
        Text(title, style = MaterialTheme.typography.titleLarge, color = e.text)
        Spacer(Modifier.height(6.dp))
        Text(text, style = MaterialTheme.typography.bodyMedium, color = e.muted, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
        if (action != null) { Spacer(Modifier.height(16.dp)); action() }
    }
}

// ---------------------------------------------------------------------- covers
@Composable
fun Cover(coverId: Long?, key: String, modifier: Modifier = Modifier, size: Int = 300, corner: Dp = 10.dp, label: String? = null) {
    val graph = LocalContext.current.graph
    val url = graph.api.coverUrl(coverId, size)
    val shape = RoundedCornerShape(corner)
    val fallback = @Composable {
        val c = hashColor(key)
        Box(
            Modifier.fillMaxSize().background(Brush.linearGradient(listOf(c.copy(alpha = 0.85f), c))),
            contentAlignment = Alignment.Center,
        ) {
            if (label != null) Text(label.take(2).uppercase(), color = Color(0xFFF8EFE0), fontFamily = Display, fontWeight = FontWeight.ExtraBold, fontSize = 20.sp)
            else Icon(Icons.Rounded.MusicNote, null, tint = Color(0xCCF8EFE0), modifier = Modifier.fillMaxSize(0.4f))
        }
    }
    Box(modifier.clip(shape)) {
        if (url == null) fallback() else SubcomposeAsyncImage(
            model = url, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize(),
            loading = { fallback() }, error = { fallback() },
        )
    }
}

/** Two-by-two cover grid for playlists and mixes. */
@Composable
fun MosaicCover(ids: List<Long>, key: String, modifier: Modifier = Modifier, corner: Dp = 12.dp, label: String? = null) {
    if (ids.size < 4) { Cover(ids.firstOrNull(), key, modifier, corner = corner, label = label); return }
    Column(modifier.clip(RoundedCornerShape(corner))) {
        for (r in 0..1) Row(Modifier.weight(1f)) {
            for (c in 0..1) Cover(ids[r * 2 + c], "$key$r$c", Modifier.weight(1f).fillMaxSize(), size = 96, corner = 0.dp)
        }
    }
}

// ---------------------------------------------------------------------- rows
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun TrackRow(
    track: Track,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    number: Int? = null,
    showCover: Boolean = true,
    /** null: gray out when this phone is offline and the song isn't downloaded (it can't play then). */
    dimmed: Boolean? = null,
    subtitle: String? = null,
    trailing: (@Composable () -> Unit)? = null,
) {
    val e = LocalEcho.current
    val app = LocalApp.current
    val ui by app.graph.player.ui.collectAsState()
    val saved by app.graph.downloads.songs.collectAsState()
    val online by app.graph.online.collectAsState()
    val current = ui.state?.track?.id == track.id
    val playing = current && ui.state?.is_playing == true
    val s = saved[track.id]
    val gray = dimmed ?: (!online && s?.done != true && !current)
    Row(
        modifier
            .fillMaxWidth()
            .combinedClickable(
                onClick = { if (gray && dimmed == null) app.graph.toast("That song isn't downloaded, so it can't play offline.") else onClick() },
                onLongClick = { app.trackMenu(track) },
            )
            .padding(start = 16.dp, end = 4.dp, top = 6.dp, bottom = 6.dp)
            .alpha(if (gray) 0.45f else 1f)
            .semantics { contentDescription = "${track.title} by ${track.artistNames}" },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (number != null) {
            Box(Modifier.width(28.dp), contentAlignment = Alignment.Center) {
                if (current) Icon(Icons.Rounded.GraphicEq, null, tint = e.accent, modifier = Modifier.size(18.dp))
                else Text("$number", color = e.muted, style = MaterialTheme.typography.bodySmall)
            }
            Spacer(Modifier.width(8.dp))
        }
        if (showCover) {
            Box {
                Cover(track.cover_id, (track.album?.id ?: track.id).toString(), Modifier.size(48.dp), size = 96, corner = 8.dp)
                if (current && number == null) Box(Modifier.size(48.dp).clip(RoundedCornerShape(8.dp)).background(Color(0x66000000)), contentAlignment = Alignment.Center) {
                    Icon(if (playing) Icons.Rounded.GraphicEq else Icons.Rounded.PlayArrow, null, tint = Color.White, modifier = Modifier.size(22.dp))
                }
            }
            Spacer(Modifier.width(12.dp))
        }
        Column(Modifier.weight(1f)) {
            Text(
                track.title, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleSmall,
                color = if (current) e.accent else e.text,
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (track.explicit) {
                    Text("E", fontSize = 9.sp, color = e.bg, fontWeight = FontWeight.Bold,
                        modifier = Modifier.clip(RoundedCornerShape(3.dp)).background(e.muted).padding(horizontal = 4.dp))
                    Spacer(Modifier.width(5.dp))
                }
                if (s?.done == true) { Icon(Icons.Rounded.DownloadDone, "Downloaded", tint = e.teal, modifier = Modifier.size(14.dp)); Spacer(Modifier.width(4.dp)) }
                else if (s?.pending == true) { Icon(Icons.Rounded.Downloading, "Downloading", tint = e.muted, modifier = Modifier.size(14.dp)); Spacer(Modifier.width(4.dp)) }
                Text(subtitle ?: track.artistNames, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall, color = e.muted)
            }
        }
        if (track.liked) Icon(Icons.Rounded.Favorite, "Liked", tint = e.accent, modifier = Modifier.padding(horizontal = 4.dp).size(16.dp))
        Text(Fmt.duration(track.duration_ms), style = MaterialTheme.typography.bodySmall, color = e.muted, modifier = Modifier.padding(horizontal = 6.dp))
        if (trailing != null) trailing() else IconButton(onClick = { app.trackMenu(track) }) {
            Icon(Icons.Rounded.MoreVert, "More for ${track.title}", tint = e.muted)
        }
    }
}

@Composable
fun SectionTitle(title: String, modifier: Modifier = Modifier, small: String? = null, action: (@Composable () -> Unit)? = null) {
    val e = LocalEcho.current
    Row(modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp, top = 22.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(title, style = MaterialTheme.typography.headlineSmall.copy(fontSize = 22.sp), color = e.text)
        if (small != null) { Spacer(Modifier.width(8.dp)); Text(small, style = MaterialTheme.typography.bodySmall, color = e.muted) }
        Spacer(Modifier.weight(1f))
        action?.invoke()
    }
}

/** The big "Play" (mustard) and "Shuffle" buttons on album, playlist and other pages. */
@Composable
fun PlayShuffle(onPlay: () -> Unit, onShuffle: () -> Unit, modifier: Modifier = Modifier, extra: (@Composable () -> Unit)? = null) {
    val e = LocalEcho.current
    Row(modifier.padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Button(onClick = onPlay, colors = ButtonDefaults.buttonColors(containerColor = e.mustard, contentColor = e.mustardInk), contentPadding = PaddingValues(horizontal = 22.dp, vertical = 10.dp)) {
            Icon(Icons.Rounded.PlayArrow, null); Spacer(Modifier.width(6.dp)); Text("Play")
        }
        OutlinedButton(onClick = onShuffle) { Icon(Icons.Rounded.Shuffle, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("Shuffle", color = e.text) }
        extra?.invoke()
    }
}

@Composable
fun Pill(text: String, selected: Boolean, onClick: () -> Unit) {
    val e = LocalEcho.current
    Text(
        text,
        style = MaterialTheme.typography.labelLarge,
        color = if (selected) e.bg else e.text,
        modifier = Modifier.testTag("pill-$text").clip(CircleShape).background(if (selected) e.text else e.elev).clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 8.dp),
    )
}

@Composable
fun LinkText(text: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    TextButton(onClick = onClick, modifier = modifier) { Text(text) }
}

@Composable
fun SquareCard(title: String, subtitle: String?, onClick: () -> Unit, modifier: Modifier = Modifier, width: Dp = 148.dp, cover: @Composable (Modifier) -> Unit) {
    val e = LocalEcho.current
    Column(modifier.width(width).clip(RoundedCornerShape(14.dp)).clickable(onClick = onClick).padding(6.dp)) {
        cover(Modifier.fillMaxWidth().aspectRatio(1f))
        Spacer(Modifier.height(8.dp))
        Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleSmall, color = e.text)
        if (!subtitle.isNullOrBlank()) Text(subtitle, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall, color = e.muted)
    }
}
