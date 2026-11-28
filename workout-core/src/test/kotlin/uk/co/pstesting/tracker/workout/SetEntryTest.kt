package uk.co.pstesting.tracker.workout

import org.junit.Test
import kotlin.test.*

class SetEntryTest {
    @Test fun `blank fields and explicit zero are different`() {
        assertEquals(SetInput(null, null), parseSetInput("", "", "", false, false))
        assertEquals(SetInput(0.0, 0), parseSetInput("0", "0", "", true, false))
    }
    @Test fun `fractional load uses decimal point or comma`() {
        assertEquals(1.25, parseSetInput(" 1.25 ", "12", "note", true, false).weightKg)
        assertEquals(1.25, parseSetInput("1,25", "12", "", true, false).weightKg)
    }
    @Test fun `missing load or reps may be unfinished but never completed`() {
        assertEquals(SetInput(null, 8), parseSetInput("", "8", "", false, false))
        assertFailsWith<IllegalArgumentException> { parseSetInput("", "8", "", true, false) }
        assertFailsWith<IllegalArgumentException> { parseSetInput("5", "", "", true, false) }
    }
    @Test fun `invalid loads and non integral repetitions are rejected`() {
        listOf("-1", "NaN", "Infinity", "1e4", "1.2.3", "9".repeat(400)).forEach { weight ->
            assertFailsWith<IllegalArgumentException> { parseSetInput(weight, "8", "", false, false) }
        }
        listOf("-1", "8.5", "many", "999999999999999").forEach { reps ->
            assertFailsWith<IllegalArgumentException> { parseSetInput("5", reps, "", false, false) }
        }
    }
    @Test fun `bodyweight has zero external load and never defaults a missing load`() {
        assertEquals(SetInput(0.0, 8), parseSetInput("0", "8", "", true, true))
        assertEquals(null, parseSetInput("", "8", "", false, true).weightKg)
        assertFailsWith<IllegalArgumentException> { parseSetInput("1", "8", "", true, true) }
    }
}
