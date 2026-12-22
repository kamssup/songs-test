@file:OptIn(ExperimentalMaterial3Api::class)

package com.abinaavk.songs.ui

import android.content.Intent
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Groups
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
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
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.abinaavk.songs.core.ApiException
import com.abinaavk.songs.core.JamCode
import com.abinaavk.songs.core.JamInfo
import com.abinaavk.songs.core.JamMember
import com.abinaavk.songs.core.PlayerSync
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/** "Jam · ABC234": shows that you're listening together. Tap it for the Jam sheet. */
@Composable
fun JamPill(code: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val e = LocalEcho.current
    Row(
        modifier.clip(CircleShape).background(e.teal.copy(alpha = 0.18f)).clickable(onClickLabel = "Open Jam", onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 4.dp).testTag("jam-pill"),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Rounded.Groups, null, tint = e.teal, modifier = Modifier.size(16.dp))
        Spacer(Modifier.width(6.dp))
        Text("Jam · $code", color = e.teal, style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold), maxLines = 1)
    }
}

/** Runs a Jam action on the player sync, waiting (briefly) until the player has started. */
private suspend fun <T> withSync(app: AppUi, block: suspend (PlayerSync) -> T): T {
    withTimeoutOrNull(15_000) { app.graph.player.ui.first { it.ready || it.local } }
    val sync = app.sync ?: throw ApiException(0, "not_ready", "The player is still starting. Try again in a moment.")
    return block(sync)
}

/**
 * The Jam sheet (listen together): start a Jam or join one with a code; in a Jam, the code to share, who's in it,
 * who controls playback, and Leave.
 */
@Composable
fun JamSheet(app: AppUi) {
    if (!app.jamOpen) return
    val e = LocalEcho.current
    val ui by app.graph.player.ui.collectAsState()
    val jam = ui.jam
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    fun act(block: suspend (PlayerSync) -> Unit) {
        if (busy) return
        busy = true
        error = null
        app.graph.scope.launch {
            try { withSync(app, block) } catch (ex: ApiException) { error = ex.message } finally { busy = false }
        }
    }
    ModalBottomSheet(
        onDismissRequest = { app.jamOpen = false },
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = e.panel,
    ) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp).padding(bottom = 24.dp).testTag("jam-sheet")) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(44.dp).clip(CircleShape).background(e.mustard), contentAlignment = Alignment.Center) {
                    Icon(Icons.Rounded.Groups, null, tint = e.mustardInk, modifier = Modifier.size(24.dp))
                }
                Spacer(Modifier.width(14.dp))
                Column(Modifier.weight(1f)) {
                    Text("Jam", style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold), color = e.text)
                    Text(
                        when {
                            jam == null -> "Listen together"
                            jam.you_are_host -> "You're the host"
                            else -> "Hosted by ${jam.hostName ?: "someone else"}"
                        },
                        style = MaterialTheme.typography.bodySmall, color = e.muted,
                    )
                }
                if (busy) CircularProgressIndicator(Modifier.size(22.dp), color = e.muted, strokeWidth = 2.5.dp)
            }
            Spacer(Modifier.height(16.dp))
            if (jam == null) NotInJam(app, ui.local, busy, ::act) else InJam(app, jam, busy, ::act)
            error?.let {
                Spacer(Modifier.height(12.dp))
                Text(it, color = e.danger, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.testTag("jam-error"))
            }
        }
    }
}

