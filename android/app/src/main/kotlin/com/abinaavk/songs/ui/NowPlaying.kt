@file:OptIn(ExperimentalMaterial3Api::class)

package com.abinaavk.songs.ui

import com.abinaavk.songs.playback.CastUi
import androidx.compose.material.icons.rounded.CastConnected
import androidx.compose.material.icons.rounded.Cast
import androidx.compose.foundation.lazy.items
import com.abinaavk.songs.core.shuffleMode
import com.abinaavk.songs.core.QueueEntry
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.material3.rememberSwipeToDismissBoxState
import androidx.compose.material3.SwipeToDismissBoxValue
import androidx.compose.material3.SwipeToDismissBox
import androidx.compose.material.icons.rounded.DragHandle
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.animation.togetherWith

import androidx.compose.material.icons.rounded.Lyrics
import androidx.compose.material.icons.rounded.Forward10
import androidx.compose.material.icons.rounded.Groups
import androidx.compose.material.icons.rounded.Replay10
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.State
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp

import android.content.Intent
import android.provider.Settings
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.offset
import androidx.compose.material.icons.rounded.Album
import androidx.compose.material.icons.rounded.Bluetooth
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material3.OutlinedButton
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.IntOffset
import kotlin.math.roundToInt
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.QueueMusic
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.Bedtime
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Computer
import androidx.compose.material.icons.rounded.Devices
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.FavoriteBorder
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PhoneAndroid
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Repeat
import androidx.compose.material.icons.rounded.RepeatOne
import androidx.compose.material.icons.rounded.Shuffle
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.SkipPrevious
import androidx.compose.material.icons.rounded.Speaker
import androidx.compose.material.icons.rounded.TabletAndroid
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.abinaavk.songs.core.Device
import com.abinaavk.songs.core.Fmt
import com.abinaavk.songs.core.Lrc
import com.abinaavk.songs.core.LyricLine
import com.abinaavk.songs.core.PlayerState
import com.abinaavk.songs.core.SleepTimer
import com.abinaavk.songs.core.Track
import kotlinx.coroutines.launch

private val White = Color.White
private val WhiteMuted = Color.White.copy(alpha = 0.7f)

