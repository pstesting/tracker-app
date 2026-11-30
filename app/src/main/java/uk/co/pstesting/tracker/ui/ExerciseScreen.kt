package uk.co.pstesting.tracker.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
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
    model: uk.co.pstesting.tracker.WorkoutViewModel) {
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

            }
            item { SuggestionCard(exercise) }
            if (active) item { ProgressionSettings(exercise, busy, model::setNextIncrease, model::resetNextIncrease) }
            if (editable && plan.weightBasis != "Bodyweight") item {
                val kg = model.workingWeight(exercise, results)
                WeightAdjustments(kg, exercise.suggestedWeightKg ?: plan.startingWeightKg, exercise.nextIncreaseKg ?: plan.defaultIncreaseKg, busy) {
                    model.changeWeight(exerciseId, it, false)
                }
            }
            items((1..plan.workingSets).toList(), key = { it }) { number ->
                Card(Modifier.fillMaxWidth()) { Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text("Set $number", style = MaterialTheme.typography.titleLarge)
                    plan.sides().forEach { side ->
                        val result = results.find { it.setNumber == number && it.side == side }
                        Text(side, style = MaterialTheme.typography.titleMedium)
                        Text(if (result == null) "Not recorded" else "${result.weightKg?.let(::kgText) ?: "—"} kg × ${result.reps ?: "—"} reps · ${result.status}")
                        if (editable) {
                            val draft = model.setDraft(exerciseId, number, side, result, exercise.suggestedWeightKg ?: plan.startingWeightKg)
                            var setNote by rememberSaveable(exerciseId, number, side, draft.notes) { mutableStateOf(draft.notes) }
                            OutlinedTextField(value = setNote, onValueChange = { setNote = it }, enabled = !busy,
                                modifier = Modifier.fillMaxWidth(), label = { Text("Set notes") })
                            if (setNote != draft.notes) TextButton(onClick = {
                                model.changeSet(exerciseId, number, side, draft.copy(notes = setNote, weight = model.workingWeight(exercise, results)), plan.weightBasis == "Bodyweight",
                                    autoComplete = result?.status == COMPLETED || (result?.reps?.toString().orEmpty() != draft.reps))
                            }, enabled = !busy) { Text("Save set notes") }
                        } else if (!result?.notes.isNullOrBlank()) Text(requireNotNull(result).notes)
                    }
                } }
            }
            item {
                if (active) {
                    OutlinedTextField(value = notes, onValueChange = { notes = it }, enabled = !busy, label = { Text("Exercise notes") }, modifier = Modifier.fillMaxWidth())
                    TextButton(onClick = { model.saveExerciseNotes(exerciseId, notes) }, enabled = !busy) { Text("Save exercise notes") }
                    OutlinedButton(onClick = { if (exercise.status == SKIPPED) model.setSkipped(exerciseId, false) else confirmSkip = true }, enabled = !busy) {
                        Text(if (exercise.status == SKIPPED) "Undo skip" else "Skip exercise")
                    }
                } else if (exercise.notes.isNotBlank()) Text("Exercise notes: ${exercise.notes}")
            }
        }
    }
    if (confirmSkip) AlertDialog(onDismissRequest = { confirmSkip = false }, title = { Text("Skip this exercise?") },
        text = { Text("Saved sets are kept. This exercise will be marked skipped; you can undo this while the session is active. Invalid unsaved field edits will be discarded.") },
        confirmButton = { TextButton(onClick = { confirmSkip = false; model.setSkipped(exerciseId, true) }) { Text("Skip exercise") } },
        dismissButton = { TextButton(onClick = { confirmSkip = false }) { Text("Keep training") } })
}

@Composable
internal fun WeightAdjustments(weight: String, suggested: Double, increase: Double, busy: Boolean, onChange: (String) -> Unit) {
    Column {
        Text("Working weight · ${weight.ifBlank { "—" }} kg", style = MaterialTheme.typography.titleMedium)
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            for (delta in (listOf(-1.0, 1.0, 2.0, 5.0, increase)).distinct()) {
                val adjusted = runCatching { adjustWeight(weight, delta) }.getOrNull()
                OutlinedButton(enabled = !busy && adjusted != null, onClick = { adjusted?.let(onChange) }) {
                    Text("${if (delta > 0) "+" else ""}${kgText(delta)} kg")
                }
            }
        }
        TextButton(onClick = { onChange(kgText(suggested)) }, enabled = !busy) { Text("Use suggestion") }
    }
}

@Composable
internal fun SuggestionCard(exercise: SessionExerciseEntity) {
    var showPrevious by rememberSaveable(exercise.sessionExerciseId) { mutableStateOf(false) }
    Card(Modifier.fillMaxWidth()) { Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Suggested load: ${load(exercise.plan.copy(startingWeightKg = exercise.suggestedWeightKg ?: exercise.plan.startingWeightKg))}", style = MaterialTheme.typography.titleMedium)
        Text(exercise.suggestionReason.ifBlank { "Using the saved starting load for this session." })
        exercise.suggestionSourceStartedAt?.let { Text("Previous session: ${stamp(it)}", style = MaterialTheme.typography.bodySmall) }
        if (exercise.previousResults.isNotBlank()) {
            TextButton(onClick = { showPrevious = !showPrevious }) { Text(if (showPrevious) "Hide previous results" else "Show previous results") }
            if (showPrevious) Text(exercise.previousResults)
        }
    } }
}

@Composable
internal fun ProgressionSettings(exercise: SessionExerciseEntity, busy: Boolean, onIncrease: (String, String) -> Unit, onResetIncrease: (String) -> Unit) {
    if (exercise.plan.progression != "3 x 12" || exercise.plan.weightBasis == "Bodyweight") return
    var increase by rememberSaveable(exercise.sessionExerciseId, exercise.nextIncreaseKg) { mutableStateOf(kgText(exercise.nextIncreaseKg ?: exercise.plan.defaultIncreaseKg)) }
    val error = try { parseIncrease(increase); null } catch (invalid: IllegalArgumentException) { invalid.message }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedTextField(value = increase, onValueChange = { increase = it }, enabled = !busy, singleLine = true,
            label = { Text("Future increase (kg)") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), modifier = Modifier.fillMaxWidth())
        Text("Applies after 3 × 12 in future sessions on this phone. This session's suggestion stays fixed.", style = MaterialTheme.typography.bodySmall)
        if (error != null) Text(error, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
        OutlinedButton(onClick = { onIncrease(exercise.sessionExerciseId, increase) }, enabled = !busy && error == null) { Text("Save future increase") }
        TextButton(onClick = { increase = kgText(exercise.plan.defaultIncreaseKg); onResetIncrease(exercise.sessionExerciseId) }, enabled = !busy) { Text("Use plan default increase") }
    }
}
