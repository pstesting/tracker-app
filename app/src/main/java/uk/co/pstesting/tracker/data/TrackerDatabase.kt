package uk.co.pstesting.tracker.data

import androidx.room.ColumnInfo
import androidx.room.Ignore
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Embedded
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.Insert
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Relation
import androidx.room.RoomDatabase
import androidx.room.Transaction
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow
import uk.co.pstesting.tracker.workout.WorkoutAssignment

@Entity(tableName = "people")
data class PersonEntity(@PrimaryKey val personId: String, val name: String, val inCurrentPlan: Boolean)

@Entity(tableName = "catalogue")
data class CatalogueEntity(@PrimaryKey val id: Int = 1, val workbookId: String, val refreshedAt: Long, val revisionId: String)

@Entity(tableName = "cached_plans", foreignKeys = [ForeignKey(entity = CatalogueEntity::class,
    parentColumns = ["id"], childColumns = ["catalogueId"], onDelete = ForeignKey.CASCADE)], indices = [Index("catalogueId")])
data class CachedPlanEntity(@PrimaryKey val id: String, val catalogueId: Int = 1, @Embedded(prefix = "plan_") val plan: WorkoutAssignment)

data class CatalogueWithPlans(
    @Embedded val catalogue: CatalogueEntity,
    @Relation(parentColumn = "id", entityColumn = "catalogueId") val plans: List<CachedPlanEntity>,
)

@Entity(tableName = "sessions", foreignKeys = [ForeignKey(entity = PersonEntity::class,
    parentColumns = ["personId"], childColumns = ["personId"], onDelete = ForeignKey.RESTRICT)], indices = [Index("personId")])
data class SessionEntity(
    @PrimaryKey val sessionId: String,
    val personId: String,
    val personName: String,
    val workbookId: String,
    val workoutId: String,
    val workoutName: String,
    val catalogueRevisionId: String,
    val startedAt: Long,
    val sessionDate: String,
    val timeZone: String,
    val status: String = ACTIVE,
    val completedAt: Long? = null,
    val notes: String = "",
    val writerDeviceId: String,
    val revision: Int = 1,
    val operationId: String,
    val syncState: String = LOCAL_ONLY,
    val trainingGroupId: String? = null,
    @ColumnInfo(defaultValue = "NULL") val cancelledAt: Long? = null,
) {
    companion object {
        const val ACTIVE = "Active"
        const val COMPLETED = "Completed"
        const val CANCELLED = "Cancelled"
        const val LOCAL_ONLY = "Local only"
    }
}

@Entity(tableName = "session_exercises", foreignKeys = [ForeignKey(entity = SessionEntity::class,
    parentColumns = ["sessionId"], childColumns = ["sessionId"], onDelete = ForeignKey.CASCADE)], indices = [Index("sessionId")])
data class SessionExerciseEntity(
    @PrimaryKey val sessionExerciseId: String,
    val sessionId: String,
    val actualOrder: Int,
    val status: String = "Planned",
    @ColumnInfo(defaultValue = "1") val revision: Int = 1,
    @ColumnInfo(defaultValue = "''") val notes: String = "",
    @ColumnInfo(defaultValue = "NULL") val suggestedWeightKg: Double? = null,
    @ColumnInfo(defaultValue = "NULL") val suggestionSourceSessionId: String? = null,
    @ColumnInfo(defaultValue = "NULL") val suggestionSourceStartedAt: Long? = null,
    @ColumnInfo(defaultValue = "''") val suggestionReason: String = "",
    @ColumnInfo(defaultValue = "''") val previousResults: String = "",
    @ColumnInfo(defaultValue = "0.0") val suggestionIncreaseKg: Double = 0.0,
    @ColumnInfo(defaultValue = "NULL") val nextIncreaseKg: Double? = null,
    @Embedded(prefix = "plan_") val plan: WorkoutAssignment,
)

@Entity(tableName = "active_sessions", foreignKeys = [ForeignKey(entity = SessionEntity::class,
    parentColumns = ["sessionId"], childColumns = ["sessionId"], onDelete = ForeignKey.CASCADE)], indices = [Index(value = ["sessionId"], unique = true)])
data class ActiveSessionEntity(@PrimaryKey val personId: String, val sessionId: String)

