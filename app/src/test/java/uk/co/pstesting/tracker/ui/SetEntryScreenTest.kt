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
    @Test fun `fractional and zero entry reaches save without altering the other side`() {
        var draft by mutableStateOf(SetDraft("10", "", ""))
        var saved: SetDraft? = null
        compose.setContent { MaterialTheme { SetEntryRow(1, "Left", draft, null, false, onChange = { draft = it }, onSave = { saved = draft }) } }
        compose.onNodeWithText("Weight (kg) · Left · 1").performTextReplacement("10.25")
        compose.onNodeWithText("Reps · Left · 1").performTextInput("0")
        compose.onNodeWithText("Save set 1 · Left").performClick()
        compose.runOnIdle { assertEquals(SetDraft("10.25", "0", ""), saved) }
    }
    @Test fun `blank and invalid fields stay unfinished with visible validation`() {
        var draft by mutableStateOf(SetDraft("10", "", ""))
        compose.setContent { MaterialTheme { SetEntryRow(1, "Together", draft, null, false, onChange = { draft = it }, onSave = {}) } }
        compose.onNodeWithText("Save set 1 · Together").assertIsNotEnabled()
        compose.onNodeWithText("Enter both weight and reps to confirm. Blank fields remain unfinished.").assertIsDisplayed()
        compose.onNodeWithText("Reps · Together · 1").performTextInput("8.5")
        compose.onNodeWithText("Reps must be a whole number of zero or more.").assertIsDisplayed()
        compose.onNodeWithText("Save set 1 · Together").assertIsNotEnabled()
        compose.onNodeWithText("Reps · Together · 1").performTextReplacement("8")
        compose.onNodeWithText("Save set 1 · Together").assertIsEnabled()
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
