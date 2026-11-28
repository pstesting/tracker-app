package uk.co.pstesting.tracker.workout

import java.text.Normalizer
import java.util.Locale

/** Version 1.0 defines participants by their sheet-managed Person name. */
fun personId(name: String): String {
    val id = Normalizer.normalize(name.trim(), Normalizer.Form.NFKC).lowercase(Locale.ROOT)
        .replace(Regex("\\s+"), "_")
    require(id.isNotBlank()) { "A participant name is required." }
    return id
}

data class WorkoutAssignment(
    val planId: String,
    val personId: String,
    val personName: String,
    val workoutId: String,
    val workoutName: String,
    val plannedOrder: Int,
    val pair: String,
    val exerciseId: String,
    val exerciseName: String,
    val startingWeightKg: Double,
    val weightBasis: String,
    val equipment: String,
    val equipmentCount: Int?,
    val repetitionMode: String,
    val workingSets: Int,
    val targetReps: Int,
    val defaultIncreaseKg: Double,
    val progression: String,
    val active: Boolean,
    val notes: String,
)

/** Validate cross-row identities before replacing a previously usable offline cache. */
fun validateCatalogue(rows: List<WorkoutAssignment>) {
    require(rows.isNotEmpty()) { "WorkoutPlan has no exercise rows." }
    require(rows.map { it.planId }.distinct().size == rows.size) { "Plan IDs must be unique." }
    rows.groupBy { it.personId }.forEach { (_, assignments) ->
        require(assignments.map { it.personName }.distinct().size == 1) { "Participant names resolve to the same identity. Use one consistent Person name." }
    }
    rows.groupBy { it.personId to it.workoutId }.forEach { (_, assignments) ->
        require(assignments.map { it.workoutName }.distinct().size == 1) { "A participant's Workout ID has more than one name." }
    }
}
