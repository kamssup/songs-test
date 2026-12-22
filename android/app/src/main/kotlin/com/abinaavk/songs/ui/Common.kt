package com.abinaavk.songs.ui

import androidx.compose.material.icons.rounded.DownloadForOffline
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.draw.shadow

import android.graphics.drawable.BitmapDrawable
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.composed
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.Column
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
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.FavoriteBorder
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Shuffle
import androidx.compose.material.icons.rounded.WarningAmber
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
import androidx.compose.runtime.derivedStateOf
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
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.palette.graphics.Palette
import coil.compose.AsyncImage
import coil.imageLoader
import coil.request.ImageRequest
import com.abinaavk.songs.core.ApiException
import com.abinaavk.songs.core.Track
import com.abinaavk.songs.graph
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Close
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.Arrangement

// ---------------------------------------------------------------------- loading
sealed interface Load<out T> {
    data object Loading : Load<Nothing>
    data class Ok<T>(val value: T) : Load<T>
    data class Err(val message: String, val offline: Boolean) : Load<Nothing>
}

class Loader<T>(val state: Load<T>, val reload: () -> Unit) {
    val value: T? get() = (state as? Load.Ok<T>)?.value
}

/** The last data each screen showed, so going back to a screen shows it at once while it refreshes. */
private object ScreenCache {
    private val map = object : LinkedHashMap<String, Any>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Any>?) = size > 60
    }
    @Synchronized fun get(k: String): Any? = map[k]
    @Synchronized fun put(k: String, v: Any) { map[k] = v }
}

/**
 * Loads data for a screen; reloads when [keys] change, when the library changes, or on [Loader.reload].
 * A screen seen before opens with its last data straight away and updates when the fresh data arrives.
 */
@Suppress("UNCHECKED_CAST")
@Composable
fun <T> rememberLoad(vararg keys: Any?, block: suspend () -> T): Loader<T> {
    val graph = LocalContext.current.graph
    val libVersion by graph.libraryVersion.collectAsState()
    var tick by remember { mutableIntStateOf(0) }
    val cacheKey = remember(*keys) { "${graph.user.value?.id}|" + keys.joinToString("|") }
    var state by remember(*keys) { mutableStateOf<Load<T>>((ScreenCache.get(cacheKey) as T?)?.let { Load.Ok(it) } ?: Load.Loading) }
    LaunchedEffect(*keys, tick, libVersion) {
        if (state !is Load.Ok) {
            // the phone's copy first, so the screen shows at once (and offline); the server's answer follows
            val saved = runCatching { kotlinx.coroutines.withContext(com.abinaavk.songs.core.CacheOnly()) { block() } }.getOrNull()
            state = if (saved != null) Load.Ok(saved) else Load.Loading
        }
        try {
            val v = block()
            if (v != null) ScreenCache.put(cacheKey, v)
            state = Load.Ok(v)
        } catch (e: ApiException) {
            if (e.isAuth) graph.sessionEnded()
            if (state !is Load.Ok) state = Load.Err(e.message, e.isNetwork)
        }
    }
    return Loader(state) { tick++ }
}

@Composable
fun <T> LoadBox(loader: Loader<T>, modifier: Modifier = Modifier, content: @Composable (T) -> Unit) {
    when (val s = loader.state) {
        Load.Loading -> Box(modifier.fillMaxWidth().padding(48.dp), contentAlignment = Alignment.Center) {
            CircularProgressIndicator(color = LocalEcho.current.muted, strokeWidth = 3.dp)
        }
        is Load.Err -> ErrorState(s.message, s.offline, loader.reload, modifier)
        is Load.Ok -> content(s.value)
    }
}

