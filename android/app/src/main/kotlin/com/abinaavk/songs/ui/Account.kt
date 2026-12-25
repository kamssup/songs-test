package com.abinaavk.songs.ui

import androidx.compose.ui.focus.focusRequester
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.os.StatFs
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.Sync
import androidx.compose.material.icons.rounded.BatteryChargingFull
import androidx.compose.material.icons.rounded.AccountCircle
import androidx.compose.material.icons.rounded.AllInclusive
import androidx.compose.material.icons.rounded.Apps
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Dns
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.Animation
import androidx.compose.material.icons.rounded.BarChart
import androidx.compose.material.icons.rounded.Brightness6
import androidx.compose.material.icons.rounded.CloudOff
import androidx.compose.material.icons.rounded.DataSaverOn
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.Gavel
import androidx.compose.material.icons.rounded.Devices
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Email
import androidx.compose.material.icons.rounded.Equalizer
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Hearing
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Language
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.NewReleases
import androidx.compose.material.icons.rounded.PhoneAndroid
import androidx.compose.material.icons.rounded.PrivacyTip
import androidx.compose.material.icons.rounded.ScreenLockPortrait
import androidx.compose.material.icons.rounded.SignalCellularAlt
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material.icons.rounded.SystemUpdate
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.RadioButtonDefaults
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.annotation.ExperimentalCoilApi
import coil.imageLoader
import com.abinaavk.songs.BuildConfig
import com.abinaavk.songs.core.ApiException
import com.abinaavk.songs.core.Fmt
import com.abinaavk.songs.core.OtherAppsPassword
import com.abinaavk.songs.core.Session
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.longOrNull
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Share
import androidx.compose.runtime.saveable.rememberSaveable
import java.io.File
import java.text.DateFormat
import java.util.Date

// ---------------------------------------------------------------------- building blocks
@Composable
private fun Page(content: @Composable () -> Unit) {
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom = 32.dp)) { content() }
}

@Composable
private fun Group(title: String) {
    val e = LocalEcho.current
    Text(title, style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold, fontSize = 18.sp), color = e.text,
        modifier = Modifier.padding(start = 20.dp, end = 20.dp, top = 24.dp, bottom = 6.dp))
}

@Composable
private fun Note(text: String) {
    val e = LocalEcho.current
    Row(Modifier.padding(horizontal = 20.dp, vertical = 6.dp), verticalAlignment = Alignment.Top) {
        Icon(Icons.Rounded.Info, null, tint = e.muted, modifier = Modifier.padding(top = 2.dp).size(16.dp))
        Spacer(Modifier.width(8.dp))
        Text(text, style = MaterialTheme.typography.bodySmall, color = e.muted)
    }
}

/** A settings row: icon, title with an explanation under it, and an optional control on the right. */
@Composable
private fun SettingRow(icon: ImageVector?, title: String, hint: String? = null, onClick: (() -> Unit)? = null, trailing: (@Composable () -> Unit)? = null) {
    val e = LocalEcho.current
    Row(
        Modifier.fillMaxWidth().then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier).padding(horizontal = 20.dp, vertical = 13.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) {
            Icon(icon, null, tint = e.muted, modifier = Modifier.size(24.dp))
            Spacer(Modifier.width(18.dp))
        }
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge, color = e.text)
            if (!hint.isNullOrBlank()) Text(hint, style = MaterialTheme.typography.bodySmall, color = e.muted, modifier = Modifier.padding(top = 2.dp))
        }
        if (trailing != null) { Spacer(Modifier.width(12.dp)); trailing() }
    }
}

@Composable
private fun SwitchRow(icon: ImageVector?, title: String, hint: String?, checked: Boolean, onChange: (Boolean) -> Unit) {
    SettingRow(icon, title, hint, onClick = { onChange(!checked) }) { SongsSwitch(checked, onChange) }
}

@Composable
private fun SongsSwitch(checked: Boolean, onChange: (Boolean) -> Unit) {
    val e = LocalEcho.current
    Switch(checked, onChange, colors = SwitchDefaults.colors(checkedTrackColor = e.text, checkedThumbColor = e.bg))
}

@Composable
private fun RadioRow(title: String, hint: String?, selected: Boolean, onClick: () -> Unit) {
    val e = LocalEcho.current
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(start = 20.dp, end = 12.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge, color = e.text)
            if (hint != null) Text(hint, style = MaterialTheme.typography.bodySmall, color = e.muted)
        }
        RadioButton(selected, onClick = onClick, colors = RadioButtonDefaults.colors(selectedColor = e.text))
    }
}

/** A row in the Settings list that opens a page of its own. */
@Composable
private fun NavRow(icon: ImageVector, title: String, hint: String, onClick: () -> Unit) {
    val e = LocalEcho.current
    SettingRow(icon, title, hint, onClick = onClick) { Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, null, tint = e.muted) }
}

@Composable
fun Avatar(name: String, size: Int, modifier: Modifier = Modifier, avatarId: Long? = null) = AvatarImage(name, avatarId, size, modifier)

