package uk.co.pstesting.tracker.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.FilterChip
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
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import java.math.BigDecimal
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import uk.co.pstesting.tracker.WorkoutHome
import uk.co.pstesting.tracker.data.SessionEntity
import uk.co.pstesting.tracker.workout.SKIPPED
import uk.co.pstesting.tracker.workout.COMPLETED
import uk.co.pstesting.tracker.data.SessionWithExercises
import uk.co.pstesting.tracker.workout.WorkoutAssignment

internal fun stamp(value: Long) = DateTimeFormatter.ofPattern("d MMM yyyy, HH:mm").withZone(ZoneId.systemDefault()).format(Instant.ofEpochMilli(value))
internal fun load(plan: WorkoutAssignment): String {
    val number = BigDecimal.valueOf(plan.startingWeightKg).stripTrailingZeros().toPlainString()
    return when (plan.weightBasis) {
        "Bodyweight" -> "Bodyweight"
        "Combined" -> "$number kg total" + if (plan.equipment == "Barbell") " including bar" else ""
        else -> if ((plan.equipmentCount ?: 0) > 1) "${plan.equipmentCount} × $number kg" else "$number kg per implement"
    }
}

@Composable
fun WorkoutHomeScreen(home: WorkoutHome, busy: Boolean, message: String, onConnect: () -> Unit,
    onSelectPerson: (String) -> Unit, onStart: (String, String) -> Unit, onOpenSession: (String) -> Unit,
    onTogether: (String, String, String, String) -> Unit) {
    var togetherWorkout by rememberSaveable { mutableStateOf<String?>(null) }
    val person = home.people.find { it.personId == home.selectedPersonId }
    val sessions = home.sessions.filter { it.personId == person?.personId }
    val active = sessions.filter { it.status == SessionEntity.ACTIVE }
    val workouts = home.catalogue?.plans.orEmpty().map { it.plan }.filter { it.personId == person?.personId && it.active }.groupBy { it.workoutId }
    LazyColumn(contentPadding = PaddingValues(24.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        item {
            Text("Your workouts", style = MaterialTheme.typography.headlineLarge)
            Text("Choose your exercises in any order. Sets are saved on this phone, including offline.", style = MaterialTheme.typography.bodyMedium)
        }
        if (home.loading || busy) item { LinearProgressIndicator(Modifier.fillMaxWidth()) }
        if (message.isNotBlank()) item { Text(message) }
        if (!home.loading && home.catalogue == null) item {
            Card { Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("Save your workouts for offline use", style = MaterialTheme.typography.titleLarge)
                Text("Open Google connection and refresh the workout plan once while online. Both people's profiles will appear here.")
                Button(onClick = onConnect) { Text("Set up Google connection") }
            } }
        }
        if (home.people.isNotEmpty()) item {
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                home.people.forEach { p -> FilterChip(selected = p.personId == person?.personId,
                    onClick = { onSelectPerson(p.personId) }, enabled = !busy, label = { Text(p.name) }) }
            }
            Text("Each person's sessions are saved separately on this phone.")
        }
        home.catalogue?.let { cache -> item {
            Text("Workout plan saved ${stamp(cache.catalogue.refreshedAt)}", style = MaterialTheme.typography.bodySmall)
            Text("Sync closed sessions through Google connection to share history.", style = MaterialTheme.typography.bodySmall)
        } }
        if (active.isNotEmpty()) item { Text("In progress", style = MaterialTheme.typography.titleLarge) }
        items(active, key = { it.sessionId }) { session -> SessionCard(session, "Resume session", busy) { onOpenSession(session.sessionId) } }
        if (person != null) item { Text("Start a workout", style = MaterialTheme.typography.titleLarge) }
        if (person != null && workouts.isEmpty()) item { Text("No active workouts are cached for ${person.name}. Refresh the plan after updating Sheets.") }
        items(workouts.entries.toList(), key = { it.key }) { (_, plans) ->
            Card(Modifier.fillMaxWidth()) { Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(plans.first().workoutName, style = MaterialTheme.typography.titleLarge)
                Text("${plans.size} exercises · ${plans.map { it.pair }.filter { it.isNotBlank() }.distinct().joinToString(" / ").ifBlank { "No pairings" }}")
                Button(onClick = { onStart(requireNotNull(person).personId, plans.first().workoutId) }, enabled = !busy && active.isEmpty()) { Text("Start session") }
                if (home.people.count { it.inCurrentPlan } > 1) OutlinedButton(onClick = { togetherWorkout = plans.first().workoutId }, enabled = !busy) { Text("Train together") }
                if (active.isNotEmpty()) Text("Resume, finish or cancel your active session first.", style = MaterialTheme.typography.bodySmall)
            } }
        }
        val finished = sessions.filter { it.status == SessionEntity.COMPLETED }
        if (finished.isNotEmpty()) item { Text("Finished sessions", style = MaterialTheme.typography.titleLarge) }
        items(finished, key = { it.sessionId }) { session -> SessionCard(session, "View session", busy) { onOpenSession(session.sessionId) } }
        val cancelled = sessions.filter { it.status == SessionEntity.CANCELLED }
        if (cancelled.isNotEmpty()) item { Text("Cancelled sessions", style = MaterialTheme.typography.titleLarge) }
        items(cancelled, key = { it.sessionId }) { session -> SessionCard(session, "Review cancelled session", busy) { onOpenSession(session.sessionId) } }
    }
    togetherWorkout?.let { workoutId ->
        val others = home.catalogue?.plans.orEmpty().map { it.plan }.filter { it.active && it.personId != person?.personId }
        var partnerId by rememberSaveable(workoutId, person?.personId) { mutableStateOf(others.firstOrNull()?.personId) }
        val partnerWorkouts = others.filter { it.personId == partnerId }.distinctBy { it.workoutId }
        var partnerWorkout by rememberSaveable(workoutId, partnerId) { mutableStateOf(partnerWorkouts.firstOrNull { it.workoutId == workoutId }?.workoutId ?: partnerWorkouts.firstOrNull()?.workoutId) }
        AlertDialog(onDismissRequest = { togetherWorkout = null }, title = { Text("Train together") }, text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Choose the second participant and their workout. Existing matching active sessions will be resumed.")
                others.distinctBy { it.personId }.forEach { p -> FilterChip(selected = partnerId == p.personId, onClick = { partnerId = p.personId }, label = { Text(p.personName) }) }
                partnerWorkouts.forEach { w -> FilterChip(selected = partnerWorkout == w.workoutId, onClick = { partnerWorkout = w.workoutId }, label = { Text(w.workoutName) }) }
            }
        }, confirmButton = { TextButton(enabled = person != null && partnerId != null && partnerWorkout != null && !busy,
            onClick = { onTogether(requireNotNull(person).personId, workoutId, requireNotNull(partnerId), requireNotNull(partnerWorkout)); togetherWorkout = null }) { Text("Start or resume both") } },
            dismissButton = { TextButton(onClick = { togetherWorkout = null }) { Text("Cancel") } })
    }
}

