package com.abinaavk.songs.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CloudUpload
import androidx.compose.material.icons.rounded.History
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Switch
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.work.WorkInfo
import com.abinaavk.songs.BuildConfig
import com.abinaavk.songs.core.ApiException
import com.abinaavk.songs.core.Fmt
import com.abinaavk.songs.core.contributionMeta
import com.abinaavk.songs.upload.Uploads
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.longOrNull
import java.text.DateFormat
import java.util.Date

@Composable
private fun Page(title: String, content: @Composable () -> Unit) {
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom = 32.dp)) {
        Text(title, style = MaterialTheme.typography.headlineMedium, color = LocalEcho.current.text, modifier = Modifier.padding(16.dp))
        content()
    }
}

@Composable
private fun Group(title: String, content: @Composable () -> Unit) {
    val e = LocalEcho.current
    Text(title.uppercase(), style = MaterialTheme.typography.labelMedium, color = e.muted, modifier = Modifier.padding(start = 16.dp, top = 16.dp, bottom = 6.dp))
    Column(Modifier.padding(horizontal = 12.dp).fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(e.panel).padding(vertical = 4.dp)) { content() }
}

@Composable
private fun SwitchRow(title: String, hint: String?, checked: Boolean, onChange: (Boolean) -> Unit) {
    val e = LocalEcho.current
    Row(Modifier.fillMaxWidth().clickable { onChange(!checked) }.padding(horizontal = 16.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleSmall, color = e.text)
            if (hint != null) Text(hint, style = MaterialTheme.typography.bodySmall, color = e.muted)
        }
        Switch(checked, onChange)
    }
}

@Composable
private fun ChoiceRow(title: String, options: List<Pair<String, String>>, value: String, onChange: (String) -> Unit) {
    val e = LocalEcho.current
    Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
        Text(title, style = MaterialTheme.typography.titleSmall, color = e.text)
        Row(Modifier.horizontalScroll(rememberScrollState()).padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for ((k, label) in options) Pill(label, value == k) { onChange(k) }
        }
    }
}