@Entity(tableName = "set_results", foreignKeys = [ForeignKey(entity = SessionExerciseEntity::class,
    parentColumns = ["sessionExerciseId"], childColumns = ["sessionExerciseId"], onDelete = ForeignKey.CASCADE)],
    indices = [Index("sessionExerciseId"), Index(value = ["sessionExerciseId", "setNumber", "side"], unique = true)])
data class SetResultEntity(
    @PrimaryKey val setId: String,
    val sessionExerciseId: String,
    val setNumber: Int,
    val side: String,
    val weightKg: Double?,
    val reps: Int?,
    val status: String,
    val recordedAt: Long,
    val revision: Int = 1,
    val notes: String = "",
    val setType: String = "Working",
)

data class ExerciseWithSets(
    @Embedded val exercise: SessionExerciseEntity,
    @Relation(parentColumn = "sessionExerciseId", entityColumn = "sessionExerciseId") val sets: List<SetResultEntity>,
)

data class SessionWithExercises(
    @Embedded val session: SessionEntity,
    @Relation(entity = SessionExerciseEntity::class, parentColumn = "sessionId", entityColumn = "sessionId")
    val exerciseResults: List<ExerciseWithSets>,
) {
    @get:Ignore val exercises get() = exerciseResults.map { it.exercise }
    @get:Ignore val sets get() = exerciseResults.flatMap { it.sets }
}

data class HistoricalExercise(
    @Embedded val exercise: SessionExerciseEntity,
    @Relation(parentColumn = "sessionId", entityColumn = "sessionId") val session: SessionEntity,
    @Relation(parentColumn = "sessionExerciseId", entityColumn = "sessionExerciseId") val sets: List<SetResultEntity>,
)

@Entity(tableName = "progression_preferences", primaryKeys = ["workbookId", "personId", "exerciseId", "loadConvention"])
data class ProgressionPreference(val workbookId: String, val personId: String, val exerciseId: String, val loadConvention: String, val increaseKg: Double)

@Entity(tableName = "local_settings")
data class LocalSettingsEntity(@PrimaryKey val id: Int = 1, val writerDeviceId: String, val selectedPersonId: String? = null)