/** Full-screen player: the cover's colour fades into black behind a large cover, the controls and a lyrics card. */
@Composable
fun NowPlaying(app: AppUi) {
    val e = LocalEcho.current
    val ui by app.graph.player.ui.collectAsState()
    val s = ui.state
    val t = s?.track
    val sync = app.sync
    // the next songs' large covers load ahead, so skipping shows the new cover at once
    val pctx = LocalContext.current
    val nextCovers = s?.queue?.drop(s.queue_index + 1)?.take(2)?.map { it.track.cover_id }
    LaunchedEffect(nextCovers) { nextCovers?.let { prefetchCovers(pctx, it, 800) } }
    BackHandler { app.playerOpen = false }
    val sheet = app.playerSheet // lyrics | queue | devices | sleep
    fun openSheet(name: String?) { app.playerSheet = name }
    val settings by app.graph.settings.values.collectAsState()
    val view = LocalView.current
    // the player is dark in both themes: white bar icons while it's open, the theme's again when it closes
    val darkTheme = LocalDarkTheme.current
    DisposableEffect(darkTheme) {
        val activity = view.context.findActivity()
        activity?.lightSystemBars(false)
        onDispose { activity?.lightSystemBars(!darkTheme) }
    }
    DisposableEffect(settings.keepScreenOn) {
        view.keepScreenOn = settings.keepScreenOn
        onDispose { view.keepScreenOn = false }
    }
    // Drag the cover or the top bar down to close the player.
    val scope = rememberCoroutineScope()
    val drag = remember { Animatable(0f) }
    val density = LocalDensity.current
    val closeAt = with(density) { 140.dp.toPx() }
    val dragState = rememberDraggableState { d -> scope.launch { drag.snapTo((drag.value + d).coerceAtLeast(0f)) } }
    val dragClose = Modifier.draggable(dragState, Orientation.Vertical, onDragStopped = { v ->
        if (drag.value > closeAt || v > 2500f) app.playerOpen = false else drag.animateTo(0f, spring(dampingRatio = 0.8f))
    })
    val base = rememberCoverColor(t?.cover_id, parseColor(t?.color) ?: hashColor((t?.album?.id ?: t?.id ?: 0).toString()))
    Box(
        Modifier.fillMaxSize().background(Brush.verticalGradient(0f to lerp(base, Color.Black, 0.05f), 0.5f to lerp(base, DarkEcho.player, 0.55f), 1f to DarkEcho.player))
            .offset { IntOffset(0, drag.value.roundToInt()) }
            .clickable(enabled = false) {}.testTag("now-playing"),
    ) {
        if (t == null || s == null || sync == null) {
            Column(Modifier.fillMaxSize().statusBarsPadding(), horizontalAlignment = Alignment.CenterHorizontally) {
                IconButton(onClick = { app.playerOpen = false }, modifier = Modifier.align(Alignment.Start)) { Icon(Icons.Rounded.KeyboardArrowDown, "Close", tint = White) }
                Spacer(Modifier.height(120.dp))
                Text("Nothing playing", color = White, style = MaterialTheme.typography.titleLarge)
            }
            return@Box
        }
        val other = s.active_device_id != null && s.active_device_id != ui.deviceId
        Column(
            Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().verticalScroll(rememberScrollState()).padding(horizontal = 24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Row(Modifier.fillMaxWidth().padding(top = 4.dp).then(dragClose), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = { app.playerOpen = false }) { Icon(Icons.Rounded.KeyboardArrowDown, "Close player", tint = White, modifier = Modifier.size(32.dp)) }
                Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                    val jam = ui.jam
                    Text(if (jam != null) "Listening together" else contextLabel(s), color = WhiteMuted, style = MaterialTheme.typography.labelMedium, maxLines = 1)
                    if (jam != null) {
                        Spacer(Modifier.height(2.dp))
                        JamPill(jam.code, onClick = { app.jamOpen = true })
                    } else Text(contextTitle(s), color = White, style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                        maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.clickable { openContext(app, s) })
                }
                IconButton(onClick = { app.trackMenu(t) }) { Icon(Icons.Rounded.MoreVert, "More", tint = White) }
            }
            Spacer(Modifier.height(28.dp))
            // Tap the cover for the lyrics (when the song has them).
            Cover(t.cover_id, (t.album?.id ?: t.id).toString(), Modifier.fillMaxWidth().aspectRatio(1f).then(dragClose).shadow(24.dp, RoundedCornerShape(20.dp))
                .clickable(enabled = t.has_lyrics, onClickLabel = "Show lyrics") { openSheet("lyrics") }.testTag("player-cover"),
                size = if (settings.dataSaver) 300 else 800, corner = 20.dp, color = t.color)
            Spacer(Modifier.height(32.dp))
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(t.title, color = White, style = MaterialTheme.typography.headlineSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    val line = artistLine(t)
                    if (line.isNotEmpty()) Text(line, color = WhiteMuted, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.clickable { (t.artist ?: t.artists.firstOrNull())?.takeIf { it.id > 0 }?.let { app.go("artist/${it.id}") } })
                }
                val liked = app.liked(t)
                IconButton(onClick = { app.like(t, !liked) }) {
                    Icon(if (liked) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder, if (liked) "Unlike" else "Like",
                        tint = if (liked) LikeRed else White, modifier = Modifier.size(28.dp))
                }
            }
            if (ui.weak) Text("Weak connection · the song carries on as soon as it loads", color = White, style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.SemiBold),
                modifier = Modifier.padding(top = 4.dp).testTag("player-weak"))
            Spacer(Modifier.height(8.dp))
            // In a Jam the server turns shuffle and repeat off, and guests control playback only when the host lets them.
            val inJam = ui.jam != null
            val control = ui.canControl
            SeekBar(app, t, enabled = control)
            Spacer(Modifier.height(4.dp))
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                // Shuffle is on or off, and the switch shows which: a lit green circle when on, a grey outline when off
                ShuffleSwitch(s.shuffleMode != "off", { toggleShuffle(app) }, Modifier.weight(1f).testTag("shuffle"), enabled = control, size = 46.dp, offColor = White)
                ControlButton(Icons.Rounded.Replay10, "Back 10 seconds", onClick = { sync.seekBy(-10_000) }, enabled = control, iconSize = 30.dp,
                    modifier = Modifier.testTag("back-10"))
                ControlButton(Icons.Rounded.SkipPrevious, "Previous", onClick = { sync.prev() }, enabled = control, iconSize = 40.dp)
                Box(Modifier.weight(1.7f), contentAlignment = Alignment.Center) {
                    Box(
                        Modifier.widthIn(max = 68.dp).fillMaxWidth().aspectRatio(1f).shadow(10.dp, CircleShape)
                            // the amber play button, the same as on every other screen
                            .clip(CircleShape).background(e.mustard).clickable { sync.togglePlay() },
                        contentAlignment = Alignment.Center,
                    ) {
                        if (ui.buffering && ui.isActive && s.is_playing) CircularProgressIndicator(Modifier.size(28.dp), color = e.mustardInk, strokeWidth = 3.dp)
                        else Icon(if (s.is_playing) Icons.Rounded.Pause else Icons.Rounded.PlayArrow, if (s.is_playing) "Pause" else "Play", tint = e.mustardInk, modifier = Modifier.size(38.dp))
                    }
                }
                ControlButton(Icons.Rounded.SkipNext, "Next", onClick = { sync.next() }, enabled = control, iconSize = 40.dp)
                ControlButton(Icons.Rounded.Forward10, "Forward 10 seconds", onClick = { sync.seekBy(10_000) }, enabled = control, iconSize = 30.dp,
                    modifier = Modifier.testTag("forward-10"))
                if (inJam) Spacer(Modifier.weight(1f))
                else ControlButton(if (s.repeat == "one") Icons.Rounded.RepeatOne else Icons.Rounded.Repeat, "Repeat ${s.repeat}", onClick = { sync.cycleRepeat() },
                    tint = if (s.repeat != "off") e.teal else White, iconSize = 26.dp)
            }
            if (inJam && !control) {
                Text("${ui.jam?.hostName ?: "The host"} controls playback in this Jam. You can still add songs.", color = WhiteMuted,
                    style = MaterialTheme.typography.bodySmall, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth().padding(top = 4.dp))
            }
            Spacer(Modifier.height(12.dp))
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Row(
                    Modifier.weight(1f).clip(RoundedCornerShape(8.dp)).clickable { openSheet("devices") }.padding(vertical = 8.dp).testTag("devices-btn"),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    val speaker = app.graph.player.cast.ui.collectAsState().value.connected.takeIf { !other }
                    Icon(if (other) deviceIcon(ui.activeDevice?.type ?: "computer") else if (speaker != null) Icons.Rounded.CastConnected else Icons.Rounded.Devices, "Devices",
                        tint = if (other || speaker != null) e.teal else WhiteMuted, modifier = Modifier.size(22.dp))
                    if (other || speaker != null) {
                        Spacer(Modifier.width(8.dp))
                        Text(speaker ?: ui.activeDevice?.name ?: "Another device", color = e.teal, style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
                if (ui.sleep != null) IconButton(onClick = { openSheet("sleep") }) { Icon(Icons.Rounded.Bedtime, "Sleep timer on", tint = e.teal) }
                if (t.has_lyrics) IconButton(onClick = { openSheet("lyrics") }, modifier = Modifier.testTag("lyrics-btn")) { Icon(Icons.Rounded.Lyrics, "Lyrics", tint = WhiteMuted) }
                IconButton(onClick = { app.jamOpen = true }, modifier = Modifier.testTag("jam-btn")) {
                    Icon(Icons.Rounded.Groups, if (ui.jam != null) "Jam ${ui.jam?.code}" else "Jam: listen together", tint = if (ui.jam != null) e.teal else WhiteMuted)
                }
                IconButton(onClick = { app.share(t) }) { Icon(Icons.Rounded.Share, "Share", tint = WhiteMuted) }
                IconButton(onClick = { openSheet("queue") }, modifier = Modifier.testTag("queue-btn")) { Icon(Icons.AutoMirrored.Rounded.QueueMusic, "Queue", tint = WhiteMuted) }
            }
            if (other) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.AutoMirrored.Rounded.VolumeUp, "Volume", tint = WhiteMuted)
                    var vol by remember(s.version) { mutableStateOf(sync.deviceVolume().toFloat()) }
                    Slider(
                        vol, { vol = it }, valueRange = 0f..100f, modifier = Modifier.weight(1f).padding(start = 8.dp),
                        onValueChangeFinished = { sync.setVolume(vol.toInt()) },
                        colors = SliderDefaults.colors(thumbColor = White, activeTrackColor = White, inactiveTrackColor = Color.White.copy(alpha = 0.25f)),
                    )
                }
            }
            val card = lerp(base, Color.Black, 0.35f)
            if (t.has_lyrics) {
                Spacer(Modifier.height(20.dp))
                LyricsCard(app, t, lerp(base, Color.Black, 0.3f)) { openSheet("lyrics") }
            }
            NextUpCard(app, s, card) { openSheet("queue") }
            AboutCard(app, t, card)
            Spacer(Modifier.height(32.dp))
        }
    }
    when (sheet) {
        "lyrics" -> LyricsSheet(app, onClose = { openSheet(null) })
        "queue" -> QueueSheet(app, onClose = { openSheet(null) })
        "devices" -> DevicesSheet(app, onClose = { openSheet(null) })
        "sleep" -> SleepSheet(app, onClose = { openSheet(null) })
    }
}

