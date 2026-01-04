package com.kaju.datawalkblue.data

import android.content.Context
import androidx.room.Database
import androidx.room.migration.Migration
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.sqlite.db.SupportSQLiteDatabase
import com.kaju.datawalkblue.data.dao.DeviceDetectionDao
import com.kaju.datawalkblue.data.dao.LocationDao
import com.kaju.datawalkblue.data.dao.ObstacleDao
import com.kaju.datawalkblue.data.dao.WalkSessionDao
import com.kaju.datawalkblue.data.entity.DeviceDetectionEntity
import com.kaju.datawalkblue.data.entity.LocationEntity
import com.kaju.datawalkblue.data.entity.ObstacleEntity
import com.kaju.datawalkblue.data.entity.WalkSessionEntity

@Database(
    entities = [
        LocationEntity::class,
        DeviceDetectionEntity::class,
        ObstacleEntity::class,
        WalkSessionEntity::class
    ],
    version = 3,
    exportSchema = false
)
abstract class DataWalkDatabase : RoomDatabase() {
    abstract fun locationDao(): LocationDao
    abstract fun deviceDetectionDao(): DeviceDetectionDao
    abstract fun obstacleDao(): ObstacleDao
    abstract fun walkSessionDao(): WalkSessionDao

    companion object {
        @Volatile
        private var INSTANCE: DataWalkDatabase? = null

        private val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE device_detections ADD COLUMN vendorName TEXT")
            }
        }

        fun getDatabase(context: Context): DataWalkDatabase {
            return INSTANCE ?: synchronized(this) {
                val instance = Room.databaseBuilder(
                    context.applicationContext,
                    DataWalkDatabase::class.java,
                    "datawalk_database"
                )
                    .addMigrations(MIGRATION_2_3)
                    .fallbackToDestructiveMigration()
                    .build()
                INSTANCE = instance
                instance
            }
        }
    }
}
