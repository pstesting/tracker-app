package uk.co.pstesting.tracker.ui

import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import java.io.File
import kotlin.test.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import uk.co.pstesting.tracker.WorkoutHome
import uk.co.pstesting.tracker.data.CachedPlanEntity
import uk.co.pstesting.tracker.data.CatalogueEntity
import uk.co.pstesting.tracker.data.CatalogueWithPlans
import uk.co.pstesting.tracker.data.PersonEntity
import uk.co.pstesting.tracker.data.examplePlan

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w384dp-h820dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class WorkoutAppearanceTest {
    @get:Rule val compose = createComposeRule()

    @Test fun workoutPicker() {
        val people = listOf(PersonEntity("a", "Alex", true), PersonEntity("b", "Sam", true))
        val plans = listOf("Lower body", "Upper body").flatMap { workout ->
            (1..6).map { index ->
                val id = "$workout-$index"
                CachedPlanEntity(id, plan = examplePlan("a").copy(planId = id, workoutId = workout,
                    workoutName = workout, pair = "ABC"[(index - 1) / 2].toString()))
            }
        }
        val catalogue = CatalogueWithPlans(CatalogueEntity(workbookId = "sample", revisionId = "1", refreshedAt = 1), plans)
        val home = WorkoutHome(people = people, selectedPersonId = "a", catalogue = catalogue, loading = false)
        lateinit var composeView: View
        compose.setContent {
            val view = LocalView.current
            SideEffect { composeView = view }
            TrackerTheme {
                Surface(Modifier.fillMaxSize()) {
                    Column {
                        TrackerHeader(null, true, {}, {})
                        Box(Modifier.weight(1f)) {
                            WorkoutHomeScreen(home, false, {}, {}, { _, _ -> }, {}, { _, _, _, _ -> })
                        }
                        TrackerNavigation(false) {}
                    }
                }
            }
        }
        // Draw the native view directly. A Robolectric window has no device compositor.
        fun render(): Bitmap = compose.runOnIdle {
            Bitmap.createBitmap(composeView.width, composeView.height, Bitmap.Config.ARGB_8888).also {
                composeView.draw(Canvas(it))
            }
        }
        val screen = render()
        val output = File("build/reports/tests/workout-appearance/workout-picker.png")
        output.parentFile.mkdirs()
        output.outputStream().use { stream -> check(screen.compress(Bitmap.CompressFormat.PNG, 100, stream)) }

        fun fill(label: String, image: Bitmap): Int {
            // Sample inside the control, clear of its text, border and rounded corners.
            val bounds = compose.onNodeWithText(label).fetchSemanticsNode().boundsInRoot
            return image.getPixel((bounds.right - 12).toInt(), bounds.center.y.toInt())
        }
        val left = compose.onNodeWithText("Alex").fetchSemanticsNode().boundsInRoot
        val right = compose.onNodeWithText("Sam").fetchSemanticsNode().boundsInRoot
        assertEquals(left.right, right.left)
        assertEquals(left.width, right.width)
        assertEquals(compose.onNodeWithText("Lower body").fetchSemanticsNode().boundsInRoot.width, left.width + right.width)

        val selected = 0xff282f49.toInt()
        val unselected = 0xff1c212b.toInt()
        assertEquals(selected, fill("Lower body", screen))
        assertEquals(unselected, fill("Upper body", screen))
        assertEquals(0xffaab9ff.toInt(), fill("Alex", screen))
        assertEquals(0xffaab9ff.toInt(), fill("Start Alex’s workout", screen))

        compose.onNodeWithText("Upper body").performClick().assertIsSelected()
        compose.mainClock.advanceTimeBy(1_000)
        val changed = render()
        assertEquals(unselected, fill("Lower body", changed))
        assertEquals(selected, fill("Upper body", changed))
    }
}
