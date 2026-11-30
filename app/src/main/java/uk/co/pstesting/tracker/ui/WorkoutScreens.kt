package uk.co.pstesting.tracker.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.border
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Surface
import uk.co.pstesting.tracker.R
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
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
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
fun WorkoutHomeScreen(home: WorkoutHome, busy: Boolean, onConnect: () -> Unit,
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
        LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            item { Text(if (history) "History" else "Workouts", style = MaterialTheme.typography.headlineLarge) }
            if (home.loading || busy) item { LinearProgressIndicator(Modifier.fillMaxWidth()) }
            if (home.people.isNotEmpty()) item {
                Spacer(Modifier.height(12.dp))
                ParticipantSelector(home.people, person, !busy, { it.name }) { onSelectPerson(it.personId) }
            }
            if (history) {
                val closed = sessions.filter { it.status != SessionEntity.ACTIVE }
                if (!home.loading && closed.isEmpty()) item { Text("No finished or cancelled workouts yet.") }
                items(closed, key = { it.sessionId }) { visit ->
                    SessionCard(visit, if (visit.status == SessionEntity.CANCELLED) "Review cancelled session" else "View session", busy) { onOpenSession(visit.sessionId) }
                }
            } else if (!home.loading && home.catalogue == null && active.isEmpty()) item {
                Surface(Modifier.fillMaxWidth(), color = TrackerColours.card, shape = RoundedCornerShape(10.dp),
                    border = BorderStroke(1.dp, TrackerColours.line)) { Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Set up your workouts", style = MaterialTheme.typography.titleLarge)
                    Text("Choose your spreadsheet and refresh the workout plan to use it offline.")
                    WorkoutButton("Set up Google Sheets", onConnect, Modifier.fillMaxWidth(), primary = true)
                } }
            } else if (active.isNotEmpty()) {
                item { Text("In progress", style = MaterialTheme.typography.titleLarge) }
                items(active, key = { it.sessionId }) { visit ->
                    Surface(Modifier.fillMaxWidth(), color = TrackerColours.selected, shape = RoundedCornerShape(10.dp)) {
                        Column(Modifier.padding(14.dp)) {
                            Text(visit.workoutName, style = MaterialTheme.typography.titleMedium)
                            Text("Started ${stamp(visit.startedAt)}", color = TrackerColours.muted, style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
            } else if (person != null) {
                item { Text("Choose a workout", modifier = Modifier.padding(top = 10.dp), style = MaterialTheme.typography.titleLarge) }
                if (workouts.isEmpty()) item { Text("No active workouts for ${person.name}. Refresh the plan in Settings after updating Sheets.") }
                items(workouts.entries.toList(), key = { it.key }) { (id, plans) ->
                    val chosen = selected == id
                    Surface(modifier = Modifier.fillMaxWidth().selectable(chosen, enabled = !busy,
                        role = androidx.compose.ui.semantics.Role.RadioButton, onClick = { preferred = id }),
                        shape = RoundedCornerShape(10.dp), color = if (chosen) TrackerColours.selected else TrackerColours.card,
                        contentColor = TrackerColours.ink,
                        border = BorderStroke(1.dp, if (chosen) TrackerColours.selectedBorder else TrackerColours.line)) {
                        Row(Modifier.heightIn(min = 69.dp).padding(horizontal = 14.dp, vertical = 10.dp),
                            verticalAlignment = androidx.compose.ui.Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            Box(Modifier.size(20.dp).border(2.dp, if (chosen) TrackerColours.accent else TrackerColours.muted, CircleShape),
                                contentAlignment = androidx.compose.ui.Alignment.Center) {
                                if (chosen) Spacer(Modifier.size(8.dp).background(TrackerColours.accent, CircleShape))
                            }
                            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text(plans.first().workoutName, style = MaterialTheme.typography.titleMedium)
                                val pairs = plans.map { it.pair }.filter { it.isNotBlank() }.distinct().size
                                Text("${plans.size} exercises" + if (pairs > 0) " · $pairs pairs" else "",
                                    color = TrackerColours.muted, style = MaterialTheme.typography.bodySmall)
                            }
                        }
                    }
                }
            }
        }
        if (!history && selected != null && person != null) ActionFooter {
            val visit = active.firstOrNull()
            if (selected in workouts && home.people.count { it.inCurrentPlan } > 1 && visit?.trainingGroupId == null)
                WorkoutButton("Train together", { togetherWorkout = selected }, Modifier.fillMaxWidth(), enabled = !busy, icon = R.drawable.tracker_people)
            WorkoutButton(if (visit != null) "Resume ${person.name}’s workout" else "Start ${person.name}’s workout",
                { if (visit != null) onOpenSession(visit.sessionId) else onStart(person.personId, selected) },
                Modifier.fillMaxWidth(), enabled = !busy, primary = true)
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
    Surface(onClick = onOpen, enabled = !busy, modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(10.dp), color = TrackerColours.card, border = BorderStroke(1.dp, TrackerColours.line)) {
        Row(Modifier.padding(14.dp), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(session.workoutName, style = MaterialTheme.typography.titleMedium)
                Text("${session.personName} · ${session.status} · ${stamp(session.startedAt)}", style = MaterialTheme.typography.bodySmall, color = TrackerColours.muted)
                Text(session.syncState, style = MaterialTheme.typography.bodySmall, color = TrackerColours.muted)
            }
            TrackerIcon(R.drawable.tracker_next, action, tint = TrackerColours.muted)
        }
    }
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
        if (active || canDiscard) ActionFooter {
            if (active) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                WorkoutButton(if (other == null) "Finish workout" else "Finish for ${session.personName}",
                    { finish = "one" }, Modifier.weight(1f), enabled = !busy, primary = true)
                if (other != null) WorkoutButton("Finish both", { finish = "both" }, Modifier.weight(1f), enabled = !busy)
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
        Column(Modifier.padding(horizontal = 16.dp, vertical = 4.dp)) {
            Text("Training together · recording for ${session.personName}", color = TrackerColours.muted, style = MaterialTheme.typography.bodySmall)
            ParticipantSelector(partners, partners.find { it.sessionId == session.sessionId }, !busy, { "${it.personName} · ${it.status}" }) { onSwitch(it.sessionId) }
        }
    }
}
