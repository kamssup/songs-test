package com.abinaavk.songs.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Shuffle
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.runtime.collectAsState
import com.abinaavk.songs.core.shuffleMode

/** Shuffle as a plain switch: on is a lit green circle with a dot under it, off is a grey outline. */
@Composable
fun ShuffleSwitch(on: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true, size: Dp = 46.dp, offColor: Color? = null) {
    val e = LocalEcho.current
    val fade = if (enabled) 1f else 0.35f
    Box(modifier, contentAlignment = Alignment.Center) {
        Box(
            Modifier.size(size).clip(CircleShape)
                .then(if (on) Modifier.background(e.teal.copy(alpha = fade)) else Modifier.border(2.dp, (offColor ?: e.muted).copy(alpha = 0.45f * fade), CircleShape))
                .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
                .semantics { contentDescription = "Shuffle"; stateDescription = if (on) "On" else "Off" },
            contentAlignment = Alignment.Center,
        ) {
            Icon(Icons.Rounded.Shuffle, null, tint = (if (on) Color.White else offColor ?: e.muted).copy(alpha = fade), modifier = Modifier.size(size * 0.5f))
        }
        if (on) Box(Modifier.align(Alignment.Center).offset(y = size / 2 + 6.dp).size(5.dp).clip(CircleShape).background(e.teal.copy(alpha = fade)))
    }
}

/** Whether the player's shuffle is on (a player left in Smart Shuffle by an older app counts as on). */
@Composable
fun rememberShuffleOn(app: AppUi): Boolean {
    val ui by app.graph.player.ui.collectAsState()
    return (ui.state?.shuffleMode ?: "off") != "off"
}

/** Tap on the shuffle switch: on, then off, with a short note. */
fun toggleShuffle(app: AppUi) {
    val next = app.sync?.cycleShuffle() ?: return
    app.graph.toast(if (next == "off") "Shuffle off" else "Shuffle on")
}
