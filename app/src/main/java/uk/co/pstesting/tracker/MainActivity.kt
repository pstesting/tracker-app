package uk.co.pstesting.tracker

import android.accounts.AccountManager
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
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
        if (result.resultCode == RESULT_OK && !name.isNullOrBlank()) connection.selectAccount(name)
        else connection.authorisationFailed("Account selection cancelled. You can choose an account when ready.")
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
            MaterialTheme(colorScheme = if (isSystemInDarkTheme()) darkColorScheme() else lightColorScheme()) {
                var connectionPage by rememberSaveable { mutableStateOf(false) }
                val home by workouts.home.collectAsStateWithLifecycle()
                val selectedId by workouts.selectedSessionId.collectAsStateWithLifecycle()
                val observedSession by workouts.selectedSession.collectAsStateWithLifecycle()
                val session = observedSession?.takeIf { it.session.sessionId == selectedId }
                val partners = session?.session?.trainingGroupId?.let { group -> home.sessions.filter { it.trainingGroupId == group } }.orEmpty()
                Scaffold { insets ->
                    Column(Modifier.fillMaxSize().padding(insets)) {
                        Row {
                            TextButton(onClick = { connectionPage = false }) { Text("Workouts") }
                            TextButton(onClick = { connectionPage = true }) { Text("Google connection") }
                        }
                        if (connectionPage) ConnectionScreen(connection, onChooseAccount = {
                            try {
                                chooseAccount.launch(AccountPicker.newChooseAccountIntent(AccountPicker.AccountChooserOptions.Builder()
                                    .setAllowableAccountsTypes(listOf("com.google")).setAlwaysShowAccountPicker(true).build()))
                            } catch (_: Exception) { connection.authorisationFailed("Google account selection is unavailable. Check Google Play services on this phone.") }
                        }) else if (selectedId != null) {
                            val notes = session?.session?.let { workouts.notesFor(it.sessionId, it.notes) }.orEmpty()
                            val exerciseId = workouts.selectedExerciseId
                            if (session != null && exerciseId != null) ExerciseScreen(requireNotNull(session), exerciseId, workouts.busy, if (workouts.pendingSaves > 0) "Saving edits…" else workouts.message,
                                partners, workouts::openSession, onBack = { workouts.openExercise(null) },
                                draftFor = workouts::setDraft, onChange = workouts::changeSet, onSave = workouts::saveSet,
                                onSkip = workouts::setSkipped, onNotes = workouts::saveExerciseNotes, onIncrease = workouts::setNextIncrease, onResetIncrease = workouts::resetNextIncrease)
                            else SessionScreen(session, notes, workouts.busy, workouts.message,
                                onNotesChanged = { value -> session?.session?.let { workouts.changeNotes(it.sessionId, value) } },
                                onClose = { workouts.openSession(null) },
                                onSave = workouts::saveAndClose, onFinish = workouts::finishSession,
                                partners = partners, onSwitch = workouts::openSession, onExercise = workouts::openExercise,
                                onCancel = workouts::cancelSession, onDiscard = workouts::discardSession)
                        } else WorkoutHomeScreen(home, workouts.busy, workouts.message,
                            onConnect = { connectionPage = true }, onSelectPerson = workouts::selectPerson,
                            onStart = workouts::startSession, onOpenSession = workouts::openSession, onTogether = workouts::startTogether)
                    }
                }
            }
        }
    }
}