@Composable
fun ErrorState(message: String, offline: Boolean, retry: () -> Unit, modifier: Modifier = Modifier) {
    if (offline) {
        // no connection and nothing kept on the phone for this page: a calm message in the middle of the screen
        val h = androidx.compose.ui.platform.LocalConfiguration.current.screenHeightDp
        Box(modifier.fillMaxWidth().heightIn(min = (h * 0.62f).dp), contentAlignment = Alignment.Center) {
            EmptyState(Icons.Rounded.CloudOff, "You're offline",
                "Songs you download or play lately still play, and playlists and lyrics you've opened are kept on this phone. This page comes back with the connection.") {
                OutlinedButton(onClick = retry) { Text("Try again", color = LocalEcho.current.text) }
            }
        }
        return
    }
    EmptyState(
        icon = if (offline) Icons.Rounded.CloudOff else Icons.Rounded.WarningAmber,
        title = if (offline) "You're offline" else "Something went wrong",
        text = if (offline) "Downloaded songs still play. Open Downloads, or try again when you're back online." else message,
        modifier = modifier,
    ) { OutlinedButton(onClick = retry) { Text("Try again", color = LocalEcho.current.text) } }
}

@Composable
fun EmptyState(icon: ImageVector, title: String, text: String, modifier: Modifier = Modifier, action: (@Composable () -> Unit)? = null) {
    val e = LocalEcho.current
    Column(modifier.fillMaxWidth().padding(horizontal = 32.dp, vertical = 48.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Icon(icon, null, tint = e.muted, modifier = Modifier.size(44.dp))
        Spacer(Modifier.height(12.dp))
        Text(title, style = MaterialTheme.typography.titleLarge, color = e.text, textAlign = TextAlign.Center)
        Spacer(Modifier.height(6.dp))
        Text(text, style = MaterialTheme.typography.bodyMedium, color = e.muted, textAlign = TextAlign.Center)
        if (action != null) { Spacer(Modifier.height(16.dp)); action() }
    }
}

// ---------------------------------------------------------------------- covers
/**
 * A cover image. The coloured placeholder sits underneath, so a song without art (or still loading) shows a
 * tinted tile with a note instead of a blank box. Uses the light AsyncImage, which keeps long lists smooth.
 */
@Composable
fun Cover(coverId: Long?, key: String, modifier: Modifier = Modifier, size: Int = 300, corner: Dp = 8.dp, label: String? = null,
          color: String? = null) {
    val ctx = LocalContext.current
    val graph = ctx.graph
    val px = coverPx(size)
    val request = remember(coverId, px) {
        graph.api.coverUrl(coverId, px)?.let { coverRequest(ctx, it, px) }
    }
    Box(modifier.clip(RoundedCornerShape(corner)), contentAlignment = Alignment.Center) {
        if (request == null) GeneratedArt(key, label, Modifier.fillMaxSize())
        else {
            // while a cover arrives, its own main colour stands in (sent with the song), so nothing flashes
            val bg = remember(color, key) { parseColor(color)?.let { lerp(it, Color.Black, 0.15f) } ?: lerp(hashColor(key), Color.Black, 0.35f) }
            Box(Modifier.fillMaxSize().background(bg))
            AsyncImage(model = request, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
        }
    }
}

/** Covers come in two sizes only (small for lists and grids, large for the player), so a cover shown on one screen
 *  is already in memory and on disk for the next. */
fun coverPx(size: Int): Int = if (size <= 300) 300 else 800

private fun coverRequest(ctx: android.content.Context, url: String, px: Int) =
    ImageRequest.Builder(ctx).data(url).size(px).memoryCacheKey(url).diskCacheKey(url).crossfade(100).build()

/** Loads a song list's covers ahead (once per list), so they show as soon as their rows scroll into view. */
@Composable
fun PrefetchCovers(tracks: List<Track>) {
    val ctx = LocalContext.current
    LaunchedEffect(tracks) { prefetchCovers(ctx, tracks.map { it.cover_id }) }
}

/** Fetches covers ahead into the memory and disk caches, so a list's covers are ready as it scrolls into view. */
fun prefetchCovers(ctx: android.content.Context, ids: List<Long?>, size: Int = 300, max: Int = 60) {
    val api = ctx.graph.api
    val loader = ctx.imageLoader
    ids.asSequence().filterNotNull().distinct().take(max).forEach { id ->
        val px = coverPx(size)
        api.coverUrl(id, px)?.let { loader.enqueue(coverRequest(ctx, it, px)) }
    }
}

/**
 * Art for a song or playlist without a cover: a two-colour gradient picked from its name, with the rings of a
 * record in one corner and a note (or the playlist's first letter) in the middle. Every song gets its own colours,
 * so a list of songs without covers still reads as different songs.
 */
@Composable
fun GeneratedArt(key: String, label: String? = null, modifier: Modifier = Modifier) {
    // graphite only: a shade picked from the name, a little darker at the bottom right
    val (a, b) = remember(key) { val c = hashColor(key); lerp(c, Color.White, 0.04f) to lerp(c, Color.Black, 0.3f) }
    Box(modifier.background(Brush.linearGradient(listOf(a, b))).drawBehind {
        val cx = size.width * 0.86f
        val cy = size.height * 0.88f
        val r = size.minDimension
        for ((i, f) in listOf(0.62f, 0.47f, 0.32f).withIndex()) {
            drawCircle(Color.White.copy(alpha = 0.07f + i * 0.02f), radius = r * f, center = androidx.compose.ui.geometry.Offset(cx, cy),
                style = androidx.compose.ui.graphics.drawscope.Stroke(width = r * 0.035f))
        }
    }, contentAlignment = Alignment.Center) {
        if (label != null && label.isNotBlank()) {
            Text(label.trim().take(1).uppercase(), color = Color(0xF2FFFFFF), fontWeight = FontWeight.Bold, fontSize = 24.sp)
        } else {
            Icon(Icons.Rounded.MusicNote, null, tint = Color(0xD9FFFFFF), modifier = Modifier.fillMaxSize(0.36f))
        }
    }
}

/** Whether to keep motion to a minimum (Settings > Content and display). */
val LocalReduceMotion = staticCompositionLocalOf { false }

/** A click that also shrinks the item a little while it is pressed, so taps feel physical. */
@OptIn(ExperimentalFoundationApi::class)
fun Modifier.pressable(onClick: () -> Unit, onLongClick: (() -> Unit)? = null, scaleTo: Float = 0.96f): Modifier = composed {
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val reduce = LocalReduceMotion.current
    val haptics = LocalHapticFeedback.current
    val scale by animateFloatAsState(if (pressed && !reduce) scaleTo else 1f, spring(stiffness = Spring.StiffnessMediumLow), label = "press")
    this
        .graphicsLayer { scaleX = scale; scaleY = scale }
        .combinedClickable(
            interactionSource = source, indication = LocalIndication.current, onClick = onClick,
            onLongClick = onLongClick?.let { f -> { haptics.performHapticFeedback(HapticFeedbackType.LongPress); f() } },
        )
}

/** Colours worked out from cover art, kept so each cover is read once. */
private object CoverColors {
    val cache = android.util.LruCache<Long, Int>(300)
}

/**
 * The main colour of a cover, for the tinted backgrounds of the player and album pages.
 * Gives [fallback] until the colour is known (and for songs without art).
 */
@Composable
fun rememberCoverColor(coverId: Long?, fallback: Color): Color {
    val ctx = LocalContext.current
    val graph = ctx.graph
    var found by remember(coverId) { mutableStateOf(coverId?.let { CoverColors.cache.get(it) }?.let { Color(it) }) }
    LaunchedEffect(coverId) {
        if (coverId == null || found != null) return@LaunchedEffect
        val url = graph.api.coverUrl(coverId, 300) ?: return@LaunchedEffect   // the list size: usually on disk already
        val result = runCatching { ctx.imageLoader.execute(ImageRequest.Builder(ctx).data(url).size(64).allowHardware(false).build()) }.getOrNull()
        val bmp = (result?.drawable as? BitmapDrawable)?.bitmap ?: return@LaunchedEffect
        val argb = withContext(Dispatchers.Default) {
            runCatching {
                val p = Palette.from(bmp).maximumColorCount(16).generate()
                vivid(p.getVibrantColor(p.getLightVibrantColor(p.getDominantColor(0))))
            }.getOrDefault(0)
        }
        if (argb != 0) { CoverColors.cache.put(coverId, argb); found = Color(argb) }
    }
    val animated by animateColorAsState(found ?: fallback, tween(400), label = "cover")
    return animated
}

/** The colour of the song playing, or of the last one played: playlist pages fade from it. */
@Composable
fun rememberNowColor(): Color {
    val graph = LocalContext.current.graph
    val s by graph.nowSong.collectAsState()
    return rememberCoverColor(s?.coverId, parseColor(s?.color) ?: hashColor(s?.key ?: "songs"))
}

/** The song playing's colour lifted for text on the dark background (the playing row's title, the lyrics line). */
@Composable
fun rememberNowInk(): Color = androidx.compose.ui.graphics.lerp(rememberNowColor(), Color.White, 0.3f)

/** Lifts a dull cover colour so tinted pages look rich and bright, but keeps white text readable on it. */
private fun vivid(argb: Int): Int {
    if (argb == 0) return 0
    val hsv = FloatArray(3)
    android.graphics.Color.colorToHSV(argb, hsv)
    if (hsv[1] < 0.12f) return android.graphics.Color.HSVToColor(floatArrayOf(hsv[0], hsv[1], hsv[2].coerceIn(0.35f, 0.6f)))  // greys stay grey
    hsv[1] = hsv[1].coerceIn(0.55f, 0.95f)
    hsv[2] = hsv[2].coerceIn(0.5f, 0.82f)
    return android.graphics.Color.HSVToColor(hsv)
}

/** Two-by-two cover grid for playlists and mixes. */
@Composable
fun MosaicCover(ids: List<Long>, key: String, modifier: Modifier = Modifier, corner: Dp = 8.dp, label: String? = null) {
    if (ids.size < 4) { Cover(ids.firstOrNull(), key, modifier, corner = corner, label = label); return }
    Column(modifier.clip(RoundedCornerShape(corner))) {
        for (r in 0..1) Row(Modifier.weight(1f)) {
            for (c in 0..1) Cover(ids[r * 2 + c], "$key$r$c", Modifier.weight(1f).fillMaxSize(), size = 150, corner = 0.dp)
        }
    }
}

/** A tile with a white icon on graphite, for Liked Songs, All songs and Downloaded ([colors] is no longer used). */
@Composable
fun IconTile(icon: ImageVector, @Suppress("UNUSED_PARAMETER") colors: List<Color> = emptyList(), modifier: Modifier = Modifier, corner: Dp = 8.dp) {
    val e = LocalEcho.current
    Box(modifier.clip(RoundedCornerShape(corner)).background(e.elev2), contentAlignment = Alignment.Center) {
        Icon(icon, null, tint = e.text, modifier = Modifier.fillMaxSize(0.42f))
    }
}

/** Artist names for a subtitle; empty instead of "Unknown artist" (the album name stands in when there is one). */
fun artistLine(t: Track): String {
    val names = t.artistNames
    if (names != "Unknown artist") return names
    return t.album?.title?.takeIf { it.isNotBlank() && it != t.title }.orEmpty()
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
    /** Extra entries for this song's menu here (for example "Remove from this playlist"). */
    menuExtras: List<MenuExtra> = emptyList(),
    trailing: (@Composable () -> Unit)? = null,
) {
    val e = LocalEcho.current
    val app = LocalApp.current
    // Each row watches only what changes it: the song playing, this song's download, and the connection.
    val nowState = app.graph.nowPlaying.collectAsState()
    val current by remember(track.id) { derivedStateOf { nowState.value.trackId == track.id } }
    val playing by remember(track.id) { derivedStateOf { nowState.value.trackId == track.id && nowState.value.playing } }
    val savedState = app.graph.downloads.songs.collectAsState()
    val s by remember(track.id) { derivedStateOf { savedState.value[track.id] } }
    val playedState = app.graph.downloads.played.collectAsState()
    val kept by remember(track.id) { derivedStateOf { track.id in playedState.value } }
    val online by app.graph.online.collectAsState()
    val haptics = LocalHapticFeedback.current
    val gray = dimmed ?: (!online && s?.done != true && !kept && !current)
    val sub = subtitle ?: artistLine(track)
    Row(
        modifier
            .fillMaxWidth()
            .combinedClickable(
                onClick = { if (gray && dimmed == null) app.graph.toast("That song isn't saved on this phone, so it can't play offline.") else onClick() },
                onLongClick = { haptics.performHapticFeedback(HapticFeedbackType.LongPress); app.trackMenu(track, menuExtras) },
            )
            .padding(start = 16.dp, end = 4.dp, top = 6.dp, bottom = 6.dp)
            .alpha(if (gray) 0.4f else 1f)
            .semantics { contentDescription = "${track.title} by ${track.artistNames}" },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (number != null) {
            Box(Modifier.width(30.dp), contentAlignment = Alignment.CenterStart) {
                if (current) Icon(Icons.Rounded.GraphicEq, null, tint = rememberNowInk(), modifier = Modifier.size(18.dp))
                else Text("$number", color = e.muted, style = MaterialTheme.typography.bodyMedium)
            }
            Spacer(Modifier.width(6.dp))
        }
        if (showCover) {
            Box {
                Cover(track.cover_id, (track.album?.id ?: track.id).toString(), Modifier.size(50.dp), size = 120, corner = 8.dp, color = track.color)
                if (current && number == null) Box(Modifier.size(50.dp).clip(RoundedCornerShape(8.dp)).background(Color(0x80000000)), contentAlignment = Alignment.Center) {
                    Icon(if (playing) Icons.Rounded.GraphicEq else Icons.Rounded.PlayArrow, null, tint = Color.White, modifier = Modifier.size(22.dp))
                }
            }
            Spacer(Modifier.width(12.dp))
        }
        Column(Modifier.weight(1f)) {
            Text(
                track.title, maxLines = 1, overflow = TextOverflow.Ellipsis,
                style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Medium, fontSize = 16.sp),
                color = if (current) rememberNowInk() else e.text,
            )
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 2.dp)) {
                if (s?.done == true) { Icon(Icons.Rounded.DownloadDone, "Downloaded", tint = e.text, modifier = Modifier.size(15.dp)); Spacer(Modifier.width(4.dp)) }
                else if (s?.pending == true) { Icon(Icons.Rounded.Downloading, "Downloading", tint = e.muted, modifier = Modifier.size(15.dp)); Spacer(Modifier.width(4.dp)) }
                if (track.explicit) {
                    Text("E", fontSize = 9.sp, color = e.bg, fontWeight = FontWeight.Bold,
                        modifier = Modifier.clip(RoundedCornerShape(2.dp)).background(e.muted).padding(horizontal = 4.dp))
                    Spacer(Modifier.width(5.dp))
                }
                if (sub.isNotEmpty()) Text(sub, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall, color = e.muted)
            }
        }
        if (trailing != null) trailing() else {
            // One tap to like, right beside the menu.
            val liked = app.liked(track)
            IconButton(onClick = { app.like(track, !liked) }, modifier = Modifier.size(44.dp).testTag("like-${track.id}")) {
                Icon(if (liked) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder, if (liked) "Unlike ${track.title}" else "Like ${track.title}",
                    tint = if (liked) LikeRed else e.muted, modifier = Modifier.size(22.dp))
            }
            IconButton(onClick = { app.trackMenu(track, menuExtras) }, modifier = Modifier.size(44.dp)) {
                Icon(Icons.Rounded.MoreVert, "More for ${track.title}", tint = e.muted)
            }
        }
    }
}