@Composable
private fun SessionCard(session: SessionEntity, action: String, busy: Boolean, onOpen: () -> Unit) {
    Card(Modifier.fillMaxWidth()) { Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("${session.personName} · ${session.workoutName}", style = MaterialTheme.typography.titleMedium)
        Text(stamp(session.startedAt))
        Text("${session.status} · ${session.syncState}", style = MaterialTheme.typography.bodySmall)
        OutlinedButton(onClick = onOpen, enabled = !busy) { Text(action) }
    } }
}

@Composable
fun SessionScreen(details: SessionWithExercises?, notes: String, busy: Boolean, message: String,
    onNotesChanged: (String) -> Unit, onClose: () -> Unit, onSave: (String, String) -> Unit, onFinish: (String, String) -> Unit,
    partners: List<SessionEntity>, onSwitch: (String) -> Unit, onExercise: (String) -> Unit,
    onCancel: (String, String) -> Unit, onDiscard: (String) -> Unit) {
    if (details == null) { LinearProgressIndicator(Modifier.fillMaxWidth()); return }
    val session = details.session
    val active = session.status == SessionEntity.ACTIVE
    var confirmFinish by rememberSaveable(session.sessionId) { mutableStateOf(false) }
    BackHandler(enabled = !busy) { if (active) onSave(session.sessionId, notes) else onClose() }
    Column(Modifier.fillMaxSize()) {
        TrainingParticipants(session, partners, busy, onSwitch)
        if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
        if (message.isNotBlank()) Text(message, modifier = Modifier.padding(horizontal = 24.dp))
        LazyColumn(contentPadding = PaddingValues(24.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            item {
                Text(session.personName, style = MaterialTheme.typography.titleLarge)
                Text(session.workoutName, style = MaterialTheme.typography.headlineLarge)
                Text("Started ${stamp(session.startedAt)}")
                Text("${session.status} · ${session.syncState}")
                session.completedAt?.let { Text("Finished ${stamp(it)}") }
                session.cancelledAt?.let { Text("Cancelled ${stamp(it)}") }
            }
            item { Text("Choose any exercise", style = MaterialTheme.typography.titleLarge) }
            items(details.exercises.sortedBy { it.plan.plannedOrder }, key = { it.sessionExerciseId }) { exercise ->
                val plan = exercise.plan
                Card(Modifier.fillMaxWidth()) { Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("${plan.plannedOrder}. ${plan.exerciseName}", style = MaterialTheme.typography.titleMedium)
                    if (plan.pair.isNotBlank()) Text("Pair ${plan.pair}")
                    Text("${plan.workingSets} sets × ${plan.targetReps} reps" + if (plan.repetitionMode == "Per side") " per side" else "")
                    Text("Suggested load: ${load(plan.copy(startingWeightKg = exercise.suggestedWeightKg ?: plan.startingWeightKg))}")
                    if (plan.notes.isNotBlank()) Text(plan.notes, style = MaterialTheme.typography.bodySmall)
                    Text(exercise.status + if (exercise.actualOrder > 0) " · Recorded order ${exercise.actualOrder}" else "")
                    val saved = details.sets.count { it.sessionExerciseId == exercise.sessionExerciseId && it.status == COMPLETED }
                    Text("$saved side/set results completed", style = MaterialTheme.typography.bodySmall)
                    OutlinedButton(onClick = { onExercise(exercise.sessionExerciseId) }, enabled = !busy) { Text(if (active) "Record sets" else "View sets") }
                } }
            }
            item {
                if (active) OutlinedTextField(value = notes, onValueChange = onNotesChanged, enabled = !busy,
                    modifier = Modifier.fillMaxWidth(), label = { Text("Session notes") }, supportingText = { Text("Save and close or finish to store your notes.") })
                else if (session.notes.isNotBlank()) Text("Notes: ${session.notes}")
            }
            item {
                if (active) {
                    Button(onClick = { onSave(session.sessionId, notes) }, enabled = !busy, modifier = Modifier.fillMaxWidth()) { Text("Save and close") }
                    OutlinedButton(onClick = { confirmFinish = true }, enabled = !busy, modifier = Modifier.fillMaxWidth()) { Text("Finish session") }
                } else TextButton(onClick = onClose) { Text("Back to workouts") }
                SessionActions(session, notes, busy, onCancel, onDiscard)
            }
        }
    }
    if (confirmFinish) AlertDialog(onDismissRequest = { confirmFinish = false }, title = { Text("Finish this session?") },
        text = { Text("${details.exercises.count { it.status == COMPLETED }} exercises completed, ${details.exercises.count { it.status == SKIPPED }} skipped, ${details.exercises.count { it.status != COMPLETED && it.status != SKIPPED }} unfinished. Saved partial results and notes are kept. Finished sessions are read-only.") },
        confirmButton = { TextButton(onClick = { confirmFinish = false; onFinish(session.sessionId, notes) }) { Text("Finish session") } },
        dismissButton = { TextButton(onClick = { confirmFinish = false }) { Text("Keep training") } })
}

@Composable
internal fun TrainingParticipants(session: SessionEntity, partners: List<SessionEntity>, busy: Boolean, onSwitch: (String) -> Unit) {
    if (partners.size > 1) {
        Text("Training together · recording for ${session.personName}", style = MaterialTheme.typography.titleMedium)
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            partners.forEach { p -> FilterChip(selected = p.sessionId == session.sessionId, onClick = { onSwitch(p.sessionId) },
                enabled = !busy, label = { Text("${p.personName} · ${p.status}") }) }
        }
    }
}
