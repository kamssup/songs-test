package com.abinaavk.songs.ui

import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight

/** Something that removes, deletes or can't be undone, waiting for a yes. */
class AskRequest(val title: String, val message: String, val confirmLabel: String, val run: () -> Unit)

object AskFirst {
    var pending by mutableStateOf<AskRequest?>(null)
}

/** Ask before anything that removes, deletes or can't be undone: a warning with Cancel and a red button that does it. */
fun askFirst(title: String, message: String, confirmLabel: String = "Remove", run: () -> Unit) {
    AskFirst.pending = AskRequest(title, message, confirmLabel, run)
}

/** Shows the waiting question; placed once at the root of the app. */
@Composable
fun AskFirstHost() {
    val r = AskFirst.pending ?: return
    val e = LocalEcho.current
    AlertDialog(
        onDismissRequest = { AskFirst.pending = null },
        containerColor = e.panel,
        title = { Text(r.title, color = e.text) },
        text = { Text(r.message, color = e.muted) },
        confirmButton = {
            TextButton(onClick = { AskFirst.pending = null; r.run() }, modifier = Modifier.testTag("confirm-ok")) {
                Text(r.confirmLabel, color = LikeRed, fontWeight = FontWeight.Bold)
            }
        },
        dismissButton = { TextButton(onClick = { AskFirst.pending = null }, modifier = Modifier.testTag("confirm-cancel")) { Text("Cancel", color = e.text) } },
    )
}
