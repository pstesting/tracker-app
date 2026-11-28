package uk.co.pstesting.tracker.workout

import java.math.BigDecimal

data class RecordedSet(val number: Int, val side: String, val weightKg: Double?, val reps: Int?, val status: String, val type: String = WORKING)
data class PreviousPerformance(val sessionId: String, val startedAt: Long, val sessionCompleted: Boolean,
    val exerciseStatus: String, val plan: WorkoutAssignment, val sets: List<RecordedSet>, val completedAt: Long? = null, val actualOrder: Int = 0)
data class WeightSuggestion(val weightKg: Double, val sourceSessionId: String?, val sourceStartedAt: Long?, val reason: String, val previousResults: String, val appliedIncreaseKg: Double = 0.0)

fun WorkoutAssignment.loadConvention() = listOf(weightBasis, equipment, equipmentCount?.toString().orEmpty(), repetitionMode).joinToString("|")
fun kgText(value: Double): String = BigDecimal.valueOf(value).stripTrailingZeros().toPlainString()

/** Decimal arithmetic prevents repeated manual adjustments from accumulating binary rounding. */
fun adjustWeight(weight: String, delta: Double): String {
    val input = parseSetInput(weight, "0", "", false, false).weightKg ?: throw IllegalArgumentException("Enter a weight before adjusting it.")
    require(delta.isFinite()) { "Enter a finite weight adjustment." }
    val adjusted = BigDecimal.valueOf(input).add(BigDecimal.valueOf(delta))
    require(adjusted.signum() >= 0 && adjusted.toDouble().isFinite()) { "Weight must remain finite and zero or more." }
    return adjusted.stripTrailingZeros().toPlainString()
}

fun parseIncrease(value: String): Double {
    val increase = parseSetInput(value, "0", "", false, false).weightKg
    require(increase != null && increase > 0) { "The next increase must be greater than zero kg." }
    return increase
}

/** History is actual recorded work, never a previously offered suggestion. */
fun suggestWeight(plan: WorkoutAssignment, history: List<PreviousPerformance>, increaseKg: Double): WeightSuggestion {
    require(plan.startingWeightKg.isFinite() && plan.startingWeightKg >= 0)
    require(increaseKg.isFinite() && increaseKg >= 0)
    val previous = history.filter { it.sessionCompleted && it.plan.personId == plan.personId &&
        it.plan.exerciseId == plan.exerciseId && it.plan.loadConvention() == plan.loadConvention() }
        .maxWithOrNull(compareBy<PreviousPerformance> { it.startedAt }.thenBy { it.completedAt ?: it.startedAt }.thenBy { it.sessionId }.thenBy { it.actualOrder })
    val summary = previous?.let { p ->
        if (p.sets.isEmpty()) "${p.exerciseStatus}: no sets recorded."
        else p.sets.sortedWith(compareBy<RecordedSet> { it.number }.thenBy { it.side }).joinToString("\n") {
            "Set ${it.number} ${it.side}: ${it.weightKg?.let { kg -> if (kg.isFinite()) kgText(kg) else "Invalid" } ?: "Blank"} kg × ${it.reps?.toString() ?: "Blank"} reps · ${it.status} · ${it.type}"
        }
    }.orEmpty()
    fun result(weight: Double, reason: String, appliedIncrease: Double = 0.0) = WeightSuggestion(weight, previous?.sessionId, previous?.startedAt, reason, summary, appliedIncrease)
    if (plan.weightBasis == "Bodyweight") return result(0.0, "Bodyweight: zero external load; progression is manual.")
    if (previous == null) return result(plan.startingWeightKg, "No matching completed session on this phone; using the workout plan's starting load.")
    if (previous.exerciseStatus == SKIPPED) return result(plan.startingWeightKg, "The previous exercise was skipped; choose the load manually from the plan's starting load.")
    val working = previous.sets.filter { it.type == WORKING }
    val recorded = working.filter { it.status == COMPLETED && it.weightKg != null && it.weightKg.isFinite() && it.weightKg >= 0 &&
        it.reps != null && it.reps >= 0 && it.number in 1..previous.plan.workingSets && it.side in previous.plan.sides() }
    val weights = recorded.map { requireNotNull(it.weightKg) }.distinct()
    if (weights.isEmpty()) return result(plan.startingWeightKg, "No confirmed working-set load in the previous session; using the plan's starting load.")
    if (weights.size != 1) return result(plan.startingWeightKg, "Previous working loads differed; choose manually after reviewing those results. Using the plan's starting load.")
    val base = weights.single()
    if (plan.progression != "3 x 12") return result(base, "Manual progression: repeat the previous recorded load or choose another weight.")
    val expected = (1..3).flatMap { n -> plan.sides().map { n to it } }.toSet()
    val qualifies = plan.workingSets == 3 && plan.targetReps == 12 && previous.plan.workingSets == 3 &&
        previous.plan.targetReps == 12 && previous.plan.progression == "3 x 12" && previous.exerciseStatus == COMPLETED &&
        working.size == expected.size && recorded.size == expected.size && recorded.map { it.number to it.side }.toSet() == expected &&
        recorded.all { requireNotNull(it.reps) >= 12 } && increaseKg > 0
    if (!qualifies) return result(base, "Repeat the previous recorded load: three confirmed working sets at 12+ reps at the same load on every required side were not recorded.")
    val increased = BigDecimal.valueOf(base).add(BigDecimal.valueOf(increaseKg)).toDouble()
    if (!increased.isFinite() || increased <= base) return result(base, "The configured increase cannot be represented at this load; choose a weight manually.")
    return result(increased, "Previous 3 × 12+ at ${kgText(base)} kg on every required side; increased by ${kgText(increaseKg)} kg.", increaseKg)
}
