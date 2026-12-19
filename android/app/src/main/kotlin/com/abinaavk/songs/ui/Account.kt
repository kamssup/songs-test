package com.abinaavk.songs.ui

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
import androidx.compose.material.icons.rounded.AllInclusive
import androidx.compose.material.icons.rounded.DarkMode
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.PhoneAndroid
import androidx.compose.material.icons.rounded.SdStorage
import androidx.compose.material.icons.rounded.SystemUpdate
import androidx.compose.material.icons.rounded.Wifi
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.abinaavk.songs.BuildConfig
import com.abinaavk.songs.core.ApiException
import com.abinaavk.songs.core.Fmt
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.longOrNull
import java.text.DateFormat
import java.util.Date

@Composable
private fun Page(content: @Composable () -> Unit) {
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom = 32.dp)) { content() }
}

@Composable
private fun Group(title: String) {
    val e = LocalEcho.current
    Text(title, style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold), color = e.text,
        modifier = Modifier.padding(start = 20.dp, end = 20.dp, top = 24.dp, bottom = 4.dp))
}

/** A settings row: icon, title with an explanation under it, and an optional control on the right. */
@Composable
private fun SettingRow(icon: ImageVector, title: String, hint: String? = null, onClick: (() -> Unit)? = null, trailing: (@Composable () -> Unit)? = null) {
    val e = LocalEcho.current
    Row(
        Modifier.fillMaxWidth().then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier).padding(horizontal = 20.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, null, tint = e.muted, modifier = Modifier.size(24.dp))
        Spacer(Modifier.width(18.dp))
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge, color = e.text)
            if (hint != null) Text(hint, style = MaterialTheme.typography.bodySmall, color = e.muted, modifier = Modifier.padding(top = 2.dp))
        }
        if (trailing != null) { Spacer(Modifier.width(12.dp)); trailing() }
    }
}

@Composable
private fun SongsSwitch(checked: Boolean, onChange: (Boolean) -> Unit) {
    val e = LocalEcho.current
    Switch(checked, onChange, colors = SwitchDefaults.colors(checkedTrackColor = e.mustard, checkedThumbColor = e.mustardInk))
}

