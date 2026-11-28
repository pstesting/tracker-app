package uk.co.pstesting.tracker

import android.app.Application
import android.os.Looper
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModelStore
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import uk.co.pstesting.tracker.data.*
import uk.co.pstesting.tracker.workout.*
import kotlin.test.*

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class WorkoutEntryViewModelTest {
    private lateinit var database: TrackerDatabase
    private lateinit var repository: WorkoutRepository
    private lateinit var model: WorkoutViewModel
    private lateinit var savedState: SavedStateHandle
    private lateinit var ids: List<String>
    private val store = ViewModelStore()
    @Before fun setup() = runBlocking {
        val app = ApplicationProvider.getApplicationContext<Application>()
        database = Room.inMemoryDatabaseBuilder(app, TrackerDatabase::class.java).allowMainThreadQueries().build()
        repository = WorkoutRepository(database)
        repository.replaceCatalogue("example_workbook", listOf(examplePlan(), examplePlan("example_b")))
        ids = repository.startTogether("example_a", "example_workout", "example_b", "example_workout")
        savedState = SavedStateHandle()
        model = WorkoutViewModel(app, savedState, repository)
        store.put("model", model)
    }
    @After fun cleanup() { store.clear(); database.close() }
    private fun awaitWrites(target: WorkoutViewModel = model) {
        val deadline = System.nanoTime() + 10_000_000_000
        do {
            shadowOf(Looper.getMainLooper()).idle()
            if (!target.busy && target.pendingSaves == 0) return
            check(System.nanoTime() < deadline) { "Timed out waiting for saved entries: ${target.message}" }
            Thread.sleep(5)
        } while (true)
    }
    @Test fun `queued rapid edits save unfinished and explicit save completes the latest value`(): Unit = runBlocking {
        val exercise = repository.sessionDetails(ids.first())!!.exercises.single()
        val id = exercise.sessionExerciseId
        model.openSession(ids.first()); model.openExercise(id)
        for (reps in listOf("1", "10", "12")) model.changeSet(id, 1, LEFT, SetDraft("10.25", reps, ""), false)
        model.saveSet(id, 1, LEFT, SetDraft("10.25", "12", ""), false)
        awaitWrites()
        val set = database.trackerDao().sets(id).single()
        assertEquals(12, set.reps); assertEquals(10.25, set.weightKg); assertEquals(COMPLETED, set.status)
        assertEquals("Set saved on this phone.", model.message)
        assertTrue(savedState.keys().none { it.startsWith("set:") })
    }
    @Test fun `participant switching and restored viewmodel cannot mix set drafts`(): Unit = runBlocking {
        val a = repository.sessionDetails(ids[0])!!.exercises.single().sessionExerciseId
        val b = repository.sessionDetails(ids[1])!!.exercises.single().sessionExerciseId
        model.openSession(ids[0]); model.openExercise(a)
        model.changeSet(a, 1, LEFT, SetDraft("10.5", "8", "A only"), false)
        model.openSession(ids[1]); model.openExercise(b)
        model.changeSet(b, 1, LEFT, SetDraft("5", "9", "B only"), false)
        awaitWrites()
        assertEquals(DRAFT, database.trackerDao().sets(a).single().status)
        assertEquals("A only", database.trackerDao().sets(a).single().notes)
        assertEquals("B only", database.trackerDao().sets(b).single().notes)
        val restored = WorkoutViewModel(ApplicationProvider.getApplicationContext(), SavedStateHandle(savedState.keys().associateWith { savedState.get<Any?>(it) }), repository)
        store.put("restored", restored)
        restored.openSession(ids[0])
        assertEquals(a, restored.selectedExerciseId)
        assertEquals(SetDraft("10.5", "8", "A only"), restored.setDraft(a, 1, LEFT, database.trackerDao().sets(a).single(), 99.0))
        assertEquals(SetDraft("5", "9", "B only"), restored.setDraft(b, 1, LEFT, database.trackerDao().sets(b).single(), 99.0))
    }
    @Test fun `invalid draft blocks finish and retains the last genuine saved result`(): Unit = runBlocking {
        val id = repository.sessionDetails(ids[0])!!.exercises.single().sessionExerciseId
        model.openSession(ids[0])
        model.changeSet(id, 1, LEFT, SetDraft("10", "8", ""), false); awaitWrites()
        model.changeSet(id, 1, LEFT, SetDraft("10", "eight", ""), false)
        model.finishSession(ids[0], "Trying to finish"); awaitWrites()
        assertEquals(SessionEntity.ACTIVE, repository.sessionDetails(ids[0])!!.session.status)
        assertEquals(8, database.trackerDao().sets(id).single().reps)
        assertTrue(model.message.contains("whole number"))
        model.setSkipped(id, true); awaitWrites()
        model.finishSession(ids[0], "Skipped"); awaitWrites()
        assertEquals(SessionEntity.COMPLETED, repository.sessionDetails(ids[0])!!.session.status)
        assertEquals(SKIPPED, database.trackerDao().exercise(id)!!.status)
    }

    @Test fun `restoring an older activity bundle cannot replay stale sets over a newer result`(): Unit = runBlocking {
        val id = repository.sessionDetails(ids[0])!!.exercises.single().sessionExerciseId
        model.openSession(ids[0]); model.openExercise(id)
        model.changeSet(id, 1, LEFT, SetDraft("10", "8", "Earlier"), false); awaitWrites()
        val oldBundle = savedState.keys().associateWith { savedState.get<Any?>(it) }
        model.saveSet(id, 1, LEFT, SetDraft("12.5", "12", "Latest"), false); awaitWrites()
        val restored = WorkoutViewModel(ApplicationProvider.getApplicationContext(), SavedStateHandle(oldBundle), repository)
        store.put("restored", restored)
        restored.finishSession(ids[0], "Finished after restore"); awaitWrites(restored)
        val result = database.trackerDao().sets(id).single()
        assertEquals(12.5, result.weightKg); assertEquals(12, result.reps)
        assertEquals("Latest", result.notes); assertEquals(COMPLETED, result.status)
    }

    @Test fun `finish waits for pending edits and keeps the final unfinished result`(): Unit = runBlocking {
        val id = repository.sessionDetails(ids[0])!!.exercises.single().sessionExerciseId
        model.changeSet(id, 1, LEFT, SetDraft("", "0", "Partial"), false)
        model.finishSession(ids[0], "Done"); awaitWrites()
        val details = repository.sessionDetails(ids[0])!!
        assertEquals(SessionEntity.COMPLETED, details.session.status)
        assertNull(details.sets.single().weightKg)
        assertEquals(0, details.sets.single().reps)
        assertEquals(DRAFT, details.sets.single().status)
    }
}
