package uk.co.pstesting.tracker.data

import androidx.room.Entity
import androidx.room.PrimaryKey
import androidx.room.withTransaction
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import uk.co.pstesting.tracker.sheets.*

@Entity(tableName = "sync_layouts", primaryKeys = ["workbookId", "writerId"])
data class SyncLayout(
    val workbookId: String,
    val writerId: String,
    val sessionSheet: Int,
    val exerciseSheet: Int,
    val setSheet: Int,
    val nextSessionRow: Int = 1,
    val nextExerciseRow: Int = 1,
    val nextSetRow: Int = 1,
) {
    fun wire() = JournalLayout(writerId, sessionSheet, exerciseSheet, setSheet)
}

@Entity(tableName = "sync_outbox")
data class SyncOutbox(
    @PrimaryKey val operationId: String,
    val workbookId: String,
    val sessionId: String,
    val revision: Int,
    val deleted: Boolean,
    val operation: String,
    val attempts: Int = 0,
    val error: String = "",
)

@Entity(tableName = "sync_deletions", primaryKeys = ["workbookId", "sessionId"])
data class SyncDeletion(
    val workbookId: String,
    val sessionId: String,
    val revision: Int,
    val writerId: String,
)

/**
 * Used only inside the repository's database transaction, including migration backfill on first
 * sync.
 */
suspend fun enqueueSnapshot(
    dao: TrackerDao,
    details: SessionWithExercises,
    deleted: Boolean = false,
) {
    val s = details.session
    if (dao.outboxOperation(s.operationId) != null) return
    val layout =
        dao.syncLayout(s.workbookId, s.writerDeviceId)
            ?: run {
                val ids = mutableSetOf<Int>()
                while (ids.size < 3) ids.add((1..Int.MAX_VALUE).random())
                ids.toList().let { SyncLayout(s.workbookId, s.writerDeviceId, it[0], it[1], it[2]) }
            }
    val op =
        JournalOperation(
            s.workbookId,
            layout.wire(),
            layout.nextSessionRow,
            layout.nextExerciseRow,
            layout.nextSetRow,
            SyncCodec.encode(details, deleted),
        )
    dao.putLayout(
        layout.copy(
            nextSessionRow = layout.nextSessionRow + 1,
            nextExerciseRow = layout.nextExerciseRow + if (deleted) 0 else details.exercises.size,
            nextSetRow = layout.nextSetRow + if (deleted) 0 else details.sets.size,
        )
    )
    dao.putOutbox(
        SyncOutbox(s.operationId, s.workbookId, s.sessionId, s.revision, deleted, op.json())
    )
}

class SyncStore(private val database: TrackerDatabase) {
    private val dao = database.trackerDao()
    private val mutex = Mutex()

