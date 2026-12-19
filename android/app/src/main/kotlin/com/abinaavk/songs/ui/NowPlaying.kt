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
import androidx.compose.material.icons.rounded.Lyrics
import androidx.compose.material.icons.rounded.MoreHoriz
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
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.abinaavk.songs.core.Device
import com.abinaavk.songs.core.Fmt
import com.abinaavk.songs.core.Lrc
import com.abinaavk.songs.core.SleepTimer
import kotlinx.coroutines.launch

/** Full-screen player, like the website's Now Playing on phones. */
@Composable
fun NowPlaying(app: AppUi) {
    val e = LocalEcho.current
    val ui by app.graph.player.ui.collectAsState()
    val s = ui.state
    val t = s?.track
    val sync = app.sync
    BackHandler { app.playerOpen = false }
    var sheet by remember { mutableStateOf<String?>(null) } // lyrics | queue | devices | sleep
    val pos = rememberPosition(app)
    var dragging by remember { mutableStateOf<Float?>(null) }
    val amb = parseColor(t?.color) ?: hashColor((t?.album?.id ?: t?.id ?: 0).toString())
    Box(
        Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(amb.copy(alpha = 0.9f), Color(0xFF1C1511), Color(0xFF130D0A))))
            .clickable(enabled = false) {},
    ) {
        if (t == null || s == null || sync == null) {
            Column(Modifier.fillMaxSize().statusBarsPadding(), horizontalAlignment = Alignment.CenterHorizontally) {
                IconButton(onClick = { app.playerOpen = false }, modifier = Modifier.align(Alignment.Start)) { Icon(Icons.Rounded.KeyboardArrowDown, "Close", tint = e.playerInk) }
                Spacer(Modifier.height(120.dp))
                Text("Nothing playing", color = e.playerInk, style = MaterialTheme.typography.titleLarge)
            }
            return@Box
        }
        Column(
            Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Row(Modifier.fillMaxWidth().padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = { app.playerOpen = false }) { Icon(Icons.Rounded.KeyboardArrowDown, "Close player", tint = e.playerInk, modifier = Modifier.size(30.dp)) }
                Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text("PLAYING FROM", color = e.mustard, style = MaterialTheme.typography.labelSmall, letterSpacing = 2.sp)
                    Text(s.context?.title ?: "Your queue", color = e.playerInk, fontFamily = Display, fontWeight = FontWeight.Bold, fontSize = 18.sp,
                        maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.clickable {
                            val c = s.context ?: return@clickable
                            when (c.type) {
                                "album" -> app.go("album/${c.id}"); "playlist" -> app.go("playlist/${c.id}"); "artist" -> app.go("artist/${c.id}")
                                "likes" -> app.go("liked"); "library" -> app.go("songs"); "genre" -> app.go("genre/${AppUi.enc(c.id)}")
                                "mix" -> app.go("mix/${AppUi.enc(c.id)}")
                            }
                        })
                }
                IconButton(onClick = { app.trackMenu(t) }) { Icon(Icons.Rounded.MoreHoriz, "More", tint = e.playerInk) }
            }
            Spacer(Modifier.height(16.dp))
            Cover(t.cover_id, (t.album?.id ?: t.id).toString(), Modifier.fillMaxWidth().aspectRatio(1f), size = 800, corner = 24.dp, label = t.album?.title ?: t.title)
            Spacer(Modifier.height(20.dp))
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(t.title, color = e.playerInk, fontFamily = Display, fontWeight = FontWeight.Bold, fontSize = 28.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Text(listOfNotNull(t.artistNames, t.album?.title?.ifBlank { null }).joinToString(" · "), color = e.mustard, style = MaterialTheme.typography.bodyLarge,
                        maxLines = 1, overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.clickable { (t.artist ?: t.artists.firstOrNull())?.takeIf { it.id > 0 }?.let { app.go("artist/${it.id}") } })
                }
                IconButton(onClick = { app.like(t, !t.liked) }) {
                    Icon(if (t.liked) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder, if (t.liked) "Unlike" else "Like", tint = if (t.liked) e.accent else e.playerInk, modifier = Modifier.size(28.dp))
                }
            }
            Spacer(Modifier.height(12.dp))
            val dur = t.duration_ms.coerceAtLeast(1)
            Slider(
                value = dragging ?: (pos.toFloat() / dur).coerceIn(0f, 1f),
                onValueChange = { dragging = it },
                onValueChangeFinished = { dragging?.let { sync.seekTo((it * dur).toLong()) }; dragging = null },
                colors = SliderDefaults.colors(thumbColor = e.onFeat, activeTrackColor = e.accent, inactiveTrackColor = e.playerTrack),
            )
            Row(Modifier.fillMaxWidth()) {
                Text(Fmt.duration(dragging?.let { (it * dur).toLong() } ?: pos), color = e.playerMuted, style = MaterialTheme.typography.bodySmall)
                Spacer(Modifier.weight(1f))
                Text(Fmt.duration(t.duration_ms), color = e.playerMuted, style = MaterialTheme.typography.bodySmall)
            }
            Spacer(Modifier.height(8.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly, verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = { sync.toggleShuffle() }) { Icon(Icons.Rounded.Shuffle, if (s.shuffle) "Shuffle on" else "Shuffle off", tint = if (s.shuffle) e.accent else e.playerInk) }
                IconButton(onClick = { sync.prev() }) { Icon(Icons.Rounded.SkipPrevious, "Previous", tint = e.playerInk, modifier = Modifier.size(36.dp)) }
                Box(Modifier.size(76.dp).clip(CircleShape).background(e.mustard).clickable { sync.togglePlay() }, contentAlignment = Alignment.Center) {
                    if (ui.buffering && ui.isActive && s.is_playing) CircularProgressIndicator(Modifier.size(34.dp), color = e.mustardInk, strokeWidth = 3.dp)
                    else Icon(if (s.is_playing) Icons.Rounded.Pause else Icons.Rounded.PlayArrow, if (s.is_playing) "Pause" else "Play", tint = e.mustardInk, modifier = Modifier.size(42.dp))
                }
                IconButton(onClick = { sync.next() }) { Icon(Icons.Rounded.SkipNext, "Next", tint = e.playerInk, modifier = Modifier.size(36.dp)) }
                IconButton(onClick = { sync.cycleRepeat() }) {
                    Icon(if (s.repeat == "one") Icons.Rounded.RepeatOne else Icons.Rounded.Repeat, "Repeat ${s.repeat}", tint = if (s.repeat != "off") e.accent else e.playerInk)
                }
            }
            Spacer(Modifier.height(12.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                Action("Devices", Icons.Rounded.Devices, ui.activeDevice?.id != ui.deviceId) { sheet = "devices" }
                Action("Lyrics", Icons.Rounded.Lyrics, false, enabled = t.has_lyrics) { sheet = "lyrics" }
                Action("Sleep", Icons.Rounded.Bedtime, ui.sleep != null) { sheet = "sleep" }
                Action("Queue", Icons.AutoMirrored.Rounded.QueueMusic, false) { sheet = "queue" }
            }
            if (s.active_device_id != null && s.active_device_id != ui.deviceId) {
                Text("Playing on ${ui.activeDevice?.name ?: "another device"}", color = e.mustard, style = MaterialTheme.typography.labelLarge,
                    modifier = Modifier.padding(top = 10.dp).clip(RoundedCornerShape(10.dp)).clickable { app.graph.scope.launch { sync.resumeHere() } }.padding(8.dp))
            }
            Spacer(Modifier.height(8.dp))
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.AutoMirrored.Rounded.VolumeUp, "Volume", tint = e.playerInk)
                var vol by remember(s.version) { mutableStateOf(sync.deviceVolume().toFloat()) }
                Slider(
                    vol, { vol = it }, valueRange = 0f..100f, modifier = Modifier.weight(1f).padding(start = 8.dp),
                    onValueChangeFinished = { sync.setVolume(vol.toInt()) },
                    colors = SliderDefaults.colors(thumbColor = e.onFeat, activeTrackColor = e.accent, inactiveTrackColor = e.playerTrack),
                )
            }
            Spacer(Modifier.height(24.dp))
        }
    }
    when (sheet) {
        "lyrics" -> LyricsSheet(app, onClose = { sheet = null })
        "queue" -> QueueSheet(app, onClose = { sheet = null })
        "devices" -> DevicesSheet(app, onClose = { sheet = null })
        "sleep" -> SleepSheet(app, onClose = { sheet = null })
    }
}

