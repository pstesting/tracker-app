package uk.co.pstesting.tracker.data

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import java.io.File
import kotlin.test.*
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import uk.co.pstesting.tracker.sheets.*
import uk.co.pstesting.tracker.workout.*

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class SheetsSyncTest {
    @get:Rule val dir = TemporaryFolder()
    private lateinit var a: TrackerDatabase
    private lateinit var b: TrackerDatabase
    private lateinit var repo: WorkoutRepository
    private lateinit var other: WorkoutRepository
    private val remote = MemorySheets()
    private val book = "example_workbook"

    private fun database(name: String) =
        Room.databaseBuilder(
                ApplicationProvider.getApplicationContext<Context>(),
                TrackerDatabase::class.java,
                File(dir.root, name).absolutePath,
            )
            .addMigrations(
                TrackerDatabase.MIGRATION_1_2,
                TrackerDatabase.MIGRATION_2_3,
                TrackerDatabase.MIGRATION_3_4,
                TrackerDatabase.MIGRATION_4_5,
            )
            .allowMainThreadQueries()
            .build()

    @Before
    fun setup(): Unit = runBlocking {
        a = database("a.db")
        b = database("b.db")
        repo = WorkoutRepository(a)
        other = WorkoutRepository(b)
        val plans = listOf(examplePlan(), examplePlan("example_b", 5.0))
        repo.replaceCatalogue(book, plans)
        other.replaceCatalogue(book, plans)
    }

    @After
    fun cleanup() {
        a.close()
        b.close()
    }

    private suspend fun recorded(): String {
        val id = repo.startSession("example_a", "example_workout")
        val ex = repo.sessionDetails(id)!!.exercises.single().sessionExerciseId
        for (n in 1..3) for (side in listOf(LEFT, RIGHT)) repo.saveSet(
            ex,
            n,
            side,
            SetInput(12.5, 12, "=literal note"),
            true,
        )
        repo.finishSession(id, "Session notes")
        return id
    }

    @Test
    fun `terminal snapshot and fixed ranges survive reopen and upload without duplicate rows`():
        Unit = runBlocking {
        val id = recorded()
        val queued = a.trackerDao().outboxForWorkbook(book).single()
        a.close()
        a = database("a.db")
        repo = WorkoutRepository(a)
        assertEquals(queued, a.trackerDao().outboxForWorkbook(book).single())
        SyncStore(a).sync(book, remote)
        SyncStore(a).sync(book, remote)
        assertTrue(a.trackerDao().outboxForWorkbook(book).isEmpty())
        assertEquals("Synced", repo.sessionDetails(id)!!.session.syncState)
        val docs = JournalSync(remote).read(book)
        assertEquals(1, docs.size)
        val wire = SyncCodec.decode(docs.single(), book)
        assertEquals(6, wire.sets.size)
        assertEquals("=literal note", wire.sets.first().notes)
        assertEquals(repo.sessionDetails(id)!!.exercises, wire.exercises)
    }

    @Test
    fun `second phone imports closed snapshots read only and uses their actual history`(): Unit =
        runBlocking {
            val id = recorded()
            SyncStore(a).sync(book, remote)
            SyncStore(b).sync(book, remote)
            val shared = other.sessionDetails(id)!!
            assertEquals("Shared", shared.session.syncState)
            assertEquals(6, shared.sets.size)
            val next = other.sessionDetails(other.startSession("example_a", "example_workout"))!!
            assertEquals(13.5, next.exercises.single().suggestedWeightKg)
            assertEquals(id, next.exercises.single().suggestionSourceSessionId)
            assertFailsWith<WorkoutFailure> { other.discardSession(id) }
            assertFailsWith<WorkoutFailure> { other.saveNotes(id, "Different writer") }
            SyncStore(b).sync(book, remote)
            assertEquals(next, other.sessionDetails(next.session.sessionId))
        }

    @Test
    fun `lost response reconciles committed fixed cells after restart`(): Unit = runBlocking {
        val id = recorded()
        remote.loseDataResponse = true
        assertFailsWith<ProbeFailure> { SyncStore(a).sync(book, remote) }
        val op = a.trackerDao().outboxForWorkbook(book).single()
        assertEquals(1, op.attempts)
        a.close()
        a = database("a.db")
        repo = WorkoutRepository(a)
        SyncStore(a).sync(book, remote)
        assertEquals("Synced", repo.sessionDetails(id)!!.session.syncState)
        assertEquals(1, JournalSync(remote).read(book).size)
        assertTrue(a.trackerDao().outboxForWorkbook(book).isEmpty())
    }

    @Test
    fun `retry before an old delayed request arrives writes the same cells only`(): Unit =
        runBlocking {
            recorded()
            remote.delayDataWrite = true
            assertFailsWith<ProbeFailure> { SyncStore(a).sync(book, remote) }
            val held = requireNotNull(remote.held)
            SyncStore(a).sync(book, remote)
            remote.apply(held)
            assertEquals(1, JournalSync(remote).read(book).size)
            assertEquals(
                6,
                SyncCodec.decode(JournalSync(remote).read(book).single(), book).sets.size,
            )
        }

    @Test
    fun `discard tombstone wins even when an older upload arrives afterwards`(): Unit =
        runBlocking {
            val id = recorded()
            remote.delayDataWrite = true
            assertFailsWith<ProbeFailure> { SyncStore(a).sync(book, remote) }
            val held = requireNotNull(remote.held)
            repo.discardSession(id)
            assertNull(repo.sessionDetails(id))
            assertTrue(a.trackerDao().outboxForWorkbook(book).single().deleted)
            SyncStore(a).sync(book, remote)
            remote.apply(held)
            assertTrue(JournalSync(remote).read(book).single().deleted)
            SyncStore(b).sync(book, remote)
            assertNull(other.sessionDetails(id))
        }

    @Test
    fun `discard during an in flight upload cannot recreate the local session or stale outbox`():
        Unit = runBlocking {
        val id = recorded()
        remote.beforeDataWrite = { runBlocking { repo.discardSession(id) } }
        SyncStore(a).sync(book, remote)
        assertNull(repo.sessionDetails(id))
        assertTrue(a.trackerDao().outboxForWorkbook(book).single().deleted)
        SyncStore(a).sync(book, remote)
        assertTrue(a.trackerDao().outboxForWorkbook(book).isEmpty())
        assertTrue(JournalSync(remote).read(book).single().deleted)
    }

    @Test
    fun `owner discard removes imported history on the other phone after verification`(): Unit =
        runBlocking {
            val id = recorded()
            SyncStore(a).sync(book, remote)
            SyncStore(b).sync(book, remote)
            assertNotNull(other.sessionDetails(id))
            repo.discardSession(id)
            SyncStore(a).sync(book, remote)
            SyncStore(b).sync(book, remote)
            assertNull(other.sessionDetails(id))
            assertNotNull(b.trackerDao().deletion(book, id))
        }

    @Test
    fun `never sent discard removes its queued snapshot without uploading private rows`(): Unit =
        runBlocking {
            val id = recorded()
            repo.discardSession(id)
            assertTrue(a.trackerDao().outboxForWorkbook(book).isEmpty())
            SyncStore(a).sync(book, remote)
            assertTrue(JournalSync(remote).read(book).isEmpty())
        }

    @Test
    fun `journal tampering blocks history import and keeps the last local cache intact`(): Unit =
        runBlocking {
            val id = recorded()
            SyncStore(a).sync(book, remote)
            val writer = a.trackerDao().settings()!!.writerDeviceId
            remote.set("ET4S_$writer", 1, 13, "wrong checksum")
            val cache = b.trackerDao().catalogue()
            assertFailsWith<SyncFailure> { SyncStore(b).sync(book, remote) }
            assertNull(other.sessionDetails(id))
            assertEquals(cache, b.trackerDao().catalogue())
        }

    @Test
    fun `conflicting allocated cells are never overwritten on retry`(): Unit = runBlocking {
        recorded()
        remote.delayDataWrite = true
        assertFailsWith<ProbeFailure> { SyncStore(a).sync(book, remote) }
        val writer = a.trackerDao().settings()!!.writerDeviceId
        remote.set("ET4S_$writer", 1, 0, "another_session")
        assertFailsWith<SyncFailure> { SyncStore(a).sync(book, remote) }
        assertEquals("another_session", remote.rows("ET4S_$writer")[1][0])
        assertEquals(1, a.trackerDao().outboxForWorkbook(book).size)
    }

    @Test
    fun `finish and cancel roll back if the durable queue cannot be stored`(): Unit = runBlocking {
        val id = repo.startSession("example_a", "example_workout")
        val before = repo.sessionDetails(id)
        a.openHelper.writableDatabase.execSQL(
            "CREATE TRIGGER fail_queue BEFORE INSERT ON sync_outbox BEGIN SELECT RAISE(ABORT,'storage failure'); END"
        )
        assertFailsWith<Exception> { repo.finishSession(id, "Not committed") }
        assertEquals(before, repo.sessionDetails(id))
        assertFailsWith<Exception> { repo.cancelSession(id, "Not committed") }
        assertEquals(before, repo.sessionDetails(id))
        assertEquals(id, a.trackerDao().activeSession("example_a")!!.sessionId)
    }

    @Test
    fun `syncing a different workbook cannot move or acknowledge another book queue`(): Unit =
        runBlocking {
            recorded()
            val before = a.trackerDao().outboxForWorkbook(book).single()
            val secondBook = MemorySheets()
            SyncStore(a).sync("another_book", secondBook)
            assertEquals(before, a.trackerDao().outboxForWorkbook(book).single())
            assertTrue(JournalSync(secondBook).read("another_book").isEmpty())
        }
}
