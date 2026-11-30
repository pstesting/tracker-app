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
import androidx.compose.ui.graphics.Color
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
            MaterialTheme(colorScheme = darkColorScheme(
                primary = Color(0xffaab9ff), onPrimary = Color(0xff131a36), secondary = Color(0xff8de2bc),
                background = Color(0xff12151b), surface = Color(0xff12151b), surfaceVariant = Color(0xff202631),
                onSurface = Color(0xfff4f5fa), onSurfaceVariant = Color(0xffb5becd), outline = Color(0xff535e72),
                error = Color(0xffffb1ae)
            )) {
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
                Scaffold { insets ->
                    Column(Modifier.fillMaxSize().padding(insets).imePadding()) {
                        Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                            if (settings.isNotEmpty()) TextButton(onClick = backSettings) {
                                Text(if (settings == "sheets") "‹  Settings" else "‹  Back")
                            } else {
                                if (session != null) TextButton(enabled = !workouts.busy, onClick = {
                                    if (workouts.selectedExerciseId != null) workouts.openExercise(null)
                                    else if (session.session.status == uk.co.pstesting.tracker.data.SessionEntity.ACTIVE)
                                        workouts.saveAndClose(session.session.sessionId, workouts.notesFor(session.session.sessionId, session.session.notes))
                                    else workouts.openSession(null)
                                }) { Text(if (workouts.selectedExerciseId == null) "‹  Workouts" else "‹  Workout") }
                                else Text("Exercise Tracker", style = MaterialTheme.typography.titleMedium)
                                Spacer(Modifier.weight(1f))
                                TextButton(onClick = { settings = "settings" }) { Text("Settings") }
                            }
                        }
                        HorizontalDivider()
                        when {
                            settings == "settings" -> Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                                Text("Settings", style = MaterialTheme.typography.headlineLarge)
                                OutlinedButton(onClick = openConnection, modifier = Modifier.fillMaxWidth()) {
                                    Column(Modifier.fillMaxWidth().padding(6.dp)) {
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
                                    WorkoutHomeScreen(home, workouts.busy, workouts.message, openConnection, workouts::selectPerson,
                                        workouts::startSession, workouts::openSession, workouts::startTogether, history)
                                }
                                HorizontalDivider()
                                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                                    FilterChip(selected = !history, onClick = { history = false }, label = { Text("Workouts") })
                                    FilterChip(selected = history, onClick = { history = true }, label = { Text("History") })
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
