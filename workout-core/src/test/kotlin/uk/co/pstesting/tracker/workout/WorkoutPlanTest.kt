package uk.co.pstesting.tracker.workout

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class WorkoutPlanTest {
    private fun row(name: String = "Example A") = WorkoutAssignment("plan_a", personId(name), name, "workout_a", "Example workout", 1, "A",
        "exercise_a", "Example exercise", 0.0, "Bodyweight", "Bodyweight", null, "Per side", 3, 12, 1.0, "Manual", true, "")
    @Test fun `participant identity normalises whitespace and case without depending on the Google account`() {
        assertEquals("example_a", personId("  Example A  "))
        assertEquals(personId("Example A"), personId("EXAMPLE   A"))
    }
    @Test fun `ambiguous participant names cannot silently combine histories`() {
        assertFailsWith<IllegalArgumentException> { validateCatalogue(listOf(row(), row("EXAMPLE A").copy(planId = "plan_b"))) }
    }
    @Test fun `one workout identity cannot have two names for the same person`() {
        assertFailsWith<IllegalArgumentException> { validateCatalogue(listOf(row(), row().copy(planId = "plan_b", workoutName = "Different workout"))) }
    }
    @Test fun `new workouts can share an exercise without sharing assignment identity`() {
        validateCatalogue(listOf(row(), row().copy(planId = "plan_b", workoutId = "workout_b", workoutName = "Another workout")))
    }
}