/** Where the song playing now came from: Autoplay and songs added to the queue aren't part of the album or playlist. */
private fun currentSource(s: PlayerState): String? = s.queue.getOrNull(s.queue_index)?.source

private fun contextTitle(s: PlayerState): String = when (currentSource(s)) {
    "autoplay" -> s.context?.title?.let { "Songs like $it" } ?: "Songs like what you played"
    "queue" -> "Your queue"
    else -> s.context?.title ?: "Your queue"
}

private fun contextLabel(s: PlayerState): String = when (currentSource(s)) {
    "autoplay" -> "Autoplay"
    "queue" -> "Playing from"
    else -> contextKind(s)
}

private fun contextKind(s: PlayerState): String = when (s.context?.type) {
    "album" -> "Playing from album"
    "playlist" -> "Playing from playlist"
    "artist" -> "Playing from artist"
    "likes" -> "Playing from playlist"
    "genre" -> "Playing from genre"
    "mix" -> "Playing from mix"
    "library" -> "Playing from your library"
    "jam" -> "Listening together"
    else -> "Playing"
}

private fun openContext(app: AppUi, s: PlayerState) {
    val c = s.context ?: return
    when (c.type) {
        "album" -> app.go("album/${c.id}"); "playlist" -> app.go("playlist/${c.id}"); "artist" -> app.go("artist/${c.id}")
        "likes" -> app.go("liked"); "library" -> app.go("songs"); "genre" -> app.go("genre/${AppUi.enc(c.id)}")
        "mix" -> app.go("mix/${AppUi.enc(c.id)}")
    }
}

/** One of the transport buttons: a wide touch area (its share of the row) with the icon in the middle. */
@Composable
private fun RowScope.ControlButton(
    icon: ImageVector, description: String, onClick: () -> Unit, modifier: Modifier = Modifier,
    enabled: Boolean = true, tint: Color = White, iconSize: Dp = 28.dp,
) {
    Box(
        modifier.weight(1f).height(56.dp).clip(CircleShape).clickable(enabled = enabled, role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, description, tint = if (enabled) tint else tint.copy(alpha = 0.35f), modifier = Modifier.size(iconSize))
    }
}

/**
 * The seek bar and times; only this part redraws as the song plays. It shows the song's loudness as bars (the
 * waveform) when the server has them, and the plain bar while they load or when it has none.
 */
@Composable
private fun SeekBar(app: AppUi, t: Track, enabled: Boolean) {
    val sync = app.sync ?: return
    val pos = rememberPosition(app)
    var dragging by remember { mutableStateOf<Float?>(null) }
    val dur = t.duration_ms.coerceAtLeast(1)
    var bars by remember(t.id) { mutableStateOf(app.graph.waveforms.cached(t.id)) }
    LaunchedEffect(t.id) { if (bars == null) bars = app.graph.waveforms.get(t.id) }
    val value = dragging ?: (pos.toFloat() / dur).coerceIn(0f, 1f)
    val shown = dragging?.let { (it * dur).toLong() } ?: pos
    val onChange: (Float) -> Unit = { dragging = it }
    val onDone: () -> Unit = { dragging?.let { sync.seekTo((it * dur).toLong()) }; dragging = null }
    val a11y = Modifier.semantics {
        contentDescription = "Song position"
        stateDescription = "${Fmt.duration(shown)} of ${Fmt.duration(t.duration_ms)}"
        progressBarRangeInfo = ProgressBarRangeInfo(value, 0f..1f)
        if (enabled) setProgress { f -> sync.seekTo((f.coerceIn(0f, 1f) * dur).toLong()); true } else disabled()
    }
    val b = bars
    if (b != null) WaveformBar(b, value, onChange, onDone, Modifier.fillMaxWidth().then(a11y).testTag("seek-bar"), enabled)
    else SlimSlider(value, onChange, onDone, Modifier.fillMaxWidth().then(a11y).testTag("seek-bar"), enabled = enabled)
    Row(Modifier.fillMaxWidth()) {
        Text(Fmt.duration(shown), color = WhiteMuted, style = MaterialTheme.typography.bodySmall, modifier = Modifier.testTag("position-text"))
        Spacer(Modifier.weight(1f))
        Text(Fmt.duration(t.duration_ms), color = WhiteMuted, style = MaterialTheme.typography.bodySmall)
    }
}

