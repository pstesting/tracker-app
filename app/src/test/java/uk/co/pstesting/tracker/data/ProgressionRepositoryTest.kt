package uk.co.pstesting.tracker.data

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import uk.co.pstesting.tracker.workout.*
import java.io.File
import java.time.Clock
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset
import java.util.concurrent.atomic.AtomicLong
import kotlin.test.*

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class ProgressionRepositoryTest {
    @get:Rule val directory = TemporaryFolder()
    private lateinit var database: TrackerDatabase
    private lateinit var repository: WorkoutRepository
    private val now = AtomicLong(Instant.parse("2026-11-28T12:00:00Z").toEpochMilli())
    private val clock = object : Clock() {
        override fun getZone(): ZoneId = ZoneOffset.UTC
        override fun withZone(zone: ZoneId): Clock = this
        override fun instant(): Instant = Instant.ofEpochMilli(now.get())
    }
    private val plan = examplePlan().copy(repetitionMode = TOGETHER)
    private fun open() {
        database = Room.databaseBuilder(ApplicationProvider.getApplicationContext<Context>(), TrackerDatabase::class.java, File(directory.root, "progress.db").absolutePath)
            .addMigrations(TrackerDatabase.MIGRATION_1_2, TrackerDatabase.MIGRATION_2_3, TrackerDatabase.MIGRATION_3_4, TrackerDatabase.MIGRATION_4_5).allowMainThreadQueries().build()
        repository = WorkoutRepository(database, clock)
    }
    @Before fun setup() = open()
    @After fun cleanup() = database.close()
    private suspend fun start(p: WorkoutAssignment = plan) = repository.sessionDetails(repository.startSession(p.personId, p.workoutId))!!
    private suspend fun finish(details: SessionWithExercises, weight: Double, count: Int = 3, reps: Int = 12) {
        val exercise = details.exercises.single()
        for (number in 1..count) for (side in exercise.plan.sides()) repository.saveSet(exercise.sessionExerciseId, number, side, SetInput(weight, reps), true)
        repository.finishSession(details.session.sessionId, "Recorded session")
        now.addAndGet(60_000)
    }
    @Test fun `local unuploaded results seed a frozen suggestion that survives reopen and plan refresh`(): Unit = runBlocking {
        repository.replaceCatalogue("example_workbook", listOf(plan))
        val first = start(); finish(first, 12.5)
        val second = start(); val exercise = second.exercises.single()
        assertEquals(13.5, exercise.suggestedWeightKg)
        assertEquals(first.session.sessionId, exercise.suggestionSourceSessionId)
        assertTrue(exercise.previousResults.contains("12.5 kg × 12"))
        assertEquals("Queued", repository.sessionDetails(first.session.sessionId)!!.session.syncState)
        repository.replaceCatalogue("example_workbook", listOf(plan.copy(startingWeightKg = 99.0, defaultIncreaseKg = 5.0)))
        database.close(); open()
        assertEquals(second.session.sessionId, repository.startSession(plan.personId, plan.workoutId))
        assertEquals(exercise, repository.sessionDetails(second.session.sessionId)!!.exercises.single())
        assertTrue(repository.sessionDetails(second.session.sessionId)!!.sets.isEmpty())
    }
    @Test fun `next suggestion uses actual overridden load rather than the previous suggestion`(): Unit = runBlocking {
        repository.replaceCatalogue("example_workbook", listOf(plan))
        val first = start(); finish(first, 10.0)
        val second = start(); assertEquals(11.0, second.exercises.single().suggestedWeightKg)
        finish(second, 8.0)
        val third = start()
        assertEquals(9.0, third.exercises.single().suggestedWeightKg)
        assertEquals(second.session.sessionId, third.exercises.single().suggestionSourceSessionId)
    }
    @Test fun `later partial or skipped work cannot reuse an older qualifying visit`(): Unit = runBlocking {
        repository.replaceCatalogue("example_workbook", listOf(plan))
        finish(start(), 10.0)
        val partial = start(); finish(partial, 7.5, count = 2)
        val third = start(); assertEquals(7.5, third.exercises.single().suggestedWeightKg)
        assertEquals(partial.session.sessionId, third.exercises.single().suggestionSourceSessionId)
        repository.setSkipped(third.exercises.single().sessionExerciseId, true)
        repository.finishSession(third.session.sessionId, "Skipped"); now.addAndGet(60_000)
        val fourth = start()
        assertEquals(10.0, fourth.exercises.single().suggestedWeightKg)
        assertTrue(fourth.exercises.single().suggestionReason.contains("skipped"))
    }
    @Test fun `two participants get independent suggestions and future increases`(): Unit = runBlocking {
        val bPlan = examplePlan("example_b", 5.0).copy(repetitionMode = TOGETHER)
        repository.replaceCatalogue("example_workbook", listOf(plan, bPlan))
        val ids = repository.startTogether(plan.personId, plan.workoutId, bPlan.personId, bPlan.workoutId)
        val a = repository.sessionDetails(ids[0])!!; val b = repository.sessionDetails(ids[1])!!
        repository.setNextIncrease(a.exercises.single().sessionExerciseId, 0.25)
        finish(a, 20.0); finish(b, 5.0, reps = 11)
        val nextIds = repository.startTogether(plan.personId, plan.workoutId, bPlan.personId, bPlan.workoutId)
        val nextA = repository.sessionDetails(nextIds[0])!!.exercises.single()
        val nextB = repository.sessionDetails(nextIds[1])!!.exercises.single()
        assertEquals(20.25, nextA.suggestedWeightKg); assertEquals(0.25, nextA.nextIncreaseKg)
        assertEquals(5.0, nextB.suggestedWeightKg); assertEquals(1.0, nextB.nextIncreaseKg)
        assertEquals(a.session.sessionId, nextA.suggestionSourceSessionId)
        assertEquals(b.session.sessionId, nextB.suggestionSourceSessionId)
    }
    @Test fun `configuring and resetting increase affects future sessions without changing current suggestions`(): Unit = runBlocking {
        repository.replaceCatalogue("example_workbook", listOf(plan))
        finish(start(), 10.0)
        val second = start(); val frozen = second.exercises.single()
        repository.setNextIncrease(frozen.sessionExerciseId, 0.5)
        database.close(); open()
        assertEquals(11.0, repository.sessionDetails(second.session.sessionId)!!.exercises.single().suggestedWeightKg)
        finish(second, 15.0)
        val third = start(); val exercise = third.exercises.single()
        assertEquals(15.5, exercise.suggestedWeightKg)
        repository.replaceCatalogue("example_workbook", listOf(plan.copy(defaultIncreaseKg = 2.0)))
        repository.resetNextIncrease(exercise.sessionExerciseId)
        val reset = repository.sessionDetails(third.session.sessionId)!!.exercises.single()
        assertEquals(15.5, reset.suggestedWeightKg); assertEquals(2.0, reset.nextIncreaseKg)
        assertEquals(0.5, reset.suggestionIncreaseKg)
        assertNull(database.trackerDao().progressionPreference("example_workbook", plan.personId, plan.exerciseId, plan.loadConvention()))
        finish(third, 15.5)
        assertEquals(17.5, start().exercises.single().suggestedWeightKg)
    }
    @Test fun `workbook and load convention changes cannot reuse history or local overrides`(): Unit = runBlocking {
        repository.replaceCatalogue("example_workbook", listOf(plan))
        val first = start(); repository.setNextIncrease(first.exercises.single().sessionExerciseId, 0.25); finish(first, 20.0)
        repository.replaceCatalogue("another_workbook", listOf(plan))
        val second = start(); assertEquals(10.0, second.exercises.single().suggestedWeightKg); assertNull(second.exercises.single().suggestionSourceSessionId)
        assertEquals(1.0, second.exercises.single().nextIncreaseKg)
        finish(second, 30.0)
        val changed = plan.copy(weightBasis = "Per implement", equipmentCount = 2)
        repository.replaceCatalogue("example_workbook", listOf(changed))
        val third = start(changed).exercises.single()
        assertNull(third.suggestionSourceSessionId); assertEquals(10.0, third.suggestedWeightKg); assertEquals(1.0, third.nextIncreaseKg)
    }
    @Test fun `invalid and finished session policy edits leave results unchanged`(): Unit = runBlocking {
        repository.replaceCatalogue("example_workbook", listOf(plan))
        val session = start(); val id = session.exercises.single().sessionExerciseId
        for (invalid in listOf(0.0, -1.0, Double.NaN, Double.POSITIVE_INFINITY)) assertFailsWith<IllegalArgumentException> { repository.setNextIncrease(id, invalid) }
        assertEquals(session, repository.sessionDetails(session.session.sessionId))
        finish(session, 10.0)
        assertFailsWith<WorkoutFailure> { repository.setNextIncrease(id, 0.5) }
        assertFailsWith<WorkoutFailure> { repository.resetNextIncrease(id) }
    }
    @Test fun `preference and metadata update roll back together if storage fails`(): Unit = runBlocking {
        repository.replaceCatalogue("example_workbook", listOf(plan))
        val session = start(); val id = session.exercises.single().sessionExerciseId
        database.openHelper.writableDatabase.execSQL("CREATE TRIGGER fail_policy BEFORE UPDATE ON session_exercises BEGIN SELECT RAISE(ABORT, 'storage failure'); END")
        assertFailsWith<Exception> { repository.setNextIncrease(id, 0.5) }
        assertNull(database.trackerDao().progressionPreference("example_workbook", plan.personId, plan.exerciseId, plan.loadConvention()))
        assertEquals(session, repository.sessionDetails(session.session.sessionId))
    }
}