@Dao
interface TrackerDao {
    @Transaction @Query("SELECT * FROM catalogue WHERE id=1") fun observeCatalogue(): Flow<CatalogueWithPlans?>
    @Transaction @Query("SELECT * FROM catalogue WHERE id=1") suspend fun catalogue(): CatalogueWithPlans?
    @Query("SELECT * FROM people ORDER BY name COLLATE NOCASE") fun observePeople(): Flow<List<PersonEntity>>
    @Query("SELECT * FROM people WHERE personId=:id") suspend fun person(id: String): PersonEntity?
    @Query("UPDATE people SET inCurrentPlan=0") suspend fun retirePeople()
    @Upsert suspend fun putPeople(people: List<PersonEntity>)
    @Upsert suspend fun putCatalogue(catalogue: CatalogueEntity)
    @Query("DELETE FROM cached_plans") suspend fun clearPlans()
    @Insert suspend fun insertPlans(plans: List<CachedPlanEntity>)
    @Query("SELECT * FROM local_settings WHERE id=1") suspend fun settings(): LocalSettingsEntity?
    @Query("SELECT * FROM local_settings WHERE id=1") fun observeSettings(): Flow<LocalSettingsEntity?>
    @Upsert suspend fun putSettings(settings: LocalSettingsEntity)
    @Query("SELECT * FROM sessions ORDER BY startedAt DESC, sessionId") fun observeSessions(): Flow<List<SessionEntity>>
    @Query("SELECT * FROM sessions WHERE sessionId=:id") suspend fun session(id: String): SessionEntity?
    @Transaction @Query("SELECT * FROM sessions WHERE sessionId=:id") suspend fun sessionDetails(id: String): SessionWithExercises?
    @Transaction @Query("SELECT * FROM sessions WHERE sessionId=:id") fun observeSession(id: String): Flow<SessionWithExercises?>
    @Query("SELECT * FROM active_sessions WHERE personId=:personId") suspend fun activeSession(personId: String): ActiveSessionEntity?
    @Query("SELECT * FROM sessions WHERE trainingGroupId=:id ORDER BY startedAt, sessionId") suspend fun sessionsInGroup(id: String): List<SessionEntity>
    @Query("SELECT * FROM session_exercises WHERE sessionExerciseId=:id") suspend fun exercise(id: String): SessionExerciseEntity?
    @Query("SELECT * FROM session_exercises WHERE sessionId=:sessionId") suspend fun exercises(sessionId: String): List<SessionExerciseEntity>
    @Upsert suspend fun updateExercise(exercise: SessionExerciseEntity)
    @Query("SELECT * FROM set_results WHERE sessionExerciseId=:id ORDER BY setNumber, side") suspend fun sets(id: String): List<SetResultEntity>
    @Query("SELECT * FROM set_results WHERE sessionExerciseId=:id AND setNumber=:number AND side=:side") suspend fun set(id: String, number: Int, side: String): SetResultEntity?
    @Upsert suspend fun putSet(result: SetResultEntity)
    @Transaction @Query("SELECT e.* FROM session_exercises e INNER JOIN sessions s ON e.sessionId=s.sessionId WHERE s.workbookId=:workbookId AND s.personId=:personId AND e.plan_exerciseId=:exerciseId AND s.status='Completed'")
    suspend fun history(workbookId: String, personId: String, exerciseId: String): List<HistoricalExercise>
    @Query("SELECT * FROM progression_preferences WHERE workbookId=:workbookId AND personId=:personId AND exerciseId=:exerciseId AND loadConvention=:convention")
    suspend fun progressionPreference(workbookId: String, personId: String, exerciseId: String, convention: String): ProgressionPreference?
    @Query("DELETE FROM progression_preferences WHERE workbookId=:workbookId AND personId=:personId AND exerciseId=:exerciseId AND loadConvention=:convention")
    suspend fun clearProgressionPreference(workbookId: String, personId: String, exerciseId: String, convention: String)
    @Upsert suspend fun putProgressionPreference(preference: ProgressionPreference)
    @Query("SELECT * FROM sync_layouts WHERE workbookId=:book AND writerId=:writer") suspend fun syncLayout(book:String,writer:String):SyncLayout?
    @Upsert suspend fun putLayout(layout:SyncLayout)
    @Query("SELECT * FROM sync_outbox ORDER BY rowid") fun observeOutbox():Flow<List<SyncOutbox>>
    @Query("SELECT * FROM sync_outbox WHERE workbookId=:book ORDER BY rowid") suspend fun outboxForWorkbook(book:String):List<SyncOutbox>
    @Query("SELECT * FROM sync_outbox WHERE operationId=:id") suspend fun outboxOperation(id:String):SyncOutbox?
    @Query("SELECT * FROM sync_outbox WHERE sessionId=:id") suspend fun sessionOutbox(id:String):List<SyncOutbox>
    @Upsert suspend fun putOutbox(item:SyncOutbox)
    @Query("DELETE FROM sync_outbox WHERE operationId=:id") suspend fun deleteOutbox(id:String)
    @Query("SELECT * FROM sync_deletions WHERE workbookId=:book AND sessionId=:id") suspend fun deletion(book:String,id:String):SyncDeletion?
    @Upsert suspend fun putDeletion(item:SyncDeletion)
    @Query("SELECT * FROM sessions WHERE workbookId=:book AND status IN ('Completed','Cancelled')") suspend fun terminalSessions(book:String):List<SessionEntity>
    @Query("SELECT * FROM set_results WHERE setId=:id") suspend fun setById(id:String):SetResultEntity?
    @Query("DELETE FROM sessions WHERE sessionId=:id") suspend fun deleteSession(id: String)
    @Insert suspend fun insertSession(session: SessionEntity)
    @Insert suspend fun insertExercises(exercises: List<SessionExerciseEntity>)
    @Insert suspend fun insertActiveSession(active: ActiveSessionEntity)
    @Upsert suspend fun updateSession(session: SessionEntity)
    @Query("DELETE FROM active_sessions WHERE personId=:personId AND sessionId=:sessionId") suspend fun clearActiveSession(personId: String, sessionId: String)
}

@Database(entities = [PersonEntity::class, CatalogueEntity::class, CachedPlanEntity::class, SessionEntity::class,
    SessionExerciseEntity::class, SetResultEntity::class, ActiveSessionEntity::class, LocalSettingsEntity::class, ProgressionPreference::class, SyncLayout::class, SyncOutbox::class, SyncDeletion::class], version = 5, exportSchema = true)