/** Taps and horizontal drags along a seek bar, as a fraction of its width (0..1). */
private fun Modifier.seekGestures(
    enabled: Boolean, width: () -> Int, onActive: (Boolean) -> Unit, onChange: State<(Float) -> Unit>, onDone: State<() -> Unit>,
): Modifier {
    if (!enabled) return this
    fun at(x: Float) = (x / width().coerceAtLeast(1)).coerceIn(0f, 1f)
    return this
        .pointerInput(Unit) {
            detectTapGestures(onTap = { o -> onChange.value(at(o.x)); onDone.value() })
        }
        .pointerInput(Unit) {
            detectHorizontalDragGestures(
                onDragStart = { o -> onActive(true); onChange.value(at(o.x)) },
                onDragEnd = { onActive(false); onDone.value() },
                onDragCancel = { onActive(false); onDone.value() },
            ) { change, _ -> change.consume(); onChange.value(at(change.position.x)) }
        }
}

/**
 * The waveform seek bar: one rounded bar per slice of the song, as tall as that part is loud. The part already
 * played is in the brand colours, the rest is dim. Tap or drag to seek, like the plain bar.
 */
@Composable
private fun WaveformBar(bars: List<Int>, value: Float, onChange: (Float) -> Unit, onDone: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true) {
    val e = LocalEcho.current
    var width by remember { mutableIntStateOf(1) }
    var active by remember { mutableStateOf(false) }
    val change = rememberUpdatedState(onChange)
    val done = rememberUpdatedState(onDone)
    // The bars rise from the line once they arrive (at once with Reduce motion).
    val reduce = LocalReduceMotion.current
    val grow = remember(bars) { Animatable(if (reduce) 1f else 0f) }
    LaunchedEffect(bars) { if (!reduce) grow.animateTo(1f, tween(450)) }
    // played bars are white, the rest dim, like the progress line everywhere else (no tint)
    val playedColors = listOf(White, White)
    val rest = White.copy(alpha = if (enabled) 0.28f else 0.18f)
    val head = White
    Canvas(
        modifier.height(44.dp).onSizeChanged { width = it.width.coerceAtLeast(1) }
            .seekGestures(enabled, { width }, { active = it }, change, done),
    ) {
        val n = bars.size.coerceAtLeast(1)
        val slot = size.width / n
        val barW = (slot * 0.62f).coerceAtLeast(1f)
        val mid = size.height / 2f
        val cut = value.coerceIn(0f, 1f) * size.width
        val k = grow.value
        val played = Brush.horizontalGradient(playedColors, startX = 0f, endX = size.width)
        for (i in bars.indices) {
            val h = (size.height * (0.1f + 0.9f * bars[i].coerceIn(0, 100) / 100f) * k).coerceAtLeast(barW.coerceAtMost(3f))
            val x = i * slot + (slot - barW) / 2f
            val topLeft = Offset(x, mid - h / 2f)
            val sz = Size(barW, h)
            val r = CornerRadius(barW / 2f, barW / 2f)
            if (x + barW / 2f <= cut) drawRoundRect(brush = played, topLeft = topLeft, size = sz, cornerRadius = r)
            else drawRoundRect(color = rest, topLeft = topLeft, size = sz, cornerRadius = r)
        }
        // A thin line marks the spot while dragging.
        if (active) drawRoundRect(color = head, topLeft = Offset(cut - 1.5.dp.toPx(), 0f), size = Size(3.dp.toPx(), size.height),
            cornerRadius = CornerRadius(2.dp.toPx(), 2.dp.toPx()))
    }
}

/**
 * A thin seek bar: a 4 dp line with a small round thumb that grows while you drag. Tap anywhere on it to jump.
 * (The Material slider's thick track with a gap looked out of place in the player.)
 */
@Composable
fun SlimSlider(value: Float, onChange: (Float) -> Unit, onDone: () -> Unit, modifier: Modifier = Modifier, color: Color = White, enabled: Boolean = true) {
    var width by remember { mutableIntStateOf(1) }
    var active by remember { mutableStateOf(false) }
    // The gestures outlive one drawing, so they call the newest callbacks (a new song has another length).
    val change = rememberUpdatedState(onChange)
    val done = rememberUpdatedState(onDone)
    val thumb by animateDpAsState(if (active) 16.dp else 12.dp, label = "thumb")
    val line by animateDpAsState(if (active) 6.dp else 4.dp, label = "line")
    val c = if (enabled) color else color.copy(alpha = 0.5f)
    Box(
        modifier
            .height(28.dp)
            .onSizeChanged { width = it.width.coerceAtLeast(1) }
            .seekGestures(enabled, { width }, { active = it }, change, done),
        contentAlignment = Alignment.CenterStart,
    ) {
        Box(Modifier.fillMaxWidth().height(line).clip(CircleShape).background(c.copy(alpha = 0.25f)))
        Box(Modifier.fillMaxWidth(value.coerceIn(0f, 1f)).height(line).clip(CircleShape).background(c))
        val d = LocalDensity.current
        Box(Modifier.offset { IntOffset((value.coerceIn(0f, 1f) * width - with(d) { thumb.toPx() } / 2).roundToInt(), 0) }
            .size(thumb).clip(CircleShape).background(c))
    }
}

