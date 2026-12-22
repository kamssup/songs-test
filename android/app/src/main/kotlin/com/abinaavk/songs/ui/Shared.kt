package com.abinaavk.songs.ui

import com.abinaavk.songs.core.Fmt
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Groups
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.abinaavk.songs.MainActivity.SharedLink
import com.abinaavk.songs.core.ApiException
import com.abinaavk.songs.core.InvitePreview
import com.abinaavk.songs.core.Playlist
import kotlinx.coroutines.launch

/** Opens a shared song or a collaborative playlist invite once signed in. */
@Composable
fun SharedLinkHandler(app: AppUi) {
    val link by app.activity.pendingLink.collectAsState()
    when (val l = link) {
        is SharedLink.Song -> LaunchedEffect(l) {
            app.activity.pendingLink.value = null
            val t = runCatching { app.graph.api.track(l.id) }.getOrNull()
            if (t == null) { app.graph.toast("That song isn't available."); return@LaunchedEffect }
            // its album, with the song's menu open on top
            t.album?.takeIf { it.id > 0 }?.let { app.go("album/${it.id}") }
            app.trackMenu(t)
        }
        is SharedLink.JoinPlaylist -> JoinPlaylistPrompt(app, l.code)
        null -> {}
    }
}

@Composable
private fun JoinPlaylistPrompt(app: AppUi, code: String) {
    val e = LocalEcho.current
    var preview by remember(code) { mutableStateOf<InvitePreview?>(null) }
    var error by remember(code) { mutableStateOf<String?>(null) }
    var busy by remember(code) { mutableStateOf(false) }
    fun done() { app.activity.pendingLink.value = null }
    LaunchedEffect(code) {
        try {
            val p = app.graph.api.invitePreview(code)
            if (p.joined) { done(); app.go("playlist/${p.id}") } else preview = p
        } catch (ex: ApiException) { error = ex.message }
    }
    val p = preview
    if (p == null && error == null) return
    AlertDialog(
        onDismissRequest = { if (!busy) done() },
        containerColor = e.panel,
        icon = { Icon(Icons.Rounded.Groups, null, tint = e.mustard) },
        title = { Text(if (p != null) "Add songs to ${p.name}?" else "This invite link doesn't work") },
        text = {
            Column {
                if (p != null) {
                    Text((p.owner_name?.let { "$it invited you. " } ?: "") + "You'll be able to add, remove and reorder its songs.", color = e.text)
                    Spacer(Modifier.height(6.dp))
                    Text(Fmt.count(p.track_count, "song") + if (p.member_count > 0) " · ${p.member_count + 1} people" else "", color = e.muted, style = MaterialTheme.typography.bodySmall)
                }
                error?.let {
                    if (p != null) Spacer(Modifier.height(8.dp))
                    Text(if (p == null) "Ask for a new link. The owner may have made a new one or stopped sharing it." else it,
                        color = if (p == null) e.text else e.danger, style = MaterialTheme.typography.bodySmall)
                }
            }
        },
        confirmButton = {
            if (p != null) TextButton(enabled = !busy, modifier = Modifier.testTag("join-playlist"), onClick = {
                busy = true
                app.graph.scope.launch {
                    try {
                        val joined = app.graph.api.joinPlaylist(code)
                        done()
                        app.graph.libraryChanged()
                        app.go("playlist/${joined.id}")
                        app.graph.toast("You joined ${joined.name}")
                    } catch (ex: ApiException) { error = ex.message } finally { busy = false }
                }
            }) { Text(if (busy) "Joining…" else "Join") }
            else TextButton(onClick = { done() }) { Text("OK") }
        },
        dismissButton = { if (p != null) TextButton(enabled = !busy, onClick = { done() }) { Text("Not now") } },
    )
}

/** A collaborative playlist's link, shared through the phone's share sheet. */
fun sharePlaylistInvite(app: AppUi, p: Playlist) {
    val code = p.invite_code ?: return
    val link = app.graph.api.url("playlist/join/$code").toString()
    val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, "Add songs to \"${p.name}\" with me on Songs: $link")
    runCatching { app.activity.startActivity(Intent.createChooser(send, "Invite people")) }
}

fun copyText(ctx: Context, label: String, text: String) {
    (ctx.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager)?.setPrimaryClip(ClipData.newPlainText(label, text))
}

/** Invite people to a playlist: turn collaboration on, share or renew the link, stop collaborating, or leave. */
@Composable
fun CollaborateDialog(app: AppUi, playlist: Playlist, onClose: () -> Unit, onChanged: () -> Unit) {
    val e = LocalEcho.current
    var p by remember(playlist.id) { mutableStateOf(playlist) }
    var busy by remember { mutableStateOf(false) }
    fun run(block: suspend () -> Playlist?) {
        busy = true
        app.graph.scope.launch {
            try { block()?.let { p = p.copy(collaborative = it.collaborative, invite_code = it.invite_code) }; onChanged() }
            catch (ex: ApiException) { app.graph.toast(ex.message) } finally { busy = false }
        }
    }
    AlertDialog(
        onDismissRequest = onClose,
        containerColor = e.panel,
        icon = { Icon(Icons.Rounded.Groups, null, tint = e.mustard) },
        title = { Text(if (p.collaborative) "Invite people" else "Make it collaborative") },
        text = {
            Column {
                Text(if (p.collaborative) "Anyone with an account here who opens the link can add, remove and reorder songs in \"${p.name}\"."
                     else "People you invite can add, remove and reorder songs. Only you can rename or delete it.", color = e.text)
                if (p.collaborative && p.mine) {
                    Spacer(Modifier.height(10.dp))
                    TextButton(enabled = !busy, onClick = { run { app.graph.api.newInvite(p.id) } }) { Text("Make a new link") }
                    TextButton(enabled = !busy, onClick = { run { app.graph.api.setCollaborative(p.id, false) } }) { Text("Stop collaborating") }
                }
            }
        },
        confirmButton = {
            if (!p.collaborative) TextButton(enabled = !busy, modifier = Modifier.testTag("collab-on"), onClick = { run { app.graph.api.setCollaborative(p.id, true) } }) { Text("Make collaborative") }
            else TextButton(enabled = p.invite_code != null, modifier = Modifier.testTag("collab-share"), onClick = { sharePlaylistInvite(app, p) }) { Text("Share link") }
        },
        dismissButton = { TextButton(onClick = onClose) { Text("Done") } },
    )
}
