package uk.co.pstesting.tracker.data

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import org.json.JSONArray
import org.json.JSONObject
import uk.co.pstesting.tracker.sheets.SharedDocument
import uk.co.pstesting.tracker.sheets.sameGrid
import uk.co.pstesting.tracker.workout.*

private fun obj(vararg pairs: Pair<String, Any?>) =
    JSONObject().apply { pairs.forEach { (k, v) -> put(k, v ?: JSONObject.NULL) } }

private fun JSONObject.s(k: String) = get(k) as String

private fun JSONObject.n(k: String): Number =
    (get(k) as Number).also { require(it.toDouble().isFinite()) }

private fun JSONObject.i(k: String) =
    n(k).let {
        require(
            it.toDouble() % 1.0 == 0.0 &&
                it.toDouble() in Int.MIN_VALUE.toDouble()..Int.MAX_VALUE.toDouble()
        )
        it.toInt()
    }

private fun JSONObject.l(k: String) =
    n(k).let {
        require(it.toDouble() % 1.0 == 0.0)
        it.toLong()
    }

private fun JSONObject.d(k: String) = n(k).toDouble()

private fun JSONObject.ns(k: String): String? = if (isNull(k)) null else s(k)

private fun JSONObject.nl(k: String): Long? = if (isNull(k)) null else l(k)

private fun JSONObject.nd(k: String): Double? = if (isNull(k)) null else d(k)

private fun JSONObject.ni(k: String): Int? = if (isNull(k)) null else i(k)

/**
 * Full frozen snapshots travel beside the typed review rows; tokens and phone-local state do not.
 */
object SyncCodec {
    private fun session(s: SessionEntity) =
        obj(
            "id" to s.sessionId,
            "personId" to s.personId,
            "personName" to s.personName,
            "workbookId" to s.workbookId,
            "workoutId" to s.workoutId,
            "workoutName" to s.workoutName,
            "catalogueRevisionId" to s.catalogueRevisionId,
            "startedAt" to s.startedAt,
            "sessionDate" to s.sessionDate,
            "timeZone" to s.timeZone,
            "status" to s.status,
            "completedAt" to s.completedAt,
            "cancelledAt" to s.cancelledAt,
            "notes" to s.notes,
            "writer" to s.writerDeviceId,
            "revision" to s.revision,
            "operationId" to s.operationId,
            "trainingGroupId" to s.trainingGroupId,
        )

    private fun plan(p: WorkoutAssignment) =
        obj(
            "planId" to p.planId,
            "personId" to p.personId,
            "personName" to p.personName,
            "workoutId" to p.workoutId,
            "workoutName" to p.workoutName,
            "order" to p.plannedOrder,
            "pair" to p.pair,
            "exerciseId" to p.exerciseId,
            "name" to p.exerciseName,
            "weight" to p.startingWeightKg,
            "basis" to p.weightBasis,
            "equipment" to p.equipment,
            "count" to p.equipmentCount,
            "mode" to p.repetitionMode,
            "sets" to p.workingSets,
            "reps" to p.targetReps,
            "increase" to p.defaultIncreaseKg,
            "progression" to p.progression,
            "active" to p.active,
            "notes" to p.notes,
        )

    private fun exercise(e: SessionExerciseEntity) =
        obj(
            "id" to e.sessionExerciseId,
            "sessionId" to e.sessionId,
            "order" to e.actualOrder,
            "status" to e.status,
            "revision" to e.revision,
            "notes" to e.notes,
            "suggested" to e.suggestedWeightKg,
            "sourceId" to e.suggestionSourceSessionId,
            "sourceTime" to e.suggestionSourceStartedAt,
            "reason" to e.suggestionReason,
            "previous" to e.previousResults,
            "appliedIncrease" to e.suggestionIncreaseKg,
            "nextIncrease" to e.nextIncreaseKg,
            "plan" to plan(e.plan),
        )

    private fun set(s: SetResultEntity) =
        obj(
            "id" to s.setId,
            "exerciseId" to s.sessionExerciseId,
            "number" to s.setNumber,
            "side" to s.side,
            "weight" to s.weightKg,
            "reps" to s.reps,
            "status" to s.status,
            "at" to s.recordedAt,
            "revision" to s.revision,
            "notes" to s.notes,
            "type" to s.setType,
        )

