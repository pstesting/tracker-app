package uk.co.pstesting.tracker.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import uk.co.pstesting.tracker.SetDraft
import uk.co.pstesting.tracker.data.*
import uk.co.pstesting.tracker.workout.*
import java.math.BigDecimal

@Composable
fun ExerciseScreen(details: SessionWithExercises, exerciseId: String, busy: Boolean, message: String,
    partners: List<SessionEntity>, onSwitch: (String) -> Unit, onBack: () -> Unit,
    draftFor: (String, Int, String, SetResultEntity?, Double) -> SetDraft,
    onChange: (String, Int, String, SetDraft, Boolean) -> Unit,
    onSave: (String, Int, String, SetDraft, Boolean) -> Unit,
    onSkip: (String, Boolean) -> Unit, onNotes: (String, String) -> Unit) {
    val exercise = details.exercises.find { it.sessionExerciseId == exerciseId }
    if (exercise == null) { TextButton(onClick = onBack) { Text("Back to exercises") }; return }
    val session = details.session
    val plan = exercise.plan
    val results = details.sets.filter { it.sessionExerciseId == exerciseId }
    val active = session.status == SessionEntity.ACTIVE
    val editable = active && exercise.status != SKIPPED
    var confirmSkip by rememberSaveable(exerciseId) { mutableStateOf(false) }
    var notes by rememberSaveable(exerciseId, exercise.notes) { mutableStateOf(exercise.notes) }
    BackHandler(enabled = !busy, onBack = onBack)
    Column(Modifier.fillMaxSize()) {
        TrainingParticipants(session, partners, busy, onSwitch)
        if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
        if (message.isNotBlank()) Text(message, modifier = Modifier.padding(horizontal = 24.dp))
        LazyColumn(contentPadding = PaddingValues(24.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            item {
                TextButton(onClick = onBack, enabled = !busy) { Text("Back to exercises") }
                Text(session.personName, style = MaterialTheme.typography.titleLarge)
                Text(plan.exerciseName, style = MaterialTheme.typography.headlineLarge)
                if (plan.pair.isNotBlank()) Text("Pair ${plan.pair} · Planned position ${plan.plannedOrder}")
                Text("${plan.workingSets} working sets · Target ${plan.targetReps} reps" + if (plan.repetitionMode == "Per side") " on each side" else "")
                Text("Starting load: ${load(plan)}")
                Text(when (plan.weightBasis) {
                    "Bodyweight" -> "Record 0 kg external load for bodyweight."
                    "Combined" -> if (plan.equipment == "Barbell") "Enter total kg, including the bar." else "Enter the combined external load in kg."
                    else -> "Enter kg per implement, not the combined load."
                })
                if (plan.notes.isNotBlank()) Text(plan.notes)
                Text(exercise.status + if (exercise.actualOrder > 0) " · Recorded order ${exercise.actualOrder}" else "")
                if (editable) Text("Valid edits save as unfinished. Tap Save set to confirm a completed set. Clear a field to keep it blank; zero is an explicit result.", style = MaterialTheme.typography.bodySmall)
            }
            items((1..plan.workingSets).toList(), key = { it }) { number ->
                Card(Modifier.fillMaxWidth()) { Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text("Set $number", style = MaterialTheme.typography.titleLarge)
                    plan.sides().forEach { side ->
                        val result = results.find { it.setNumber == number && it.side == side }
                        if (editable) {
                            val draft = draftFor(exerciseId, number, side, result, plan.startingWeightKg)
                            SetEntryRow(number, side, draft, result?.status, busy, bodyweight = plan.weightBasis == "Bodyweight",
                                onChange = { onChange(exerciseId, number, side, it, plan.weightBasis == "Bodyweight") },
                                onSave = { onSave(exerciseId, number, side, draft, plan.weightBasis == "Bodyweight") })
                        } else {
                            Text(side, style = MaterialTheme.typography.titleMedium)
                            Text(if (result == null) "Not recorded" else "${result.weightKg?.let { BigDecimal.valueOf(it).stripTrailingZeros().toPlainString() } ?: "Blank"} kg · ${result.reps?.toString() ?: "Blank"} reps · ${result.status}")
                            if (!result?.notes.isNullOrBlank()) Text(requireNotNull(result).notes)
                        }
                    }
                } }
            }
            item {
                if (active) {
                    OutlinedTextField(value = notes, onValueChange = { notes = it }, enabled = !busy, label = { Text("Exercise notes") }, modifier = Modifier.fillMaxWidth())
                    TextButton(onClick = { onNotes(exerciseId, notes) }, enabled = !busy) { Text("Save exercise notes") }
                    OutlinedButton(onClick = { if (exercise.status == SKIPPED) onSkip(exerciseId, false) else confirmSkip = true }, enabled = !busy) {
                        Text(if (exercise.status == SKIPPED) "Undo skip" else "Skip exercise")
                    }
                } else if (exercise.notes.isNotBlank()) Text("Exercise notes: ${exercise.notes}")
            }
        }
    }
    if (confirmSkip) AlertDialog(onDismissRequest = { confirmSkip = false }, title = { Text("Skip this exercise?") },
        text = { Text("Saved sets are kept. This exercise will be marked skipped; you can undo this while the session is active. Invalid unsaved field edits will be discarded.") },
        confirmButton = { TextButton(onClick = { confirmSkip = false; onSkip(exerciseId, true) }) { Text("Skip exercise") } },
        dismissButton = { TextButton(onClick = { confirmSkip = false }) { Text("Keep training") } })
}

@Composable
internal fun SetEntryRow(number: Int, side: String, draft: SetDraft, status: String?, busy: Boolean, bodyweight: Boolean = false,
    onChange: (SetDraft) -> Unit, onSave: () -> Unit) {
    val error = try { parseSetInput(draft.weight, draft.reps, draft.notes, false, bodyweight); null }
        catch (invalid: IllegalArgumentException) { invalid.message }
    val canConfirm = error == null && draft.weight.isNotBlank() && draft.reps.isNotBlank()
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(side, style = MaterialTheme.typography.titleMedium)
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            OutlinedTextField(value = draft.weight, onValueChange = { onChange(draft.copy(weight = it)) }, enabled = !busy,
                singleLine = true, label = { Text("Weight (kg) · $side · $number") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), modifier = Modifier.weight(1f))
            OutlinedTextField(value = draft.reps, onValueChange = { onChange(draft.copy(reps = it)) }, enabled = !busy,
                singleLine = true, label = { Text("Reps · $side · $number") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), modifier = Modifier.weight(1f))
        }
        OutlinedTextField(value = draft.notes, onValueChange = { onChange(draft.copy(notes = it)) }, enabled = !busy,
            label = { Text("Set notes · $side · $number") }, modifier = Modifier.fillMaxWidth())
        Text(status ?: "Not recorded", style = MaterialTheme.typography.bodySmall)
        if (error != null) Text(error, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
        else if (!canConfirm) Text("Enter both weight and reps to confirm. Blank fields remain unfinished.", style = MaterialTheme.typography.bodySmall)
        Button(onClick = onSave, enabled = !busy && canConfirm) { Text("Save set $number · $side") }
    }
}
