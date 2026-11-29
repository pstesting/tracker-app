package uk.co.pstesting.tracker.data

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import org.junit.Test
import org.junit.Before
import org.junit.After
import org.junit.Rule
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import uk.co.pstesting.tracker.workout.*
import java.io.File
import kotlin.test.*

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class SetRecordingTest {
    @get:Rule val directory = TemporaryFolder()
    private lateinit var database: TrackerDatabase
    private lateinit var repository: WorkoutRepository
    private val path get() = File(directory.root, "sets.db").absolutePath
    private fun open() {
        database = Room.databaseBuilder(ApplicationProvider.getApplicationContext<Context>(), TrackerDatabase::class.java, path)
            .addMigrations(TrackerDatabase.MIGRATION_1_2, TrackerDatabase.MIGRATION_2_3, TrackerDatabase.MIGRATION_3_4, TrackerDatabase.MIGRATION_4_5).allowMainThreadQueries().build()
        repository = WorkoutRepository(database)
    }
    @Before fun setup() = open()
    @After fun cleanup() = database.close()
    private suspend fun start(together: Boolean = false): SessionWithExercises {
        repository.replaceCatalogue("example_workbook", listOf(examplePlan().copy(repetitionMode = if (together) TOGETHER else "Per side"),
            examplePlan().copy(planId = "second", exerciseId = "second", exerciseName = "Another exercise", plannedOrder = 2, repetitionMode = TOGETHER)))
        return repository.sessionDetails(repository.startSession("example_a", "example_workout"))!!
    }
    private suspend fun exercise(id: String) = database.trackerDao().exercise(id)!!

    @Test fun `missing right side remains incomplete until all three pairs are saved`(): Unit = runBlocking {
        val session = start()
        val id = session.exercises.first { it.plan.plannedOrder == 1 }.sessionExerciseId
        for (number in 1..3) repository.saveSet(id, number, LEFT, SetInput(12.5, 12), true)
        assertEquals(IN_PROGRESS, exercise(id).status)
        for (number in 1..3) repository.saveSet(id, number, RIGHT, SetInput(11.0, 8), true)
        assertEquals(COMPLETED, exercise(id).status)
        val sets = database.trackerDao().sets(id)
        assertEquals(6, sets.size)
        assertEquals(setOf(12.5), sets.filter { it.side == LEFT }.map { it.weightKg }.toSet())
        assertEquals(setOf(11.0), sets.filter { it.side == RIGHT }.map { it.weightKg }.toSet())
    }
    @Test fun `unfinished blank and completed zero survive disk reopen`(): Unit = runBlocking {
        val session = start(true)
        val id = session.exercises.first().sessionExerciseId
        repository.saveSet(id, 1, TOGETHER, SetInput(null, null, "Unfinished"), false)
        repository.saveSet(id, 2, TOGETHER, SetInput(0.0, 0, "Explicit failed attempt"), true)
        database.close(); open()
        val sets = database.trackerDao().sets(id)
        assertEquals(2, sets.size)
        assertNull(sets.first().weightKg); assertNull(sets.first().reps)
        assertEquals(DRAFT, sets.first().status)
        assertEquals(0.0, sets.last().weightKg); assertEquals(0, sets.last().reps)
        assertEquals(COMPLETED, sets.last().status)
        assertEquals(IN_PROGRESS, exercise(id).status)
    }
    @Test fun `saving one slot repeatedly keeps its identity and increments only real edits`(): Unit = runBlocking {
        val session = start(true); val id = session.exercises.first().sessionExerciseId
        List(5) { async { repository.saveSet(id, 1, TOGETHER, SetInput(10.0, 8), true) } }.awaitAll()
        val first = database.trackerDao().sets(id).single()
        assertEquals(1, first.revision)
        repository.saveSet(id, 1, TOGETHER, SetInput(10.25, 9, "Adjusted"), true)
        val second = database.trackerDao().sets(id).single()
        assertEquals(first.setId, second.setId)
        assertEquals(2, second.revision)
        repository.saveSet(id, 1, TOGETHER, SetInput(null, null), false)
        assertEquals(first.setId, database.trackerDao().sets(id).single().setId)
        assertEquals(DRAFT, database.trackerDao().sets(id).single().status)
    }
    @Test fun `actual order follows first recorded sets while planned order is frozen`(): Unit = runBlocking {
        val session = start(true)
        val planned = session.exercises.sortedBy { it.plan.plannedOrder }
        assertTrue(planned.all { it.actualOrder == 0 })
        repository.saveSet(planned[0].sessionExerciseId, 1, TOGETHER, SetInput(10.0, null), false)
        assertEquals(0, exercise(planned[0].sessionExerciseId).actualOrder)
        repository.saveSet(planned[1].sessionExerciseId, 1, TOGETHER, SetInput(10.0, 8), true)
        repository.saveSet(planned[0].sessionExerciseId, 1, TOGETHER, SetInput(10.0, 8), true)
        assertEquals(1, exercise(planned[1].sessionExerciseId).actualOrder)
        assertEquals(2, exercise(planned[0].sessionExerciseId).actualOrder)
        assertEquals(1, exercise(planned[0].sessionExerciseId).plan.plannedOrder)
        repository.saveSet(planned[1].sessionExerciseId, 2, TOGETHER, SetInput(10.0, 8), true)
        assertEquals(1, exercise(planned[1].sessionExerciseId).actualOrder)
    }
    @Test fun `skipping keeps partial sets and undo restores incomplete status`(): Unit = runBlocking {
        val session = start(); val id = session.exercises.first().sessionExerciseId
        repository.saveSet(id, 1, LEFT, SetInput(10.0, 8), true)
        repository.setSkipped(id, true)
        assertEquals(SKIPPED, exercise(id).status)
        assertFailsWith<WorkoutFailure> { repository.saveSet(id, 1, RIGHT, SetInput(10.0, 8), true) }
        assertEquals(1, database.trackerDao().sets(id).size)
        repository.setSkipped(id, false)
        assertEquals(IN_PROGRESS, exercise(id).status)
        val untouched = session.exercises.last().sessionExerciseId
        repository.setSkipped(untouched, true); repository.setSkipped(untouched, false)
        assertEquals(PLANNED, exercise(untouched).status)
        assertEquals(0, exercise(untouched).actualOrder)
    }
    @Test fun `invalid sides numbers and values do not change saved state`(): Unit = runBlocking {
        val session = start(true); val id = session.exercises.first().sessionExerciseId
        for ((number, side, input) in listOf(Triple(0, TOGETHER, SetInput(10.0, 8)), Triple(4, TOGETHER, SetInput(10.0, 8)),
            Triple(1, LEFT, SetInput(10.0, 8)), Triple(1, TOGETHER, SetInput(Double.NaN, 8)), Triple(1, TOGETHER, SetInput(-1.0, 8)),
            Triple(1, TOGETHER, SetInput(10.0, -1)), Triple(1, TOGETHER, SetInput(null, 8)))) {
            assertFailsWith<IllegalArgumentException> { repository.saveSet(id, number, side, input, true) }
        }
        assertTrue(database.trackerDao().sets(id).isEmpty())
        assertEquals(0, exercise(id).actualOrder)
        assertEquals(session.session, database.trackerDao().session(session.session.sessionId))
    }
    @Test fun `set and exercise status roll back together on storage failure`(): Unit = runBlocking {
        val session = start(true); val id = session.exercises.first().sessionExerciseId
        database.openHelper.writableDatabase.execSQL("CREATE TRIGGER fail_exercise BEFORE UPDATE ON session_exercises BEGIN SELECT RAISE(ABORT, 'storage failure'); END")
        assertFailsWith<Exception> { repository.saveSet(id, 1, TOGETHER, SetInput(10.0, 8), true) }
        assertTrue(database.trackerDao().sets(id).isEmpty())
        assertEquals(0, exercise(id).actualOrder)
        assertEquals(session.session, database.trackerDao().session(session.session.sessionId))
    }
    @Test fun `finished partial session keeps genuine results and rejects every edit`(): Unit = runBlocking {
        val session = start(); val id = session.exercises.first().sessionExerciseId
        repository.saveSet(id, 1, LEFT, SetInput(10.0, 8), true)
        repository.saveExerciseNotes(id, "Machine was busy")
        repository.finishSession(session.session.sessionId, "Partial session")
        database.close(); open()
        val restored = repository.sessionDetails(session.session.sessionId)!!
        assertEquals(1, restored.sets.size)
        assertEquals(IN_PROGRESS, exercise(id).status)
        assertEquals("Machine was busy", exercise(id).notes)
        assertFailsWith<WorkoutFailure> { repository.saveSet(id, 1, RIGHT, SetInput(10.0, 8), true) }
        assertFailsWith<WorkoutFailure> { repository.setSkipped(id, true) }
        assertFailsWith<WorkoutFailure> { repository.saveExerciseNotes(id, "Edited") }
        assertEquals(restored, repository.sessionDetails(session.session.sessionId))
    }
    @Test fun `training pair resumes across restart with isolated results and independent completion`(): Unit = runBlocking {
        repository.replaceCatalogue("example_workbook", listOf(examplePlan(), examplePlan("example_b", 5.0)))
        val ids = repository.startTogether("example_a", "example_workout", "example_b", "example_workout")
        val a = repository.sessionDetails(ids[0])!!; val b = repository.sessionDetails(ids[1])!!
        assertNotNull(a.session.trainingGroupId)
        assertEquals(a.session.trainingGroupId, b.session.trainingGroupId)
        assertNotEquals(a.exercises.single().sessionExerciseId, b.exercises.single().sessionExerciseId)
        repository.saveSet(a.exercises.single().sessionExerciseId, 1, LEFT, SetInput(10.0, 12), true)
        assertTrue(repository.sessionDetails(ids[1])!!.sets.isEmpty())
        database.close(); open()
        assertEquals(ids, repository.startTogether("example_a", "example_workout", "example_b", "example_workout"))
        repository.finishSession(ids[0], "A done")
        assertEquals(SessionEntity.ACTIVE, repository.sessionDetails(ids[1])!!.session.status)
        assertFailsWith<WorkoutFailure> { repository.startTogether("example_a", "example_workout", "example_b", "example_workout") }
        assertEquals(2, database.trackerDao().sessionsInGroup(a.session.trainingGroupId!!).size)
        assertNull(database.trackerDao().activeSession("example_a"))
    }
    @Test fun `second participant conflict rolls back the first participant start`(): Unit = runBlocking {
        repository.replaceCatalogue("example_workbook", listOf(examplePlan(), examplePlan("example_b"),
            examplePlan("example_b").copy(planId = "other", workoutId = "other_workout", workoutName = "Other workout")))
        val other = repository.startSession("example_b", "other_workout")
        assertFailsWith<WorkoutFailure> { repository.startTogether("example_a", "example_workout", "example_b", "example_workout") }
        assertNull(database.trackerDao().activeSession("example_a"))
        assertEquals(other, database.trackerDao().activeSession("example_b")!!.sessionId)
        assertFailsWith<WorkoutFailure> { repository.startTogether("example_a", "example_workout", "example_a", "example_workout") }
    }
}
