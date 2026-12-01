package uk.co.pstesting.tracker.data

import androidx.room.withTransaction
import java.time.Clock
import java.time.ZoneId
import java.util.UUID
import uk.co.pstesting.tracker.workout.*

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
    val uploads = dao.observeOutbox()
    fun session(id: String) = dao.observeSession(id)
    suspend fun sessionDetails(id: String) = dao.sessionDetails(id)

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
        startInTransaction(personId, workoutId)
    }

    /** Start/resume both people atomically, retaining independent session and exercise IDs. */
    suspend fun startTogether(firstPerson: String, firstWorkout: String, secondPerson: String, secondWorkout: String): List<String> = database.withTransaction {
        if (firstPerson == secondPerson) throw WorkoutFailure("Choose two different participants.")
        val ids = listOf(startInTransaction(firstPerson, firstWorkout), startInTransaction(secondPerson, secondWorkout))
        val sessions = ids.map { requireNotNull(dao.session(it)) }
        val groups = sessions.mapNotNull { it.trainingGroupId }.distinct()
        if (groups.size > 1) throw WorkoutFailure("These sessions already belong to different training pairs. Finish or cancel those sessions first.")
        val group = groups.singleOrNull() ?: newId()
        if (dao.sessionsInGroup(group).any { it.sessionId !in ids }) throw WorkoutFailure("An active session already belongs to another training pair. Resume, finish or cancel it first.")
        sessions.filter { it.trainingGroupId != group }.forEach { dao.updateSession(it.copy(trainingGroupId = group, revision = it.revision + 1)) }
        dao.putSettings(settingsInTransaction().copy(selectedPersonId = firstPerson))
        ids
    }

    private suspend fun startInTransaction(personId: String, workoutId: String): String {
        val catalogue = dao.catalogue() ?: throw WorkoutFailure("Refresh workouts while online before starting your first session.")
        val existing = dao.activeSession(personId)?.let { dao.session(it.sessionId) }
        if (existing != null) {
            if (existing.workoutId == workoutId && existing.workbookId == catalogue.catalogue.workbookId) return existing.sessionId
            throw WorkoutFailure("Resume, finish or cancel this person's active session before starting another workout.")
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
        dao.insertExercises(plans.map { plan ->
            val increase = dao.progressionPreference(session.workbookId, personId, plan.exerciseId, plan.loadConvention())?.increaseKg ?: plan.defaultIncreaseKg
            val history = dao.history(session.workbookId, personId, plan.exerciseId).map { row ->
                PreviousPerformance(row.session.sessionId, row.session.startedAt,
                    row.session.status == SessionEntity.COMPLETED && row.session.completedAt != null,
                    row.exercise.status, row.exercise.plan, row.sets.map { RecordedSet(it.setNumber, it.side, it.weightKg, it.reps, it.status, it.setType) }, row.session.completedAt, row.exercise.actualOrder)
            }
            val suggestion = suggestWeight(plan, history, increase)
            SessionExerciseEntity(newId(), session.sessionId, 0, suggestedWeightKg = suggestion.weightKg,
                suggestionSourceSessionId = suggestion.sourceSessionId, suggestionSourceStartedAt = suggestion.sourceStartedAt,
                suggestionReason = suggestion.reason, previousResults = suggestion.previousResults, suggestionIncreaseKg = suggestion.appliedIncreaseKg, nextIncreaseKg = increase, plan = plan)
        })
        dao.insertActiveSession(ActiveSessionEntity(personId, session.sessionId))
        dao.putSettings(settingsInTransaction().copy(selectedPersonId = personId))
        return session.sessionId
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
        if (session.status != SessionEntity.ACTIVE) throw WorkoutFailure("Only an active workout can be finished.")
        dao.updateSession(session.copy(status = SessionEntity.COMPLETED, completedAt = clock.millis(), notes = notes, revision = session.revision + 1, syncState = "Queued"))
        dao.clearActiveSession(session.personId, id)
        enqueueSnapshot(dao, requireNotNull(dao.sessionDetails(id)))
    }

    suspend fun finishTogether(notesBySession: Map<String, String>) = database.withTransaction {
        if (notesBySession.size != 2) throw WorkoutFailure("Choose two active workouts.")
        val sessions = notesBySession.keys.map { dao.session(it) ?: throw WorkoutFailure("Workout no longer available.") }
        val group = sessions.first().trainingGroupId
        if (group == null || sessions.any { it.trainingGroupId != group || it.status != SessionEntity.ACTIVE } ||
            dao.sessionsInGroup(group).map { it.sessionId }.toSet() != notesBySession.keys)
            throw WorkoutFailure("These workouts are no longer an active training pair.")
        sessions.forEach { finishSession(it.sessionId, notesBySession.getValue(it.sessionId)) }
    }

    /** Persist a chosen load even before the first rep, using one unfinished slot. */
    suspend fun setWorkingWeight(exerciseId: String, kg: Double?) = database.withTransaction {
        val (exercise, _) = editableExercise(exerciseId)
        val rows = dao.sets(exerciseId).filter { it.setType == WORKING }
        if (rows.isEmpty()) {
            saveSet(exerciseId, 1, exercise.plan.sides().first(), SetInput(kg, null), false)
        } else for (row in rows) {
            val complete = kg != null && row.reps != null && (row.status == COMPLETED || row.weightKg == null)
            saveSet(exerciseId, row.setNumber, row.side, SetInput(kg, row.reps, row.notes), complete)
        }
    }

    /** Cancel retains recorded work but releases only this participant's active-session slot. */
    suspend fun cancelSession(id: String, notes: String) = database.withTransaction {
        val session = dao.session(id) ?: throw WorkoutFailure("Session not found on this phone.")
        if (session.status == SessionEntity.CANCELLED) return@withTransaction
        if (session.status != SessionEntity.ACTIVE) throw WorkoutFailure("Only an active workout can be cancelled.")
        if (session.syncState != SessionEntity.LOCAL_ONLY) throw WorkoutFailure("This workout may have shared data and cannot be cancelled locally.")
        dao.updateSession(session.copy(status = SessionEntity.CANCELLED, completedAt = null, cancelledAt = clock.millis(),
            notes = notes, revision = session.revision + 1, syncState = "Queued"))
        dao.clearActiveSession(session.personId, id)
        enqueueSnapshot(dao, requireNotNull(dao.sessionDetails(id)))
    }

    /** Foreign-key cascades remove this local session's exercises, sets and active slot atomically. */
    suspend fun discardSession(id: String) = database.withTransaction {
        val session = dao.session(id) ?: return@withTransaction false
        val writer = settingsInTransaction().writerDeviceId
        if(session.writerDeviceId != writer || (session.status == SessionEntity.ACTIVE && session.syncState != SessionEntity.LOCAL_ONLY)) throw WorkoutFailure("Only the recording phone can discard this session.")
        if(session.status !in listOf(SessionEntity.ACTIVE,SessionEntity.COMPLETED,SessionEntity.CANCELLED)) throw WorkoutFailure("This session cannot be discarded in its current state.")
        val pending=dao.sessionOutbox(id)
        val mayBeRemote=session.syncState=="Synced" || pending.any{it.attempts>0}
        pending.forEach{dao.deleteOutbox(it.operationId)}
        val revision=session.revision+1
        dao.putDeletion(SyncDeletion(session.workbookId,id,revision,writer))
        if(mayBeRemote) {
            val tombstone=session.copy(status="Discarded",revision=revision,operationId=newId())
            enqueueSnapshot(dao,SessionWithExercises(tombstone,emptyList()),deleted=true)
        }
        dao.deleteSession(id)
        mayBeRemote
    }

    /** A saved slot keeps its ID; edits and double taps cannot create extra sets. */
    suspend fun saveSet(exerciseId: String, number: Int, side: String, input: SetInput, complete: Boolean) = database.withTransaction {
        val (exercise, session) = editableExercise(exerciseId)
        if (exercise.status == SKIPPED) throw WorkoutFailure("Undo skip before recording this exercise.")
        validateSetInput(exercise.plan, number, side, input, complete)
        val old = dao.set(exerciseId, number, side)
        val status = if (complete) COMPLETED else DRAFT
        if (old != null && old.weightKg == input.weightKg && old.reps == input.reps && old.notes == input.notes && old.status == status) return@withTransaction
        dao.putSet(SetResultEntity(old?.setId ?: newId(), exerciseId, number, side, input.weightKg, input.reps,
            status, clock.millis(), (old?.revision ?: 0) + 1, input.notes))
        val order = when {
            exercise.actualOrder > 0 -> exercise.actualOrder
            complete -> dao.exercises(session.sessionId).maxOf { it.actualOrder } + 1
            else -> 0
        }
        dao.updateExercise(exercise.copy(actualOrder = order, status = exerciseStatus(exercise), revision = exercise.revision + 1))
        dao.updateSession(session.copy(revision = session.revision + 1))
    }

    suspend fun setSkipped(exerciseId: String, skipped: Boolean) = database.withTransaction {
        val (exercise, session) = editableExercise(exerciseId)
        val status = if (skipped) SKIPPED else exerciseStatus(exercise)
        if (exercise.status != status) {
            dao.updateExercise(exercise.copy(status = status, revision = exercise.revision + 1))
            dao.updateSession(session.copy(revision = session.revision + 1))
        }
    }

    suspend fun saveExerciseNotes(exerciseId: String, notes: String) = database.withTransaction {
        val (exercise, session) = editableExercise(exerciseId)
        if (exercise.notes != notes) {
            dao.updateExercise(exercise.copy(notes = notes, revision = exercise.revision + 1))
            dao.updateSession(session.copy(revision = session.revision + 1))
        }
    }

    /** This changes future-session policy, never the frozen suggestion or existing set loads. */
    suspend fun setNextIncrease(exerciseId: String, increaseKg: Double) = database.withTransaction {
        val (exercise, session) = editableExercise(exerciseId)
        require(increaseKg.isFinite() && increaseKg > 0) { "The next increase must be a finite value greater than zero kg." }
        if (exercise.plan.progression != "3 x 12" || exercise.plan.weightBasis == "Bodyweight") throw WorkoutFailure("This exercise uses manual progression.")
        dao.putProgressionPreference(ProgressionPreference(session.workbookId, session.personId, exercise.plan.exerciseId, exercise.plan.loadConvention(), increaseKg))
        if (exercise.nextIncreaseKg != increaseKg) {
            dao.updateExercise(exercise.copy(nextIncreaseKg = increaseKg, revision = exercise.revision + 1))
            dao.updateSession(session.copy(revision = session.revision + 1))
        }
    }

    suspend fun resetNextIncrease(exerciseId: String) = database.withTransaction {
        val (exercise, session) = editableExercise(exerciseId)
        if (exercise.plan.progression != "3 x 12" || exercise.plan.weightBasis == "Bodyweight") throw WorkoutFailure("This exercise uses manual progression.")
        dao.clearProgressionPreference(session.workbookId, session.personId, exercise.plan.exerciseId, exercise.plan.loadConvention())
        val currentPlan = dao.catalogue()?.takeIf { it.catalogue.workbookId == session.workbookId }?.plans
            ?.map { it.plan }?.find { it.planId == exercise.plan.planId && it.loadConvention() == exercise.plan.loadConvention() }
        val increase = currentPlan?.defaultIncreaseKg ?: exercise.plan.defaultIncreaseKg
        if (exercise.nextIncreaseKg != increase) {
            dao.updateExercise(exercise.copy(nextIncreaseKg = increase, revision = exercise.revision + 1))
            dao.updateSession(session.copy(revision = session.revision + 1))
        }
    }

    private suspend fun editableExercise(id: String): Pair<SessionExerciseEntity, SessionEntity> {
        val exercise = dao.exercise(id) ?: throw WorkoutFailure("Exercise not found in this session.")
        val session = dao.session(exercise.sessionId) ?: throw WorkoutFailure("Session not found on this phone.")
        if (session.status != SessionEntity.ACTIVE) throw WorkoutFailure("This session is already finished. Its results are read-only.")
        return exercise to session
    }

    private suspend fun exerciseStatus(exercise: SessionExerciseEntity): String {
        val sets = dao.sets(exercise.sessionExerciseId)
        val complete = (1..exercise.plan.workingSets).all { number -> exercise.plan.sides().all { side ->
            sets.any { it.setNumber == number && it.side == side && it.status == COMPLETED && it.setType == WORKING && it.weightKg != null && it.reps != null }
        } }
        return when { complete -> COMPLETED; sets.isNotEmpty() -> IN_PROGRESS; else -> PLANNED }
    }

    private suspend fun settingsInTransaction(): LocalSettingsEntity = dao.settings()
        ?: LocalSettingsEntity(writerDeviceId = newId()).also { dao.putSettings(it) }
    private fun newId() = UUID.randomUUID().toString()
}