abstract class TrackerDatabase : RoomDatabase() {
    abstract fun trackerDao(): TrackerDao
    companion object {
        val MIGRATION_4_5 = object : Migration(4,5) {
            override fun migrate(db:SupportSQLiteDatabase) {
                db.execSQL("CREATE TABLE IF NOT EXISTS sync_layouts (workbookId TEXT NOT NULL, writerId TEXT NOT NULL, sessionSheet INTEGER NOT NULL, exerciseSheet INTEGER NOT NULL, setSheet INTEGER NOT NULL, nextSessionRow INTEGER NOT NULL, nextExerciseRow INTEGER NOT NULL, nextSetRow INTEGER NOT NULL, PRIMARY KEY(workbookId,writerId))")
                db.execSQL("CREATE TABLE IF NOT EXISTS sync_outbox (operationId TEXT NOT NULL, workbookId TEXT NOT NULL, sessionId TEXT NOT NULL, revision INTEGER NOT NULL, deleted INTEGER NOT NULL, operation TEXT NOT NULL, attempts INTEGER NOT NULL, error TEXT NOT NULL, PRIMARY KEY(operationId))")
                db.execSQL("CREATE TABLE IF NOT EXISTS sync_deletions (workbookId TEXT NOT NULL, sessionId TEXT NOT NULL, revision INTEGER NOT NULL, writerId TEXT NOT NULL, PRIMARY KEY(workbookId,sessionId))")
            }
        }
        val MIGRATION_3_4 = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE sessions ADD COLUMN cancelledAt INTEGER DEFAULT NULL")
            }
        }
        val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE session_exercises ADD COLUMN suggestedWeightKg REAL DEFAULT NULL")
                db.execSQL("ALTER TABLE session_exercises ADD COLUMN suggestionSourceSessionId TEXT DEFAULT NULL")
                db.execSQL("ALTER TABLE session_exercises ADD COLUMN suggestionSourceStartedAt INTEGER DEFAULT NULL")
                db.execSQL("ALTER TABLE session_exercises ADD COLUMN suggestionReason TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE session_exercises ADD COLUMN previousResults TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE session_exercises ADD COLUMN suggestionIncreaseKg REAL NOT NULL DEFAULT 0.0")
                db.execSQL("ALTER TABLE session_exercises ADD COLUMN nextIncreaseKg REAL DEFAULT NULL")
                // Preserve ET-2 sessions as they were; only newly started sessions derive suggestions.
                db.execSQL("UPDATE session_exercises SET suggestedWeightKg=plan_startingWeightKg, nextIncreaseKg=plan_defaultIncreaseKg, suggestionReason='Existing session retained its starting load during upgrade.'")
                db.execSQL("CREATE TABLE IF NOT EXISTS progression_preferences (workbookId TEXT NOT NULL, personId TEXT NOT NULL, exerciseId TEXT NOT NULL, loadConvention TEXT NOT NULL, increaseKg REAL NOT NULL, PRIMARY KEY(workbookId, personId, exerciseId, loadConvention))")
            }
        }
        val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE sessions ADD COLUMN trainingGroupId TEXT")
                db.execSQL("ALTER TABLE session_exercises ADD COLUMN revision INTEGER NOT NULL DEFAULT 1")
                db.execSQL("ALTER TABLE session_exercises ADD COLUMN notes TEXT NOT NULL DEFAULT ''")
                // ET-1 stored planned positions here; no sets were recorded in that version.
                db.execSQL("UPDATE session_exercises SET actualOrder=0 WHERE status='Planned'")
                db.execSQL("CREATE TABLE IF NOT EXISTS set_results (setId TEXT NOT NULL, sessionExerciseId TEXT NOT NULL, setNumber INTEGER NOT NULL, side TEXT NOT NULL, weightKg REAL, reps INTEGER, status TEXT NOT NULL, recordedAt INTEGER NOT NULL, revision INTEGER NOT NULL, notes TEXT NOT NULL, setType TEXT NOT NULL, PRIMARY KEY(setId), FOREIGN KEY(sessionExerciseId) REFERENCES session_exercises(sessionExerciseId) ON UPDATE NO ACTION ON DELETE CASCADE)")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_set_results_sessionExerciseId ON set_results (sessionExerciseId)")
                db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS index_set_results_sessionExerciseId_setNumber_side ON set_results (sessionExerciseId, setNumber, side)")
            }
        }
    }
}
