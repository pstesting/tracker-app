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
import uk.co.pstesting.tracker.workout.LEFT
import uk.co.pstesting.tracker.workout.SetInput
import java.io.File
import kotlin.test.*

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class DatabaseMigrationTest {
    @get:Rule val directory = TemporaryFolder()
    @Test fun `upgrade keeps ET1 cache active and completed sessions and local identity`(): Unit = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val path = File(directory.root, "migration.db").absolutePath
        val schema = JSONObject(requireNotNull(javaClass.getResourceAsStream("/uk.co.pstesting.tracker.data.TrackerDatabase/1.json"))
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
                    "operationId" to "operation_$id", "syncState" to "Local only"))
                db.insertOrThrow("session_exercises", null, planValues().apply {
                    put("sessionExerciseId", "exercise_$id"); put("sessionId", id); put("actualOrder", 1); put("status", "Planned")
                })
            }
            db.insertOrThrow("active_sessions", null, values("personId" to "example_a", "sessionId" to "active"))
            db.version = 1
        }
        val database = Room.databaseBuilder(context, TrackerDatabase::class.java, path).addMigrations(TrackerDatabase.MIGRATION_1_2).allowMainThreadQueries().build()
        try {
            val dao = database.trackerDao()
            assertEquals("original_device", dao.settings()!!.writerDeviceId)
            assertEquals("original_workbook", dao.catalogue()!!.catalogue.workbookId)
            assertEquals(10.0, dao.catalogue()!!.plans.single().plan.startingWeightKg)
            for (id in listOf("active", "finished")) {
                val session = dao.sessionDetails(id)!!
                assertEquals("Original $id notes", session.session.notes)
                assertEquals(3, session.session.revision)
                assertNull(session.session.trainingGroupId)
                assertEquals(1, session.exercises.single().plan.plannedOrder)
                assertEquals(0, session.exercises.single().actualOrder)
                assertEquals("Planned", session.exercises.single().status)
                assertTrue(session.sets.isEmpty())
            }
            val repository = WorkoutRepository(database)
            assertEquals("active", repository.startSession("example_a", "example_workout"))
            repository.saveSet("exercise_active", 1, LEFT, SetInput(10.0, 8), true)
            assertEquals(1, dao.sessionDetails("active")!!.sets.size)
            assertEquals("Completed", dao.session("finished")!!.status)
            assertEquals(1, dao.sessionDetails("finished")!!.exercises.single().revision)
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