/** One of the three switches at the top of Settings. */
@Composable
private fun QuickToggle(icon: ImageVector, title: String, on: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val e = LocalEcho.current
    Column(
        modifier.pressable(onClick).clip(RoundedCornerShape(12.dp)).background(if (on) e.text.copy(alpha = 0.16f) else e.elev)
            .padding(vertical = 12.dp, horizontal = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(icon, null, tint = e.text, modifier = Modifier.size(24.dp))
        Spacer(Modifier.height(6.dp))
        Text(title, style = MaterialTheme.typography.labelMedium, color = e.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(if (on) "On" else "Off", style = MaterialTheme.typography.labelSmall, color = if (on) e.text else e.muted)
    }
}

/** Titles of the pages under Settings, by route name. */
val SETTINGS_SECTIONS = mapOf(
    "display" to "Content and display",
    "privacy" to "Privacy",
    "playback" to "Playback",
    "data" to "Data saving and offline",
    "quality" to "Media quality",
    "device" to "This phone",
    "apps" to "Other music apps",
    "about" to "About",
)

// ---------------------------------------------------------------------- settings list
@Composable
fun SettingsScreen() {
    val app = LocalApp.current
    val graph = app.graph
    val e = LocalEcho.current
    val s by graph.settings.values.collectAsState()
    val user by graph.user.collectAsState()
    val ui by graph.player.ui.collectAsState()
    var signingOut by remember { mutableStateOf(false) }
    Page {
        user?.let { u ->
            Row(
                Modifier.fillMaxWidth().clickable { app.go("account") }.padding(horizontal = 20.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Avatar(u.display_name.ifBlank { u.email }, 52, avatarId = u.avatar_id)
                Spacer(Modifier.width(14.dp))
                Column(Modifier.weight(1f)) {
                    Text(u.display_name.ifBlank { u.email }, style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold), color = e.text,
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text("View account", style = MaterialTheme.typography.bodySmall, color = e.muted)
                }
                Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, null, tint = e.muted)
            }
        }
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            QuickToggle(Icons.Rounded.DataSaverOn, "Data saver", s.dataSaver, Modifier.weight(1f)) { graph.settings.setDataSaver(!s.dataSaver) }
            QuickToggle(Icons.Rounded.CloudOff, "Offline mode", s.offlineMode, Modifier.weight(1f).testTag("offline-toggle")) { graph.settings.setOfflineMode(!s.offlineMode) }
            QuickToggle(Icons.Rounded.VisibilityOff, "Private", s.privateSession, Modifier.weight(1f)) { graph.settings.setPrivateSession(!s.privateSession) }
        }
        Spacer(Modifier.height(8.dp))
        NavRow(Icons.Rounded.AccountCircle, "Account", "Name, email, signed-in devices") { app.go("account") }
        NavRow(Icons.Rounded.Brightness6, "Content and display", "Theme, animations, keep screen on") { app.go("settings/display") }
        NavRow(Icons.Rounded.PrivacyTip, "Privacy", "Private session, your data") { app.go("settings/privacy") }
        NavRow(Icons.Rounded.MusicNote, "Playback", "Fade between songs, autoplay, mono audio, equalizer") { app.go("settings/playback") }
        NavRow(Icons.Rounded.Download, "Data saving and offline", "Data saver, offline mode, storage") { app.go("settings/data") }
        NavRow(Icons.Rounded.GraphicEq, "Media quality", "Streaming and download quality") { app.go("settings/quality") }
        NavRow(Icons.Rounded.Devices, "This phone", ui.deviceName.ifBlank { "Name on other devices" }) { app.go("settings/device") }
        NavRow(Icons.Rounded.Apps, "Other music apps", "Play your library in Symfonium, Feishin and more") { app.go("settings/apps") }
        NavRow(Icons.Rounded.Info, "About", "Version ${BuildConfig.VERSION_NAME}, updates") { app.go("settings/about") }
        Spacer(Modifier.height(28.dp))
        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
            Button(
                onClick = { signingOut = true },
                colors = ButtonDefaults.buttonColors(containerColor = e.text, contentColor = e.bg),
                modifier = Modifier.height(48.dp).testTag("sign-out"),
            ) { Text("Log out", fontWeight = FontWeight.Bold, modifier = Modifier.padding(horizontal = 12.dp)) }
        }
    }
    if (signingOut) AlertDialog(
        onDismissRequest = { signingOut = false },
        title = { Text("Log out of Songs?") },
        text = { Text("Downloaded songs stay on this phone for when you sign back in.") },
        confirmButton = { TextButton(onClick = { signingOut = false; graph.signOut() }) { Text("Log out") } },
        dismissButton = { TextButton(onClick = { signingOut = false }) { Text("Cancel") } },
    )
}

@Composable
fun SettingsSection(section: String) {
    when (section) {
        "display" -> DisplaySettings()
        "privacy" -> PrivacySettings()
        "playback" -> PlaybackSettings()
        "data" -> DataSettings()
        "quality" -> QualitySettings()
        "device" -> DeviceSettings()
        "apps" -> OtherAppsSettings()
        "about" -> AboutSettings()
        else -> SettingsScreen()
    }
}

@Composable
private fun DisplaySettings() {
    val graph = LocalApp.current.graph
    val s by graph.settings.values.collectAsState()
    Page {
        Group("Motion")
        SwitchRow(Icons.Rounded.Animation, "Reduce animations", "Screens switch without sliding, and taps don't bounce", s.reduceMotion) { graph.settings.setReduceMotion(it) }
        Group("Player")
        SwitchRow(Icons.Rounded.ScreenLockPortrait, "Keep screen on", "While the full player is open, for reading lyrics", s.keepScreenOn) { graph.settings.setKeepScreenOn(it) }
    }
}

