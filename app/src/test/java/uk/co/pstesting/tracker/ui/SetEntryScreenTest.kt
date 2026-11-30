package uk.co.pstesting.tracker.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import uk.co.pstesting.tracker.SetDraft
import uk.co.pstesting.tracker.data.SessionEntity
import kotlin.test.*

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class SetEntryScreenTest {
    @get:Rule val compose = createComposeRule()
    @Test fun `weight and independent rep fields update directly on the workout`() {
        var weight by mutableStateOf("10")
        var left by mutableStateOf("")
        var right by mutableStateOf("")
        compose.setContent { MaterialTheme { androidx.compose.foundation.layout.Column {
            EntryField("kg combined", "Step-up weight", weight, true, androidx.compose.ui.text.input.KeyboardType.Decimal, androidx.compose.ui.Modifier) { weight = it }
            EntryField("Set 1", "Left reps", left, true, androidx.compose.ui.text.input.KeyboardType.Number, androidx.compose.ui.Modifier) { left = it }
            EntryField("Set 1", "Right reps", right, true, androidx.compose.ui.text.input.KeyboardType.Number, androidx.compose.ui.Modifier) { right = it }
        } } }
        compose.onNodeWithContentDescription("Step-up weight").performTextReplacement("10.25")
        compose.onNodeWithContentDescription("Left reps").performTextReplacement("0")
        compose.runOnIdle { assertEquals("10.25", weight); assertEquals("0", left); assertEquals("", right) }
    }
    @Test fun `training switch targets the other session without sharing its identity`() {
        val a = session("session_a", "Example A")
        val b = session("session_b", "Example B")
        var selected: String? = null
        compose.setContent { MaterialTheme { androidx.compose.foundation.layout.Column { TrainingParticipants(a, listOf(a, b), false) { selected = it } } } }
        compose.onNodeWithText("Example B · Active").performClick()
        compose.runOnIdle { assertEquals("session_b", selected) }
        compose.onNodeWithText("Training together · recording for Example A").assertIsDisplayed()
    }
    private fun session(id: String, name: String) = SessionEntity(id, id, name, "example_workbook", "workout", "Example workout", "revision",
        100L, "2026-11-28", "Europe/London", writerDeviceId = "device", operationId = id, trainingGroupId = "pair")
}
