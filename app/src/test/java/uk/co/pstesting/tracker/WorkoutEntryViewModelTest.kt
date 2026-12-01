package uk.co.pstesting.tracker

import android.app.Application
import android.os.Looper
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModelStore
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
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
    @Test fun `resumed bodyweight set with blank saved load completes at zero when reps are entered`(): Unit = runBlocking {
        val plan = examplePlan("bodyweight_participant", weight = 0.0).copy(weightBasis = "Bodyweight",
            equipment = "Bodyweight", repetitionMode = "Together", progression = "Manual")
        repository.replaceCatalogue("example_workbook", listOf(plan))
        val visit = repository.startSession(plan.personId, plan.workoutId)
        val exercise = repository.sessionDetails(visit)!!.exercises.single()
        val id = exercise.sessionExerciseId
        repository.saveSet(id, 1, TOGETHER, SetInput(null, 4, "Previous note"), false)
        model.openSession(visit)
        val original = database.trackerDao().sets(id).single()
        assertNull(original.weightKg)
        assertEquals(DRAFT, original.status)
        val kg = model.workingWeight(exercise, listOf(original))
        assertEquals("0", kg)
        val draft = model.setDraft(id, 1, TOGETHER, original, 0.0)
        model.changeSet(id, 1, TOGETHER, draft.copy(weight = kg, reps = "9"), bodyweight = true, autoComplete = true)
        awaitWrites()
        val saved = database.trackerDao().sets(id).single()
        assertEquals(original.setId, saved.setId)
        assertEquals(0.0, saved.weightKg)
        assertEquals(9, saved.reps)
        assertEquals(COMPLETED, saved.status)
        assertEquals("Previous note", saved.notes)
    }

    @Test fun `shared load and inline reps survive finishing both with separate notes`(): Unit = runBlocking {
        val a = repository.sessionDetails(ids[0])!!.exercises.single().sessionExerciseId
        val b = repository.sessionDetails(ids[1])!!.exercises.single().sessionExerciseId
        model.changeSet(a, 1, LEFT, SetDraft("10", "0", "left note"), false, true)
        model.changeSet(a, 1, RIGHT, SetDraft("10", "8", ""), false, true)
        model.changeWeight(a, "12.5", false)
        model.changeWeight(b, "5", false)
        model.changeNotes(ids[1], "Partner note")
        model.finishTogether(ids)
        awaitWrites()
        val first = repository.sessionDetails(ids[0])!!
        val second = repository.sessionDetails(ids[1])!!
        assertEquals(SessionEntity.COMPLETED, first.session.status)
        assertEquals(SessionEntity.COMPLETED, second.session.status)
        assertTrue(first.sets.all { it.weightKg == 12.5 && it.status == COMPLETED })
        assertEquals(mapOf(LEFT to 0, RIGHT to 8), first.sets.associate { it.side to it.reps })
        assertEquals("left note", first.sets.single { it.side == LEFT }.notes)
        assertEquals("Partner note", second.session.notes)
        assertEquals(5.0, second.sets.single().weightKg)
        assertNull(second.sets.single().reps)
        assertEquals(DRAFT, second.sets.single().status)
    }

    @Test fun `invalid partner entry leaves both sessions active`(): Unit = runBlocking {
        val b = repository.sessionDetails(ids[1])!!.exercises.single().sessionExerciseId
        model.changeWeight(b, "5,", false)
        model.finishTogether(ids); awaitWrites()
        for (id in ids) assertEquals(SessionEntity.ACTIVE, repository.sessionDetails(id)!!.session.status)
        model.changeWeight(b, "5,25", false)
        model.finishTogether(ids); awaitWrites()
        for (id in ids) assertEquals(SessionEntity.COMPLETED, repository.sessionDetails(id)!!.session.status)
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
    @Test fun `cancel waits for queued valid edits drops invalid text and fences late callbacks`(): Unit = runBlocking {
        val id = repository.sessionDetails(ids[0])!!.exercises.single().sessionExerciseId
        model.openSession(ids[0]); model.openExercise(id)
        model.changeSet(id, 1, LEFT, SetDraft("10.25", "1", "Saved"), false)
        model.changeSet(id, 1, LEFT, SetDraft("10.25", "12", "Saved"), false)
        model.changeSet(id, 1, LEFT, SetDraft("10.25", "invalid", "Unsaved"), false)
        model.changeNotes(ids[0], "Session note")
        model.cancelSession(ids[0], "Session note")
        model.changeSet(id, 1, LEFT, SetDraft("99", "99", "Late callback"), false)
        awaitWrites()
        val cancelled = repository.sessionDetails(ids[0])!!
        assertEquals(SessionEntity.CANCELLED, cancelled.session.status)
        assertEquals("Session note", cancelled.session.notes)
        assertEquals(12, cancelled.sets.single().reps)
        assertEquals("Saved", cancelled.sets.single().notes)
        assertNull(model.selectedSessionId.value)
        assertNull(savedState.get<String>("notes:${ids[0]}"))
        model.changeSet(id, 1, LEFT, SetDraft("88", "88", "After cancellation"), false)
        model.changeNotes(ids[0], "Late notes"); awaitWrites()
        assertEquals(cancelled, repository.sessionDetails(ids[0]))
        assertEquals(SetDraft("10.25", "12", "Saved"), model.setDraft(id, 1, LEFT, cancelled.sets.single(), 99.0))
        assertNull(savedState.get<String>("notes:${ids[0]}"))
    }
    @Test fun `discard drains pending writes and prevents stale form callbacks recreating data`(): Unit = runBlocking {
        val id = repository.sessionDetails(ids[0])!!.exercises.single().sessionExerciseId
        model.openSession(ids[0]); model.openExercise(id)
        model.changeSet(id, 1, LEFT, SetDraft("10", "8", "Queued"), false)
        model.discardSession(ids[0])
        model.changeSet(id, 1, LEFT, SetDraft("99", "99", "Late"), false)
        awaitWrites()
        assertNull(repository.sessionDetails(ids[0])); assertTrue(database.trackerDao().sets(id).isEmpty())
        assertNull(model.selectedSessionId.value)
        assertEquals(SetDraft("99", "", ""), model.setDraft(id, 1, LEFT, null, 99.0))
        model.openSession(ids[0]); assertNull(model.selectedSessionId.value)
        assertTrue(model.message.contains("discarded"))
    }
    @Test fun `discarding one participant preserves the selected partner and their form drafts`(): Unit = runBlocking {
        val b = repository.sessionDetails(ids[1])!!.exercises.single().sessionExerciseId
        model.openSession(ids[1]); model.openExercise(b)
        model.changeSet(b, 1, LEFT, SetDraft("5.25", "8", "Partner"), false)
        model.changeNotes(ids[1], "Partner draft"); awaitWrites()
        val before = repository.sessionDetails(ids[1])!!
        model.discardSession(ids[0]); awaitWrites()
        assertEquals(ids[1], model.selectedSessionId.value); assertEquals(b, model.selectedExerciseId)
        assertEquals(before, repository.sessionDetails(ids[1]))
        assertEquals("Partner draft", model.notesFor(ids[1], ""))
        assertEquals(SetDraft("5.25", "8", "Partner"), model.setDraft(b, 1, LEFT, before.sets.single(), 0.0))
    }
    @Test fun `failed cancel keeps selected session and draft notes for retry`(): Unit = runBlocking {
        model.openSession(ids[0]); model.changeNotes(ids[0], "Keep this draft")
        database.openHelper.writableDatabase.execSQL("CREATE TRIGGER fail_cancel BEFORE DELETE ON active_sessions BEGIN SELECT RAISE(ABORT, 'storage failure'); END")
        model.cancelSession(ids[0], "Keep this draft"); awaitWrites()
        assertEquals(ids[0], model.selectedSessionId.value)
        assertEquals(SessionEntity.ACTIVE, repository.sessionDetails(ids[0])!!.session.status)
        assertEquals("Keep this draft", model.notesFor(ids[0], ""))
        database.openHelper.writableDatabase.execSQL("DROP TRIGGER fail_cancel")
        model.cancelSession(ids[0], "Keep this draft"); awaitWrites()
        assertEquals(SessionEntity.CANCELLED, repository.sessionDetails(ids[0])!!.session.status)
    }
    @Test fun `failed discard keeps set form state until a successful retry`(): Unit = runBlocking {
        val id = repository.sessionDetails(ids[0])!!.exercises.single().sessionExerciseId
        model.openSession(ids[0]); model.openExercise(id)
        model.changeSet(id, 1, LEFT, SetDraft("16.00", "8", "Keep form"), false); awaitWrites()
        database.openHelper.writableDatabase.execSQL("CREATE TRIGGER fail_discard BEFORE DELETE ON sessions BEGIN SELECT RAISE(ABORT, 'storage failure'); END")
        model.discardSession(ids[0]); awaitWrites()
        assertEquals(ids[0], model.selectedSessionId.value)
        assertEquals(SetDraft("16.00", "8", "Keep form"), model.setDraft(id, 1, LEFT, database.trackerDao().sets(id).single(), 0.0))
        database.openHelper.writableDatabase.execSQL("DROP TRIGGER fail_discard")
        model.discardSession(ids[0]); awaitWrites()
        assertNull(repository.sessionDetails(ids[0]))
        assertEquals(SetDraft("99", "", ""), model.setDraft(id, 1, LEFT, null, 99.0))
    }
    @Test fun `restoring a discarded session returns home instead of leaving a loading screen`(): Unit = runBlocking {
        val old = SavedStateHandle(mapOf("sessionId" to "discarded_session", "exerciseId" to "old_exercise",
            "exercise:discarded_session" to "old_exercise", "notes:discarded_session" to "Stale draft"))
        val restored = WorkoutViewModel(ApplicationProvider.getApplicationContext(), old, repository)
        store.put("restored", restored)
        val subscription = CoroutineScope(Dispatchers.Unconfined).launch { restored.selectedSession.collect { } }
        try {
            val deadline = System.nanoTime() + 10_000_000_000
            while (restored.selectedSessionId.value != null) {
                shadowOf(Looper.getMainLooper()).idle()
                check(System.nanoTime() < deadline) { "Missing session was not closed" }
                Thread.sleep(5)
            }
            assertNull(old.get<String>("sessionId")); assertNull(restored.selectedExerciseId)
            assertNull(old.get<String>("notes:discarded_session"))
            assertTrue(restored.message.contains("no longer"))
        } finally { subscription.cancel() }
    }

}
