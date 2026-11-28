package uk.co.pstesting.tracker.data

import androidx.room.withTransaction
import java.time.Clock
import java.time.ZoneId
import java.util.UUID
import uk.co.pstesting.tracker.workout.WorkoutAssignment
import uk.co.pstesting.tracker.workout.validateCatalogue

class WorkoutFailure(message: String) : Exception(message)

class WorkoutRepository(
    private val database: TrackerDatabase,
    private val clock: Clock = Clock.systemUTC(),
    private val zoneProvider: () -> ZoneId = { ZoneId.systemDefault() },
) {
    private val dao = database.trackerDao()
    val catalogue = dao.observeCatalogue()
    val people = dao.observePeople()
    val settings = dao.observeSettings()
    val sessions = dao.observeSessions()
    fun session(id: String) = dao.observeSession(id)

    /** A failed download/validation never reaches this transaction or replaces the last good cache. */
    suspend fun replaceCatalogue(workbookId: String, assignments: List<WorkoutAssignment>) {
        validateCatalogue(assignments)
        database.withTransaction {
            dao.retirePeople()
            dao.putPeople(assignments.groupBy { it.personId }.map { (id, rows) -> PersonEntity(id, rows.first().personName, true) })
            dao.clearPlans()
            dao.putCatalogue(CatalogueEntity(workbookId = workbookId, refreshedAt = clock.millis(), revisionId = newId()))
            dao.insertPlans(assignments.map { CachedPlanEntity(id = it.planId, plan = it) })
            val settings = settingsInTransaction()
            if (settings.selectedPersonId == null) dao.putSettings(settings.copy(selectedPersonId = assignments.first().personId))
        }
    }

    suspend fun selectPerson(id: String) = database.withTransaction {
        if (dao.person(id) == null) throw WorkoutFailure("This person is not available on this phone.")
        dao.putSettings(settingsInTransaction().copy(selectedPersonId = id))
    }

    /** One transaction, plus a primary-key slot per person, prevents duplicate active sessions. */
    suspend fun startSession(personId: String, workoutId: String): String = database.withTransaction {
        val catalogue = dao.catalogue() ?: throw WorkoutFailure("Refresh workouts while online before starting your first session.")
        val existing = dao.activeSession(personId)?.let { dao.session(it.sessionId) }
        if (existing != null) {
            if (existing.workoutId == workoutId && existing.workbookId == catalogue.catalogue.workbookId) return@withTransaction existing.sessionId
            throw WorkoutFailure("Resume or finish this person's active session before starting another workout.")
        }
        val plans = catalogue.plans.map { it.plan }.filter { it.personId == personId && it.workoutId == workoutId && it.active }.sortedBy { it.plannedOrder }
        if (plans.isEmpty()) throw WorkoutFailure("This workout has no active exercises in the cached plan. Refresh workouts if it has changed.")
        val started = clock.instant()
        val zone = zoneProvider()
        val session = SessionEntity(sessionId = newId(), personId = personId, personName = plans.first().personName,
            workbookId = catalogue.catalogue.workbookId, workoutId = workoutId, workoutName = plans.first().workoutName,
            catalogueRevisionId = catalogue.catalogue.revisionId, startedAt = started.toEpochMilli(),
            sessionDate = started.atZone(zone).toLocalDate().toString(), timeZone = zone.id,
            writerDeviceId = settingsInTransaction().writerDeviceId, operationId = newId())
        dao.insertSession(session)
        dao.insertExercises(plans.mapIndexed { index, plan -> SessionExerciseEntity(newId(), session.sessionId, index + 1, plan = plan) })
        dao.insertActiveSession(ActiveSessionEntity(personId, session.sessionId))
        dao.putSettings(settingsInTransaction().copy(selectedPersonId = personId))
        session.sessionId
    }

    suspend fun saveNotes(id: String, notes: String) = database.withTransaction {
        val session = dao.session(id) ?: throw WorkoutFailure("Session not found on this phone.")
        if (session.status != SessionEntity.ACTIVE) throw WorkoutFailure("This session is already finished.")
        if (session.notes != notes) dao.updateSession(session.copy(notes = notes, revision = session.revision + 1))
    }

    /** Completion and releasing the active slot are atomic and repeat completion is idempotent. */
    suspend fun finishSession(id: String, notes: String) = database.withTransaction {
        val session = dao.session(id) ?: throw WorkoutFailure("Session not found on this phone.")
        if (session.status == SessionEntity.COMPLETED) return@withTransaction
        dao.updateSession(session.copy(status = SessionEntity.COMPLETED, completedAt = clock.millis(), notes = notes, revision = session.revision + 1))
        dao.clearActiveSession(session.personId, id)
    }

    private suspend fun settingsInTransaction(): LocalSettingsEntity = dao.settings()
        ?: LocalSettingsEntity(writerDeviceId = newId()).also { dao.putSettings(it) }
    private fun newId() = UUID.randomUUID().toString()
}