    private fun rows(d: SessionWithExercises, deleted: Boolean): JSONObject {
        val s = d.session
        fun stamp(v: Long?) = v?.let { Instant.ofEpochMilli(it).toString() }
        return obj(
            "Sessions" to
                JSONArray()
                    .put(
                        JSONArray(
                            listOf(
                                s.sessionId,
                                s.personId,
                                s.workoutId,
                                s.workoutName,
                                stamp(s.startedAt),
                                stamp(s.completedAt),
                                s.sessionDate,
                                s.status,
                                s.writerDeviceId,
                                s.revision,
                                s.notes,
                                s.operationId,
                            )
                        )
                    ),
            "SessionExercises" to
                JSONArray(
                    if (deleted) emptyList<Any>()
                    else
                        d.exercises
                            .sortedBy { it.plan.plannedOrder }
                            .map { e ->
                                val p = e.plan
                                listOf(
                                    e.sessionExerciseId,
                                    e.sessionId,
                                    p.exerciseId,
                                    p.exerciseName,
                                    p.plannedOrder,
                                    e.actualOrder.takeIf { it > 0 },
                                    p.pair,
                                    e.status,
                                    p.weightBasis,
                                    p.equipment,
                                    p.equipmentCount,
                                    p.repetitionMode,
                                    p.workingSets,
                                    p.targetReps,
                                    p.defaultIncreaseKg,
                                    e.suggestedWeightKg,
                                    p.let { e.suggestionSourceSessionId },
                                    e.suggestionReason,
                                    e.notes,
                                    e.revision,
                                )
                            }
                ),
            "Sets" to
                JSONArray(
                    if (deleted) emptyList<Any>()
                    else
                        d.sets
                            .sortedWith(
                                compareBy<SetResultEntity> { it.sessionExerciseId }
                                    .thenBy { it.setNumber }
                                    .thenBy { it.side }
                            )
                            .map {
                                listOf(
                                    it.setId,
                                    it.sessionExerciseId,
                                    it.setNumber,
                                    it.side,
                                    it.weightKg,
                                    it.reps,
                                    it.setType,
                                    it.status,
                                    stamp(it.recordedAt),
                                    it.revision,
                                    it.notes,
                                )
                            }
                ),
        )
    }

    fun encode(details: SessionWithExercises, deleted: Boolean = false): String =
        obj(
                "protocol" to 1,
                "operationId" to details.session.operationId,
                "sessionId" to details.session.sessionId,
                "writer" to details.session.writerDeviceId,
                "revision" to details.session.revision,
                "deleted" to deleted,
                "rows" to rows(details, deleted),
                "session" to session(details.session),
                "exercises" to
                    JSONArray(if (deleted) emptyList<Any>() else details.exercises.map(::exercise)),
                "sets" to JSONArray(if (deleted) emptyList<Any>() else details.sets.map(::set)),
            )
            .toString()