@Composable
private fun PrivacySettings() {
    val app = LocalApp.current
    val graph = app.graph
    val s by graph.settings.values.collectAsState()
    Page {
        Group("Listening")
        val left = (s.privateUntil - System.currentTimeMillis()).coerceAtLeast(0)
        SwitchRow(Icons.Rounded.VisibilityOff, "Private session",
            if (s.privateSession) "On for ${Fmt.longDuration(left)} more. Plays from this phone aren't added to your stats."
            else "Plays from this phone aren't added to your stats. Ends by itself after 6 hours.",
            s.privateSession) { graph.settings.setPrivateSession(it) }
        NavRow(Icons.Rounded.BarChart, "Your stats", "What you've listened to most") { app.go("stats") }
        Group("Your data")
        SettingRow(Icons.Rounded.Language, "Export or delete your account", "On the Songs website, in Account", onClick = { app.openWeb("account") })
        SettingRow(Icons.Rounded.Description, "Privacy policy", "What Songs keeps and who sees it", onClick = { app.openWeb("privacy") })
        SettingRow(Icons.Rounded.Gavel, "Terms", "The rules for using Songs", onClick = { app.openWeb("terms") })
    }
}

@Composable
private fun PlaybackSettings() {
    val app = LocalApp.current
    val graph = app.graph
    val ctx = LocalContext.current
    val s by graph.settings.values.collectAsState()
    var fade by remember(s.fadeSeconds) { mutableFloatStateOf(s.fadeSeconds.toFloat()) }
    val e = LocalEcho.current
    Page {
        Group("Song transitions")
        SettingRow(Icons.Rounded.Tune, "Fade between songs", if (fade < 1f) "Off" else "Each song fades out at the end and the next fades in, over ${fade.toInt()} s")
        Row(Modifier.padding(start = 62.dp, end = 20.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("0 s", style = MaterialTheme.typography.bodySmall, color = e.muted)
            Slider(fade, { fade = it }, valueRange = 0f..12f, steps = 11, onValueChangeFinished = { graph.settings.setFadeSeconds(fade.toInt()) },
                colors = SliderDefaults.colors(thumbColor = e.text, activeTrackColor = e.text), modifier = Modifier.weight(1f).padding(horizontal = 8.dp))
            Text("12 s", style = MaterialTheme.typography.bodySmall, color = e.muted)
        }
        SwitchRow(Icons.Rounded.Speed, "Skip silence", "Skips quiet gaps inside and between songs", s.skipSilence) { graph.settings.setSkipSilence(it) }
        Group("Listening")
        SwitchRow(Icons.Rounded.AllInclusive, "Autoplay", "When the queue ends, keep playing similar songs", s.autoplay) { graph.setAutoplay(it) }
        SwitchRow(Icons.Rounded.Hearing, "Mono audio", "Both ears hear the same sound. Starts with the next song.", s.monoAudio) { graph.settings.setMonoAudio(it) }
        SettingRow(Icons.Rounded.Equalizer, "Equalizer", "Opens your phone's sound settings", onClick = {
            try { ctx.startActivity(graph.player.equalizerIntent()) } catch (_: ActivityNotFoundException) { graph.toast("This phone has no equalizer app.") }
        })
    }
}

@Composable
private fun QualitySettings() {
    val graph = LocalApp.current.graph
    val s by graph.settings.values.collectAsState()
    val cfg by graph.config.collectAsState()
    val converts = cfg?.transcoding == true
    // The server's small streaming copies come in two sizes (Opus 128 and 48 kbps), so Normal would play the same
    // copy as High: show the two real choices with what an hour of listening costs.
    val copies = cfg?.stream_formats?.contains("opus") == true
    val labels = listOf("high" to ("High" to "Best sound"), "normal" to ("Normal" to "Good sound, less data"), "low" to ("Low" to "Uses the least data"))
    val streamLabels = if (copies && !converts) listOf("high" to ("High" to "Best sound, about 55 MB an hour"), "low" to ("Low" to "Good sound, about 20 MB an hour"))
        else labels
    fun shown(v: String) = if (copies && !converts && v == "normal") "high" else v
    Page {
        if (!converts && !copies) Note("Your Songs server plays the original files, so these choices take effect once audio conversion is turned on in Admin > Settings on the website.")
        if (s.dataSaver) Note("Data saver is on, so songs stream at Low quality.")
        Group("Streaming on Wi-Fi")
        for ((k, l) in streamLabels) RadioRow(l.first, l.second, shown(s.wifiQuality) == k) { graph.settings.setWifiQuality(k) }
        Group("Streaming on mobile data")
        for ((k, l) in streamLabels) RadioRow(l.first, l.second, shown(s.cellQuality) == k) { graph.settings.setCellQuality(k) }
        Group("Downloads")
        for ((k, l) in labels.take(2)) RadioRow(l.first, l.second, s.downloadQuality == k) { graph.settings.setDownloadQuality(k) }
        Note("New downloads use this quality. Songs already downloaded keep theirs.")
    }
}

private data class Storage(val total: Long, val free: Long, val downloads: Long, val played: Long, val covers: Long) {
    val other: Long get() = (total - free - downloads - played - covers).coerceAtLeast(0)
}

@OptIn(ExperimentalCoilApi::class)
@Composable
private fun DataSettings() {
    val app = LocalApp.current
    val graph = app.graph
    val ctx = LocalContext.current
    val e = LocalEcho.current
    val s by graph.settings.values.collectAsState()
    val saved by graph.downloads.songs.collectAsState()
    val played by graph.downloads.played.collectAsState()
    val scope = rememberCoroutineScope()
    var tick by remember { mutableIntStateOf(0) }
    var storage by remember { mutableStateOf<Storage?>(null) }
    LaunchedEffect(tick, saved.size, played.size) {
        storage = withContext(Dispatchers.IO) {
            runCatching {
                val st = StatFs(ctx.filesDir.path)
                val covers = File(ctx.cacheDir, "covers").walkTopDown().filter { it.isFile }.sumOf { it.length() }
                Storage(st.totalBytes, st.availableBytes, graph.downloads.totalBytes(), graph.downloads.playedBytes(), covers)
            }.getOrNull()
        }
    }
    var removing by remember { mutableStateOf(false) }
    var coverMb by remember(s.coverCacheMb) { mutableFloatStateOf(s.coverCacheMb.toFloat()) }
    val otherColor = e.muted
    Page {
        Group("Data saver")
        SwitchRow(Icons.Rounded.DataSaverOn, "Data saver", "Streams at the lowest quality and downloads at Normal", s.dataSaver) { graph.settings.setDataSaver(it) }
        Group("Offline")
        SwitchRow(Icons.Rounded.CloudOff, "Offline mode", "Plays only songs saved on this phone, even with a connection", s.offlineMode) { graph.settings.setOfflineMode(it) }
        // changes made offline (likes, playlists) wait here until the server has them
        val waiting by graph.edits.waiting.collectAsState()
        val syncScope = rememberCoroutineScope()
        SettingRow(Icons.Rounded.Sync, "Changes waiting to sync",
            if (waiting == 0) "Everything you changed is on the server." else "${Fmt.count(waiting, "change")} made on this phone go to the server when the connection is back.") {
            if (waiting > 0) OutlinedButton(onClick = { syncScope.launch { graph.edits.sync() } }) { Text("Sync now", color = e.text) }
        }
        Group("Background")
        val activity = LocalContext.current.findActivity() as? com.abinaavk.songs.MainActivity
        var tickBg by remember { mutableIntStateOf(0) }
        val lifecycle = androidx.lifecycle.compose.LocalLifecycleOwner.current
        androidx.compose.runtime.DisposableEffect(lifecycle) {
            val o = androidx.lifecycle.LifecycleEventObserver { _, ev -> if (ev == androidx.lifecycle.Lifecycle.Event.ON_RESUME) tickBg++ }
            lifecycle.lifecycle.addObserver(o); onDispose { lifecycle.lifecycle.removeObserver(o) }
        }
        val bgOk = remember(tickBg) { activity?.backgroundAllowed() ?: true }
        SettingRow(Icons.Rounded.BatteryChargingFull, "Play without battery limits",
            if (bgOk) "Allowed: music and syncing carry on in the background." else "Android may stop music in the background on a weak connection. Allow Songs to run without battery limits.") {
            if (!bgOk) OutlinedButton(onClick = { activity?.askBackgroundPermission(force = true) }, modifier = Modifier.testTag("allow-battery")) { Text("Allow", color = e.text) }
        }
        val dataBlocked = remember(tickBg) { activity?.backgroundDataBlocked() ?: false }
        if (dataBlocked) SettingRow(Icons.Rounded.DataSaverOn, "Background data is off",
            "Android's Data Saver stops Songs from using data in the background, so songs can stop between screens. Allow unrestricted data for Songs.") {
            OutlinedButton(onClick = { activity?.openBackgroundDataSettings() }) { Text("Open", color = e.text) }
        }
        Group("Downloads")
        SwitchRow(Icons.Rounded.SignalCellularAlt, "Download over mobile data", "When off, downloads wait for Wi-Fi", !s.wifiOnlyDownloads) { graph.settings.setWifiOnly(!it) }
        Group("Storage")
        storage?.let { st ->
            val total = st.total.coerceAtLeast(1).toFloat()
            Row(Modifier.padding(horizontal = 20.dp, vertical = 8.dp).fillMaxWidth().height(10.dp).clip(CircleShape).background(e.elev2)) {
                for ((bytes, color) in listOf(st.other to otherColor, st.downloads to e.mustard, st.played to e.accent.copy(alpha = 0.6f), st.covers to e.accent.copy(alpha = 0.32f))) {
                    val f = bytes / total
                    if (f > 0.002f) Box(Modifier.fillMaxHeight().weight(f).background(color))
                }
                val freeF = st.free / total
                if (freeF > 0.002f) Spacer(Modifier.weight(freeF))
            }
            for ((label, bytes, color) in listOf(
                Triple("Other apps", st.other, otherColor), Triple("Songs downloads", st.downloads, e.mustard),
                Triple("Songs played lately", st.played, e.accent.copy(alpha = 0.6f)),
                Triple("Saved covers", st.covers, e.accent.copy(alpha = 0.32f)), Triple("Free", st.free, e.elev2),
            )) {
                Row(Modifier.padding(horizontal = 20.dp, vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(10.dp).clip(CircleShape).background(color))
                    Spacer(Modifier.width(10.dp))
                    Text(label, style = MaterialTheme.typography.bodyMedium, color = e.text, modifier = Modifier.weight(1f))
                    Text(Fmt.bytes(bytes), style = MaterialTheme.typography.bodyMedium, color = e.muted)
                }
            }
        }
        SettingRow(Icons.Rounded.Delete, "Remove all downloads", "${Fmt.count(saved.values.count { it.done }, "song")} on this phone") {
            OutlinedButton(onClick = { removing = true }, enabled = saved.isNotEmpty()) { Text("Remove", color = e.text) }
        }
        SettingRow(Icons.Rounded.History, "Clear songs played lately",
            "${Fmt.count(played.size, "song")} kept from playing, so they start at once and play offline. Up to ${Fmt.bytes(graph.downloads.playedLimit)}.") {
            OutlinedButton(onClick = { graph.downloads.forgetPlayed(); graph.toast("Songs played lately cleared"); tick++ }, enabled = played.isNotEmpty()) { Text("Clear", color = e.text) }
        }
        SettingRow(Icons.Rounded.Image, "Space for saved covers", "Up to ${Fmt.bytes(coverMb.toLong() * 1024 * 1024)}. Takes effect next time Songs opens.")
        Slider(coverMb, { coverMb = it }, valueRange = 50f..2000f, onValueChangeFinished = { graph.settings.setCoverCacheMb(coverMb.toInt()) },
            colors = SliderDefaults.colors(thumbColor = e.text, activeTrackColor = e.text), modifier = Modifier.padding(start = 62.dp, end = 20.dp))
        SettingRow(Icons.Rounded.Image, "Clear saved covers", "Frees space. Covers load again when needed, and downloads stay.") {
            OutlinedButton(onClick = {
                scope.launch {
                    withContext(Dispatchers.IO) { ctx.imageLoader.diskCache?.clear() }
                    ctx.imageLoader.memoryCache?.clear()
                    graph.toast("Saved covers cleared")
                    tick++
                }
            }) { Text("Clear", color = e.text) }
        }
    }
    if (removing) AlertDialog(
        onDismissRequest = { removing = false },
        title = { Text("Remove all downloads?") },
        text = { Text("Every downloaded song is deleted from this phone, and automatic downloads turn off so they don't come back. They stay in your library to stream or download again.") },
        confirmButton = { TextButton(onClick = { removing = false; graph.downloads.removeAll(); tick++ }) { Text("Remove all") } },
        dismissButton = { TextButton(onClick = { removing = false }) { Text("Cancel") } },
    )
}

@Composable
private fun DeviceSettings() {
    val graph = LocalApp.current.graph
    val ctx = LocalContext.current
    val ui by graph.player.ui.collectAsState()
    var renaming by remember { mutableStateOf(false) }
    Page {
        Group("This phone")
        SettingRow(Icons.Rounded.PhoneAndroid, "Name on other devices", ui.deviceName.ifBlank { "This phone" }, onClick = { renaming = true })
        SettingRow(Icons.Rounded.Equalizer, "Equalizer", "Opens your phone's sound settings", onClick = {
            try { ctx.startActivity(graph.player.equalizerIntent()) } catch (_: ActivityNotFoundException) { graph.toast("This phone has no equalizer app.") }
        })
        Note("Songs plays on any device signed in to your account. Pick one with the devices button in the player.")
    }
    if (renaming) {
        var name by remember { mutableStateOf(ui.deviceName) }
        AlertDialog(
            onDismissRequest = { renaming = false },
            title = { Text("Name this phone") },
            text = { OutlinedTextField(name, { name = it.take(60) }, singleLine = true, modifier = Modifier.autoFocus()) },
            confirmButton = { TextButton(enabled = name.isNotBlank(), onClick = { renaming = false; graph.player.sync?.renameDevice(name) }) { Text("Save") } },
            dismissButton = { TextButton(onClick = { renaming = false }) { Text("Cancel") } },
        )
    }
}

// Apps that speak Subsonic reach the library through Navidrome, which runs inside Songs. They sign in with a password
// made here, never with the Songs password.
@Composable
private fun OtherAppsSettings() {
    val app = LocalApp.current
    val graph = app.graph
    val e = LocalEcho.current
    val ctx = LocalContext.current
    val info = rememberLoad("other-apps") { graph.api.otherApps() }
    var shown by remember { mutableStateOf<OtherAppsPassword?>(null) }
    var busy by remember { mutableStateOf(false) }
    var turningOff by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    fun copy(label: String, text: String) {
        ctx.getSystemService(ClipboardManager::class.java)?.setPrimaryClip(ClipData.newPlainText(label, text))
        graph.toast("Copied")
    }
    Page {
        Note("Play your Songs library in apps that work with Subsonic or Navidrome servers, like Symfonium, Feishin, Tempo or DSub. Use these details in the app.")
        when (val st = info.state) {
            is Load.Ok -> {
                val o = st.value
                if (!o.available) {
                    SettingRow(Icons.Rounded.Info, "Turned off", "Other music apps are turned off on this server.")
                } else {
                    Group("Sign in with")
                    SettingRow(Icons.Rounded.Dns, "Server", o.url, onClick = { copy("Server", o.url) }) {
                        Icon(Icons.Rounded.ContentCopy, "Copy server", tint = e.muted, modifier = Modifier.size(20.dp))
                    }
                    SettingRow(Icons.Rounded.Person, "Username", shown?.username ?: o.username ?: "Made when you get a password")
                    shown?.let { p ->
                        SettingRow(Icons.Rounded.Key, "Password", p.password, onClick = { copy("Password", p.password) }) {
                            Icon(Icons.Rounded.ContentCopy, "Copy password", tint = e.muted, modifier = Modifier.size(20.dp))
                        }
                        Note("This password is shown only now. It works only in other music apps, not for signing in to Songs.")
                    }
                    if (!o.ready) Note("Songs is still starting this part. Try again in a minute.")
                    Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 12.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Button(
                            onClick = {
                                busy = true
                                scope.launch {
                                    try { shown = graph.api.newOtherAppsPassword(); info.reload() } catch (ex: ApiException) { graph.toast(ex.message) }
                                    busy = false
                                }
                            },
                            enabled = o.ready && !busy,
                            colors = ButtonDefaults.buttonColors(containerColor = e.mustard, contentColor = e.mustardInk),
                            modifier = Modifier.testTag("other-apps-password"),
                        ) { Text(if (o.username != null) "Get a new password" else "Get a password", fontWeight = FontWeight.Bold) }
                        if (o.username != null) OutlinedButton(onClick = { turningOff = true }, enabled = o.ready && !busy) { Text("Turn off", color = e.text) }
                    }
                    if (o.ready && o.username != null) SettingRow(Icons.AutoMirrored.Rounded.OpenInNew, "Navidrome web player", "Opens in your browser",
                        onClick = { app.openWeb("navidrome/") })
                }
            }
            is Load.Err -> SettingRow(Icons.Rounded.Info, "Couldn't load", st.message)
            Load.Loading -> LinearProgressIndicator(Modifier.fillMaxWidth().padding(20.dp))
        }
    }
    if (turningOff) AlertDialog(
        onDismissRequest = { turningOff = false },
        title = { Text("Turn off other apps?") },
        text = { Text("Apps signed in with your password stop working. You can get a new password later.") },
        confirmButton = {
            TextButton(onClick = {
                turningOff = false
                scope.launch {
                    try { graph.api.turnOffOtherApps(); shown = null; info.reload(); graph.toast("Turned off") } catch (ex: ApiException) { graph.toast(ex.message) }
                }
            }) { Text("Turn off") }
        },
        dismissButton = { TextButton(onClick = { turningOff = false }) { Text("Cancel") } },
    )
}

