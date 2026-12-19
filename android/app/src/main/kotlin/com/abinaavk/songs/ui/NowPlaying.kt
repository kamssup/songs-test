@file:OptIn(ExperimentalMaterial3Api::class)

package com.abinaavk.songs.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
    BackHandler { app.playerOpen = false }
    var sheet by remember { mutableStateOf<String?>(null) } // lyrics | queue | devices | sleep
    val base = rememberCoverColor(t?.cover_id, parseColor(t?.color) ?: hashColor((t?.album?.id ?: t?.id ?: 0).toString()))
    Box(
        Modifier.fillMaxSize().background(Brush.verticalGradient(0f to lerp(base, Color.Black, 0.25f), 0.65f to lerp(base, Color.Black, 0.82f), 1f to Color(0xFF0B0908)))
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
            Row(Modifier.fillMaxWidth().padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = { app.playerOpen = false }) { Icon(Icons.Rounded.KeyboardArrowDown, "Close player", tint = White, modifier = Modifier.size(32.dp)) }
                Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(contextLabel(s), color = WhiteMuted, style = MaterialTheme.typography.labelMedium, maxLines = 1)
                    Text(s.context?.title ?: "Your queue", color = White, style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                        maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.clickable { openContext(app, s) })
                }
                IconButton(onClick = { app.trackMenu(t) }) { Icon(Icons.Rounded.MoreVert, "More", tint = White) }
            }
            Spacer(Modifier.height(28.dp))
            Cover(t.cover_id, (t.album?.id ?: t.id).toString(), Modifier.fillMaxWidth().aspectRatio(1f).shadow(24.dp, RoundedCornerShape(8.dp)),
                size = 900, corner = 8.dp)
            Spacer(Modifier.height(32.dp))
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(t.title, color = White, style = MaterialTheme.typography.headlineSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    val line = artistLine(t)
                    if (line.isNotEmpty()) Text(line, color = WhiteMuted, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.clickable { (t.artist ?: t.artists.firstOrNull())?.takeIf { it.id > 0 }?.let { app.go("artist/${it.id}") } })
                }
                IconButton(onClick = { app.like(t, !t.liked) }) {
                    Icon(if (t.liked) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder, if (t.liked) "Unlike" else "Like",
                        tint = if (t.liked) e.accent else White, modifier = Modifier.size(28.dp))
                }
            }
            Spacer(Modifier.height(8.dp))
            SeekBar(app, t)
            Spacer(Modifier.height(4.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = { sync.toggleShuffle() }) {
                    Icon(Icons.Rounded.Shuffle, if (s.shuffle) "Shuffle on" else "Shuffle off", tint = if (s.shuffle) e.mustard else White, modifier = Modifier.size(28.dp))
                }
                IconButton(onClick = { sync.prev() }, modifier = Modifier.size(56.dp)) { Icon(Icons.Rounded.SkipPrevious, "Previous", tint = White, modifier = Modifier.size(44.dp)) }
                Box(Modifier.size(72.dp).clip(CircleShape).background(White).clickable { sync.togglePlay() }, contentAlignment = Alignment.Center) {
                    if (ui.buffering && ui.isActive && s.is_playing) CircularProgressIndicator(Modifier.size(30.dp), color = Color(0xFF121212), strokeWidth = 3.dp)
                    else Icon(if (s.is_playing) Icons.Rounded.Pause else Icons.Rounded.PlayArrow, if (s.is_playing) "Pause" else "Play", tint = Color(0xFF121212), modifier = Modifier.size(40.dp))
                }
                IconButton(onClick = { sync.next() }, modifier = Modifier.size(56.dp)) { Icon(Icons.Rounded.SkipNext, "Next", tint = White, modifier = Modifier.size(44.dp)) }
                IconButton(onClick = { sync.cycleRepeat() }) {
                    Icon(if (s.repeat == "one") Icons.Rounded.RepeatOne else Icons.Rounded.Repeat, "Repeat ${s.repeat}",
                        tint = if (s.repeat != "off") e.mustard else White, modifier = Modifier.size(28.dp))
                }
            }
            Spacer(Modifier.height(12.dp))
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Row(
                    Modifier.weight(1f).clip(RoundedCornerShape(8.dp)).clickable { sheet = "devices" }.padding(vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(if (other) deviceIcon(ui.activeDevice?.type ?: "computer") else Icons.Rounded.Devices, "Devices",
                        tint = if (other) e.mustard else WhiteMuted, modifier = Modifier.size(22.dp))
                    if (other) {
                        Spacer(Modifier.width(8.dp))
                        Text(ui.activeDevice?.name ?: "Another device", color = e.mustard, style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
                IconButton(onClick = { sheet = "sleep" }) { Icon(Icons.Rounded.Bedtime, "Sleep timer", tint = if (ui.sleep != null) e.mustard else WhiteMuted) }
                IconButton(onClick = { sheet = "queue" }) { Icon(Icons.AutoMirrored.Rounded.QueueMusic, "Queue", tint = WhiteMuted) }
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
            if (t.has_lyrics) {
                Spacer(Modifier.height(16.dp))
                LyricsCard(app, t, lerp(base, Color.Black, 0.35f)) { sheet = "lyrics" }
            }
            Spacer(Modifier.height(32.dp))
        }
    }
    when (sheet) {
        "lyrics" -> LyricsSheet(app, onClose = { sheet = null })
        "queue" -> QueueSheet(app, onClose = { sheet = null })
        "devices" -> DevicesSheet(app, onClose = { sheet = null })
        "sleep" -> SleepSheet(app, onClose = { sheet = null })
    }
}

private fun contextLabel(s: PlayerState): String = when (s.context?.type) {
    "album" -> "Playing from album"
    "playlist" -> "Playing from playlist"
    "artist" -> "Playing from artist"
    "likes" -> "Playing from playlist"
    "genre" -> "Playing from genre"
    "mix" -> "Playing from mix"
    "library" -> "Playing from your library"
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

/** The seek bar and times; only this part redraws as the song plays. */
@Composable
private fun SeekBar(app: AppUi, t: Track) {
    val sync = app.sync ?: return
    val pos = rememberPosition(app)
    var dragging by remember { mutableStateOf<Float?>(null) }
    val dur = t.duration_ms.coerceAtLeast(1)
    Slider(
        value = dragging ?: (pos.toFloat() / dur).coerceIn(0f, 1f),
        onValueChange = { dragging = it },
        onValueChangeFinished = { dragging?.let { sync.seekTo((it * dur).toLong()) }; dragging = null },
        colors = SliderDefaults.colors(thumbColor = White, activeTrackColor = White, inactiveTrackColor = Color.White.copy(alpha = 0.25f)),
        modifier = Modifier.height(32.dp),
    )
    Row(Modifier.fillMaxWidth()) {
        Text(Fmt.duration(dragging?.let { (it * dur).toLong() } ?: pos), color = WhiteMuted, style = MaterialTheme.typography.bodySmall)
        Spacer(Modifier.weight(1f))
        Text(Fmt.duration(t.duration_ms), color = WhiteMuted, style = MaterialTheme.typography.bodySmall)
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
    val pos = rememberPosition(app)
    val active = Lrc.activeIndex(lines, pos).coerceAtLeast(0)
    for (i in active until minOf(lines.size, active + 3)) {
        Text(lines[i].text.ifBlank { "♪" }, color = if (i == active) White else Color.White.copy(alpha = 0.55f),
            fontWeight = FontWeight.Bold, fontSize = 20.sp, lineHeight = 26.sp, modifier = Modifier.padding(vertical = 3.dp))
    }
}

@Composable
private fun DarkSheet(onClose: () -> Unit, content: @Composable () -> Unit) {
    val e = LocalEcho.current
    ModalBottomSheet(onDismissRequest = onClose, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true), containerColor = e.panel) { content() }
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
    val pos = rememberPosition(app)
    val active = Lrc.activeIndex(lines, pos)
    val list = rememberLazyListState()
    LaunchedEffect(active) { if (active > 2) list.animateScrollToItem(active - 2) }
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
    val upcoming = s.queue.drop(idx + 1)
    DarkSheet(onClose) {
        Row(Modifier.padding(horizontal = 20.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("Queue", style = MaterialTheme.typography.titleLarge, color = e.text, modifier = Modifier.weight(1f))
            if (upcoming.isNotEmpty()) TextButton(onClick = { sync.clearQueue() }) { Text("Clear", color = e.text) }
        }
        s.track?.let { cur ->
            Text("Now playing", color = e.text, style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(start = 20.dp, top = 8.dp, bottom = 4.dp))
            TrackRow(cur, onClick = {}, trailing = {})
        }
        Text("Next up", color = e.text, style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(start = 20.dp, top = 12.dp, bottom = 4.dp))
        if (upcoming.isEmpty()) Text("Nothing queued. Use \"Play next\" or \"Add to queue\" from any song's menu.", color = e.muted,
            modifier = Modifier.padding(horizontal = 20.dp, vertical = 12.dp))
        LazyColumn(Modifier.fillMaxWidth().height(400.dp)) {
            itemsIndexed(upcoming, key = { _, q -> q.qid }) { i, q ->
                val at = idx + 1 + i
                val label = when (q.source) { "queue" -> "Queued"; "autoplay" -> "Autoplay"; else -> null }
                TrackRow(q.track, onClick = { sync.jumpTo(q.qid) }, subtitle = listOfNotNull(artistLine(q.track).ifBlank { null }, label).joinToString(" • "), trailing = {
                    IconButton(onClick = { sync.moveInQueue(q.qid, maxOf(idx + 1, at - 1)) }, enabled = at > idx + 1) { Icon(Icons.Rounded.KeyboardArrowUp, "Move up", tint = e.muted) }
                    IconButton(onClick = { sync.removeFromQueue(q.qid) }) { Icon(Icons.Rounded.Close, "Remove from queue", tint = e.muted) }
                })
            }
        }
        Spacer(Modifier.height(12.dp))
    }
}

@Composable
private fun DevicesSheet(app: AppUi, onClose: () -> Unit) {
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
    DarkSheet(onClose) {
        Text("Play on", style = MaterialTheme.typography.titleLarge, color = e.text, modifier = Modifier.padding(horizontal = 20.dp))
        if (ui.local) Text("You're offline, so playback stays on this phone.", color = e.muted, modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp))
        Spacer(Modifier.height(8.dp))
        for (d in online) DeviceRow(app, d, onRename = { renaming = true }, onClose = onClose)
        if (offline.isNotEmpty()) {
            HorizontalDivider(Modifier.padding(vertical = 8.dp), color = e.line)
            Text("Not connected", color = e.muted, style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(horizontal = 20.dp, vertical = 4.dp))
            for (d in offline) DeviceRow(app, d, onRename = {}, onClose = onClose)
        }
        Spacer(Modifier.height(20.dp))
    }
    if (renaming) {
        var name by remember { mutableStateOf(ui.deviceName) }
        AlertDialog(
            onDismissRequest = { renaming = false },
            title = { Text("Name this phone") },
            text = { OutlinedTextField(name, { name = it.take(60) }, singleLine = true) },
            confirmButton = { TextButton(enabled = name.isNotBlank(), onClick = { renaming = false; sync.renameDevice(name) }) { Text("Save") } },
            dismissButton = { TextButton(onClick = { renaming = false }) { Text("Cancel") } },
        )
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
        for (m in listOf(5, 15, 30, 45, 60, 90)) SheetItem("$m minutes", Icons.Rounded.Bedtime) { sync.setSleep(m); onClose() }
        SheetItem("End of this song", Icons.Rounded.Bedtime) { sync.setSleep(null, endOfTrack = true); onClose() }
        if (cur != null) SheetItem("Turn off", Icons.Rounded.Close) { sync.setSleep(null); onClose() }
        Spacer(Modifier.height(20.dp))
    }
}
