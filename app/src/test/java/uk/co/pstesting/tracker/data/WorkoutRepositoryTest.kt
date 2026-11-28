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
import uk.co.pstesting.tracker.workout.WorkoutAssignment
import java.io.File
import java.time.Clock
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset
import java.util.TimeZone
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

internal fun examplePlan(person: String = "example_a", weight: Double = 10.0, active: Boolean = true) = WorkoutAssignment(
    planId = "${person}_exercise", personId = person, personName = person, workoutId = "example_workout", workoutName = "Example workout",
    plannedOrder = 1, pair = "A", exerciseId = "example_step", exerciseName = "Example step", startingWeightKg = weight,
    weightBasis = "Combined", equipment = "Dumbbell", equipmentCount = null, repetitionMode = "Per side",
    workingSets = 3, targetReps = 12, defaultIncreaseKg = 1.0, progression = "3 x 12", active = active, notes = "Example plan notes",
)

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class WorkoutRepositoryTest {
    // Robolectric's app data path includes the test name. Long names plus a UUID
    // database filename can exceed native SQLite's Windows path limit.
    // Keep a real, isolated disk database with a short path, including on reopen.
    @get:Rule val databaseDirectory = TemporaryFolder()
    private lateinit var context: Context
    private lateinit var database: TrackerDatabase
    private lateinit var repository: WorkoutRepository
    private val name get() = File(databaseDirectory.root, "tracker.db").absolutePath
    private val clock = Clock.fixed(Instant.parse("2026-07-01T23:30:00Z"), ZoneOffset.UTC)
    private fun open() {
        database = Room.databaseBuilder(context, TrackerDatabase::class.java, name).allowMainThreadQueries().build()
        repository = WorkoutRepository(database, clock) { ZoneId.of("Europe/London") }
    }
    @Before fun setup() { context = ApplicationProvider.getApplicationContext(); open() }
    @After fun cleanup() { if (::database.isInitialized) database.close() }

    @Test fun `cached profiles and session snapshots survive database close and reopen`(): Unit = runBlocking {
        repository.replaceCatalogue("example_workbook", listOf(examplePlan(), examplePlan("example_b", 5.0)))
        val id = repository.startSession("example_a", "example_workout")
        repository.saveNotes(id, "Saved before closing")
        val deviceId = database.trackerDao().session(id)!!.writerDeviceId
        database.close()
        open()
        val restored = database.trackerDao().sessionDetails(id)!!
        assertEquals("Saved before closing", restored.session.notes)
        assertEquals("example_a", restored.session.personId)
        assertEquals(10.0, restored.exercises.single().plan.startingWeightKg)
        assertEquals(deviceId, restored.session.writerDeviceId)
        assertEquals(id, repository.startSession("example_a", "example_workout"))
        assertNotNull(database.trackerDao().person("example_b"))
    }

    @Test fun `two participants have independent active sessions on one phone`(): Unit = runBlocking {
        repository.replaceCatalogue("example_workbook", listOf(examplePlan(), examplePlan("example_b", 5.0)))
        val a = repository.startSession("example_a", "example_workout")
        val b = repository.startSession("example_b", "example_workout")
        assertNotEquals(a, b)
        assertEquals(10.0, database.trackerDao().sessionDetails(a)!!.exercises.single().plan.startingWeightKg)
        assertEquals(5.0, database.trackerDao().sessionDetails(b)!!.exercises.single().plan.startingWeightKg)
        repository.finishSession(a, "Participant A done")
        assertEquals(SessionEntity.ACTIVE, database.trackerDao().session(b)!!.status)
        assertEquals(b, database.trackerDao().activeSession("example_b")!!.sessionId)
    }

    @Test fun `concurrent double start returns one active session and one snapshot`(): Unit = runBlocking {
        repository.replaceCatalogue("example_workbook", listOf(examplePlan()))
        val ids = List(6) { async { repository.startSession("example_a", "example_workout") } }.awaitAll()
        assertEquals(1, ids.distinct().size)
        assertEquals(1, database.trackerDao().sessionDetails(ids.first())!!.exercises.size)
    }

    @Test fun `refresh changes future plans but cannot rewrite an existing session`(): Unit = runBlocking {
        repository.replaceCatalogue("example_workbook", listOf(examplePlan()))
        val id = repository.startSession("example_a", "example_workout")
        val revision = database.trackerDao().session(id)!!.catalogueRevisionId
        repository.replaceCatalogue("example_workbook", listOf(examplePlan(weight = 30.0).copy(exerciseName = "Updated name")))
        assertEquals(10.0, database.trackerDao().sessionDetails(id)!!.exercises.single().plan.startingWeightKg)
        assertEquals("Example step", database.trackerDao().sessionDetails(id)!!.exercises.single().plan.exerciseName)
        assertEquals(revision, database.trackerDao().session(id)!!.catalogueRevisionId)
        repository.finishSession(id, "")
        val next = repository.startSession("example_a", "example_workout")
        assertEquals(30.0, database.trackerDao().sessionDetails(next)!!.exercises.single().plan.startingWeightKg)
    }

    @Test fun `invalid refresh preserves the last usable cache`(): Unit = runBlocking {
        repository.replaceCatalogue("example_workbook", listOf(examplePlan()))
        assertFailsWith<IllegalArgumentException> { repository.replaceCatalogue("other_workbook", listOf(examplePlan(), examplePlan())) }
        assertEquals("example_workbook", database.trackerDao().catalogue()!!.catalogue.workbookId)
        assertEquals(1, database.trackerDao().catalogue()!!.plans.size)
    }

    @Test fun `failed database refresh rolls back plan people and metadata together`(): Unit = runBlocking {
        repository.replaceCatalogue("example_workbook", listOf(examplePlan()))
        database.openHelper.writableDatabase.execSQL("CREATE TRIGGER fail_plan BEFORE INSERT ON cached_plans BEGIN SELECT RAISE(ABORT, 'test storage failure'); END")
        var failed = false
        try { repository.replaceCatalogue("other_workbook", listOf(examplePlan("example_b"))) } catch (_: Exception) { failed = true }
        assertTrue(failed)
        assertEquals("example_workbook", database.trackerDao().catalogue()!!.catalogue.workbookId)
        assertEquals("example_a", database.trackerDao().catalogue()!!.plans.single().plan.personId)
        assertTrue(database.trackerDao().person("example_a")!!.inCurrentPlan)
        assertEquals(null, database.trackerDao().person("example_b"))
    }

    @Test fun `finish persists once and allows a new session without fabricating exercise results`(): Unit = runBlocking {
        repository.replaceCatalogue("example_workbook", listOf(examplePlan()))
        val id = repository.startSession("example_a", "example_workout")
        repository.finishSession(id, "Finished notes")
        val first = database.trackerDao().session(id)!!
        database.close(); open()
        repository.finishSession(id, "Repeated click")
        assertEquals(first, database.trackerDao().session(id))
        assertEquals(SessionEntity.COMPLETED, first.status)
        assertEquals("Finished notes", first.notes)
        assertEquals(SessionEntity.LOCAL_ONLY, first.syncState)
        assertEquals("Planned", database.trackerDao().sessionDetails(id)!!.exercises.single().status)
        assertNotEquals(id, repository.startSession("example_a", "example_workout"))
    }

    @Test fun `inactive assignments are not included in new session snapshots`(): Unit = runBlocking {
        repository.replaceCatalogue("example_workbook", listOf(examplePlan(), examplePlan(active = false).copy(planId = "disabled_exercise")))
        val id = repository.startSession("example_a", "example_workout")
        assertEquals(1, database.trackerDao().sessionDetails(id)!!.exercises.size)
    }

    @Test fun `active session remains resumable after its person is removed from the current plan`(): Unit = runBlocking {
        repository.replaceCatalogue("example_workbook", listOf(examplePlan()))
        val id = repository.startSession("example_a", "example_workout")
        repository.replaceCatalogue("example_workbook", listOf(examplePlan("example_b")))
        assertFalse(database.trackerDao().person("example_a")!!.inCurrentPlan)
        assertNotNull(database.trackerDao().sessionDetails(id))
        repository.saveNotes(id, "Still available offline")
        repository.finishSession(id, "Done")
        assertEquals(SessionEntity.COMPLETED, database.trackerDao().session(id)!!.status)
    }

    @Test fun `switching workbook preserves session source and prevents another active session for the same person`(): Unit = runBlocking {
        repository.replaceCatalogue("workbook_one", listOf(examplePlan()))
        val id = repository.startSession("example_a", "example_workout")
        repository.replaceCatalogue("workbook_two", listOf(examplePlan(weight = 20.0)))
        assertFailsWith<WorkoutFailure> { repository.startSession("example_a", "example_workout") }
        assertEquals("workbook_one", database.trackerDao().session(id)!!.workbookId)
    }

    @Test fun `session date uses the stored local timezone while timestamps remain UTC`(): Unit = runBlocking {
        repository.replaceCatalogue("example_workbook", listOf(examplePlan()))
        val id = repository.startSession("example_a", "example_workout")
        val session = database.trackerDao().session(id)!!
        assertEquals("2026-07-02", session.sessionDate)
        assertEquals("Europe/London", session.timeZone)
        assertEquals(clock.millis(), session.startedAt)
    }

    @Test fun `each new session resolves the injected timezone once and keeps previous snapshots`(): Unit = runBlocking {
        var zone: ZoneId = ZoneOffset.UTC
        var resolutions = 0
        repository = WorkoutRepository(database, clock) { resolutions++; zone }
        repository.replaceCatalogue("example_workbook", listOf(examplePlan(), examplePlan("example_b")))
        val firstId = repository.startSession("example_a", "example_workout")
        val first = database.trackerDao().session(firstId)!!
        assertEquals("2026-07-01", first.sessionDate)
        assertEquals("Z", first.timeZone)

        zone = ZoneId.of("Europe/London")
        val secondId = repository.startSession("example_b", "example_workout")
        val second = database.trackerDao().session(secondId)!!
        assertEquals("2026-07-02", second.sessionDate)
        assertEquals("Europe/London", second.timeZone)
        assertEquals(first.startedAt, second.startedAt)
        assertEquals(firstId, repository.startSession("example_a", "example_workout"))
        assertEquals(first, database.trackerDao().session(firstId))
        assertEquals(2, resolutions)
    }

    @Test fun `default provider follows system timezone changes without recreating the repository`(): Unit = runBlocking {
        val original = TimeZone.getDefault()
        try {
            TimeZone.setDefault(TimeZone.getTimeZone("UTC"))
            repository = WorkoutRepository(database, clock)
            repository.replaceCatalogue("example_workbook", listOf(examplePlan(), examplePlan("example_b")))
            val firstId = repository.startSession("example_a", "example_workout")
            val first = database.trackerDao().session(firstId)!!
            assertEquals("UTC", first.timeZone)
            assertEquals("2026-07-01", first.sessionDate)

            TimeZone.setDefault(TimeZone.getTimeZone("Europe/London"))
            val secondId = repository.startSession("example_b", "example_workout")
            val second = database.trackerDao().session(secondId)!!
            assertEquals("Europe/London", second.timeZone)
            assertEquals("2026-07-02", second.sessionDate)
            assertEquals(clock.millis(), second.startedAt)
            assertEquals(first, database.trackerDao().session(firstId))
        } finally {
            TimeZone.setDefault(original)
        }
    }

    @Test fun `preferred person and device identity survive reopen`(): Unit = runBlocking {
        repository.replaceCatalogue("example_workbook", listOf(examplePlan(), examplePlan("example_b")))
        repository.selectPerson("example_b")
        val settings = database.trackerDao().settings()!!
        database.close(); open()
        assertEquals(settings, database.trackerDao().settings())
        assertEquals("example_b", database.trackerDao().settings()!!.selectedPersonId)
    }
}