@Composable
private fun AboutSettings() {
    val app = LocalApp.current
    val graph = app.graph
    val e = LocalEcho.current
    val s by graph.settings.values.collectAsState()
    val up by graph.updater.state.collectAsState()
    val scope = rememberCoroutineScope()
    Page {
        SettingRow(Icons.Rounded.Info, "Version", "${BuildConfig.VERSION_NAME} (build ${BuildConfig.VERSION_CODE})")
        // the server and the website share one version (release.json), shown the same way in Admin
        var info by remember { mutableStateOf<com.abinaavk.songs.core.VersionInfo?>(null) }
        LaunchedEffect(Unit) { info = runCatching { graph.api.version() }.getOrNull() }
        info?.let { v ->
            SettingRow(Icons.Rounded.Language, "Server and website", listOfNotNull("Version ${v.version}", v.date?.let { "released $it" }).joinToString(", "))
            if (v.whats_new.isNotEmpty()) SettingRow(Icons.Rounded.NewReleases, "What's new in ${v.version}", v.whats_new.joinToString("\n") { "• $it" })
        }
        if (graph.updater.supported) {
            SwitchRow(Icons.Rounded.SystemUpdate, "Check for updates", "Looks for a new version when the app opens", s.checkUpdates) { graph.settings.setCheckUpdates(it) }
            Row(Modifier.padding(start = 62.dp, end = 20.dp, top = 4.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                if (up.available) Button(onClick = { graph.updater.install() }, enabled = !up.downloading,
                    colors = ButtonDefaults.buttonColors(containerColor = e.mustard, contentColor = e.mustardInk)) {
                    Icon(Icons.Rounded.Download, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp))
                    Text(if (up.downloading) "Downloading ${(up.progress * 100).toInt()}%" else "Update to ${up.release?.version_name}")
                } else OutlinedButton(onClick = { scope.launch { graph.updater.check(manual = true) } }, enabled = !up.checking) {
                    Text(if (up.checking) "Checking…" else "Check now", color = e.text)
                }
            }
            if (up.downloading) LinearProgressIndicator(progress = { up.progress }, modifier = Modifier.padding(horizontal = 62.dp).fillMaxWidth(), color = e.mustard)
            up.release?.takeIf { it.notes.isNotBlank() }?.let { r ->
                SettingRow(Icons.Rounded.NewReleases, if (up.available) "New in ${r.version_name}" else "What's new", r.notes)
            }
        } else SettingRow(Icons.Rounded.SystemUpdate, "Updates", "Test build: install the release app to get updates")
        HorizontalDivider(Modifier.padding(vertical = 8.dp), color = e.line)
        SettingRow(Icons.Rounded.Language, "Songs on the web", graph.api.url("").toString().removeSuffix("/"), onClick = { app.openWeb("") })
    }
}