@Composable
private fun Action(label: String, icon: ImageVector, on: Boolean, enabled: Boolean = true, onClick: () -> Unit) {
    val e = LocalEcho.current
    Column(
        Modifier.clip(RoundedCornerShape(16.dp)).background(if (on) Color(0x33F3E7D3) else Color.Transparent)
            .clickable(enabled = enabled, onClick = onClick).padding(horizontal = 14.dp, vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(icon, null, tint = if (enabled) e.playerInk else e.playerMuted.copy(alpha = 0.4f))
        Text(label, color = if (enabled) e.playerInk else e.playerMuted.copy(alpha = 0.4f), fontSize = 12.sp)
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
    val pos = rememberPosition(app)
    DarkSheet(onClose) {
        Text("Lyrics", style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(horizontal = 20.dp))
        LoadBox(l) { ly ->
            val lines = remember(ly) { Lrc.parse(ly.lrc) }
            if (lines.isNotEmpty()) {
                val active = Lrc.activeIndex(lines, pos)
                val list = rememberLazyListState()
                LaunchedEffect(active) { if (active > 2) list.animateScrollToItem(active - 2) }
                LazyColumn(Modifier.fillMaxWidth().height(460.dp), state = list, contentPadding = PaddingValues(20.dp)) {
                    itemsIndexed(lines) { i, line ->
                        Text(
                            line.text.ifBlank { "♪" }, fontFamily = Display, fontWeight = FontWeight.Bold, fontSize = 22.sp,
                            color = if (i == active) e.text else e.muted.copy(alpha = 0.6f),
                            modifier = Modifier.fillMaxWidth().clickable { app.sync?.seekTo(line.timeMs) }.padding(vertical = 6.dp),
                        )
                    }
                }
            } else {
                Text(ly.text?.ifBlank { null } ?: "No lyrics for this song.", style = MaterialTheme.typography.bodyLarge, color = e.text,
                    modifier = Modifier.padding(20.dp).height(460.dp).verticalScroll(rememberScrollState()))
            }
        }
    }
}

@Composable
private fun QueueSheet(app: AppUi, onClose: () -> Unit) {
    val e = LocalEcho.current
    val ui by app.graph.player.ui.collectAsState()
    val s = ui.state ?: return
    val sync = app.sync ?: return
    val saved by app.graph.downloads.songs.collectAsState()
    val idx = s.queue_index
    val upcoming = s.queue.drop(idx + 1)
    DarkSheet(onClose) {
        Row(Modifier.padding(horizontal = 20.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("Up next", style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
            if (upcoming.isNotEmpty()) TextButton(onClick = { sync.clearQueue() }) { Text("Clear") }
        }
        s.track?.let { cur ->
            Text("Now playing", color = e.muted, style = MaterialTheme.typography.labelMedium, modifier = Modifier.padding(start = 20.dp, top = 4.dp))
            TrackRow(cur, onClick = {}, trailing = {})
        }
        HorizontalDivider()
        if (upcoming.isEmpty()) Text("Nothing queued. Use \"Play next\" or \"Add to queue\" from any song's menu.", color = e.muted,
            modifier = Modifier.padding(20.dp))
        LazyColumn(Modifier.fillMaxWidth().height(420.dp)) {
            itemsIndexed(upcoming, key = { _, q -> q.qid }) { i, q ->
                val at = idx + 1 + i
                val label = when (q.source) { "queue" -> " · Queued"; "autoplay" -> " · Autoplay"; else -> "" } + if (saved[q.track.id]?.done == true) " · Saved" else ""
                TrackRow(q.track, onClick = { sync.jumpTo(q.qid) }, subtitle = q.track.artistNames + label, trailing = {
                    IconButton(onClick = { sync.moveInQueue(q.qid, maxOf(idx + 1, at - 1)) }, enabled = at > idx + 1) { Icon(Icons.Rounded.KeyboardArrowUp, "Move up") }
                    IconButton(onClick = { sync.removeFromQueue(q.qid) }) { Icon(Icons.Rounded.Close, "Remove from queue") }
                })
            }
        }
    }
}

@Composable
private fun DevicesSheet(app: AppUi, onClose: () -> Unit) {
    val e = LocalEcho.current
    val ui by app.graph.player.ui.collectAsState()
    val sync = app.sync ?: return
    val devices = (ui.state?.devices ?: emptyList()).ifEmpty { ui.devices }
    var renaming by remember { mutableStateOf(false) }
    DarkSheet(onClose) {
        Text("Play on", style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(horizontal = 20.dp))
        if (ui.local) Text("You're offline, so playback stays on this phone.", color = e.muted, modifier = Modifier.padding(20.dp))
        for (d in devices.sortedWith(compareByDescending<Device> { it.id == ui.deviceId }.thenByDescending { it.online })) {
            val me = d.id == ui.deviceId
            val active = d.id == ui.state?.active_device_id
            ListItem(
                headlineContent = { Text(if (me) "${d.name} (this phone)" else d.name, color = if (active) e.accent else e.text) },
                supportingContent = { Text(when { active -> "Playing"; !d.online -> "Offline"; else -> "Ready" }, color = e.muted) },
                leadingContent = { Icon(deviceIcon(d.type), null, tint = if (active) e.accent else e.text) },
                trailingContent = {
                    if (active) Icon(Icons.Rounded.Check, "Playing here", tint = e.accent)
                    else if (me) IconButton(onClick = { renaming = true }) { Icon(Icons.Rounded.Edit, "Rename this phone") }
                },
                colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                modifier = Modifier.clickable(enabled = (d.online || me) && !active) {
                    if (me) app.graph.scope.launch { sync.resumeHere() } else sync.transferTo(d.id)
                    onClose()
                },
            )
        }
        Spacer(Modifier.height(16.dp))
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
        Text("Sleep timer", style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(horizontal = 20.dp))
        val cur = ui.sleep
        if (cur is SleepTimer.At) Text("Stops in ${Fmt.duration(cur.atMs - System.currentTimeMillis())}", color = e.muted, modifier = Modifier.padding(horizontal = 20.dp, vertical = 4.dp))
        for (m in listOf(5, 15, 30, 45, 60, 90)) SheetItem("$m minutes", Icons.Rounded.Bedtime) { sync.setSleep(m); onClose() }
        SheetItem("End of this song", Icons.Rounded.Bedtime) { sync.setSleep(null, endOfTrack = true); onClose() }
        if (cur != null) SheetItem("Turn off", Icons.Rounded.Close) { sync.setSleep(null); onClose() }
        Spacer(Modifier.height(16.dp))
        Text(" ", textAlign = TextAlign.Center)
    }
}