@Composable
private fun NotInJam(app: AppUi, offline: Boolean, busy: Boolean, act: (suspend (PlayerSync) -> Unit) -> Unit) {
    val e = LocalEcho.current
    var code by remember { mutableStateOf("") }
    fun join() {
        if (code.length != JamCode.LENGTH) return
        val c = code
        act { s ->
            s.joinJam(c)
            app.graph.toast("You joined the Jam")
        }
    }
    Text("Everyone in a Jam hears the same song at the same time.", style = MaterialTheme.typography.bodyLarge, color = e.text)
    Spacer(Modifier.height(4.dp))
    Text("Start one and your queue becomes the Jam's queue. Friends join with the code.", style = MaterialTheme.typography.bodySmall, color = e.muted)
    if (offline) {
        Spacer(Modifier.height(8.dp))
        Text("You're offline. A Jam needs a connection.", style = MaterialTheme.typography.bodySmall, color = e.danger)
    }
    Spacer(Modifier.height(16.dp))
    Button(
        onClick = { act { s -> s.startJam() } },
        enabled = !busy && !offline,
        colors = ButtonDefaults.buttonColors(containerColor = e.mustard, contentColor = e.mustardInk),
        modifier = Modifier.fillMaxWidth().height(48.dp).testTag("jam-start"),
    ) { Text("Start a Jam", fontWeight = FontWeight.Bold) }
    Spacer(Modifier.height(20.dp))
    Row(verticalAlignment = Alignment.CenterVertically) {
        HorizontalDivider(Modifier.weight(1f), color = e.line)
        Text("or join one", style = MaterialTheme.typography.labelMedium, color = e.muted, modifier = Modifier.padding(horizontal = 12.dp))
        HorizontalDivider(Modifier.weight(1f), color = e.line)
    }
    Spacer(Modifier.height(12.dp))
    Row(verticalAlignment = Alignment.CenterVertically) {
        OutlinedTextField(
            code, { code = JamCode.typed(it) },
            singleLine = true,
            placeholder = { Text("6-letter code", color = e.muted) },
            textStyle = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold, letterSpacing = 3.sp, color = e.text),
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Characters, keyboardType = KeyboardType.Ascii, imeAction = ImeAction.Go),
            keyboardActions = KeyboardActions(onGo = { join() }),
            colors = OutlinedTextFieldDefaults.colors(
                focusedTextColor = e.text, unfocusedTextColor = e.text,
                focusedBorderColor = e.mustard, unfocusedBorderColor = e.line, cursorColor = e.text,
            ),
            modifier = Modifier.weight(1f).testTag("jam-code-field"),
        )
        Spacer(Modifier.width(10.dp))
        Button(
            onClick = { join() },
            enabled = !busy && !offline && code.length == JamCode.LENGTH,
            colors = ButtonDefaults.buttonColors(containerColor = e.text, contentColor = e.bg),
            modifier = Modifier.height(52.dp).testTag("jam-join"),
        ) { Text("Join", fontWeight = FontWeight.Bold) }
    }
}

@Composable
private fun InJam(app: AppUi, jam: JamInfo, busy: Boolean, act: (suspend (PlayerSync) -> Unit) -> Unit) {
    val e = LocalEcho.current
    val clipboard = LocalClipboardManager.current
    // The code, big and spaced out so it's easy to read out loud.
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(e.elev).padding(vertical = 18.dp, horizontal = 12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text("Jam code", style = MaterialTheme.typography.labelMedium, color = e.muted)
        Spacer(Modifier.height(4.dp))
        Text(JamCode.spaced(jam.code), fontSize = 34.sp, fontWeight = FontWeight.Bold, color = e.text, textAlign = TextAlign.Center,
            maxLines = 1, modifier = Modifier.testTag("jam-code"))
    }
    Spacer(Modifier.height(12.dp))
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        OutlinedButton(
            onClick = { clipboard.setText(AnnotatedString(jam.code)); app.graph.toast("Jam code copied") },
            modifier = Modifier.weight(1f).height(46.dp),
        ) {
            Icon(Icons.Rounded.ContentCopy, null, tint = e.text, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
            Text("Copy code", color = e.text)
        }
        OutlinedButton(onClick = { invite(app, jam) }, modifier = Modifier.weight(1f).height(46.dp)) {
            Icon(Icons.Rounded.Share, null, tint = e.text, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
            Text("Invite", color = e.text)
        }
    }
    Spacer(Modifier.height(20.dp))
    Text("In this Jam (${jam.members.size} of ${jam.max_members})", style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold), color = e.text)
    Spacer(Modifier.height(4.dp))
    for (m in jam.members.sortedWith(compareByDescending<JamMember> { it.host }.thenByDescending { it.you })) MemberRow(m)
    Spacer(Modifier.height(12.dp))
    if (jam.you_are_host) {
        Row(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).clickable(enabled = !busy) { act { s -> s.setJamControl(!jam.everyoneControls) } }
                .padding(vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text("Let everyone control playback", style = MaterialTheme.typography.bodyLarge, color = e.text)
                Text(if (jam.everyoneControls) "Anyone can pause, skip and seek." else "Only you can pause, skip and seek. Everyone can add songs.",
                    style = MaterialTheme.typography.bodySmall, color = e.muted)
            }
            Spacer(Modifier.width(12.dp))
            Switch(
                jam.everyoneControls, { v -> act { s -> s.setJamControl(v) } }, enabled = !busy,
                colors = SwitchDefaults.colors(checkedTrackColor = e.mustard, checkedThumbColor = e.mustardInk),
                modifier = Modifier.testTag("jam-control"),
            )
        }
    } else {
        Text(
            if (jam.can_control) "Everyone can control playback."
            else "${jam.hostName ?: "The host"} controls playback. You can still add songs to the queue.",
            style = MaterialTheme.typography.bodyMedium, color = e.muted,
        )
    }
    Spacer(Modifier.height(16.dp))
    OutlinedButton(
        onClick = {
            act { s ->
                s.leaveJam()
                app.jamOpen = false
                app.graph.toast("You left the Jam")
            }
        },
        enabled = !busy,
        modifier = Modifier.fillMaxWidth().height(48.dp).testTag("jam-leave"),
    ) { Text("Leave Jam", color = e.danger, fontWeight = FontWeight.Bold) }
}

