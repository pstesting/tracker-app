package uk.co.pstesting.tracker.workout

const val TOGETHER = "Together"
const val LEFT = "Left"
const val RIGHT = "Right"
const val WORKING = "Working"
const val DRAFT = "Draft"
const val COMPLETED = "Completed"
const val PLANNED = "Planned"
const val IN_PROGRESS = "In progress"
const val SKIPPED = "Skipped"

fun WorkoutAssignment.sides(): List<String> = if (repetitionMode == "Per side") listOf(LEFT, RIGHT) else listOf(TOGETHER)

data class SetInput(val weightKg: Double?, val reps: Int?, val notes: String = "")

/** Blank, explicit zero and an unfinished set are distinct. Never invent repetitions. */
fun parseSetInput(weight: String, reps: String, notes: String, complete: Boolean, bodyweight: Boolean): SetInput {
    val load = if (weight.isBlank()) null else {
        require(Regex("[0-9]+([.,][0-9]+)?").matches(weight.trim())) { "Enter a non-negative weight in kg, using a decimal point or comma." }
        weight.trim().replace(',', '.').toDoubleOrNull()?.takeIf { it.isFinite() }
            ?: throw IllegalArgumentException("Enter a finite weight in kg.")
    }
    val count = if (reps.isBlank()) null else reps.trim().toIntOrNull()?.takeIf { it >= 0 }
        ?: throw IllegalArgumentException("Reps must be a whole number of zero or more.")
    require(!bodyweight || load == null || load == 0.0) { "Bodyweight uses zero external load. Change the exercise definition for weighted work." }
    require(!complete || (load != null && count != null)) { "Enter both weight and reps, or save the set as unfinished." }
    return SetInput(load, count, notes)
}

fun validateSetInput(plan: WorkoutAssignment, number: Int, side: String, input: SetInput, complete: Boolean) {
    require(number in 1..plan.workingSets) { "Choose a working set from this session's exercise plan." }
    require(side in plan.sides()) { "This side does not match the exercise's repetition mode." }
    require(input.weightKg == null || (input.weightKg.isFinite() && input.weightKg >= 0)) { "Weight must be finite and zero or more." }
    require(input.reps == null || input.reps >= 0) { "Reps must be zero or more." }
    require(plan.weightBasis != "Bodyweight" || input.weightKg == null || input.weightKg == 0.0) { "Bodyweight uses zero external load." }
    require(!complete || (input.weightKg != null && input.reps != null)) { "Enter both weight and reps, or save the set as unfinished." }
}
