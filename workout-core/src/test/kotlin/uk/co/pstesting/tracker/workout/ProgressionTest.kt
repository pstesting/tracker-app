package uk.co.pstesting.tracker.workout

import org.junit.Test
import kotlin.test.*

class ProgressionTest {
    private val plan = WorkoutAssignment("plan", "example_a", "Example A", "workout", "Example workout", 1, "A", "exercise", "Example exercise",
        5.0, "Per implement", "Dumbbell", 2, TOGETHER, 3, 12, 1.0, "3 x 12", true, "")
    private fun sets(p: WorkoutAssignment = plan, weight: Double = 10.0, reps: Int = 12) = (1..p.workingSets).flatMap { n ->
        p.sides().map { RecordedSet(n, it, weight, reps, COMPLETED) }
    }
    private fun previous(p: WorkoutAssignment = plan, rows: List<RecordedSet> = sets(p), time: Long = 100L, id: String = "previous") =
        PreviousPerformance(id, time, true, COMPLETED, p, rows)

    @Test fun `no matching history uses the sheet starting load without inventing results`() {
        val result = suggestWeight(plan, emptyList(), 1.0)
        assertEquals(5.0, result.weightKg); assertNull(result.sourceSessionId); assertEquals("", result.previousResults)
    }
    @Test fun `three confirmed working sets add the configured fractional increase once`() {
        val history = listOf(previous(rows = sets(weight = 10.25, reps = 13)))
        val result = suggestWeight(plan, history, 0.5)
        assertEquals(10.75, result.weightKg)
        assertEquals("previous", result.sourceSessionId)
        assertTrue(result.reason.contains("0.5"))
        assertEquals(result, suggestWeight(plan, history, 0.5))
        assertTrue(result.previousResults.contains("10.25 kg × 13"))
    }
    @Test fun `all six unilateral rows must qualify at the same load`() {
        val unilateral = plan.copy(repetitionMode = "Per side")
        assertEquals(11.0, suggestWeight(unilateral, listOf(previous(unilateral)), 1.0).weightKg)
        val missing = sets(unilateral).filterNot { it.number == 3 && it.side == RIGHT }
        assertEquals(10.0, suggestWeight(unilateral, listOf(previous(unilateral, missing)), 1.0).weightKg)
        val weakSide = sets(unilateral).map { if (it.side == RIGHT) it.copy(reps = 11) else it }
        assertEquals(10.0, suggestWeight(unilateral, listOf(previous(unilateral, weakSide)), 1.0).weightKg)
        val mixed = sets(unilateral).map { if (it.side == RIGHT) it.copy(weightKg = 9.0) else it }
        val result = suggestWeight(unilateral, listOf(previous(unilateral, mixed)), 1.0)
        assertEquals(5.0, result.weightKg); assertTrue(result.reason.contains("differed"))
    }
    @Test fun `missing blank unfinished duplicate and low rep sets never qualify`() {
        val incomplete = listOf(sets().dropLast(1), sets().map { if (it.number == 3) it.copy(weightKg = null) else it },
            sets().map { if (it.number == 3) it.copy(reps = null) else it }, sets().map { if (it.number == 3) it.copy(status = DRAFT) else it },
            sets().map { if (it.number == 3) it.copy(reps = 0) else it }, sets() + sets().first())
        incomplete.forEach { assertEquals(10.0, suggestWeight(plan, listOf(previous(rows = it)), 1.0).weightKg) }
    }
    @Test fun `manual progression and bodyweight never auto increase`() {
        assertEquals(10.0, suggestWeight(plan.copy(progression = "Manual"), listOf(previous()), 1.0).weightKg)
        val body = plan.copy(weightBasis = "Bodyweight", equipment = "Bodyweight", equipmentCount = null, startingWeightKg = 0.0, progression = "Manual")
        assertEquals(0.0, suggestWeight(body, listOf(previous(body, sets(body, weight = 0.0))), 1.0).weightKg)
    }
    @Test fun `warms ups neither replace missing work nor affect valid working loads`() {
        val warmups = sets(weight = 3.0).map { it.copy(type = "Warm-up") }
        assertEquals(5.0, suggestWeight(plan, listOf(previous(rows = warmups)), 1.0).weightKg)
        assertEquals(11.0, suggestWeight(plan, listOf(previous(rows = warmups + sets())), 1.0).weightKg)
    }
    @Test fun `latest incomplete attempt cannot fall back to an older qualifying visit`() {
        val old = previous(time = 100, id = "old")
        val latest = previous(rows = sets().dropLast(1), time = 200, id = "latest").copy(exerciseStatus = IN_PROGRESS)
        val result = suggestWeight(plan, listOf(latest, old), 1.0)
        assertEquals(10.0, result.weightKg); assertEquals("latest", result.sourceSessionId)
        assertEquals(5.0, suggestWeight(plan, listOf(old, latest.copy(exerciseStatus = SKIPPED)), 1.0).weightKg)
    }
    @Test fun `different participants IDs and load conventions never share performance`() {
        for (other in listOf(plan.copy(personId = "example_b"), plan.copy(exerciseId = "other"), plan.copy(weightBasis = "Combined"),
            plan.copy(equipment = "Barbell"), plan.copy(equipmentCount = 1), plan.copy(repetitionMode = "Per side"))) {
            assertEquals(5.0, suggestWeight(plan, listOf(previous(other)), 1.0).weightKg)
        }
        assertEquals(5.0, suggestWeight(plan, listOf(previous().copy(sessionCompleted = false)), 1.0).weightKg)
        assertEquals(11.0, suggestWeight(plan.copy(workoutId = "another_workout", exerciseName = "Renamed"), listOf(previous()), 1.0).weightKg)
    }
    @Test fun `changed targets and extra working sets do not trigger three by twelve`() {
        val four = plan.copy(workingSets = 4)
        assertEquals(10.0, suggestWeight(four, listOf(previous(four)), 1.0).weightKg)
        assertEquals(10.0, suggestWeight(plan, listOf(previous(four)), 1.0).weightKg)
        assertEquals(10.0, suggestWeight(plan.copy(targetReps = 10), listOf(previous()), 1.0).weightKg)
        assertEquals(10.0, suggestWeight(plan, listOf(previous().copy(plan = plan.copy(progression = "Manual"))), 1.0).weightKg)
    }
    @Test fun `zero is a genuine result and overflow cannot produce an infinite suggestion`() {
        assertEquals(1.0, suggestWeight(plan, listOf(previous(rows = sets(weight = 0.0))), 1.0).weightKg)
        assertEquals(Double.MAX_VALUE, suggestWeight(plan, listOf(previous(rows = sets(weight = Double.MAX_VALUE))), Double.MAX_VALUE).weightKg)
    }
    @Test fun `manual controls use decimal arithmetic and reject negative blank and invalid weights`() {
        var weight = "0.1"
        repeat(10) { weight = adjustWeight(weight, 0.1) }
        assertEquals("1.1", weight)
        assertEquals("0.25", adjustWeight("1,25", -1.0))
        assertEquals("7.25", adjustWeight("2.25", 5.0))
        listOf("", "-1", "NaN", "bad").forEach { assertFailsWith<IllegalArgumentException> { adjustWeight(it, 1.0) } }
        assertFailsWith<IllegalArgumentException> { adjustWeight("0.5", -1.0) }
    }
    @Test fun `future increase must be finite positive and may be fractional`() {
        assertEquals(0.25, parseIncrease("0,25"))
        listOf("", "0", "-1", "NaN", "Infinity").forEach { assertFailsWith<IllegalArgumentException> { parseIncrease(it) } }
    }
}
