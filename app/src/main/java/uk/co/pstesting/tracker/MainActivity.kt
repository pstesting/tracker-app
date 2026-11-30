package uk.co.pstesting.tracker

import android.accounts.AccountManager
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import uk.co.pstesting.tracker.ui.TrackerTheme
import uk.co.pstesting.tracker.ui.TrackerHeader
import uk.co.pstesting.tracker.ui.TrackerNavigation
import uk.co.pstesting.tracker.ui.TrackerColours
import androidx.compose.ui.unit.dp
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.google.android.gms.auth.api.identity.Identity
import com.google.android.gms.common.AccountPicker
import kotlinx.coroutines.launch
import uk.co.pstesting.tracker.ui.ExerciseScreen
import uk.co.pstesting.tracker.ui.ConnectionScreen
import uk.co.pstesting.tracker.ui.SessionScreen
import uk.co.pstesting.tracker.ui.WorkoutHomeScreen

class MainActivity : ComponentActivity() {
    private val connection: ConnectionViewModel by viewModels()
    private val workouts: WorkoutViewModel by viewModels()

    private val chooseAccount = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val name = result.data?.getStringExtra(AccountManager.KEY_ACCOUNT_NAME)
        if (result.resultCode == RESULT_OK && !name.isNullOrBlank()) connection.chooseForSettings(name)

    }
    private val consent = registerForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { result ->
        if (result.resultCode != RESULT_OK) connection.authorisationFailed("Google access was not granted. No operation was started.")
        else try {
            connection.receiveAccess(Identity.getAuthorizationClient(applicationContext).getAuthorizationResultFromIntent(result.data).access())
        } catch (_: Exception) { connection.authorisationFailed("Google access could not be completed. Check the app's OAuth setup and try again.") }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Only the currently STARTED Activity owns the launcher. authorize() never captures it.
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                connection.pendingResolution.collect { ticket ->
                    if (ticket != null && lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) {
                        connection.launchResolution(ticket.id, consent)
                    }
                }
            }
        }
        setContent {
            TrackerTheme {
                var settings by rememberSaveable { mutableStateOf("") }
                var history by rememberSaveable { mutableStateOf(false) }
                val home by workouts.home.collectAsStateWithLifecycle()
                val selectedId by workouts.selectedSessionId.collectAsStateWithLifecycle()
                val observedSession by workouts.selectedSession.collectAsStateWithLifecycle()
                val session = observedSession?.takeIf { it.session.sessionId == selectedId }
                val partners = session?.session?.trainingGroupId?.let { group -> home.sessions.filter { it.trainingGroupId == group } }.orEmpty()
                val openConnection = { connection.chooseForSettings(connection.accountName); settings = "sheets" }
                val backSettings = { settings = if (settings == "sheets") "settings" else "" }
                BackHandler(enabled = settings.isNotEmpty(), onBack = backSettings)
                val notifications = remember { SnackbarHostState() }
                val notice = workouts.message
                LaunchedEffect(notice, selectedId, settings) {
                    if (notice.isNotBlank() && selectedId == null && settings.isEmpty()) {
                        notifications.showSnackbar(notice, withDismissAction = true, duration = SnackbarDuration.Short)
                        workouts.clearMessage(notice)
                    }
                }
                Scaffold(snackbarHost = { SnackbarHost(notifications) }) { insets ->
                    Column(Modifier.fillMaxSize().padding(insets).imePadding()) {
                        val backLabel = when {
                            settings == "sheets" -> "Settings"
                            settings.isNotEmpty() -> "Back"
                            session == null -> null
                            workouts.selectedExerciseId != null -> "Workout"
                            history -> "History"
                            else -> "Workouts"
                        }
                        TrackerHeader(backLabel, settings.isNotEmpty() || !workouts.busy, onBack = {
                            when {
                                settings.isNotEmpty() -> backSettings()
                                workouts.selectedExerciseId != null -> workouts.openExercise(null)
                                session?.session?.status == uk.co.pstesting.tracker.data.SessionEntity.ACTIVE ->
                                    workouts.saveAndClose(session.session.sessionId, workouts.notesFor(session.session.sessionId, session.session.notes))
                                else -> workouts.openSession(null)
                            }
                        }, onSettings = if (settings.isEmpty()) ({ settings = "settings" }) else null)
                        when {
                            settings == "settings" -> Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                                Text("Settings", style = MaterialTheme.typography.headlineLarge)
                                Surface(onClick = openConnection, modifier = Modifier.fillMaxWidth(), color = TrackerColours.card,
                                    shape = androidx.compose.foundation.shape.RoundedCornerShape(10.dp),
                                    border = androidx.compose.foundation.BorderStroke(1.dp, TrackerColours.line)) {
                                    Column(Modifier.fillMaxWidth().padding(14.dp)) {
                                        Text("Google Sheets", style = MaterialTheme.typography.titleMedium)
                                        Text(connection.accountName ?: "Choose Google account", style = MaterialTheme.typography.bodySmall)
                                        Text(if (connection.workbook.isBlank()) "No spreadsheet assigned" else "Spreadsheet assigned", style = MaterialTheme.typography.bodySmall)
                                    }
                                }
                            }
                            settings == "sheets" -> ConnectionScreen(connection, onChooseAccount = {
                                try {
                                    chooseAccount.launch(AccountPicker.newChooseAccountIntent(AccountPicker.AccountChooserOptions.Builder()
                                        .setAllowableAccountsTypes(listOf("com.google")).setAlwaysShowAccountPicker(true).build()))
                                } catch (_: Exception) { connection.authorisationFailed("Google account selection is unavailable. Check Google Play services on this phone.") }
                            })
                            selectedId != null && session == null -> LinearProgressIndicator(Modifier.fillMaxWidth())
                            session != null -> {
                                val exercise = workouts.selectedExerciseId
                                if (exercise == null) SessionScreen(session, partners, workouts, session.session.writerDeviceId == home.writerDeviceId)
                                else ExerciseScreen(session, exercise, workouts.busy, workouts.message, partners,
                                    workouts::openSession, { workouts.openExercise(null) }, workouts)
                            }
                            else -> {
                                Box(Modifier.weight(1f)) {
                                    WorkoutHomeScreen(home, workouts.busy, openConnection, workouts::selectPerson,
                                        workouts::startSession, workouts::openSession, workouts::startTogether, history)
                                }
                                TrackerNavigation(history) { history = it }
                            }
                        }
                    }
                }
            }
        }
    }
}
