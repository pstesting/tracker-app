package uk.co.pstesting.tracker

import android.app.Application
import androidx.room.Room
import uk.co.pstesting.tracker.data.TrackerDatabase
import uk.co.pstesting.tracker.data.WorkoutRepository

class TrackerApplication : Application() {
    private val database by lazy { Room.databaseBuilder(this, TrackerDatabase::class.java, "tracker.db").addMigrations(TrackerDatabase.MIGRATION_1_2, TrackerDatabase.MIGRATION_2_3, TrackerDatabase.MIGRATION_3_4, TrackerDatabase.MIGRATION_4_5).build() }
    val sync by lazy { uk.co.pstesting.tracker.data.SyncStore(database) }
    val workouts by lazy { WorkoutRepository(database) }
}
