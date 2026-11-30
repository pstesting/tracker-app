package uk.co.pstesting.tracker.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import uk.co.pstesting.tracker.R
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import uk.co.pstesting.tracker.WorkoutViewModel
import uk.co.pstesting.tracker.data.ExerciseWithSets
import uk.co.pstesting.tracker.workout.*

@Composable
internal fun WorkoutEntry(entry: ExerciseWithSets, model: WorkoutViewModel, active: Boolean, onOptions: () -> Unit) {
    val exercise = entry.exercise
    val plan = exercise.plan
    val id = exercise.sessionExerciseId
    val rows = entry.sets.filter { it.setType == WORKING }
    val slots = rows.associateBy { it.setNumber to it.side }
    val sides = plan.sides()
    val finished = (1..plan.workingSets).count { n -> sides.all { slots[n to it]?.status == COMPLETED } }
    val weight = model.workingWeight(exercise, rows)
    val bodyweight = plan.weightBasis == "Bodyweight"
    val enabled = active && !model.busy && exercise.status != SKIPPED
    val weightLabel = when {
        bodyweight -> "Bodyweight"
        plan.weightBasis != "Combined" -> if (plan.equipment.equals("Dumbbell", true)) "kg per hand" else "kg per implement"
        plan.equipment == "Barbell" -> "kg incl. bar"
        else -> "kg combined"
    }
    Surface(Modifier.fillMaxWidth(), shape = RoundedCornerShape(12.dp), color = TrackerColours.entryCard,
        border = BorderStroke(1.dp, TrackerColours.line)) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(plan.exerciseName, style = MaterialTheme.typography.titleMedium)
                    val progress = if (exercise.status == SKIPPED) "Skipped" else "$finished of ${plan.workingSets} sets"
                    Text("$progress · Target ${plan.targetReps} reps", style = MaterialTheme.typography.bodySmall,
                        color = if (exercise.status == COMPLETED) TrackerColours.mint else TrackerColours.muted)
                }
                IconButton(onClick = onOptions, enabled = !model.busy) { TrackerIcon(R.drawable.tracker_more, "Details for ${plan.exerciseName}", tint = TrackerColours.muted) }
            }
            if (!active) {
                rows.sortedWith(compareBy({ it.setNumber }, { it.side })).forEach { row ->
                    val side = if (sides.size > 1) " · ${row.side}" else ""
                    Text("Set ${row.setNumber}$side · ${row.weightKg?.let(::kgText) ?: "—"} kg × ${row.reps ?: "—"} · ${row.status}")
                }
                if (rows.isEmpty()) Text("No sets recorded", style = MaterialTheme.typography.bodySmall)
            } else {
                // Wider plans wrap in groups of three so each field remains usable on a phone.
                for (side in sides) {
                    if (sides.size > 1) Text("$side reps", style = MaterialTheme.typography.labelMedium)
                    for (numbers in (1..plan.workingSets).chunked(3)) {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            if (side == sides.first() && numbers.first() == 1) {
                                EntryField(weightLabel, "${plan.exerciseName}, $weightLabel", weight, enabled && !bodyweight,
                                    KeyboardType.Decimal, Modifier.weight(1.35f)) { model.changeWeight(id, it, bodyweight) }
                            } else Spacer(Modifier.weight(1.35f))
                            numbers.forEach { n ->
                                val result = slots[n to side]
                                val draft = model.setDraft(id, n, side, result, exercise.suggestedWeightKg ?: plan.startingWeightKg)
                                EntryField("Set $n", "${plan.exerciseName}, set $n, $side reps", draft.reps, enabled,
                                    KeyboardType.Number, Modifier.weight(1f)) { reps ->
                                    model.changeSet(id, n, side, draft.copy(weight = weight, reps = reps), bodyweight, true)
                                }
                            }
                            repeat(3 - numbers.size) { Spacer(Modifier.weight(1f)) }
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun EntryField(label: String, description: String, value: String, enabled: Boolean, keyboard: KeyboardType,
    modifier: Modifier, onChange: (String) -> Unit) {
    Column(modifier) {
        Text(label, color = TrackerColours.muted, style = MaterialTheme.typography.labelSmall)
        androidx.compose.foundation.text.BasicTextField(value, onChange,
            modifier = Modifier.fillMaxWidth().semantics { contentDescription = description },
            enabled = enabled, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = keyboard, imeAction = androidx.compose.ui.text.input.ImeAction.Next),
            textStyle = MaterialTheme.typography.titleMedium.copy(fontSize = 21.sp, fontWeight = FontWeight.SemiBold,
                color = if (keyboard == KeyboardType.Decimal) TrackerColours.accent else TrackerColours.ink,
                textAlign = androidx.compose.ui.text.style.TextAlign.Center),
            cursorBrush = androidx.compose.ui.graphics.SolidColor(MaterialTheme.colorScheme.primary),
            decorationBox = { inner ->
                Surface(shape = androidx.compose.foundation.shape.RoundedCornerShape(8.dp),
                    border = androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                    color = TrackerColours.field) {
                    Box(Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(3.dp), contentAlignment = androidx.compose.ui.Alignment.Center) {
                        if (value.isEmpty()) Text("—", color = MaterialTheme.colorScheme.onSurfaceVariant)
                        inner()
                    }
                }
            })
    }
}
