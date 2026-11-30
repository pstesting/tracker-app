package uk.co.pstesting.tracker.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.junit4.StateRestorationTester
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import uk.co.pstesting.tracker.WorkoutHome
import uk.co.pstesting.tracker.data.PersonEntity
import uk.co.pstesting.tracker.data.SessionEntity
import kotlin.test.*

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class SessionActionsTest {
    @get:Rule val compose = createComposeRule()
    private fun session(id: String = "example_session", status: String = SessionEntity.ACTIVE) = SessionEntity(id, "example_a", "Example A",
        "example_workbook", "example_workout", "Example workout", "revision", 100L, "2026-11-29", "Europe/London",
        status = status, writerDeviceId = "example_device", operationId = id, trainingGroupId = "example_pair")

    @Test fun `cancel confirmation keeps the session until explicitly confirmed with current notes`() {
        val selected = session(); var cancelled: Pair<String, String>? = null
        compose.setContent { MaterialTheme { SessionActions(selected, "Current notes", false, { id, notes -> cancelled = id to notes }, {}) } }
        compose.onNodeWithText("Cancel workout").performClick()
        compose.onNodeWithText("Example A · Example workout").assertIsDisplayed()
        compose.onNodeWithText("Only Example A's session is affected. The other participant's session is kept.").assertIsDisplayed()
        compose.runOnIdle { assertNull(cancelled) }
        compose.onNodeWithText("Keep session").performClick()
        compose.runOnIdle { assertNull(cancelled) }
        compose.onNodeWithText("Cancel workout").performClick()
        compose.onNodeWithText("Confirm cancellation").performClick()
        compose.runOnIdle { assertEquals("example_session" to "Current notes", cancelled) }
    }
    @Test fun `discard requires confirmation for both completed and cancelled sessions`() {
        var selected by mutableStateOf(session("finished", SessionEntity.COMPLETED))
        val discarded = mutableListOf<String>()
        compose.setContent { MaterialTheme { SessionActions(selected, "", false, { _, _ -> }, { discarded.add(it) }) } }
        compose.onNodeWithText("Cancel workout").assertDoesNotExist()
        compose.onNodeWithText("Discard workout").performClick()
        compose.runOnIdle { assertTrue(discarded.isEmpty()) }
        compose.onNodeWithText("Permanently discard").performClick()
        compose.runOnIdle { selected = session("cancelled", SessionEntity.CANCELLED) }
        compose.onNodeWithText("Cancel workout").assertDoesNotExist()
        compose.onNodeWithText("Discard workout").performClick()
        compose.onNodeWithText("Permanently discard").performClick()
        compose.runOnIdle { assertEquals(listOf("finished", "cancelled"), discarded) }
    }
    @Test fun `dialog restoration cannot implicitly confirm a discard`() {
        var discarded: String? = null
        val restoration = StateRestorationTester(compose)
        restoration.setContent { MaterialTheme { SessionActions(session(), "", false, { _, _ -> }, { discarded = it }) } }
        compose.onNodeWithText("Discard workout").performClick()
        restoration.emulateSavedInstanceStateRestore()
        compose.onNodeWithText("Discard this session?").assertIsDisplayed()
        compose.runOnIdle { assertNull(discarded) }
        compose.onNodeWithText("Keep session").performClick()
        compose.runOnIdle { assertNull(discarded) }
    }
    @Test fun `busy actions are disabled and shared sessions have no local removal controls`() {
        var selected by mutableStateOf(session())
        compose.setContent { MaterialTheme { SessionActions(selected, "", true, { _, _ -> }, {}) } }
        compose.onNodeWithText("Cancel workout").assertIsNotEnabled()
        compose.onNodeWithText("Discard workout").assertIsNotEnabled()
        compose.runOnIdle { selected = selected.copy(syncState = "Synced") }
        compose.onNodeWithText("Cancel workout").assertDoesNotExist()
        compose.onNodeWithText("Discard workout").assertDoesNotExist()
    }
    @Test fun `cancelled session history opens review without a resume action`() {
        var opened: String? = null
        val cancelled = session(status = SessionEntity.CANCELLED)
        val home = WorkoutHome(people = listOf(PersonEntity("example_a", "Example A", true)), sessions = listOf(cancelled), selectedPersonId = "example_a", loading = false)
        compose.setContent { MaterialTheme { WorkoutHomeScreen(home, false, {}, {}, { _, _ -> }, { opened = it }, { _, _, _, _ -> }, history = true) } }
        compose.onNode(hasScrollToIndexAction()).performScrollToNode(hasContentDescription("Review cancelled session"))
        compose.onNodeWithContentDescription("Review cancelled session").performClick()
        compose.runOnIdle { assertEquals("example_session", opened) }
        compose.onNodeWithText("Resume session").assertDoesNotExist()
    }
}