@Composable
private fun MemberRow(m: JamMember) {
    val e = LocalEcho.current
    Row(Modifier.fillMaxWidth().alpha(if (m.online) 1f else 0.45f).padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Avatar(m.name.ifBlank { "?" }, 36, avatarId = m.avatar_id)
        Spacer(Modifier.width(12.dp))
        Text(
            m.name.ifBlank { "Someone" } + if (m.you) " (you)" else "",
            style = MaterialTheme.typography.bodyLarge, color = e.text, maxLines = 1, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f, fill = false),
        )
        if (m.host) {
            Spacer(Modifier.width(8.dp))
            Text("Host", style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold), color = e.mustardInk,
                modifier = Modifier.clip(CircleShape).background(e.mustard).padding(horizontal = 8.dp, vertical = 2.dp))
        }
        if (!m.online) {
            Spacer(Modifier.width(8.dp))
            Text("Away", style = MaterialTheme.typography.labelSmall, color = e.muted)
        }
    }
}

/** Opens Android's share sheet with the invite link. */
private fun invite(app: AppUi, jam: JamInfo) {
    val link = app.graph.api.url(jam.link.ifBlank { "/jam/${jam.code}" }).toString()
    val send = Intent(Intent.ACTION_SEND).setType("text/plain")
        .putExtra(Intent.EXTRA_TEXT, "Join my Jam on Songs: $link\nOr open Jam in Songs and type the code ${jam.code}.")
    runCatching { app.activity.startActivity(Intent.createChooser(send, "Invite to your Jam")) }
}

/** "Join the Jam ABC234?" after opening an invite link (once signed in). */
@Composable
fun JamJoinPrompt(app: AppUi) {
    val pending by app.activity.pendingJam.collectAsState()
    val code = pending ?: return
    val e = LocalEcho.current
    val ui by app.graph.player.ui.collectAsState()
    var busy by remember(code) { mutableStateOf(false) }
    var error by remember(code) { mutableStateOf<String?>(null) }
    val already = ui.jam?.code == code
    fun done() { app.activity.pendingJam.value = null }
    if (already) {
        LaunchedEffect(code) { done(); app.jamOpen = true }
        return
    }
    AlertDialog(
        onDismissRequest = { if (!busy) done() },
        containerColor = e.panel,
        icon = { Icon(Icons.Rounded.Groups, null, tint = e.mustard) },
        title = { Text("Join the Jam $code?") },
        text = {
            Column {
                Text("You'll hear the same songs at the same time as everyone in it.", color = e.text)
                if (ui.jam != null) {
                    Spacer(Modifier.height(8.dp))
                    Text("You'll leave the Jam you're in now.", color = e.muted, style = MaterialTheme.typography.bodySmall)
                }
                error?.let {
                    Spacer(Modifier.height(8.dp))
                    Text(it, color = e.danger, style = MaterialTheme.typography.bodySmall)
                }
            }
        },
        confirmButton = {
            TextButton(enabled = !busy, onClick = {
                busy = true
                error = null
                app.graph.scope.launch {
                    try {
                        withSync(app) { s -> s.joinJam(code) }
                        done()
                        app.jamOpen = true
                        app.graph.toast("You joined the Jam")
                    } catch (ex: ApiException) {
                        error = ex.message
                    } finally { busy = false }
                }
            }) { Text(if (busy) "Joining…" else "Join") }
        },
        dismissButton = { TextButton(enabled = !busy, onClick = { done() }) { Text("Not now") } },
    )
}