/** The next songs in the queue, under the controls; tap for the whole queue. */
@Composable
private fun NextUpCard(app: AppUi, s: PlayerState, color: Color, onOpen: () -> Unit) {
    val next = s.queue.drop(s.queue_index + 1).take(3)
    if (next.isEmpty()) return
    Spacer(Modifier.height(16.dp))
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(color).clickable(onClick = onOpen).padding(vertical = 12.dp)) {
        Row(Modifier.padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("Next in queue", color = White, style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold), modifier = Modifier.weight(1f))
            Text("Open queue", color = WhiteMuted, style = MaterialTheme.typography.labelMedium)
        }
        Spacer(Modifier.height(6.dp))
        for (q in next) Row(Modifier.fillMaxWidth().clickable { app.sync?.jumpTo(q.qid) }.padding(horizontal = 16.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Cover(q.track.cover_id, (q.track.album?.id ?: q.track.id).toString(), Modifier.size(40.dp), size = 120, corner = 8.dp, color = q.track.color)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(q.track.title, color = White, style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium), maxLines = 1, overflow = TextOverflow.Ellipsis)
                val line = artistLine(q.track)
                if (line.isNotEmpty()) Text(line, color = WhiteMuted, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

/** The album and artists of the playing song, with its credits. */
@Composable
private fun AboutCard(app: AppUi, t: Track, color: Color) {
    val artists = t.artists.ifEmpty { listOfNotNull(t.artist) }.filter { it.id > 0 && it.name.isNotBlank() }
    val album = t.album?.takeIf { it.id > 0 && it.title.isNotBlank() }
    Spacer(Modifier.height(16.dp))
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(color).padding(vertical = 12.dp)) {
        Text("About this song", color = White, style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp))
        if (album != null) AboutRow(Icons.Rounded.Album, album.title, "Album") { app.go("album/${album.id}") }
        for (a in artists.take(4)) AboutRow(Icons.Rounded.Person, a.name, "Artist") { app.go("artist/${a.id}") }
        AboutRow(Icons.Rounded.Info, "Song credits", listOfNotNull(t.year?.toString(), t.genres.firstOrNull()).joinToString(" • ").ifBlank { "Who made it, and the file" }) {
            app.creditsTrack = t
        }
    }
}

@Composable
private fun AboutRow(icon: ImageVector, title: String, sub: String, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(40.dp).clip(CircleShape).background(Color.White.copy(alpha = 0.12f)), contentAlignment = Alignment.Center) {
            Icon(icon, null, tint = White, modifier = Modifier.size(20.dp))
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(title, color = White, style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium), maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(sub, color = WhiteMuted, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

/** A card under the controls showing the lines around the current one; tap for all the lyrics. */
@Composable
private fun LyricsCard(app: AppUi, t: Track, color: Color, onOpen: () -> Unit) {
    val l = rememberLoad("lyrics", t.id) { app.graph.api.lyrics(t.id) }
    val ly = l.value
    val lines = remember(ly) { Lrc.parse(ly?.lrc) }
    Column(
        Modifier.fillMaxWidth().heightIn(min = 120.dp).clip(RoundedCornerShape(12.dp)).background(color).clickable(onClick = onOpen).padding(16.dp),
    ) {
        Text("Lyrics", color = White, style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold))
        Spacer(Modifier.height(10.dp))
        when {
            lines.isNotEmpty() -> LyricsPreview(app, lines)
            !ly?.text.isNullOrBlank() -> Text(ly?.text.orEmpty(), color = White, style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                maxLines = 4, overflow = TextOverflow.Ellipsis)
            else -> Text("Loading…", color = WhiteMuted)
        }
    }
}

@Composable
private fun LyricsPreview(app: AppUi, lines: List<LyricLine>) {
    val pos = rememberPosition(app, everyMs = 150)
    val active = Lrc.activeIndex(lines, pos + 150).coerceAtLeast(0)
    // the line before stays faint above, so the move to the next line reads as a step, not a jump
    androidx.compose.animation.AnimatedContent(active, label = "lyrics",
        transitionSpec = { (androidx.compose.animation.slideInVertically { it / 3 } + androidx.compose.animation.fadeIn()) togetherWith
            (androidx.compose.animation.slideOutVertically { -it / 3 } + androidx.compose.animation.fadeOut()) }) { a ->
        Column {
            for (i in a until minOf(lines.size, a + 3)) {
                Text(lines[i].text.ifBlank { "♪" }, color = if (i == a) White else Color.White.copy(alpha = 0.55f),
                    fontWeight = FontWeight.Bold, fontSize = 20.sp, lineHeight = 26.sp, modifier = Modifier.padding(vertical = 3.dp))
            }
        }
    }
}

@Composable
private fun DarkSheet(onClose: () -> Unit, content: @Composable () -> Unit) {
    val e = LocalEcho.current
    ModalBottomSheet(onDismissRequest = onClose, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true), containerColor = e.panel) {
        Column(Modifier.fillMaxWidth().background(themeDots())) { content() }
    }
}

@Composable
private fun LyricsSheet(app: AppUi, onClose: () -> Unit) {
    val e = LocalEcho.current
    val ui by app.graph.player.ui.collectAsState()
    val t = ui.state?.track ?: return
    val l = rememberLoad("lyrics", t.id) { app.graph.api.lyrics(t.id) }
    DarkSheet(onClose) {
        Text("Lyrics", style = MaterialTheme.typography.titleLarge, color = e.text, modifier = Modifier.padding(horizontal = 20.dp))
        LoadBox(l) { ly ->
            val lines = remember(ly) { Lrc.parse(ly.lrc) }
            if (lines.isNotEmpty()) SyncedLyrics(app, lines)
            else Text(ly.text?.ifBlank { null } ?: "No lyrics for this song.", style = MaterialTheme.typography.bodyLarge, color = e.text,
                modifier = Modifier.padding(20.dp).height(460.dp).verticalScroll(rememberScrollState()))
        }
    }
}