    fun decode(document: SharedDocument, workbook: String): SessionWithExercises {
        val j = document.json
        val s = j.getJSONObject("session")
        val session =
            SessionEntity(
                s.s("id"),
                s.s("personId"),
                s.s("personName"),
                s.s("workbookId"),
                s.s("workoutId"),
                s.s("workoutName"),
                s.s("catalogueRevisionId"),
                s.l("startedAt"),
                s.s("sessionDate"),
                s.s("timeZone"),
                status = s.s("status"),
                completedAt = s.nl("completedAt"),
                cancelledAt = s.nl("cancelledAt"),
                notes = s.s("notes"),
                writerDeviceId = s.s("writer"),
                revision = s.i("revision"),
                operationId = s.s("operationId"),
                trainingGroupId = s.ns("trainingGroupId"),
            )
        require(
            session.workbookId == workbook &&
                session.sessionId == document.sessionId &&
                session.writerDeviceId == document.writer &&
                session.revision == document.revision &&
                session.operationId == j.s("operationId")
        )
        require(
            session.personId.isNotBlank() &&
                session.writerDeviceId.isNotBlank() &&
                session.revision > 0
        )
        LocalDate.parse(session.sessionDate)
        ZoneId.of(session.timeZone)
        require(
            if (document.deleted) session.status == "Discarded"
            else session.status in listOf(SessionEntity.COMPLETED, SessionEntity.CANCELLED)
        )
        if (session.status == SessionEntity.COMPLETED) require(session.completedAt != null)
        if (session.status == SessionEntity.CANCELLED) require(session.cancelledAt != null)
        val exercises =
            j.getJSONArray("exercises").let { a ->
                (0 until a.length()).map { index ->
                    val e = a.getJSONObject(index)
                    val p = e.getJSONObject("plan")
                    val plan =
                        WorkoutAssignment(
                            p.s("planId"),
                            p.s("personId"),
                            p.s("personName"),
                            p.s("workoutId"),
                            p.s("workoutName"),
                            p.i("order"),
                            p.s("pair"),
                            p.s("exerciseId"),
                            p.s("name"),
                            p.d("weight"),
                            p.s("basis"),
                            p.s("equipment"),
                            p.ni("count"),
                            p.s("mode"),
                            p.i("sets"),
                            p.i("reps"),
                            p.d("increase"),
                            p.s("progression"),
                            p.getBoolean("active"),
                            p.s("notes"),
                        )
                    require(
                        plan.personId == session.personId &&
                            plan.workoutId == session.workoutId &&
                            plan.workingSets > 0 &&
                            plan.targetReps > 0 &&
                            plan.startingWeightKg >= 0 &&
                            plan.defaultIncreaseKg >= 0
                    )
                    require(
                        plan.weightBasis in listOf("Combined", "Per implement", "Bodyweight") &&
                            plan.repetitionMode in listOf(TOGETHER, "Per side") &&
                            plan.progression in listOf("3 x 12", "Manual")
                    )
                    require(
                        e.s("sessionId") == session.sessionId &&
                            e.i("revision") > 0 &&
                            e.i("order") >= 0 &&
                            e.s("status") in listOf(PLANNED, IN_PROGRESS, COMPLETED, SKIPPED)
                    )
                    SessionExerciseEntity(
                        e.s("id"),
                        e.s("sessionId"),
                        e.i("order"),
                        status = e.s("status"),
                        revision = e.i("revision"),
                        notes = e.s("notes"),
                        suggestedWeightKg = e.nd("suggested"),
                        suggestionSourceSessionId = e.ns("sourceId"),
                        suggestionSourceStartedAt = e.nl("sourceTime"),
                        suggestionReason = e.s("reason"),
                        previousResults = e.s("previous"),
                        suggestionIncreaseKg = e.d("appliedIncrease"),
                        nextIncreaseKg = e.nd("nextIncrease"),
                        plan = plan,
                    )
                }
            }
        require(exercises.map { it.sessionExerciseId }.distinct().size == exercises.size)
        if (!document.deleted) validateCatalogue(exercises.map { it.plan })
        else require(exercises.isEmpty())
        val sets =
            j.getJSONArray("sets").let { a ->
                (0 until a.length()).map { index ->
                    val t = a.getJSONObject(index)
                    val result =
                        SetResultEntity(
                            t.s("id"),
                            t.s("exerciseId"),
                            t.i("number"),
                            t.s("side"),
                            t.nd("weight"),
                            t.ni("reps"),
                            t.s("status"),
                            t.l("at"),
                            t.i("revision"),
                            t.s("notes"),
                            t.s("type"),
                        )
                    val exercise =
                        exercises.single { it.sessionExerciseId == result.sessionExerciseId }
                    require(
                        result.revision > 0 &&
                            result.status in listOf(DRAFT, COMPLETED) &&
                            result.setType == WORKING
                    )
                    validateSetInput(
                        exercise.plan,
                        result.setNumber,
                        result.side,
                        SetInput(result.weightKg, result.reps, result.notes),
                        result.status == COMPLETED,
                    )
                    result
                }
            }
        require(
            sets.map { it.setId }.distinct().size == sets.size &&
                sets.map { Triple(it.sessionExerciseId, it.setNumber, it.side) }.distinct().size ==
                    sets.size
        )
        val details =
            SessionWithExercises(
                session,
                exercises.map { e ->
                    ExerciseWithSets(e, sets.filter { it.sessionExerciseId == e.sessionExerciseId })
                },
            )
        val expected = rows(details, document.deleted)
        val actual = j.getJSONObject("rows")
        for (table in listOf("Sessions", "SessionExercises", "Sets")) require(
            sameGrid(
                uk.co.pstesting.tracker.sheets.gridPublic(actual.getJSONArray(table)),
                uk.co.pstesting.tracker.sheets.gridPublic(expected.getJSONArray(table)),
            )
        )
        return details
    }
}