/** A row for a playlist, album or artist in Library and search. */
@Composable
fun ListRow(
    title: String,
    subtitle: String?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    titleColor: Color? = null,
    downloaded: Boolean = false,
    cover: @Composable (Modifier) -> Unit,
) {
    val e = LocalEcho.current
    Row(
        modifier.fillMaxWidth().pressable(onClick, scaleTo = 0.98f).padding(horizontal = 16.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        cover(Modifier.size(60.dp))
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Medium, fontSize = 16.sp), color = titleColor ?: e.text,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (!subtitle.isNullOrBlank()) Row(Modifier.padding(top = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                // a playlist that downloads its songs by themselves: a small mark before its line, as Spotify shows
                if (downloaded) {
                    Icon(Icons.Rounded.DownloadForOffline, "Downloaded", tint = e.text, modifier = Modifier.size(14.dp))
                    Spacer(Modifier.width(4.dp))
                }
                Text(subtitle, style = MaterialTheme.typography.bodySmall, color = e.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

/** A compact tile for the two-column grid at the top of Home. */
@Composable
fun QuickTile(title: String, onClick: () -> Unit, modifier: Modifier = Modifier, cover: @Composable (Modifier) -> Unit) {
    val e = LocalEcho.current
    Row(
        modifier.height(58.dp).pressable(onClick).clip(RoundedCornerShape(12.dp)).background(e.elev),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        cover(Modifier.size(58.dp))
        Text(title, style = MaterialTheme.typography.titleSmall.copy(fontSize = 13.sp, fontWeight = FontWeight.Bold), color = e.text, maxLines = 2,
            overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(horizontal = 10.dp))
    }
}

@Composable
fun SectionTitle(title: String, modifier: Modifier = Modifier, small: String? = null, action: (@Composable () -> Unit)? = null) {
    val e = LocalEcho.current
    Row(modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp, top = 24.dp, bottom = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(title, style = MaterialTheme.typography.headlineSmall, color = e.text, maxLines = 1, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f))
        if (small != null) { Spacer(Modifier.width(8.dp)); Text(small, style = MaterialTheme.typography.bodySmall, color = e.muted) }
        action?.invoke()
    }
}

/** The round play button: the accent, with dark ink. */
@Composable
fun PlayButton(onClick: () -> Unit, modifier: Modifier = Modifier, playing: Boolean = false, size: Dp = 56.dp, description: String? = null) {
    val e = LocalEcho.current
    Box(
        modifier.size(size).pressable(onClick, scaleTo = 0.9f)
            .clip(CircleShape).background(e.mustard),
        contentAlignment = Alignment.Center,
    ) {
        Icon(if (playing) Icons.Rounded.Pause else Icons.Rounded.PlayArrow, description ?: if (playing) "Pause" else "Play", tint = e.mustardInk,
            modifier = Modifier.size(size * 0.55f))
    }
}

/** Actions under a collection's title: extras on the left, Shuffle and the round Play button on the right. */
@Composable
fun PlayShuffle(onPlay: () -> Unit, onShuffle: () -> Unit, modifier: Modifier = Modifier, extra: (@Composable () -> Unit)? = null) {
    val e = LocalEcho.current
    Row(modifier.fillMaxWidth().padding(start = 4.dp, end = 16.dp, top = 4.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        extra?.invoke()
        Spacer(Modifier.weight(1f))
        val app = LocalApp.current
        val shuffleOn = rememberShuffleOn(app)
        ShuffleSwitch(shuffleOn, { toggleShuffle(app) }, size = 44.dp)
        Spacer(Modifier.width(12.dp))
        PlayButton({ if (shuffleOn) onShuffle() else onPlay() }, description = if (shuffleOn) "Play in shuffle" else "Play")
    }
}

/** A filter chip. */
@Composable
fun Pill(text: String, selected: Boolean, onClick: () -> Unit) {
    val e = LocalEcho.current
    Text(
        text,
        style = MaterialTheme.typography.labelLarge,
        color = if (selected) e.bg else e.text,
        modifier = Modifier.testTag("pill-$text").pressable(onClick, scaleTo = 0.94f).clip(CircleShape)
            // selected is white with dark text: amber is kept for play buttons, hearts and the song playing
            .then(if (selected) Modifier.background(e.text) else Modifier.background(e.elev))
            .padding(horizontal = 16.dp, vertical = 8.dp),
    )
}

@Composable
fun LinkText(text: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    TextButton(onClick = onClick, modifier = modifier) { Text(text) }
}

@Composable
fun SquareCard(title: String, subtitle: String?, onClick: () -> Unit, modifier: Modifier = Modifier, width: Dp = 150.dp, cover: @Composable (Modifier) -> Unit) {
    val e = LocalEcho.current
    Column(modifier.width(width).pressable(onClick).clip(RoundedCornerShape(12.dp)).padding(6.dp)) {
        cover(Modifier.fillMaxWidth().aspectRatio(1f).shadow(8.dp, RoundedCornerShape(12.dp), clip = false))
        Spacer(Modifier.height(8.dp))
        Text(title, maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleSmall.copy(fontSize = 14.sp), color = e.text)
        if (!subtitle.isNullOrBlank()) Text(subtitle, maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall, color = e.muted)
    }
}

// ---------------------------------------------------------------------- find and select (playlists, Liked Songs)
/** A slim search field for finding songs inside a list. */
@Composable
fun FindField(value: String, onChange: (String) -> Unit, hint: String, modifier: Modifier = Modifier) {
    val e = LocalEcho.current
    // It opens from the Find button, so the keyboard comes up with it: no second tap on the field.
    val focus = remember { androidx.compose.ui.focus.FocusRequester() }
    LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
    androidx.compose.material3.OutlinedTextField(
        value = value, onValueChange = { onChange(it.take(100)) }, singleLine = true,
        placeholder = { Text(hint, color = e.muted) },
        leadingIcon = { Icon(Icons.Rounded.Search, null, tint = e.muted) },
        trailingIcon = { if (value.isNotEmpty()) androidx.compose.material3.IconButton(onClick = { onChange("") }) { Icon(Icons.Rounded.Close, "Clear", tint = e.muted) } },
        shape = RoundedCornerShape(24.dp),
        textStyle = MaterialTheme.typography.bodyMedium,
        modifier = modifier.fillMaxWidth().height(52.dp).focusRequester(focus),
    )
}

/** Puts the keyboard on this field as soon as it appears: for a field that opens because the person asked to type. */
@Composable
fun Modifier.autoFocus(): Modifier {
    val focus = remember { androidx.compose.ui.focus.FocusRequester() }
    LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
    return this.focusRequester(focus)
}

/** The bar above a list while songs are being picked: how many, select all, the actions, and Done. */
@Composable
fun SelectBar(count: Int, allPicked: Boolean, onAll: () -> Unit, onDone: () -> Unit, actions: List<Pair<String, () -> Unit>>) {
    val e = LocalEcho.current
    Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp).testTag("select-bar")) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            androidx.compose.material3.TextButton(onClick = onAll) { Text(if (allPicked) "Select none" else "Select all", color = e.text) }
            Text(if (count == 0) "Tap songs to select them" else "$count selected", color = e.muted, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
            androidx.compose.material3.TextButton(onClick = onDone, modifier = Modifier.testTag("select-done")) { Text("Done", color = e.text) }
        }
        if (count > 0) Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for ((label, run) in actions) androidx.compose.material3.OutlinedButton(onClick = run) { Text(label, color = e.text) }
        }
    }
}

/** A song row with a check box, for picking many songs. */
@Composable
fun SelectableRow(t: Track, checked: Boolean, onToggle: () -> Unit, modifier: Modifier = Modifier) {
    val e = LocalEcho.current
    Row(modifier.fillMaxWidth().clickable(onClick = onToggle).padding(horizontal = 12.dp, vertical = 6.dp).testTag("select-row"),
        verticalAlignment = Alignment.CenterVertically) {
        androidx.compose.material3.Checkbox(checked = checked, onCheckedChange = { onToggle() },
            colors = androidx.compose.material3.CheckboxDefaults.colors(checkedColor = e.text, checkmarkColor = e.bg))
        Cover(t.cover_id, (t.album?.id ?: t.id).toString(), Modifier.size(44.dp), size = 120, corner = 6.dp, color = t.color)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(t.title, color = e.text, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(artistLine(t), color = e.muted, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}