@Composable
private fun InfoRow(title: String, value: String, onClick: (() -> Unit)? = null) {
    val e = LocalEcho.current
    Row(Modifier.fillMaxWidth().then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier).padding(horizontal = 16.dp, vertical = 12.dp)) {
        Text(title, style = MaterialTheme.typography.titleSmall, color = e.text, modifier = Modifier.weight(1f))
        Text(value, style = MaterialTheme.typography.bodyMedium, color = e.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

// ---------------------------------------------------------------------- settings
@Composable
fun SettingsScreen() {
    val app = LocalApp.current
    val graph = app.graph
    val s by graph.settings.values.collectAsState()
    val ui by graph.player.ui.collectAsState()
    val up by graph.updater.state.collectAsState()
    val cfg by graph.config.collectAsState()
    val saved by graph.downloads.songs.collectAsState()
    val server by graph.server.collectAsState()
    val scope = rememberCoroutineScope()
    var renaming by remember { mutableStateOf(false) }
    Page("Settings") {
        Group("Playback") {
            SwitchRow("Autoplay", "When the queue ends, keep playing similar songs from the library", s.autoplay) { graph.setAutoplay(it) }
            if (cfg?.transcoding == true) ChoiceRow("Streaming quality", listOf("auto" to "Auto", "high" to "High", "normal" to "Normal", "low" to "Low"), s.quality) { graph.settings.setQuality(it) }
            else InfoRow("Streaming quality", "Original file (your server stores songs as uploaded)")
        }
        Group("Downloads") {
            InfoRow("On this phone", "${Fmt.count(saved.values.count { it.done }, "song")} · ${Fmt.bytes(graph.downloads.totalBytes())}")
            SwitchRow("Download on Wi-Fi only", "Waits for Wi-Fi before saving songs", s.wifiOnlyDownloads) { graph.settings.setWifiOnly(it) }
        }
        Group("Appearance") {
            ChoiceRow("Theme", listOf("system" to "Match phone", "light" to "Light", "dark" to "Dark"), s.theme) { graph.settings.setTheme(it) }
        }
        Group("This phone") {
            InfoRow("Name on other devices", ui.deviceName.ifBlank { "This phone" }) { renaming = true }
        }
        Group("App") {
            InfoRow("Version", "${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})")
            InfoRow("Server", server?.host ?: "")
            if (graph.updater.supported) {
                SwitchRow("Check for updates", "Looks for a new version on your server when the app opens", s.checkUpdates) { graph.settings.setCheckUpdates(it) }
                Row(Modifier.padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    OutlinedButton(onClick = { scope.launch { graph.updater.check(manual = true) } }, enabled = !up.checking) { Text(if (up.checking) "Checking…" else "Check now") }
                    Spacer(Modifier.width(10.dp))
                    if (up.available) Button(onClick = { graph.updater.install() }, enabled = !up.downloading) {
                        Text(if (up.downloading) "Downloading ${(up.progress * 100).toInt()}%" else "Update to ${up.release?.version_name}")
                    }
                }
            } else InfoRow("Updates", "Test build: install release builds to get updates")
        }
        Spacer(Modifier.height(16.dp))
        TextButton(onClick = { graph.signOut() }, modifier = Modifier.padding(horizontal = 8.dp)) { Text("Sign out", color = LocalEcho.current.danger) }
    }
    if (renaming) {
        var name by remember { mutableStateOf(ui.deviceName) }
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { renaming = false },
            title = { Text("Name this phone") },
            text = { OutlinedTextField(name, { name = it.take(60) }, singleLine = true) },
            confirmButton = { TextButton(enabled = name.isNotBlank(), onClick = { renaming = false; graph.player.sync?.renameDevice(name) }) { Text("Save") } },
            dismissButton = { TextButton(onClick = { renaming = false }) { Text("Cancel") } },
        )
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
    var current by remember { mutableStateOf("") }
    var next by remember { mutableStateOf("") }
    val scope = rememberCoroutineScope()
    Page("Account") {
        Group("Profile") {
            Column(Modifier.padding(16.dp)) {
                Text(u.email, color = e.muted, style = MaterialTheme.typography.bodyMedium)
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(name, { name = it.take(60) }, label = { Text("Display name") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                Spacer(Modifier.height(8.dp))
                Button(enabled = name.isNotBlank() && name != u.display_name, onClick = {
                    scope.launch { try { graph.api.updateProfile(name.trim()); graph.refreshMe(); graph.toast("Saved") } catch (ex: ApiException) { graph.toast(ex.message) } }
                }) { Text("Save") }
            }
        }
        if (u.has_password) Group("Password") {
            Column(Modifier.padding(16.dp)) {
                OutlinedTextField(current, { current = it }, label = { Text("Current password") }, singleLine = true, modifier = Modifier.fillMaxWidth(),
                    visualTransformation = androidx.compose.ui.text.input.PasswordVisualTransformation())
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(next, { next = it }, label = { Text("New password (8+ characters)") }, singleLine = true, modifier = Modifier.fillMaxWidth(),
                    visualTransformation = androidx.compose.ui.text.input.PasswordVisualTransformation())
                Spacer(Modifier.height(8.dp))
                Button(enabled = current.isNotEmpty() && next.length >= 8, onClick = {
                    scope.launch {
                        try { graph.api.changePassword(current, next); current = ""; next = ""; graph.toast("Password changed") }
                        catch (ex: ApiException) { graph.toast(ex.message) }
                    }
                }) { Text("Change password") }
            }
        }
        Group("Signed in on") {
            when (val st = sessions.state) {
                is Load.Ok -> for (s in st.value) InfoRow((s.device_name ?: "Device") + if (s.current) " (this phone)" else "",
                    if (s.last_seen > 0) DateFormat.getDateInstance(DateFormat.MEDIUM).format(Date((s.last_seen * 1000).toLong())) else "")
                is Load.Err -> InfoRow("Couldn't load", st.message)
                Load.Loading -> LinearProgressIndicator(Modifier.fillMaxWidth().padding(16.dp))
            }
        }
        if (u.isAdmin) Group("Admin") { InfoRow("Open admin on the website", "Uploads, users, approvals") { app.openWeb("admin") } }
    }
}

// ---------------------------------------------------------------------- stats
@Composable
fun StatsScreen() {
    val app = LocalApp.current
    val e = LocalEcho.current
    var range by remember { mutableStateOf("month") }
    val l = rememberLoad("stats", range) { app.graph.api.stats(range) }
    Page("Your stats") {
        Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for ((k, label) in listOf("week" to "Week", "month" to "Month", "year" to "Year", "all" to "All time")) Pill(label, range == k) { range = k }
        }
        LoadBox(l) { st ->
            Row(Modifier.padding(16.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Stat("Listening", Fmt.longDuration(st.total_ms), Modifier.weight(1f))
                Stat("Plays", st.plays.toString(), Modifier.weight(1f))
                Stat("Songs", st.unique_tracks.toString(), Modifier.weight(1f))
            }
            if (st.by_day.isNotEmpty()) {
                val max = st.by_day.maxOf { it.ms }.coerceAtLeast(1)
                Row(Modifier.padding(horizontal = 16.dp).fillMaxWidth().height(90.dp), horizontalArrangement = Arrangement.spacedBy(2.dp), verticalAlignment = Alignment.Bottom) {
                    for (d in st.by_day.takeLast(60)) Box(Modifier.weight(1f).fillMaxHeight((d.ms.toFloat() / max).coerceIn(0.02f, 1f)).clip(RoundedCornerShape(3.dp)).background(e.accent))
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
    Column(modifier.clip(RoundedCornerShape(16.dp)).background(e.panel).padding(12.dp)) {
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
        Row(Modifier.padding(horizontal = 16.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("${i + 1}", color = e.muted, modifier = Modifier.width(28.dp))
            Column(Modifier.weight(1f)) {
                Text(name, style = MaterialTheme.typography.titleSmall, color = e.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (sub != null) Text(sub, style = MaterialTheme.typography.bodySmall, color = e.muted, maxLines = 1)
            }
            Text(listOfNotNull(plays?.let { "$it plays" }, ms?.let { Fmt.longDuration(it) }).joinToString(" · "), style = MaterialTheme.typography.bodySmall, color = e.muted)
        }
    }
}

// ---------------------------------------------------------------------- activity
@Composable
fun ActivityScreen() {
    val app = LocalApp.current
    val e = LocalEcho.current
    val l = rememberLoad("activity") { app.graph.api.activity(limit = 100) }
    Column(Modifier.fillMaxSize()) {
        Text("Activity", style = MaterialTheme.typography.headlineMedium, color = e.text, modifier = Modifier.padding(16.dp))
        LoadBox(l) { list ->
            if (list.isEmpty()) EmptyState(Icons.Rounded.History, "Nothing yet", "Plays, likes and playlist changes show up here.")
            else LazyColumn(contentPadding = PaddingValues(bottom = 24.dp)) {
                items(list, key = { it.id }) { a ->
                    val d = a.detail as? JsonObject
                    fun str(k: String) = (d?.get(k) as? JsonPrimitive)?.contentOrNull
                    val what = when (a.type) {
                        "play" -> "Played ${str("title") ?: "a song"}"
                        "like" -> "Liked ${str("title") ?: "a song"}"
                        "unlike" -> "Unliked ${str("title") ?: "a song"}"
                        "login" -> "Signed in" + (str("via")?.let { " ($it)" } ?: "")
                        "logout" -> "Signed out"
                        "search" -> "Searched for \"${str("q") ?: ""}\""
                        "playlist_create" -> "Created a playlist"
                        "playlist_edit" -> "Edited a playlist"
                        "device_transfer" -> "Moved playback to another device"
                        "remote_command" -> "Controlled another device"
                        "upload", "contribute" -> "Uploaded a song"
                        "settings_change" -> "Changed settings"
                        "password_change" -> "Changed password"
                        else -> a.type.replace('_', ' ').replaceFirstChar { it.uppercase() }
                    }
                    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
                        Text(what, style = MaterialTheme.typography.bodyMedium, color = e.text)
                        Text(DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date((a.created_at * 1000).toLong())),
                            style = MaterialTheme.typography.bodySmall, color = e.muted)
                    }
                    HorizontalDivider(color = e.line)
                }
            }
        }
    }
}

// ---------------------------------------------------------------------- upload
private val LICENCES = listOf("CC BY", "CC BY-SA", "CC BY-NC", "CC0 / public domain", "All rights reserved (my own work)", "Other")

@Composable
fun UploadScreen() {
    val app = LocalApp.current
    val graph = app.graph
    val e = LocalEcho.current
    val user by graph.user.collectAsState()
    val admin = user?.isAdmin == true
    val scope = rememberCoroutineScope()
    val limits = rememberLoad("limits") { graph.api.uploadLimits() }
    val worksFlow = remember { Uploads.observe(graph.app) }
    val works by worksFlow.collectAsState(initial = emptyList())
    var owns by remember { mutableStateOf(false) }
    var licence by remember { mutableStateOf(LICENCES[0]) }
    var credit by remember { mutableStateOf("") }
    var title by remember { mutableStateOf("") }
    var artist by remember { mutableStateOf("") }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isNotEmpty()) scope.launch { app.pendingUploads = app.pendingUploads + Uploads.copyIn(graph.app, uris) }
    }
    val pending = app.pendingUploads
    Page(if (admin) "Upload songs" else "Contribute songs") {
        val lim = limits.value
        Text(
            if (admin) "Songs you upload go straight into the library. Names are tidied and missing details looked up on the server."
            else if (lim != null && !lim.contributions) "This server isn't taking contributions right now."
            else "Songs you send are checked by an admin before they appear for everyone.",
            style = MaterialTheme.typography.bodyMedium, color = e.muted, modifier = Modifier.padding(horizontal = 16.dp),
        )
        Spacer(Modifier.height(12.dp))
        Button(
            onClick = { pick.launch(arrayOf("audio/*")) }, modifier = Modifier.padding(horizontal = 16.dp),
            enabled = admin || lim?.contributions != false,
            colors = ButtonDefaults.buttonColors(containerColor = e.mustard, contentColor = e.mustardInk),
        ) { androidx.compose.material3.Icon(Icons.Rounded.CloudUpload, null); Spacer(Modifier.width(8.dp)); Text("Pick songs") }
        if (lim != null) Text("Up to ${lim.max_upload_mb} MB each: ${lim.extensions.joinToString(", ") { it.removePrefix(".").uppercase() }}",
            style = MaterialTheme.typography.bodySmall, color = e.muted, modifier = Modifier.padding(16.dp))

        if (pending.isNotEmpty()) {
            Group("Ready to send") {
                for (f in pending) InfoRow(f.name, Fmt.bytes(f.size))
            }
            if (!admin) Group("About these songs") {
                Column(Modifier.padding(16.dp)) {
                    if (pending.size == 1) {
                        OutlinedTextField(title, { title = it.take(200) }, label = { Text("Title (blank: from the file)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                        Spacer(Modifier.height(8.dp))
                        OutlinedTextField(artist, { artist = it.take(200) }, label = { Text("Artist (blank: from the file)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                        Spacer(Modifier.height(8.dp))
                    }
                    Text("Licence", style = MaterialTheme.typography.titleSmall)
                    for (l in LICENCES) Row(Modifier.fillMaxWidth().clickable { licence = l }, verticalAlignment = Alignment.CenterVertically) {
                        RadioButton(licence == l, { licence = l }); Text(l)
                    }
                    OutlinedTextField(credit, { credit = it.take(300) }, label = { Text("Credit (optional)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    Row(Modifier.fillMaxWidth().clickable { owns = !owns }.padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(owns, { owns = it })
                        Text("I own these songs or have permission to share them")
                    }
                }
            }
            Row(Modifier.padding(16.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Button(enabled = admin || owns, onClick = {
                    for (f in pending) {
                        val meta = if (admin) null else contributionMeta(if (pending.size == 1) title else null, if (pending.size == 1) artist else null, null, licence, credit, null)
                        Uploads.enqueue(graph.app, f, admin, meta)
                    }
                    app.pendingUploads = emptyList()
                    title = ""; artist = ""
                }) { Text(if (admin) "Upload ${Fmt.count(pending.size, "song")}" else "Send ${Fmt.count(pending.size, "song")}") }
                OutlinedButton(onClick = { pending.forEach { it.file.delete() }; app.pendingUploads = emptyList() }) { Text("Clear") }
            }
        }

        if (works.isNotEmpty()) {
            Group("Uploads") {
                for (w in works.sortedBy { it.state.isFinished }) UploadRow(w)
                if (works.any { it.state.isFinished }) TextButton(onClick = { Uploads.clearFinished(graph.app) }, modifier = Modifier.padding(horizontal = 8.dp)) { Text("Clear finished") }
            }
        }
    }
}

@Composable
private fun UploadRow(w: WorkInfo) {
    val app = LocalApp.current
    val e = LocalEcho.current
    val name = w.progress.getString("name") ?: w.outputData.getString("name") ?: "Song"
    val sent = w.progress.getLong("sent", 0)
    val total = w.progress.getLong("total", 0)
    val stage = w.progress.getString("stage")
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(name, style = MaterialTheme.typography.titleSmall, color = e.text, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (!w.state.isFinished) TextButton(onClick = { Uploads.cancel(app.graph.app, w.id) }) { Text("Cancel") }
        }
        val status = when (w.state) {
            WorkInfo.State.ENQUEUED -> "Waiting for a connection"
            WorkInfo.State.RUNNING -> if (stage == "process") "The server is reading the file…" else if (total > 0) "Uploading ${Fmt.bytes(sent)} of ${Fmt.bytes(total)}" else "Starting…"
            WorkInfo.State.SUCCEEDED -> w.outputData.getString("message") ?: "Done"
            WorkInfo.State.FAILED -> w.outputData.getString("error") ?: "Didn't upload"
            WorkInfo.State.CANCELLED -> "Cancelled"
            WorkInfo.State.BLOCKED -> "Waiting"
        }
        Text(status, style = MaterialTheme.typography.bodySmall, color = if (w.state == WorkInfo.State.FAILED) e.danger else e.muted)
        if (w.state == WorkInfo.State.RUNNING && total > 0) LinearProgressIndicator(progress = { (sent.toFloat() / total).coerceIn(0f, 1f) }, modifier = Modifier.fillMaxWidth().padding(top = 4.dp))
    }
}
