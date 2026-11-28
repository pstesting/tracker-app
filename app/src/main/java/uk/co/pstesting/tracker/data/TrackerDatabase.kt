package uk.co.pstesting.tracker.data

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
) {
    companion object {
        const val ACTIVE = "Active"
        const val COMPLETED = "Completed"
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
    @Embedded(prefix = "plan_") val plan: WorkoutAssignment,
)

@Entity(tableName = "active_sessions", foreignKeys = [ForeignKey(entity = SessionEntity::class,
    parentColumns = ["sessionId"], childColumns = ["sessionId"], onDelete = ForeignKey.CASCADE)], indices = [Index(value = ["sessionId"], unique = true)])
data class ActiveSessionEntity(@PrimaryKey val personId: String, val sessionId: String)

data class SessionWithExercises(
    @Embedded val session: SessionEntity,
    @Relation(parentColumn = "sessionId", entityColumn = "sessionId") val exercises: List<SessionExerciseEntity>,
)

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
    @Insert suspend fun insertSession(session: SessionEntity)
    @Insert suspend fun insertExercises(exercises: List<SessionExerciseEntity>)
    @Insert suspend fun insertActiveSession(active: ActiveSessionEntity)
    @Upsert suspend fun updateSession(session: SessionEntity)
    @Query("DELETE FROM active_sessions WHERE personId=:personId AND sessionId=:sessionId") suspend fun clearActiveSession(personId: String, sessionId: String)
}

@Database(entities = [PersonEntity::class, CatalogueEntity::class, CachedPlanEntity::class, SessionEntity::class,
    SessionExerciseEntity::class, ActiveSessionEntity::class, LocalSettingsEntity::class], version = 1, exportSchema = true)
abstract class TrackerDatabase : RoomDatabase() { abstract fun trackerDao(): TrackerDao }
