package uk.co.pstesting.tracker.data

import android.content.ContentValues
import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import uk.co.pstesting.tracker.workout.loadConvention
import uk.co.pstesting.tracker.workout.LEFT
import uk.co.pstesting.tracker.workout.SetInput
import java.io.File
import kotlin.test.*

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class DatabaseMigrationTest {
    @get:Rule val directory = TemporaryFolder()
    @Test fun `upgrade keeps ET1 cache active and completed sessions and local identity`(): Unit = verifyUpgrade(1)
    @Test fun `upgrade keeps ET2 actual results drafts notes and training association`(): Unit = verifyUpgrade(2)
    @Test fun `upgrade keeps ET3 frozen suggestions and future increase preferences`(): Unit = verifyUpgrade(3)
    @Test fun `upgrade keeps ET3a records while creating a durable sync outbox`(): Unit = verifyUpgrade(4)
    private fun verifyUpgrade(version: Int): Unit = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val path = File(directory.root, "migration.db").absolutePath
        val schema = JSONObject(requireNotNull(javaClass.getResourceAsStream("/uk.co.pstesting.tracker.data.TrackerDatabase/$version.json"))
            .bufferedReader().use { it.readText() }).getJSONObject("database")
        context.openOrCreateDatabase(path, Context.MODE_PRIVATE, null).use { db ->
            val entities = schema.getJSONArray("entities")
            for (i in 0 until entities.length()) {
                val entity = entities.getJSONObject(i)
                val name = entity.getString("tableName")
                db.execSQL(entity.getString("createSql").replace("\${TABLE_NAME}", name))
                val indices = entity.optJSONArray("indices") ?: org.json.JSONArray()
                for (j in 0 until indices.length()) db.execSQL(indices.getJSONObject(j).getString("createSql").replace("\${TABLE_NAME}", name))
            }
            val setup = schema.getJSONArray("setupQueries")
            for (i in 0 until setup.length()) db.execSQL(setup.getString(i))
            db.insertOrThrow("people", null, values("personId" to "example_a", "name" to "Example A", "inCurrentPlan" to 1))
            db.insertOrThrow("local_settings", null, values("id" to 1, "writerDeviceId" to "original_device", "selectedPersonId" to "example_a"))
            db.insertOrThrow("catalogue", null, values("id" to 1, "workbookId" to "original_workbook", "refreshedAt" to 100L, "revisionId" to "original_revision"))
            db.insertOrThrow("cached_plans", null, planValues().apply { put("id", "example_a_exercise"); put("catalogueId", 1) })
            for (id in listOf("active", "finished")) {
                db.insertOrThrow("sessions", null, values("sessionId" to id, "personId" to "example_a", "personName" to "Example A",
                    "workbookId" to "original_workbook", "workoutId" to "example_workout", "workoutName" to "Example workout", "catalogueRevisionId" to "original_revision",
                    "startedAt" to 100L, "sessionDate" to "2026-11-28", "timeZone" to "Europe/London", "status" to if (id == "active") "Active" else "Completed",
                    "completedAt" to if (id == "active") null else 200L, "notes" to "Original $id notes", "writerDeviceId" to "original_device", "revision" to 3,
                    "operationId" to "operation_$id", "syncState" to "Local only").apply {
                        if (version >= 2 && id == "active") put("trainingGroupId", "original_pair")
                    })
                db.insertOrThrow("session_exercises", null, planValues().apply {
                    put("sessionExerciseId", "exercise_$id"); put("sessionId", id); put("actualOrder", if (version == 1 || id == "active") 1 else 0); put("status", if (version >= 2 && id == "active") "In progress" else "Planned")
                    if (version >= 2) { put("revision", 4); put("notes", "Original exercise notes") }
                    if (version >= 3) {
                        put("suggestedWeightKg", 13.5); put("suggestionSourceSessionId", "finished"); put("suggestionSourceStartedAt", 100L)
                        put("suggestionReason", "Frozen original reason"); put("previousResults", "Original previous results")
                        put("suggestionIncreaseKg", 0.5); put("nextIncreaseKg", 0.25)
                    }
                })
            }
            db.insertOrThrow("active_sessions", null, values("personId" to "example_a", "sessionId" to "active"))
            if (version >= 2) {
                db.insertOrThrow("set_results", null, values("setId" to "original_set", "sessionExerciseId" to "exercise_active", "setNumber" to 1,
                    "side" to "Left", "weightKg" to 10.5, "reps" to 8, "status" to "Completed", "recordedAt" to 150L, "revision" to 2, "notes" to "Original set notes", "setType" to "Working"))
                db.insertOrThrow("set_results", null, values("setId" to "draft_set", "sessionExerciseId" to "exercise_active", "setNumber" to 1,
                    "side" to "Right", "weightKg" to null, "reps" to 0, "status" to "Draft", "recordedAt" to 160L, "revision" to 1, "notes" to "Unfinished side", "setType" to "Working"))
            }
            if (version >= 3) db.insertOrThrow("progression_preferences", null, values("workbookId" to "original_workbook", "personId" to "example_a",
                "exerciseId" to "example_step", "loadConvention" to examplePlan().loadConvention(), "increaseKg" to 0.25))
            db.version = version
        }
        val database = Room.databaseBuilder(context, TrackerDatabase::class.java, path).addMigrations(TrackerDatabase.MIGRATION_1_2, TrackerDatabase.MIGRATION_2_3, TrackerDatabase.MIGRATION_3_4, TrackerDatabase.MIGRATION_4_5).allowMainThreadQueries().build()
        try {
            val dao = database.trackerDao()
            assertEquals("original_device", dao.settings()!!.writerDeviceId)
            assertEquals("original_workbook", dao.catalogue()!!.catalogue.workbookId)
            assertEquals(10.0, dao.catalogue()!!.plans.single().plan.startingWeightKg)
            for (id in listOf("active", "finished")) {
                val session = dao.sessionDetails(id)!!
                assertEquals("Original $id notes", session.session.notes)
                assertEquals(3, session.session.revision)
                assertNull(session.session.cancelledAt)
                assertEquals(if (version >= 2 && id == "active") "original_pair" else null, session.session.trainingGroupId)
                assertEquals(1, session.exercises.single().plan.plannedOrder)
                assertEquals(if (version >= 2 && id == "active") 1 else 0, session.exercises.single().actualOrder)
                assertEquals(if (version >= 2 && id == "active") "In progress" else "Planned", session.exercises.single().status)
                assertEquals(if (version >= 2) "Original exercise notes" else "", session.exercises.single().notes)
                assertEquals(if (version >= 3) 13.5 else 10.0, session.exercises.single().suggestedWeightKg)
                if (version >= 3) {
                    val exercise = session.exercises.single()
                    assertEquals("finished", exercise.suggestionSourceSessionId)
                    assertEquals("Frozen original reason", exercise.suggestionReason)
                    assertEquals("Original previous results", exercise.previousResults)
                    assertEquals(0.5, exercise.suggestionIncreaseKg); assertEquals(0.25, exercise.nextIncreaseKg)
                    assertEquals(0.25, dao.progressionPreference("original_workbook", "example_a", "example_step", examplePlan().loadConvention())!!.increaseKg)
                } else assertNull(session.exercises.single().suggestionSourceSessionId)
                if (version >= 2 && id == "active") {
                    assertEquals(2, session.sets.size)
                    val original = session.sets.single { it.setId == "original_set" }
                    assertEquals(10.5, original.weightKg); assertEquals(8, original.reps); assertEquals(2, original.revision)
                    assertEquals("Original set notes", original.notes)
                    val draft = session.sets.single { it.setId == "draft_set" }
                    assertNull(draft.weightKg); assertEquals(0, draft.reps); assertEquals("Draft", draft.status)
                } else assertTrue(session.sets.isEmpty())
            }
            val repository = WorkoutRepository(database)
            assertEquals("active", repository.startSession("example_a", "example_workout"))
            repository.saveSet("exercise_active", 1, LEFT, SetInput(10.0, 8), true)
            assertEquals(if (version == 1) 1 else 2, dao.sessionDetails("active")!!.sets.size)
            assertEquals("Completed", dao.session("finished")!!.status)
            assertEquals(if (version == 1) 1 else 4, dao.sessionDetails("finished")!!.exercises.single().revision)
        } finally { database.close() }
    }
    private fun planValues() = examplePlan().let { p -> values(
        "plan_planId" to p.planId, "plan_personId" to p.personId, "plan_personName" to p.personName, "plan_workoutId" to p.workoutId,
        "plan_workoutName" to p.workoutName, "plan_plannedOrder" to p.plannedOrder, "plan_pair" to p.pair, "plan_exerciseId" to p.exerciseId,
        "plan_exerciseName" to p.exerciseName, "plan_startingWeightKg" to p.startingWeightKg, "plan_weightBasis" to p.weightBasis,
        "plan_equipment" to p.equipment, "plan_equipmentCount" to p.equipmentCount, "plan_repetitionMode" to p.repetitionMode,
        "plan_workingSets" to p.workingSets, "plan_targetReps" to p.targetReps, "plan_defaultIncreaseKg" to p.defaultIncreaseKg,
        "plan_progression" to p.progression, "plan_active" to 1, "plan_notes" to p.notes) }
    private fun values(vararg pairs: Pair<String, Any?>) = ContentValues().apply {
        pairs.forEach { (key, value) -> when (value) {
            null -> putNull(key); is String -> put(key, value); is Int -> put(key, value); is Long -> put(key, value); is Double -> put(key, value)
            else -> error("Unexpected fixture value")
        } }
    }
}
