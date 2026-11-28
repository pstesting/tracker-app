package uk.co.pstesting.tracker.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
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
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import java.math.BigDecimal
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import uk.co.pstesting.tracker.WorkoutHome
import uk.co.pstesting.tracker.data.SessionEntity
import uk.co.pstesting.tracker.data.SessionWithExercises
import uk.co.pstesting.tracker.workout.WorkoutAssignment

private fun stamp(value: Long) = DateTimeFormatter.ofPattern("d MMM yyyy, HH:mm").withZone(ZoneId.systemDefault()).format(Instant.ofEpochMilli(value))
private fun load(plan: WorkoutAssignment): String {
    val number = BigDecimal.valueOf(plan.startingWeightKg).stripTrailingZeros().toPlainString()
    return when (plan.weightBasis) {
        "Bodyweight" -> "Bodyweight"
        "Combined" -> "$number kg total" + if (plan.equipment == "Barbell") " including bar" else ""
        else -> if ((plan.equipmentCount ?: 0) > 1) "${plan.equipmentCount} × $number kg" else "$number kg per implement"
    }
}

@Composable
fun WorkoutHomeScreen(home: WorkoutHome, busy: Boolean, message: String, onConnect: () -> Unit,
    onSelectPerson: (String) -> Unit, onStart: (String, String) -> Unit, onOpenSession: (String) -> Unit) {
    val person = home.people.find { it.personId == home.selectedPersonId }
    val sessions = home.sessions.filter { it.personId == person?.personId }
    val active = sessions.filter { it.status == SessionEntity.ACTIVE }
    val workouts = home.catalogue?.plans.orEmpty().map { it.plan }.filter { it.personId == person?.personId && it.active }.groupBy { it.workoutId }
    LazyColumn(contentPadding = PaddingValues(24.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        item {
            Text("Your workouts", style = MaterialTheme.typography.headlineLarge)
            Text("Session tracker preview — set entry follows in the next update.", style = MaterialTheme.typography.bodyMedium)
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
            Text("Session history stays on this phone in this preview.", style = MaterialTheme.typography.bodySmall)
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
                if (active.isNotEmpty()) Text("Resume or finish your active session first.", style = MaterialTheme.typography.bodySmall)
            } }
        }
        val finished = sessions.filter { it.status == SessionEntity.COMPLETED }
        if (finished.isNotEmpty()) item { Text("Finished sessions", style = MaterialTheme.typography.titleLarge) }
        items(finished, key = { it.sessionId }) { session -> SessionCard(session, "View session", busy) { onOpenSession(session.sessionId) } }
    }
}

@Composable
private fun SessionCard(session: SessionEntity, action: String, busy: Boolean, onOpen: () -> Unit) {
    Card(Modifier.fillMaxWidth()) { Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("${session.personName} · ${session.workoutName}", style = MaterialTheme.typography.titleMedium)
        Text(stamp(session.startedAt))
        Text("${session.status} · Saved on this phone", style = MaterialTheme.typography.bodySmall)
        OutlinedButton(onClick = onOpen, enabled = !busy) { Text(action) }
    } }
}

@Composable
fun SessionScreen(details: SessionWithExercises?, notes: String, busy: Boolean, message: String,
    onNotesChanged: (String) -> Unit, onClose: () -> Unit, onSave: (String, String) -> Unit, onFinish: (String, String) -> Unit) {
    if (details == null) { LinearProgressIndicator(Modifier.fillMaxWidth()); return }
    val session = details.session
    val active = session.status == SessionEntity.ACTIVE
    var confirmFinish by remember(session.sessionId) { mutableStateOf(false) }
    BackHandler(enabled = !busy) { if (active) onSave(session.sessionId, notes) else onClose() }
    LazyColumn(contentPadding = PaddingValues(24.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        item {
            Text(session.personName, style = MaterialTheme.typography.titleLarge)
            Text(session.workoutName, style = MaterialTheme.typography.headlineLarge)
            Text("Started ${stamp(session.startedAt)}")
            Text("${session.status} · Saved on this phone")
            session.completedAt?.let { Text("Finished ${stamp(it)}") }
        }
        if (busy) item { LinearProgressIndicator(Modifier.fillMaxWidth()) }
        if (message.isNotBlank()) item { Text(message) }
        item { Text("Workout saved for this session", style = MaterialTheme.typography.titleLarge) }
        items(details.exercises.sortedBy { it.actualOrder }, key = { it.sessionExerciseId }) { exercise ->
            val plan = exercise.plan
            Card(Modifier.fillMaxWidth()) { Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("${exercise.actualOrder}. ${plan.exerciseName}", style = MaterialTheme.typography.titleMedium)
                if (plan.pair.isNotBlank()) Text("Pair ${plan.pair}")
                Text("${plan.workingSets} sets × ${plan.targetReps} reps" + if (plan.repetitionMode == "Per side") " per side" else "")
                Text("Starting load: ${load(plan)}")
                if (plan.notes.isNotBlank()) Text(plan.notes, style = MaterialTheme.typography.bodySmall)
                Text("No set results recorded", style = MaterialTheme.typography.bodySmall)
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
        }
    }
    if (confirmFinish) AlertDialog(onDismissRequest = { confirmFinish = false }, title = { Text("Finish this session?") },
        text = { Text("Your session and notes will be saved on this phone. You can review them in Finished sessions.") },
        confirmButton = { TextButton(onClick = { confirmFinish = false; onFinish(session.sessionId, notes) }) { Text("Finish session") } },
        dismissButton = { TextButton(onClick = { confirmFinish = false }) { Text("Keep training") } })
}