    suspend fun sync(workbook: String, transport: SheetsTransport): String =
        mutex.withLock {
            val writer =
                database.withTransaction {
                    val settings =
                        dao.settings()
                            ?: throw WorkoutFailure("Refresh workouts before enabling sync.")
                    // ET-1 through ET-3a ended sessions existed before an outbox. Queue them
                    // without changing their IDs.
                    dao.terminalSessions(workbook)
                        .filter {
                            it.writerDeviceId == settings.writerDeviceId &&
                                it.syncState == SessionEntity.LOCAL_ONLY
                        }
                        .forEach {
                            enqueueSnapshot(dao, requireNotNull(dao.sessionDetails(it.sessionId)))
                            dao.updateSession(it.copy(syncState = "Queued"))
                        }
                    if (dao.syncLayout(workbook, settings.writerDeviceId) == null) {
                        val ids = mutableSetOf<Int>()
                        while (ids.size < 3) ids.add((1..Int.MAX_VALUE).random())
                        dao.putLayout(
                            ids.toList().let {
                                SyncLayout(workbook, settings.writerDeviceId, it[0], it[1], it[2])
                            }
                        )
                    }
                    settings.writerDeviceId
                }
            val journal = JournalSync(transport)
            journal.ensure(workbook, requireNotNull(dao.syncLayout(workbook, writer)).wire())
            var uploaded = 0
            for (item in dao.outboxForWorkbook(workbook)) {
                try {
                    val claimed =
                        database.withTransaction {
                            val current =
                                dao.outboxOperation(item.operationId)
                                    ?: return@withTransaction false
                            dao.putOutbox(current.copy(attempts = current.attempts + 1, error = ""))
                            true
                        }
                    if (!claimed) continue
                    journal.publish(JournalOperation.parse(item.operation))
                    database.withTransaction {
                        dao.deleteOutbox(item.operationId)
                        dao.session(item.sessionId)
                            ?.takeIf { it.revision == item.revision && it.writerDeviceId == writer }
                            ?.let { dao.updateSession(it.copy(syncState = "Synced")) }
                    }
                    uploaded++
                } catch (error: Exception) {
                    database.withTransaction {
                        dao.outboxOperation(item.operationId)?.let { current ->
                            dao.putOutbox(
                                current.copy(
                                    error =
                                        if (error is SyncFailure || error is ProbeFailure)
                                            error.message.orEmpty()
                                        else "Connection interrupted; upload stays queued."
                                )
                            )
                        }
                    }
                    throw error
                }
            }
            val documents = journal.read(workbook)
            val decoded =
                documents.map {
                    it to SyncCodec.decode(it, workbook)
                } // validate the entire download before changing local history
            database.withTransaction {
                for ((document, details) in decoded) {
                    val incoming = details.session
                    val existing = dao.session(incoming.sessionId)
                    val removed = dao.deletion(workbook, incoming.sessionId)
                    if (removed != null && removed.revision >= incoming.revision) continue
                    if (
                        existing != null &&
                            (existing.workbookId != workbook ||
                                existing.writerDeviceId != incoming.writerDeviceId)
                    )
                        throw WorkoutFailure(
                            "A shared session has conflicting ownership. Local history was kept."
                        )
                    if (document.deleted) {
                        if (existing?.status == SessionEntity.ACTIVE)
                            throw WorkoutFailure(
                                "A remote deletion conflicts with an active session. Local data was kept."
                            )
                        if (existing != null && existing.revision >= incoming.revision)
                            throw WorkoutFailure("A deletion has an invalid revision.")
                        dao.putDeletion(
                            SyncDeletion(
                                workbook,
                                incoming.sessionId,
                                incoming.revision,
                                incoming.writerDeviceId,
                            )
                        )
                        dao.deleteSession(incoming.sessionId)
                        continue
                    }
                    if (existing != null) {
                        if (existing.revision > incoming.revision) continue
                        if (
                            !equivalentDocument(
                                SyncCodec.encode(
                                    requireNotNull(dao.sessionDetails(existing.sessionId))
                                ),
                                document.raw,
                            )
                        )
                            throw WorkoutFailure(
                                "Shared history differs from an existing session. Local results were kept."
                            )
                        continue
                    }
                    if (incoming.writerDeviceId == writer)
                        throw WorkoutFailure(
                            "This device's session is missing locally. Review device ownership before restoring it."
                        )
                    for (exercise in details.exercises) if (
                        dao.exercise(exercise.sessionExerciseId) != null
                    )
                        throw WorkoutFailure("Shared exercise IDs conflict with local data.")
                    for (result in details.sets) if (dao.setById(result.setId) != null)
                        throw WorkoutFailure("Shared set IDs conflict with local data.")
                    if (dao.person(incoming.personId) == null)
                        dao.putPeople(
                            listOf(PersonEntity(incoming.personId, incoming.personName, false))
                        )
                    dao.insertSession(incoming.copy(syncState = "Shared"))
                    dao.insertExercises(details.exercises)
                    details.sets.forEach { dao.putSet(it) }
                }
            }
            "Sync complete: $uploaded operations verified; ${documents.count{!it.deleted}} shared sessions checked."
        }
}