@Composable
private fun SyncedLyrics(app: AppUi, lines: List<LyricLine>) {
    val e = LocalEcho.current
    val pos = rememberPosition(app, everyMs = 150)
    val active = Lrc.activeIndex(lines, pos + 150)
    val list = rememberLazyListState()
    // Follows the song, keeping the line a third of the way down; a person scrolling takes over until they stop.
    LaunchedEffect(active) {
        if (active < 0 || list.isScrollInProgress) return@LaunchedEffect
        val h = list.layoutInfo.viewportSize.height
        list.animateScrollToItem(active, scrollOffset = -(h / 3))
    }
    LazyColumn(Modifier.fillMaxWidth().height(480.dp), state = list, contentPadding = PaddingValues(20.dp)) {
        itemsIndexed(lines) { i, line ->
            Text(
                line.text.ifBlank { "♪" }, fontWeight = FontWeight.Bold, fontSize = 22.sp, lineHeight = 28.sp,
                color = if (i == active) e.text else e.muted.copy(alpha = 0.55f),
                modifier = Modifier.fillMaxWidth().clickable { app.sync?.seekTo(line.timeMs) }.padding(vertical = 6.dp),
            )
        }
    }
}

@Composable
private fun QueueSheet(app: AppUi, onClose: () -> Unit) {
    val e = LocalEcho.current
    val ui by app.graph.player.ui.collectAsState()
    val s = ui.state ?: return
    val sync = app.sync ?: return
    val idx = s.queue_index
    val control = ui.canControl
    val rest = s.queue.withIndex().drop(idx + 1)
    // Now playing, then Next in queue (songs someone added), then Next from the album or playlist, then Autoplay.
    val added = rest.filter { it.value.source == "queue" }
    val fromList = rest.filter { it.value.source != "queue" && it.value.source != "autoplay" }
    val auto = rest.filter { it.value.source == "autoplay" }
    DarkSheet(onClose) {
        Text(if (ui.jam != null) "Jam queue" else "Queue", style = MaterialTheme.typography.titleLarge, color = e.text, modifier = Modifier.padding(horizontal = 20.dp))
        LazyColumn(Modifier.fillMaxWidth().heightIn(max = 520.dp)) {
            s.track?.let { cur ->
                item(key = "h-now") { QueueHeading("Now playing") }
                item(key = "now") { TrackRow(cur, onClick = { sync.togglePlay() }, trailing = {}) }
            }
            if (added.isNotEmpty()) {
                item(key = "h-added") { QueueHeading("Next in queue", if (control) "Clear queue" else null) { askFirst("Clear the queue?", "The ${if (added.size == 1) "song" else "${added.size} songs"} you added to the queue will be removed. The song playing now keeps playing.", "Clear queue") { sync.clearQueue(addedOnly = true) } } }
                items(added, key = { it.value.qid }) { (at, q) -> QueueItemRow(app, q, at, idx, control) }
            }
            if (fromList.isNotEmpty()) {
                item(key = "h-list") {
                    QueueHeading(s.context?.title?.let { "Next from: $it" } ?: "Next up", if (control && added.isEmpty()) "Clear" else null) { askFirst("Clear what plays next?", "The songs after this one will be removed from what plays next. The song playing now keeps playing.", "Clear") { sync.clearQueue() } }
                }
                items(fromList, key = { it.value.qid }) { (at, q) -> QueueItemRow(app, q, at, idx, control) }
            }
            if (auto.isNotEmpty()) {
                item(key = "h-auto") { QueueHeading("Autoplay: songs like these") }
                items(auto, key = { it.value.qid }) { (at, q) -> QueueItemRow(app, q, at, idx, control) }
            }
            if (rest.isEmpty()) item(key = "empty") {
                Text("Nothing queued. Use \"Play next\" or \"Add to queue\" from any song's menu.", color = e.muted,
                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 12.dp))
            }
        }
        Spacer(Modifier.height(12.dp))
    }
}

@Composable
private fun QueueHeading(title: String, action: String? = null, onAction: () -> Unit = {}) {
    val e = LocalEcho.current
    Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 8.dp, top = 12.dp, bottom = 2.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(title, color = e.text, style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold), maxLines = 1,
            overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
        if (action != null) TextButton(onClick = onAction, modifier = Modifier.testTag("queue-clear")) { Text(action, color = e.text) }
    }
}