// ---------------------------------------------------------------------- account
@Composable
fun AccountScreen() {
    val app = LocalApp.current
    val graph = app.graph
    val e = LocalEcho.current
    val user by graph.user.collectAsState()
    val u = user ?: return
    val sessions = rememberLoad("sessions") { graph.api.sessions() }
    var name by remember(u.id) { mutableStateOf(u.display_name) }
    var editing by remember { mutableStateOf(false) }
    var ending by remember { mutableStateOf<Session?>(null) }
    val scope = rememberCoroutineScope()
    Page {
        Column(Modifier.fillMaxWidth().padding(top = 12.dp, bottom = 8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            ProfilePictureEditor(u.display_name.ifBlank { u.email }, u.avatar_id)
            Spacer(Modifier.height(12.dp))
            Text(u.display_name.ifBlank { u.email }, style = MaterialTheme.typography.headlineSmall, color = e.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (u.isAdmin) Text("Admin", style = MaterialTheme.typography.labelMedium, color = e.mustard)
            Spacer(Modifier.height(10.dp))
            OutlinedButton(onClick = { editing = true }) { Text("Edit name", color = e.text) }
        }
        Group("Account details")
        SettingRow(Icons.Rounded.Email, "Email", u.email)
        SettingRow(Icons.Rounded.Lock, "Sign-in", when {
            u.google_linked && u.has_password -> "Google, or email and password"
            u.google_linked -> "Google"
            else -> "Email and password"
        })
        SettingRow(Icons.Rounded.Language, "Account on the website", "Password, export your data, delete your account", onClick = { app.openWeb("account") })
        Group("Signed in on")
        when (val st = sessions.state) {
            is Load.Ok -> for (ss in st.value) {
                val label = (ss.device_name ?: "Device") + if (ss.current) " (this phone)" else ""
                val seen = if (ss.last_seen > 0) "Last used " + DateFormat.getDateInstance(DateFormat.MEDIUM).format(Date((ss.last_seen * 1000).toLong())) else null
                if (ss.current) SettingRow(Icons.Rounded.PhoneAndroid, label, seen)
                else SettingRow(Icons.Rounded.Devices, label, seen) { TextButton(onClick = { ending = ss }) { Text("Sign out", color = e.text) } }
            }
            is Load.Err -> SettingRow(Icons.Rounded.Info, "Couldn't load", st.message)
            Load.Loading -> LinearProgressIndicator(Modifier.fillMaxWidth().padding(20.dp))
        }
    }
    if (editing) AlertDialog(
        onDismissRequest = { editing = false },
        title = { Text("Your name") },
        text = {
            // the keyboard comes up with the dialog, the cursor after the current name
            val focus = remember { androidx.compose.ui.focus.FocusRequester() }
            LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
            OutlinedTextField(name, { name = it.take(60) }, singleLine = true, label = { Text("Display name") },
                modifier = Modifier.focusRequester(focus))
        },
        confirmButton = {
            TextButton(enabled = name.isNotBlank() && name.trim() != u.display_name, onClick = {
                editing = false
                scope.launch { try { graph.api.updateProfile(name.trim()); graph.refreshMe(); graph.toast("Saved") } catch (ex: ApiException) { graph.toast(ex.message) } }
            }) { Text("Save") }
        },
        dismissButton = { TextButton(onClick = { editing = false }) { Text("Cancel") } },
    )
    ending?.let { ss ->
        AlertDialog(
            onDismissRequest = { ending = null },
            title = { Text("Sign out ${ss.device_name ?: "this device"}?") },
            text = { Text("It will need to sign in again to use Songs.") },
            confirmButton = {
                TextButton(onClick = {
                    ending = null
                    scope.launch {
                        try { graph.api.endSession(ss.id); graph.toast("Signed out"); sessions.reload() } catch (ex: ApiException) { graph.toast(ex.message) }
                    }
                }) { Text("Sign out") }
            },
            dismissButton = { TextButton(onClick = { ending = null }) { Text("Cancel") } },
        )
    }
}

// ---------------------------------------------------------------------- stats
@Composable
fun StatsScreen() {
    val app = LocalApp.current
    val e = LocalEcho.current
    var range by remember { mutableStateOf("month") }
    val l = rememberLoad("stats", range) { app.graph.api.stats(range) }
    Page {
        Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for ((k, label) in listOf("week" to "Week", "month" to "Month", "year" to "Year", "all" to "All time")) Pill(label, range == k) { range = k }
        }
        LoadBox(l) { st ->
            Row(Modifier.padding(16.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Stat("Listening", Fmt.longDuration(st.total_ms), Modifier.weight(1f))
                Stat("Plays", st.plays.toString(), Modifier.weight(1f))
                Stat("Songs", st.unique_tracks.toString(), Modifier.weight(1f))
            }
            if (st.by_day.size > 1) {
                val max = st.by_day.maxOf { it.ms }.coerceAtLeast(1)
                Row(Modifier.padding(horizontal = 16.dp).fillMaxWidth().height(90.dp), horizontalArrangement = Arrangement.spacedBy(3.dp), verticalAlignment = Alignment.Bottom) {
                    for (d in st.by_day.takeLast(60)) Box(Modifier.weight(1f).fillMaxHeight((d.ms.toFloat() / max).coerceIn(0.03f, 1f)).clip(RoundedCornerShape(3.dp)).background(e.accent))
                }
            }
            TopList("Top songs", st.top_tracks)
            TopList("Top artists", st.top_artists)
            TopList("Top genres", st.top_genres)
        }
    }
}

// ---------------------------------------------------------------------- Wrapped
/** The year in review. It shows only once an admin has opened that year for everyone. */
@Composable
fun WrappedScreen() {
    val app = LocalApp.current
    val e = LocalEcho.current
    val cfg by app.graph.config.collectAsState()
    val years = cfg?.wrapped_years.orEmpty()
    if (years.isEmpty()) {
        EmptyState(Icons.Rounded.AutoAwesome, "Wrapped isn't open yet", "It shows up here when your year in music is ready.")
        return
    }
    var year by rememberSaveable { mutableStateOf(years.first()) }
    var saving by remember { mutableStateOf(false) }
    val l = rememberLoad("wrapped", year) { app.graph.api.wrapped(year) ?: JsonObject(emptyMap()) }
    Page {
        if (years.size > 1) Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for (y in years) Pill(y.toString(), y == year) { year = y }
        }
        LoadBox(l) { w ->
            fun num(k: String) = (w[k] as? JsonPrimitive)?.longOrNull ?: 0L
            fun list(k: String) = (w[k] as? kotlinx.serialization.json.JsonArray)?.mapNotNull { it as? JsonObject }.orEmpty()
            val minutes = num("minutes")
            Column(Modifier.padding(16.dp).fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(e.accent.copy(alpha = 0.22f)).padding(20.dp)) {
                Text("Your $year in music", style = MaterialTheme.typography.titleMedium, color = e.text)
                Text("%,d minutes".format(minutes), style = MaterialTheme.typography.displaySmall.copy(fontWeight = FontWeight.Bold), color = e.text)
                Text("${Fmt.count(num("plays").toInt(), "play")} of ${Fmt.count(num("unique_tracks").toInt(), "song")}", color = e.muted)
            }
            if (minutes == 0L) { Note("Nothing played in $year yet."); return@LoadBox }
            Row(Modifier.padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Button(onClick = {
                    val top = list("top_songs").firstOrNull()?.let { (it["title"] as? JsonPrimitive)?.contentOrNull }
                    val artist = list("top_artists").firstOrNull()?.let { (it["name"] as? JsonPrimitive)?.contentOrNull }
                    val text = listOfNotNull("My $year on Songs: %,d minutes of music.".format(minutes),
                        top?.let { "Top song: $it." }, artist?.let { "Top artist: $it." }).joinToString(" ")
                    val send = android.content.Intent(android.content.Intent.ACTION_SEND).setType("text/plain").putExtra(android.content.Intent.EXTRA_TEXT, text)
                    runCatching { app.activity.startActivity(android.content.Intent.createChooser(send, "Share your Wrapped")) }
                }, colors = ButtonDefaults.buttonColors(containerColor = e.mustard, contentColor = e.mustardInk), modifier = Modifier.testTag("wrapped-share")) {
                    Icon(Icons.Rounded.Share, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("Share")
                }
                val ids = (w["top_song_ids"] as? kotlinx.serialization.json.JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.longOrNull }.orEmpty()
                if (ids.isNotEmpty()) OutlinedButton(enabled = !saving, onClick = {
                    saving = true
                    app.graph.scope.launch {
                        try { app.graph.api.createPlaylistWith("Top songs $year", ids); app.graph.libraryChanged(); app.graph.toast("Saved \"Top songs $year\" to your Library") }
                        catch (x: ApiException) { app.graph.toast(x.message) }
                        saving = false
                    }
                }, modifier = Modifier.testTag("wrapped-save")) { Text(if (saving) "Saving…" else "Save top songs", color = e.text) }
            }
            TopList("Top songs", list("top_songs"))
            TopList("Top artists", list("top_artists"))
            TopList("Top albums", list("top_albums"))
            TopList("Top genres", list("top_genres"))
        }
    }
}

@Composable
private fun Stat(label: String, value: String, modifier: Modifier) {
    val e = LocalEcho.current
    Column(modifier.clip(RoundedCornerShape(12.dp)).background(e.elev).padding(12.dp)) {
        Text(value, style = MaterialTheme.typography.titleLarge, color = e.text, maxLines = 1)
        Text(label, style = MaterialTheme.typography.bodySmall, color = e.muted)
    }
}

@Composable
private fun TopList(title: String, items: List<JsonObject>) {
    if (items.isEmpty()) return
    val e = LocalEcho.current
    SectionTitle(title)
    items.take(10).forEachIndexed { i, o ->
        fun str(k: String) = (o[k] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }
        val name = str("title") ?: str("name") ?: str("genre") ?: "?"
        val sub = (o["artist"] as? JsonObject)?.get("name")?.let { (it as? JsonPrimitive)?.contentOrNull } ?: str("artist")
        val ms = (o["ms"] as? JsonPrimitive)?.longOrNull
        val plays = (o["plays"] as? JsonPrimitive)?.longOrNull
        Row(Modifier.padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("${i + 1}", color = e.muted, modifier = Modifier.width(28.dp))
            Column(Modifier.weight(1f)) {
                Text(name, style = MaterialTheme.typography.titleSmall, color = e.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                // Songs without an artist used to show a stray " • 3 plays"; blank parts are left out now.
                val line = listOfNotNull(sub?.takeIf { it.isNotBlank() }, plays?.let { Fmt.count(it.toInt(), "play") }, ms?.let { Fmt.longDuration(it) })
                    .joinToString(" • ")
                if (line.isNotEmpty()) Text(line, style = MaterialTheme.typography.bodySmall, color = e.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

// ---------------------------------------------------------------------- recents
/** Songs played lately, from Home's "Recently played" shelf. */
@Composable
fun RecentsScreen() {
    val app = LocalApp.current
    val l = rememberLoad("recents") {
        val shelves = app.graph.api.home().shelves.filter { it.kind == "tracks" }
        (shelves.firstOrNull { it.id.contains("recent", ignoreCase = true) || it.title.contains("recent", ignoreCase = true) } ?: shelves.firstOrNull())?.tracks().orEmpty()
    }
    LoadBox(l) { tracks ->
        if (tracks.isEmpty()) EmptyState(Icons.Rounded.MusicNote, "Nothing played yet", "Songs you play show up here.")
        else Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
            tracks.forEachIndexed { i, t -> TrackRow(t, onClick = { app.sync?.playTracks(tracks, i) }) }
            Spacer(Modifier.height(24.dp))
        }
    }
}
