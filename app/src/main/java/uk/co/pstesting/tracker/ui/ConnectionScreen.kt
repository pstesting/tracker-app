package uk.co.pstesting.tracker.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import uk.co.pstesting.tracker.CheckAction
import uk.co.pstesting.tracker.ConnectionViewModel

@Composable
fun ConnectionScreen(model: ConnectionViewModel, onChooseAccount: () -> Unit) {
    var confirmWrite by remember { mutableStateOf(false) }
    var confirmClear by remember { mutableStateOf(false) }
    var confirmSync by remember { mutableStateOf(false) }
    var confirmIds by remember { mutableStateOf(false) }
    Column(
        Modifier.verticalScroll(rememberScrollState()).padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Text("Google Sheets connection", style = MaterialTheme.typography.headlineMedium)
        Text(
            "Refresh both people's workout plans while online, then use Workouts without a connection."
        )
        Text(
            "Google will ask to view and edit spreadsheets your selected account can access. Choose the account with access to this workbook."
        )
        OutlinedTextField(
            value = model.workbook,
            onValueChange = model::updateWorkbook,
            label = { Text("Workbook link or ID") },
            enabled = !model.busy,
            modifier = Modifier.fillMaxWidth(),
        )
        Text(model.accountName?.let { "Google account: $it" } ?: "No Google account selected")
        OutlinedButton(onClick = onChooseAccount, enabled = !model.busy) {
            Text("Choose Google account")
        }
        Button(
            onClick = { model.request(CheckAction.REFRESH) },
            enabled = !model.busy && model.accountName != null,
        ) {
            Text("Refresh workouts for offline use")
        }
        Text(
            "${model.pendingUploads} changes waiting to sync. Each stays with its original workbook."
        )
        Button(
            onClick = {
                if (model.syncConfigured) model.request(CheckAction.SYNC) else confirmSync = true
            },
            enabled = !model.busy && model.accountName != null,
        ) {
            Text(
                if (model.syncConfigured) "Sync now and refresh shared history"
                else "Enable sync and share closed sessions"
            )
        }
        if (model.syncConfigured && !model.syncEnabled)
            TextButton(onClick = model::resumeSync, enabled = !model.busy) {
                Text("Resume automatic sync")
            }
        if (model.syncEnabled && model.syncConfigured)
            TextButton(onClick = model::pauseSync, enabled = !model.busy) {
                Text("Pause automatic sync")
            }
        Text(
            "Closed sessions upload while the app is open and online. Active workouts stay on their recording phone. Sync before starting on the other phone to get its latest history."
        )
        OutlinedButton(
            onClick = { confirmIds = true },
            enabled = !model.busy && model.accountName != null,
        ) {
            Text(
                if (model.idsPending) "Verify pending workout IDs"
                else "Assign missing workout IDs and refresh"
            )
        }
        if (model.idsPending)
            Text(
                "An ID assignment needs verification. Keep WorkoutPlan rows and headings unchanged until resolved."
            )
        if (model.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
        Text(model.status)
        HorizontalDivider()
        Text("Connection checks", style = MaterialTheme.typography.titleLarge)
        Text(
            "Use the test workbook for the temporary write check. Refreshing workouts only reads the plan."
        )
        OutlinedButton(
            onClick = { model.request(CheckAction.READ) },
            enabled = !model.busy && model.accountName != null,
        ) {
            Text("Check read access")
        }
        OutlinedButton(
            onClick = { confirmWrite = true },
            enabled =
                !model.busy &&
                    model.accountName != null &&
                    model.pending == null &&
                    !model.recoveryBlocked,
        ) {
            Text("Check temporary write and cleanup")
        }
        if (model.pending != null) {
            Text("An earlier temporary-tab check needs attention: ${model.pending?.title}")
            Text("Recovery uses the workbook from that check, even if the link above has changed.")
            OutlinedButton(
                onClick = { model.request(CheckAction.RECOVER) },
                enabled = !model.busy && model.accountName != null,
            ) {
                Text("Recover temporary tab")
            }
        }
        if (model.canClearRecovery)
            TextButton(onClick = { confirmClear = true }, enabled = !model.busy) {
                Text("I have inspected the workbook")
            }
    }
    if (confirmSync)
        AlertDialog(
            onDismissRequest = { confirmSync = false },
            title = { Text("Enable shared history?") },
            text = {
                Text(
                    "This uploads closed sessions to this workbook, creates device-owned sync journals and prepares Sessions, SessionExercises and Sets as review views. Existing unmanaged history is never overwritten. Use the intended shared workbook and one recording phone per active workout."
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        confirmSync = false
                        model.enableSync()
                    }
                ) {
                    Text("Enable sync")
                }
            },
            dismissButton = { TextButton(onClick = { confirmSync = false }) { Text("Cancel") } },
        )
    if (confirmIds)
        AlertDialog(
            onDismissRequest = { confirmIds = false },
            title = { Text("Assign missing IDs?") },
            text = {
                Text(
                    "This fills blank Plan, Workout and Exercise IDs. Existing IDs are kept. Pause editing, inserting or sorting WorkoutPlan rows until assignment is verified. Invalid or ambiguous definitions must be corrected first."
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        confirmIds = false
                        model.request(CheckAction.ASSIGN_IDS)
                    }
                ) {
                    Text("Assign and verify")
                }
            },
            dismissButton = { TextButton(onClick = { confirmIds = false }) { Text("Cancel") } },
        )
    if (confirmWrite)
        AlertDialog(
            onDismissRequest = { confirmWrite = false },
            title = { Text("Test this workbook?") },
            text = {
                Text(
                    "This creates one temporary tab, checks example left/right results, then deletes that tab. Confirm that the link points to your test copy."
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        confirmWrite = false
                        model.request(CheckAction.WRITE)
                    }
                ) {
                    Text("Run check")
                }
            },
            dismissButton = { TextButton(onClick = { confirmWrite = false }) { Text("Cancel") } },
        )
    if (confirmClear)
        AlertDialog(
            onDismissRequest = { confirmClear = false },
            title = { Text("Clear the recovery record?") },
            text = {
                Text(
                    "Only continue after checking that ${model.pending?.title} is absent from its test workbook. Clearing this record cannot cancel a write still in progress."
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        confirmClear = false
                        model.clearRecoveryAfterInspection()
                    }
                ) {
                    Text("Clear record")
                }
            },
            dismissButton = { TextButton(onClick = { confirmClear = false }) { Text("Cancel") } },
        )
}