/** A song in the queue: tap to play it now, swipe it away to remove it, drag the handle to move it. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun QueueItemRow(app: AppUi, q: QueueEntry, at: Int, idx: Int, control: Boolean) {
    val e = LocalEcho.current
    val sync = app.sync ?: return
    val dismiss = rememberSwipeToDismissBoxState(confirmValueChange = { v ->
        if (v != SwipeToDismissBoxValue.Settled) { sync.removeFromQueue(q.qid); true } else false
    })
    val density = androidx.compose.ui.platform.LocalDensity.current
    val rowPx = with(density) { 62.dp.toPx() }
    var dragY by remember(q.qid) { mutableStateOf(0f) }
    SwipeToDismissBox(dismiss, enableDismissFromStartToEnd = false, backgroundContent = {
        Box(Modifier.fillMaxSize().background(e.danger.copy(alpha = 0.85f)).padding(end = 24.dp), contentAlignment = Alignment.CenterEnd) {
            Icon(Icons.Rounded.Close, "Remove", tint = Color.White)
        }
    }) {
        Box(Modifier.background(e.panel).offset { IntOffset(0, dragY.roundToInt()) }) {
            val sub = listOfNotNull(if (q.source == "smart") "Suggested" else null, artistLine(q.track).ifBlank { null }).joinToString(" • ")
            TrackRow(q.track, onClick = { sync.jumpTo(q.qid) }, subtitle = sub, trailing = {
                if (control) Box(
                    Modifier.size(44.dp).pointerInput(q.qid) {
                        detectVerticalDragGestures(
                            onDragEnd = {
                                val steps = (dragY / rowPx).roundToInt()
                                // a song moves within its own part (added songs, or the list), so the queue shown and
                                // the order that plays always agree
                                val all = app.graph.player.ui.value.state?.queue.orEmpty()
                                fun part(e: QueueEntry) = if (e.source == "queue") "queue" else if (e.source == "autoplay") "autoplay" else "list"
                                val mine = all.indices.filter { it > idx && part(all[it]) == part(q) }
                                val p0 = mine.indexOf(at)
                                if (steps != 0 && p0 >= 0) sync.moveInQueue(q.qid, mine[(p0 + steps).coerceIn(0, mine.size - 1)])
                                dragY = 0f
                            },
                            onDragCancel = { dragY = 0f },
                        ) { change, dy -> change.consume(); dragY += dy }
                    }.semantics { contentDescription = "Drag to move ${q.track.title}" },
                    contentAlignment = Alignment.Center,
                ) { Icon(Icons.Rounded.DragHandle, null, tint = e.muted) }
            })
        }
    }
}

@Composable
internal fun DevicesSheet(app: AppUi, onClose: () -> Unit) {
    val e = LocalEcho.current
    val ui by app.graph.player.ui.collectAsState()
    val sync = app.sync ?: return
    val all = (ui.state?.devices ?: emptyList()).ifEmpty { ui.devices }
    // One entry per name: the server already hides old copies; this also covers older servers.
    val devices = all.sortedWith(compareByDescending<Device> { it.id == ui.deviceId }.thenByDescending { it.online })
        .distinctBy { if (it.id == ui.deviceId || it.online) it.id else it.name.trim().lowercase() }
        .filter { d -> d.id == ui.deviceId || d.online || all.none { o -> o.online && o.id != d.id && o.name.trim().equals(d.name.trim(), ignoreCase = true) } }
    val online = devices.filter { it.id == ui.deviceId || it.online }
    val offline = devices.filter { it.id != ui.deviceId && !it.online }
    var renaming by remember { mutableStateOf(false) }
    val ctx = LocalContext.current
    val me = online.firstOrNull { it.id == ui.deviceId }
    val others = online.filter { it.id != ui.deviceId }
    val playingHere = ui.state?.active_device_id == null || ui.state?.active_device_id == ui.deviceId
    val hub = app.graph.player.cast
    val cast by hub.ui.collectAsState()
    DisposableEffect(Unit) { hub.look(true); onDispose { hub.look(false) } }
    val onPhone = playingHere && cast.connected == null
    DarkSheet(onClose) {
        Text("Connect", style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold), color = e.text, modifier = Modifier.padding(horizontal = 20.dp))
        if (ui.local) Text("You're offline, so playback stays on this phone.", color = e.muted, modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp))
        Spacer(Modifier.height(12.dp))
        // This phone, as a card with what it's playing.
        Row(
            Modifier.padding(horizontal = 16.dp).fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(e.elev)
                .clickable(enabled = !onPhone) {
                    // back from a speaker: the music carries on here, as it was asked for
                    val was = sync.livePlaying
                    if (cast.connected != null) hub.disconnect()
                    if (!playingHere || was) app.graph.scope.launch { sync.resumeHere() }
                    onClose()
                }.padding(16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text("This phone", style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold), color = e.text)
                val t = ui.state?.track
                Text(
                    if (onPhone && t != null) listOf(t.title, artistLine(t)).filter { it.isNotBlank() }.joinToString(" • ") else (me?.name ?: ui.deviceName),
                    color = if (onPhone && t != null) e.mustard else e.muted, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
            }
            IconButton(onClick = { renaming = true }) { Icon(Icons.Rounded.Edit, "Rename this phone", tint = e.muted) }
            Icon(Icons.Rounded.PhoneAndroid, null, tint = if (onPhone) e.mustard else e.text, modifier = Modifier.size(32.dp))
        }
        Spacer(Modifier.height(8.dp))
        CastRows(app, cast, onClose)
        // "signed in" read wrong above a list of devices that are signed in but not connected: say online instead
        if (others.isEmpty()) Text(if (offline.isEmpty()) "No other devices are signed in to Songs right now. Open Songs on a computer or another phone to play there."
            else "No other devices are online right now. Open Songs on one of them to play there.",
            color = e.muted, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp))
        else {
            Text("Other devices", color = e.muted, style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp))
            for (d in others) DeviceRow(app, d, onRename = {}, onClose = onClose)
        }
        if (offline.isNotEmpty()) {
            HorizontalDivider(Modifier.padding(vertical = 8.dp), color = e.line)
            Text("Not connected", color = e.muted, style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(horizontal = 20.dp, vertical = 4.dp))
            for (d in offline) DeviceRow(app, d, onRename = {}, onClose = onClose)
        }
        Spacer(Modifier.height(12.dp))
        OutlinedButton(
            onClick = { runCatching { ctx.startActivity(Intent(Settings.ACTION_BLUETOOTH_SETTINGS)) } },
            modifier = Modifier.padding(horizontal = 16.dp).fillMaxWidth().height(48.dp),
        ) {
            Icon(Icons.Rounded.Bluetooth, null, tint = e.text, modifier = Modifier.size(20.dp))
            Spacer(Modifier.width(8.dp))
            Text("Find Bluetooth devices", color = e.text)
        }
        Spacer(Modifier.height(20.dp))
    }
    if (renaming) {
        var name by remember { mutableStateOf(ui.deviceName) }
        AlertDialog(
            onDismissRequest = { renaming = false },
            title = { Text("Name this phone") },
            text = { OutlinedTextField(name, { name = it.take(60) }, singleLine = true, modifier = Modifier.autoFocus()) },
            confirmButton = { TextButton(enabled = name.isNotBlank(), onClick = { renaming = false; sync.renameDevice(name) }) { Text("Save") } },
            dismissButton = { TextButton(onClick = { renaming = false }) { Text("Cancel") } },
        )
    }
}

/** Chromecasts, Google speakers and TVs on this Wi-Fi. */
@Composable
private fun CastRows(app: AppUi, cast: CastUi, onClose: () -> Unit) {
    val e = LocalEcho.current
    val ui by app.graph.player.ui.collectAsState()
    val sync = app.sync ?: return
    val hub = app.graph.player.cast
    val connected = cast.connected
    // the connected one stays listed even when the search hasn't found it (again) yet
    val rows = (if (connected != null && cast.speakers.none { it.name == connected }) listOf(CastUi.Speaker("", connected, false)) else emptyList()) + cast.speakers
    if (rows.isEmpty()) return
    Text("Speakers and TVs", color = e.muted, style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp))
    for (s in rows) {
        val on = s.name == connected
        Row(
            Modifier.fillMaxWidth().clickable(enabled = !on && cast.connecting == null) { hub.connect(s); onClose() }
                .padding(horizontal = 20.dp, vertical = 12.dp).testTag("cast-row"),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(if (on) Icons.Rounded.CastConnected else if (s.tv) Icons.Rounded.Cast else Icons.Rounded.Speaker, null,
                tint = if (on) e.mustard else e.text, modifier = Modifier.size(28.dp))
            Spacer(Modifier.width(16.dp))
            Column(Modifier.weight(1f)) {
                Text(s.name, color = if (on) e.mustard else e.text, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(when { s.name == cast.connecting -> "Connecting…"; on -> "Connected"; else -> "Ready" }, color = e.muted, style = MaterialTheme.typography.bodySmall)
            }
            if (on) TextButton(onClick = { hub.disconnect(); onClose() }) { Text("Disconnect") }
        }
        if (on && ui.isActive) {
            val v = ui.state?.devices?.firstOrNull { it.id == ui.deviceId }?.volume ?: 0
            var vol by remember(v) { mutableStateOf(v.toFloat()) }
            Row(Modifier.padding(start = 64.dp, end = 20.dp).fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.AutoMirrored.Rounded.VolumeUp, null, tint = e.muted, modifier = Modifier.size(18.dp))
                Slider(
                    vol, { vol = it; sync.setVolume(it.toInt()) }, valueRange = 0f..100f,
                    modifier = Modifier.weight(1f).padding(start = 8.dp).semantics { contentDescription = "Volume for ${s.name}" },
                    colors = SliderDefaults.colors(thumbColor = e.text, activeTrackColor = e.mustard, inactiveTrackColor = e.line),
                )
            }
        }
    }
}

