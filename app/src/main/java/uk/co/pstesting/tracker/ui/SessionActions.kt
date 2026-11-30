package uk.co.pstesting.tracker.ui

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import uk.co.pstesting.tracker.data.SessionEntity

/** The confirmation identifies one participant's session, including in Train together. */
@Composable
internal fun SessionActions(session: SessionEntity, notes: String, busy: Boolean,
    onCancel: (String, String) -> Unit, onDiscard: (String) -> Unit) {
    if ((session.syncState != SessionEntity.LOCAL_ONLY && !(session.status != SessionEntity.ACTIVE && session.syncState in listOf("Queued","Synced"))) || session.status !in listOf(SessionEntity.ACTIVE, SessionEntity.COMPLETED, SessionEntity.CANCELLED)) return
    var action by rememberSaveable(session.sessionId) { mutableStateOf<String?>(null) }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        if (session.status == SessionEntity.ACTIVE) OutlinedButton(onClick = { action = "cancel" }, enabled = !busy,
            modifier = Modifier.weight(1f)) { Text("Cancel workout") }
        OutlinedButton(onClick = { action = "discard" }, enabled = !busy, modifier = Modifier.weight(1f)) {
            Text("Discard session", color = MaterialTheme.colorScheme.error)
        }
    }
    val selected = action ?: return
    val cancelling = selected == "cancel"
    AlertDialog(onDismissRequest = { action = null }, title = { Text(if (cancelling) "Cancel this workout?" else "Discard this session?") },
        text = {
            Column {
                Text("${session.personName} · ${session.workoutName}")
                Text("Started ${stamp(session.startedAt)}")
                Text(if (cancelling)
                    "Saved sets and session notes are kept as Cancelled for review. You can start another workout. This workout becomes read-only and is excluded from future weight suggestions. Invalid unsaved set text will be discarded."
                    else "This removes this session and its recorded sets and notes. If it has reached Sheets, deletion will be queued for sync. It cannot be undone. The workout plan stays available.")
                if (session.trainingGroupId != null) Text("Only ${session.personName}'s session is affected. The other participant's session is kept.")
            }
        }, confirmButton = {
            TextButton(enabled = !busy, onClick = {
                action = null
                if (cancelling) onCancel(session.sessionId, notes) else onDiscard(session.sessionId)
            }) { Text(if (cancelling) "Confirm cancellation" else "Permanently discard") }
        }, dismissButton = { TextButton(onClick = { action = null }) { Text("Keep session") } })
}