// ---------------------------------------------------------------------- settings
@Composable
fun SettingsScreen() {
    val app = LocalApp.current
    val graph = app.graph
    val e = LocalEcho.current
    val s by graph.settings.values.collectAsState()
    val ui by graph.player.ui.collectAsState()
    val up by graph.updater.state.collectAsState()
    val cfg by graph.config.collectAsState()
    val saved by graph.downloads.songs.collectAsState()
    val user by graph.user.collectAsState()
    val scope = rememberCoroutineScope()
    var renaming by remember { mutableStateOf(false) }
    var signingOut by remember { mutableStateOf(false) }
    Page {
        user?.let { u ->
            Row(
                Modifier.fillMaxWidth().clickable { app.go("account") }.padding(horizontal = 20.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(Modifier.size(52.dp).clip(CircleShape).background(e.teal), contentAlignment = Alignment.Center) {
                    Text((u.display_name.ifBlank { u.email }).first().uppercase(), color = Color.White, fontWeight = FontWeight.Bold, fontSize = 22.sp)
                }
                Spacer(Modifier.width(14.dp))
                Column(Modifier.weight(1f)) {
                    Text(u.display_name.ifBlank { u.email }, style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold), color = e.text,
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text("View account", style = MaterialTheme.typography.bodySmall, color = e.muted)
                }
                Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, null, tint = e.muted)
            }
        }
        Group("Playback")
        SettingRow(Icons.Rounded.AllInclusive, "Autoplay", "When the queue ends, keep playing similar songs", onClick = { graph.setAutoplay(!s.autoplay) }) {
            SongsSwitch(s.autoplay) { graph.setAutoplay(it) }
        }
        if (cfg?.transcoding == true) {
            SettingRow(Icons.Rounded.GraphicEq, "Streaming quality", "Lower quality uses less mobile data")
            Row(Modifier.horizontalScroll(rememberScrollState()).padding(start = 62.dp, end = 20.dp, bottom = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                for ((k, label) in listOf("auto" to "Auto", "high" to "High", "normal" to "Normal", "low" to "Low")) Pill(label, s.quality == k) { graph.settings.setQuality(k) }
            }
        } else SettingRow(Icons.Rounded.GraphicEq, "Streaming quality", "Original files, as they were uploaded")

        Group("Downloads")
        SettingRow(Icons.Rounded.SdStorage, "On this phone", "${Fmt.count(saved.values.count { it.done }, "song")} • ${Fmt.bytes(graph.downloads.totalBytes())}",
            onClick = { app.tab("downloads") })
        SettingRow(Icons.Rounded.Wifi, "Download on Wi-Fi only", "Waits for Wi-Fi before saving songs", onClick = { graph.settings.setWifiOnly(!s.wifiOnlyDownloads) }) {
            SongsSwitch(s.wifiOnlyDownloads) { graph.settings.setWifiOnly(it) }
        }

        Group("Appearance")
        SettingRow(Icons.Rounded.DarkMode, "Theme")
        Row(Modifier.horizontalScroll(rememberScrollState()).padding(start = 62.dp, end = 20.dp, bottom = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for ((k, label) in listOf("system" to "Match phone", "light" to "Light", "dark" to "Dark")) Pill(label, s.theme == k) { graph.settings.setTheme(k) }
        }

        Group("This phone")
        SettingRow(Icons.Rounded.PhoneAndroid, "Name on other devices", ui.deviceName.ifBlank { "This phone" }, onClick = { renaming = true })

        Group("About")
        SettingRow(Icons.Rounded.Info, "Version", "${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})")
        if (graph.updater.supported) {
            SettingRow(Icons.Rounded.SystemUpdate, "Check for updates", "Looks for a new version when the app opens", onClick = { graph.settings.setCheckUpdates(!s.checkUpdates) }) {
                SongsSwitch(s.checkUpdates) { graph.settings.setCheckUpdates(it) }
            }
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
        } else SettingRow(Icons.Rounded.SystemUpdate, "Updates", "Test build: install the release app to get updates")

        Spacer(Modifier.height(32.dp))
        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
            Button(
                onClick = { signingOut = true },
                colors = ButtonDefaults.buttonColors(containerColor = e.text, contentColor = e.bg),
                modifier = Modifier.height(48.dp).testTag("sign-out"),
            ) { Text("Log out", fontWeight = FontWeight.Bold, modifier = Modifier.padding(horizontal = 12.dp)) }
        }
    }
    if (renaming) {
        var name by remember { mutableStateOf(ui.deviceName) }
        AlertDialog(
            onDismissRequest = { renaming = false },
            title = { Text("Name this phone") },
            text = { OutlinedTextField(name, { name = it.take(60) }, singleLine = true) },
            confirmButton = { TextButton(enabled = name.isNotBlank(), onClick = { renaming = false; graph.player.sync?.renameDevice(name) }) { Text("Save") } },
            dismissButton = { TextButton(onClick = { renaming = false }) { Text("Cancel") } },
        )
    }
    if (signingOut) AlertDialog(
        onDismissRequest = { signingOut = false },
        title = { Text("Log out of Songs?") },
        text = { Text("Downloaded songs stay on this phone for when you sign back in.") },
        confirmButton = { TextButton(onClick = { signingOut = false; graph.signOut() }) { Text("Log out") } },
        dismissButton = { TextButton(onClick = { signingOut = false }) { Text("Cancel") } },
    )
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
    val scope = rememberCoroutineScope()
    Page {
        Column(Modifier.padding(horizontal = 20.dp, vertical = 8.dp)) {
            Text(u.email, color = e.muted, style = MaterialTheme.typography.bodyMedium)
            Text(if (u.google_linked) "Signs in with Google" else "Signs in with email and password", color = e.muted, style = MaterialTheme.typography.bodySmall)
            Spacer(Modifier.height(16.dp))
            OutlinedTextField(name, { name = it.take(60) }, label = { Text("Display name") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            Spacer(Modifier.height(8.dp))
            Button(enabled = name.isNotBlank() && name != u.display_name, colors = ButtonDefaults.buttonColors(containerColor = e.mustard, contentColor = e.mustardInk), onClick = {
                scope.launch { try { graph.api.updateProfile(name.trim()); graph.refreshMe(); graph.toast("Saved") } catch (ex: ApiException) { graph.toast(ex.message) } }
            }) { Text("Save") }
        }
        Group("Signed in on")
        when (val st = sessions.state) {
            is Load.Ok -> for (s in st.value) SettingRow(Icons.Rounded.PhoneAndroid, (s.device_name ?: "Device") + if (s.current) " (this phone)" else "",
                if (s.last_seen > 0) "Last used " + DateFormat.getDateInstance(DateFormat.MEDIUM).format(Date((s.last_seen * 1000).toLong())) else null)
            is Load.Err -> SettingRow(Icons.Rounded.Info, "Couldn't load", st.message)
            Load.Loading -> LinearProgressIndicator(Modifier.fillMaxWidth().padding(20.dp))
        }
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
        fun str(k: String) = (o[k] as? JsonPrimitive)?.contentOrNull
        val name = str("title") ?: str("name") ?: str("genre") ?: "?"
        val sub = (o["artist"] as? JsonObject)?.get("name")?.let { (it as? JsonPrimitive)?.contentOrNull } ?: str("artist")
        val ms = (o["ms"] as? JsonPrimitive)?.longOrNull
        val plays = (o["plays"] as? JsonPrimitive)?.longOrNull
        Row(Modifier.padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("${i + 1}", color = e.muted, modifier = Modifier.width(28.dp))
            Column(Modifier.weight(1f)) {
                Text(name, style = MaterialTheme.typography.titleSmall, color = e.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                val line = listOfNotNull(sub, plays?.let { Fmt.count(it.toInt(), "play") }, ms?.let { Fmt.longDuration(it) }).joinToString(" • ")
                Text(line, style = MaterialTheme.typography.bodySmall, color = e.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}