@Composable
private fun DeviceRow(app: AppUi, d: Device, onRename: () -> Unit, onClose: () -> Unit) {
    val e = LocalEcho.current
    val ui by app.graph.player.ui.collectAsState()
    val sync = app.sync ?: return
    val me = d.id == ui.deviceId
    val active = d.id == ui.state?.active_device_id
    val usable = (d.online || me) && !active
    Row(
        Modifier.fillMaxWidth().clickable(enabled = usable) {
            if (me) app.graph.scope.launch { sync.resumeHere() } else sync.transferTo(d.id)
            onClose()
        }.padding(horizontal = 20.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(deviceIcon(d.type), null, tint = if (active) e.mustard else if (usable || me) e.text else e.muted, modifier = Modifier.size(28.dp))
        Spacer(Modifier.width(16.dp))
        Column(Modifier.weight(1f)) {
            Text(if (me) "This phone" else d.name, color = if (active) e.mustard else if (d.online || me) e.text else e.muted,
                style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(when { me && active -> "${d.name} • Playing"; me -> d.name; active -> "Playing"; !d.online -> "Offline"; else -> "Ready" },
                color = e.muted, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (me) IconButton(onClick = onRename) { Icon(Icons.Rounded.Edit, "Rename this phone", tint = e.muted) }
        else if (active) Icon(Icons.Rounded.Check, "Playing here", tint = e.mustard)
    }
    // Each connected device has its own volume, set from here like on the website.
    if (!me && d.online) {
        var vol by remember(d.id, d.volume) { mutableStateOf((d.volume ?: 60).toFloat()) }
        Row(Modifier.padding(start = 64.dp, end = 20.dp).fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.AutoMirrored.Rounded.VolumeUp, null, tint = e.muted, modifier = Modifier.size(18.dp))
            Slider(
                vol, { vol = it; sync.setVolume(it.toInt(), d.id) }, valueRange = 0f..100f,
                modifier = Modifier.weight(1f).padding(start = 8.dp).semantics { contentDescription = "Volume for ${d.name}" },
                colors = SliderDefaults.colors(thumbColor = e.text, activeTrackColor = if (active) e.mustard else e.text, inactiveTrackColor = e.line),
            )
        }
    }
}

private fun deviceIcon(type: String): ImageVector = when (type) {
    "phone" -> Icons.Rounded.PhoneAndroid
    "tablet" -> Icons.Rounded.TabletAndroid
    "speaker", "tv" -> Icons.Rounded.Speaker
    else -> Icons.Rounded.Computer
}

@Composable
private fun SleepSheet(app: AppUi, onClose: () -> Unit) {
    val e = LocalEcho.current
    val ui by app.graph.player.ui.collectAsState()
    val sync = app.sync ?: return
    DarkSheet(onClose) {
        Text("Sleep timer", style = MaterialTheme.typography.titleLarge, color = e.text, modifier = Modifier.padding(horizontal = 20.dp))
        val cur = ui.sleep
        if (cur is SleepTimer.At) Text("Stops in ${Fmt.duration(cur.atMs - System.currentTimeMillis())}", color = e.muted, modifier = Modifier.padding(horizontal = 20.dp, vertical = 4.dp))
        for (m in listOf(5, 10, 15, 30, 45)) SheetItem("$m minutes", Icons.Rounded.Bedtime) { sync.setSleep(m); onClose() }
        SheetItem("1 hour", Icons.Rounded.Bedtime) { sync.setSleep(60); onClose() }
        SheetItem("End of track", Icons.Rounded.Bedtime) { sync.setSleep(null, endOfTrack = true); onClose() }
        if (cur != null) SheetItem("Turn off", Icons.Rounded.Close) { sync.setSleep(null); onClose() }
        Spacer(Modifier.height(20.dp))
    }
}
