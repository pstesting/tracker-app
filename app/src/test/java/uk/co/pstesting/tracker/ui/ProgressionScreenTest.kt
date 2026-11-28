package uk.co.pstesting.tracker.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import uk.co.pstesting.tracker.SetDraft
import uk.co.pstesting.tracker.data.SessionExerciseEntity
import uk.co.pstesting.tracker.data.examplePlan
import kotlin.test.*

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class ProgressionScreenTest {
    @get:Rule val compose = createComposeRule()
    private val exercise = SessionExerciseEntity("example_exercise", "example_session", 0, suggestedWeightKg = 10.25,
        suggestionSourceSessionId = "source", suggestionSourceStartedAt = 100L, suggestionReason = "Previous 3 × 12+; increased by 0.25 kg.",
        previousResults = "Set 1 Left: 10 kg × 12 reps · Completed · Working", nextIncreaseKg = 0.25, plan = examplePlan())

    @Test fun `fractional adjustment and reset use current load without changing reps or notes`() {
        var draft by mutableStateOf(SetDraft("0.25", "8", "Keep this note"))
        compose.setContent { MaterialTheme { Column(Modifier.verticalScroll(rememberScrollState())) {
            SetEntryRow(1, "Left", draft, null, false, suggestedWeight = 10.25, increaseKg = 0.25, onChange = { draft = it }, onSave = {})
        } } }
        compose.onNodeWithText("-1 kg").assertIsNotEnabled()
        compose.onNodeWithText("+0.25 kg").performScrollTo().performClick()
        compose.runOnIdle { assertEquals("0.5", draft.weight) }
        compose.onNodeWithText("+5 kg").performScrollTo().performClick()
        compose.runOnIdle { assertEquals("5.5", draft.weight) }
        compose.onNodeWithText("-1 kg").performScrollTo().performClick()
        compose.runOnIdle { assertEquals("4.5", draft.weight) }
        compose.onNodeWithText("Use suggestion").performScrollTo().performClick()
        compose.runOnIdle { assertEquals(SetDraft("10.25", "8", "Keep this note"), draft) }
    }
    @Test fun `future increase validates positive fractional input and can revert to plan default`() {
        var saved: Pair<String, String>? = null
        var reset: String? = null
        compose.setContent { MaterialTheme { ProgressionSettings(exercise, false, { id, value -> saved = id to value }, { reset = it }) } }
        compose.onNodeWithText("Future increase (kg)").performTextReplacement("0")
        compose.onNodeWithText("Save future increase").assertIsNotEnabled()
        compose.onNodeWithText("Future increase (kg)").performTextReplacement("0.5")
        compose.onNodeWithText("Save future increase").performClick()
        compose.runOnIdle { assertEquals("example_exercise" to "0.5", saved) }
        compose.onNodeWithText("Use plan default increase").performClick()
        compose.runOnIdle { assertEquals("example_exercise", reset); assertEquals(10.25, exercise.suggestedWeightKg) }
    }
    @Test fun `viewing previous performance keeps the frozen suggestion`() {
        compose.setContent { MaterialTheme { SuggestionCard(exercise) } }
        compose.onNodeWithText("Suggested load: 10.25 kg total").assertIsDisplayed()
        compose.onNodeWithText("Show previous results").performClick()
        compose.onNodeWithText(exercise.previousResults).assertIsDisplayed()
        compose.onNodeWithText("Hide previous results").performClick()
        compose.runOnIdle { assertEquals(10.25, exercise.suggestedWeightKg) }
    }
    @Test fun `bodyweight does not offer a weighted increment`() {
        var draft by mutableStateOf(SetDraft("0", "8", ""))
        compose.setContent { MaterialTheme { Column(Modifier.verticalScroll(rememberScrollState())) {
            SetEntryRow(1, "Together", draft, null, false, bodyweight = true, onChange = { draft = it }, onSave = {})
        } } }
        compose.onNodeWithText("+1 kg").assertIsNotEnabled()
        compose.onNodeWithText("Weight (kg) · Together · 1").performTextReplacement("1")
        compose.onNodeWithText("Bodyweight uses zero external load. Change the exercise definition for weighted work.").assertExists()
        compose.onNodeWithText("Save set 1 · Together").assertIsNotEnabled()
    }
}
