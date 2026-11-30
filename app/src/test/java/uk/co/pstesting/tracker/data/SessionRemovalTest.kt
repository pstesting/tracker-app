package uk.co.pstesting.tracker.data

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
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
import java.time.ZoneOffset
import kotlin.test.*

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class SessionRemovalTest {
    @get:Rule val directory = TemporaryFolder()
    private lateinit var database: TrackerDatabase
    private lateinit var repository: WorkoutRepository
    private val clock = Clock.fixed(Instant.parse("2026-11-29T10:00:00Z"), ZoneOffset.UTC)
    private fun open() {
        database = Room.databaseBuilder(ApplicationProvider.getApplicationContext<Context>(), TrackerDatabase::class.java, File(directory.root, "actions.db").absolutePath)
            .addMigrations(TrackerDatabase.MIGRATION_1_2, TrackerDatabase.MIGRATION_2_3, TrackerDatabase.MIGRATION_3_4, TrackerDatabase.MIGRATION_4_5).allowMainThreadQueries().build()
        repository = WorkoutRepository(database, clock)
    }
    @Before fun setup(): Unit = runBlocking { open(); repository.replaceCatalogue("example_workbook", listOf(examplePlan(), examplePlan("example_b", 5.0))) }
    @After fun cleanup() = database.close()
    private suspend fun start() = repository.sessionDetails(repository.startSession("example_a", "example_workout"))!!
    private suspend fun fill(session: SessionWithExercises, weight: Double = 10.0) {
        val exercise = session.exercises.single()
        for (n in 1..3) for (side in exercise.plan.sides()) repository.saveSet(exercise.sessionExerciseId, n, side, SetInput(weight, 12, "Set note"), true)
    }
    @Test fun `cancel keeps saved results releases only its slot and survives reopen`(): Unit = runBlocking {
        val ids = repository.startTogether("example_a", "example_workout", "example_b", "example_workout")
        val a = repository.sessionDetails(ids[0])!!; val b = repository.sessionDetails(ids[1])!!
        val exercise = a.exercises.single().sessionExerciseId
        repository.saveSet(exercise, 1, LEFT, SetInput(null, 0, "Unfinished"), false)
        repository.saveExerciseNotes(exercise, "Exercise note")
        val before = repository.sessionDetails(ids[0])!!
        repository.cancelSession(ids[0], "Cancelled notes")
        database.close(); open()
        val cancelled = repository.sessionDetails(ids[0])!!
        assertEquals(SessionEntity.CANCELLED, cancelled.session.status)
        assertEquals(clock.millis(), cancelled.session.cancelledAt)
        assertNull(cancelled.session.completedAt)
        assertEquals("Cancelled notes", cancelled.session.notes)
        assertEquals(before.session.revision + 1, cancelled.session.revision)
        assertEquals(before.exerciseResults, cancelled.exerciseResults)
        assertNull(database.trackerDao().activeSession("example_a"))
        assertEquals(b, repository.sessionDetails(ids[1]))
        assertEquals(ids[1], database.trackerDao().activeSession("example_b")!!.sessionId)
        assertNotEquals(ids[0], repository.startSession("example_a", "example_workout"))
    }
    @Test fun `repeated cancellation preserves first timestamp notes and revision`(): Unit = runBlocking {
        val a = start(); repository.cancelSession(a.session.sessionId, "Original cancellation")
        val first = repository.sessionDetails(a.session.sessionId)!!
        repository.cancelSession(a.session.sessionId, "Repeated click")
        assertEquals(first, repository.sessionDetails(a.session.sessionId))
        val finished = start(); repository.finishSession(finished.session.sessionId, "Finished")
        assertFailsWith<WorkoutFailure> { repository.cancelSession(finished.session.sessionId, "Too late") }
    }
    @Test fun `cancelled workouts cannot be finished edited or drive progression`(): Unit = runBlocking {
        val a = start(); fill(a)
        repository.cancelSession(a.session.sessionId, "Cancelled")
        val id = a.exercises.single().sessionExerciseId
        val before = repository.sessionDetails(a.session.sessionId)!!
        assertFailsWith<WorkoutFailure> { repository.finishSession(a.session.sessionId, "Late finish") }
        assertFailsWith<WorkoutFailure> { repository.saveNotes(a.session.sessionId, "Late note") }
        assertFailsWith<WorkoutFailure> { repository.saveSet(id, 1, RIGHT, SetInput(30.0, 12), true) }
        assertFailsWith<WorkoutFailure> { repository.setSkipped(id, true) }
        assertFailsWith<WorkoutFailure> { repository.saveExerciseNotes(id, "Late note") }
        assertFailsWith<WorkoutFailure> { repository.setNextIncrease(id, 0.25) }
        assertFailsWith<WorkoutFailure> { repository.resetNextIncrease(id) }
        assertEquals(before, repository.sessionDetails(a.session.sessionId))
        assertTrue(database.trackerDao().history("example_workbook", "example_a", "example_step").isEmpty())
        assertEquals(10.0, start().exercises.single().suggestedWeightKg)
    }
    @Test fun `cancelled qualifying work does not replace older valid history`(): Unit = runBlocking {
        val old = start(); fill(old, 20.0); repository.finishSession(old.session.sessionId, "Valid")
        val cancelled = start(); fill(cancelled, 30.0); repository.cancelSession(cancelled.session.sessionId, "Cancelled")
        val next = start().exercises.single()
        assertEquals(21.0, next.suggestedWeightKg)
        assertEquals(old.session.sessionId, next.suggestionSourceSessionId)
    }
    @Test fun `discard removes only its session and children keeping partner cache settings and preferences`(): Unit = runBlocking {
        val ids = repository.startTogether("example_a", "example_workout", "example_b", "example_workout")
        val a = repository.sessionDetails(ids[0])!!; val b = repository.sessionDetails(ids[1])!!
        val exercise = a.exercises.single().sessionExerciseId
        fill(a); repository.setNextIncrease(exercise, 0.25)
        val cache = database.trackerDao().catalogue(); val settings = database.trackerDao().settings()
        repository.discardSession(ids[0]); repository.discardSession(ids[0])
        assertNull(repository.sessionDetails(ids[0]))
        assertNull(database.trackerDao().exercise(exercise))
        assertTrue(database.trackerDao().sets(exercise).isEmpty())
        assertNull(database.trackerDao().activeSession("example_a"))
        assertEquals(b, repository.sessionDetails(ids[1]))
        assertEquals(cache, database.trackerDao().catalogue()); assertEquals(settings, database.trackerDao().settings())
        assertNotNull(database.trackerDao().person("example_a"))
        val pref = database.trackerDao().progressionPreference("example_workbook", "example_a", "example_step", a.exercises.single().plan.loadConvention())
        assertEquals(0.25, pref!!.increaseKg)
        assertFailsWith<WorkoutFailure> { repository.saveSet(exercise, 1, LEFT, SetInput(50.0, 12), true) }
        assertNull(repository.sessionDetails(ids[0]))
    }
    @Test fun `discarding old completed and cancelled visits cannot clear a newer active slot`(): Unit = runBlocking {
        val finished = start(); repository.finishSession(finished.session.sessionId, "Finished")
        val cancelled = start(); repository.cancelSession(cancelled.session.sessionId, "Cancelled")
        val current = start()
        repository.discardSession(finished.session.sessionId); repository.discardSession(cancelled.session.sessionId)
        assertEquals(current, repository.sessionDetails(current.session.sessionId))
        assertEquals(current.session.sessionId, database.trackerDao().activeSession("example_a")!!.sessionId)
    }
    @Test fun `discarded history is excluded from new suggestions while existing snapshots remain frozen`(): Unit = runBlocking {
        val old = start(); fill(old); repository.finishSession(old.session.sessionId, "Recorded")
        val current = start(); val frozen = current.exercises.single()
        assertEquals(11.0, frozen.suggestedWeightKg)
        repository.discardSession(old.session.sessionId)
        assertEquals(frozen, repository.sessionDetails(current.session.sessionId)!!.exercises.single())
        repository.cancelSession(current.session.sessionId, "No work")
        val next = start().exercises.single()
        assertEquals(10.0, next.suggestedWeightKg); assertNull(next.suggestionSourceSessionId)
    }
    @Test fun `cancellation rolls back if releasing its slot fails`(): Unit = runBlocking {
        val a = start()
        database.openHelper.writableDatabase.execSQL("CREATE TRIGGER fail_cancel BEFORE DELETE ON active_sessions BEGIN SELECT RAISE(ABORT, 'storage failure'); END")
        assertFailsWith<Exception> { repository.cancelSession(a.session.sessionId, "Not committed") }
        assertEquals(a, repository.sessionDetails(a.session.sessionId))
        assertEquals(a.session.sessionId, database.trackerDao().activeSession("example_a")!!.sessionId)
        database.openHelper.writableDatabase.execSQL("DROP TRIGGER fail_cancel")
        repository.cancelSession(a.session.sessionId, "Retry")
        assertEquals(SessionEntity.CANCELLED, repository.sessionDetails(a.session.sessionId)!!.session.status)
    }
    @Test fun `discard cascades roll back together on storage failure`(): Unit = runBlocking {
        val a = start(); fill(a); val before = repository.sessionDetails(a.session.sessionId)!!
        database.openHelper.writableDatabase.execSQL("CREATE TRIGGER fail_discard BEFORE DELETE ON set_results BEGIN SELECT RAISE(ABORT, 'storage failure'); END")
        assertFailsWith<Exception> { repository.discardSession(a.session.sessionId) }
        assertEquals(before, repository.sessionDetails(a.session.sessionId))
        assertEquals(a.session.sessionId, database.trackerDao().activeSession("example_a")!!.sessionId)
        database.openHelper.writableDatabase.execSQL("DROP TRIGGER fail_discard")
        repository.discardSession(a.session.sessionId)
        assertNull(repository.sessionDetails(a.session.sessionId))
    }
    @Test fun `shared data cannot be removed with the local only workflow`(): Unit = runBlocking {
        val a = start()
        database.trackerDao().updateSession(a.session.copy(syncState = "Synced"))
        val before = repository.sessionDetails(a.session.sessionId)!!
        assertFailsWith<WorkoutFailure> { repository.cancelSession(a.session.sessionId, "Cancel") }
        assertFailsWith<WorkoutFailure> { repository.discardSession(a.session.sessionId) }
        assertEquals(before, repository.sessionDetails(a.session.sessionId))
    }
    @Test fun `racing a set save against discard cannot recreate deleted records`(): Unit = runBlocking {
        val a = start(); val id = a.exercises.single().sessionExerciseId
        listOf(async { runCatching { repository.saveSet(id, 1, LEFT, SetInput(10.0, 8), true) } },
            async { runCatching { repository.discardSession(a.session.sessionId) } }).awaitAll()
        assertNull(repository.sessionDetails(a.session.sessionId))
        assertNull(database.trackerDao().exercise(id)); assertTrue(database.trackerDao().sets(id).isEmpty())
        assertNull(database.trackerDao().activeSession("example_a"))
    }
    @Test fun `finish and cancel race produces one terminal state without changing it later`(): Unit = runBlocking {
        val a = start()
        val outcomes = listOf(async { runCatching { repository.finishSession(a.session.sessionId, "Finish") } },
            async { runCatching { repository.cancelSession(a.session.sessionId, "Cancel") } }).awaitAll()
        assertEquals(1, outcomes.count { it.isSuccess })
        val session = repository.sessionDetails(a.session.sessionId)!!.session
        if (session.status == SessionEntity.COMPLETED) { assertNotNull(session.completedAt); assertNull(session.cancelledAt) }
        else { assertEquals(SessionEntity.CANCELLED, session.status); assertNull(session.completedAt); assertNotNull(session.cancelledAt) }
        assertNull(database.trackerDao().activeSession("example_a"))
    }
}
