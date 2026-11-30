package uk.co.pstesting.tracker.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.selection.selectable
import androidx.compose.material3.RadioButton
import androidx.compose.foundation.horizontalScroll
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import uk.co.pstesting.tracker.WorkoutViewModel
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
    onTogether: (String, String, String, String) -> Unit, history: Boolean = false) {
    var togetherWorkout by rememberSaveable { mutableStateOf<String?>(null) }
    val person = home.people.find { it.personId == home.selectedPersonId }
    val sessions = home.sessions.filter { it.personId == person?.personId }
    val active = sessions.filter { it.status == SessionEntity.ACTIVE }
    val workouts = home.catalogue?.plans.orEmpty().map { it.plan }.filter { it.personId == person?.personId && it.active }.groupBy { it.workoutId }
    var preferred by rememberSaveable(person?.personId) { mutableStateOf<String?>(null) }
    val selected = active.firstOrNull()?.workoutId ?: preferred?.takeIf { it in workouts } ?: workouts.keys.firstOrNull()
    Column(Modifier.fillMaxSize()) {
        LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            item { Text(if (history) "History" else "Workouts", style = MaterialTheme.typography.headlineLarge) }
            if (home.loading || busy) item { LinearProgressIndicator(Modifier.fillMaxWidth()) }
            if (message.isNotBlank()) item { Text(message, style = MaterialTheme.typography.bodySmall) }
            if (home.people.isNotEmpty()) item {
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    home.people.forEach { p -> FilterChip(selected = p.personId == person?.personId,
                        onClick = { onSelectPerson(p.personId) }, enabled = !busy, label = { Text(p.name) }) }
                }
            }
            if (history) {
                val closed = sessions.filter { it.status != SessionEntity.ACTIVE }
                if (!home.loading && closed.isEmpty()) item { Text("No finished or cancelled workouts yet.") }
                items(closed, key = { it.sessionId }) { visit ->
                    SessionCard(visit, if (visit.status == SessionEntity.CANCELLED) "Review cancelled session" else "View session", busy) { onOpenSession(visit.sessionId) }
                }
            } else if (!home.loading && home.catalogue == null && active.isEmpty()) item {
                Card { Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Set up your workouts", style = MaterialTheme.typography.titleLarge)
                    Text("Choose your spreadsheet and refresh the workout plan to use it offline.")
                    Button(onClick = onConnect) { Text("Set up Google Sheets") }
                } }
            } else if (active.isNotEmpty()) {
                item { Text("In progress", style = MaterialTheme.typography.titleLarge) }
                items(active, key = { it.sessionId }) { visit ->
                    Text(visit.workoutName, style = MaterialTheme.typography.titleMedium)
                    Text("Started ${stamp(visit.startedAt)}", style = MaterialTheme.typography.bodySmall)
                }
            } else if (person != null) {
                item { Text("Choose a workout", style = MaterialTheme.typography.titleLarge) }
                if (workouts.isEmpty()) item { Text("No active workouts for ${person.name}. Refresh the plan in Settings after updating Sheets.") }
                items(workouts.entries.toList(), key = { it.key }) { (id, plans) ->
                    Card(Modifier.fillMaxWidth().selectable(selected == id, enabled = !busy,
                        role = androidx.compose.ui.semantics.Role.RadioButton, onClick = { preferred = id })) {
                        Row(Modifier.padding(14.dp), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            RadioButton(selected = id == selected, onClick = null)
                            Column {
                                Text(plans.first().workoutName, style = MaterialTheme.typography.titleMedium)
                                val pairs = plans.map { it.pair }.filter { it.isNotBlank() }.distinct().size
                                Text("${plans.size} exercises" + if (pairs > 0) " · $pairs pairs" else "", style = MaterialTheme.typography.bodySmall)
                            }
                        }
                    }
                }
            }
        }
        if (!history && selected != null && person != null) Column(Modifier.padding(horizontal = 16.dp, vertical = 4.dp)) {
            val visit = active.firstOrNull()
            if (selected in workouts && home.people.count { it.inCurrentPlan } > 1 && visit?.trainingGroupId == null)
                OutlinedButton(onClick = { togetherWorkout = selected }, enabled = !busy, modifier = Modifier.fillMaxWidth()) { Text("Train together") }
            Button(onClick = { if (visit != null) onOpenSession(visit.sessionId) else onStart(person.personId, selected) },
                enabled = !busy, modifier = Modifier.fillMaxWidth()) { Text(if (visit != null) "Resume ${person.name}’s workout" else "Start ${person.name}’s workout") }
        }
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
fun SessionScreen(details: SessionWithExercises, partners: List<SessionEntity>, model: WorkoutViewModel, canDiscard: Boolean) {
    val session = details.session
    val active = session.status == SessionEntity.ACTIVE
    val busy = model.busy
    val notes = model.notesFor(session.sessionId, session.notes)
    val other = partners.singleOrNull { it.sessionId != session.sessionId && it.status == SessionEntity.ACTIVE }
    var finish by rememberSaveable(session.sessionId) { mutableStateOf<String?>(null) }
    val close = { if (active) model.saveAndClose(session.sessionId, notes) else model.openSession(null) }
    BackHandler { if (!busy) close() }
    Column(Modifier.fillMaxSize()) {
        TrainingParticipants(session, partners, busy, model::openSession)
        if (busy || model.pendingSaves > 0) LinearProgressIndicator(Modifier.fillMaxWidth())
        if (model.message.isNotBlank()) Text(model.message, modifier = Modifier.padding(horizontal = 16.dp), style = MaterialTheme.typography.bodySmall)
        LazyColumn(modifier = Modifier.weight(1f), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            item {
                Text(session.workoutName, style = MaterialTheme.typography.headlineLarge)
                Text("${session.personName} · ${stamp(session.startedAt)}", style = MaterialTheme.typography.bodyMedium)
                Text("${session.status} · ${session.syncState}", style = MaterialTheme.typography.bodySmall)
                val done = details.exercises.count { it.status == COMPLETED }
                if (details.exercises.isNotEmpty()) LinearProgressIndicator(
                    progress = { done.toFloat() / details.exercises.size }, modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp),
                    color = MaterialTheme.colorScheme.secondary)
                Text("$done of ${details.exercises.size} exercises complete")
            }
            val entries = details.exerciseResults.sortedBy { it.exercise.plan.plannedOrder }
            entries.forEachIndexed { index, entry ->
                val pair = entry.exercise.plan.pair
                if (pair.isNotBlank() && entries.getOrNull(index - 1)?.exercise?.plan?.pair != pair)
                    item { Text("Pair $pair", color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.labelLarge) }
                item(key = entry.exercise.sessionExerciseId) {
                    WorkoutEntry(entry, model, active) { model.openExercise(entry.exercise.sessionExerciseId) }
                }
            }
            item {
                if (active) OutlinedTextField(value = notes, onValueChange = { model.changeNotes(session.sessionId, it) }, enabled = !busy,
                    modifier = Modifier.fillMaxWidth(), label = { Text("Session notes") })
                else if (session.notes.isNotBlank()) Text(session.notes)
            }
        }
        Column(Modifier.padding(horizontal = 12.dp, vertical = 4.dp)) {
            if (active) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = { finish = "one" }, enabled = !busy, modifier = Modifier.weight(1f)) {
                    Text(if (other == null) "Finish workout" else "Finish for ${session.personName}")
                }
                if (other != null) OutlinedButton(onClick = { finish = "both" }, enabled = !busy, modifier = Modifier.weight(1f)) { Text("Finish both") }
            }
            if (canDiscard) SessionActions(session, notes, busy, model::cancelSession, model::discardSession)
        }
    }
    if (finish != null) {
        val both = finish == "both"
        val partnerDetails = if (both && other != null) {
            val observed by remember(other.sessionId, model) { model.observeSession(other.sessionId) }.collectAsStateWithLifecycle(initialValue = null)
            observed?.takeIf { it.session.sessionId == other.sessionId && it.session.status == SessionEntity.ACTIVE }
        } else null
        AlertDialog(onDismissRequest = { finish = null }, title = { Text(if (both) "Finish both workouts?" else "Finish ${session.personName}’s workout?") },
            text = { Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                for (visit in listOfNotNull(details, partnerDetails)) {
                    Text("${visit.session.personName} · ${visit.session.workoutName}", style = MaterialTheme.typography.titleMedium)
                    val done = visit.exercises.count { it.status == COMPLETED }
                    val skipped = visit.exercises.count { it.status == SKIPPED }
                    Text("$done complete · $skipped skipped · ${visit.exercises.size - done - skipped} unfinished")
                }
                Text("Saved sets and notes will appear in each participant’s history.")
            } }, confirmButton = { TextButton(enabled = !busy && (!both || partnerDetails != null), onClick = {
                finish = null
                if (both && partnerDetails != null) model.finishTogether(listOf(session.sessionId, partnerDetails.session.sessionId))
                else if (!both) model.finishSession(session.sessionId, notes)
            }) { Text(if (both) "Finish both workouts" else "Finish workout") } },
            dismissButton = { TextButton(onClick = { finish = null }) { Text("Keep training") } })
    }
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
