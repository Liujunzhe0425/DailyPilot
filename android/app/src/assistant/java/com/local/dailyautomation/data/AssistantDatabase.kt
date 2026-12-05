package com.local.dailyautomation.data

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase

@Database(
    entities = [
        AppConfigEntity::class,
        ModuleConfigEntity::class,
        CycleEntity::class,
        RunEntity::class,
        ModuleRunEntity::class,
        FailureScreenshotEntity::class,
    ],
    version = 2,
    exportSchema = false,
)
abstract class AssistantDatabase : RoomDatabase() {
    abstract fun appConfigDao(): AppConfigDao
    abstract fun moduleConfigDao(): ModuleConfigDao
    abstract fun cycleDao(): CycleDao
    abstract fun runDao(): RunDao
    abstract fun moduleRunDao(): ModuleRunDao
    abstract fun failureScreenshotDao(): FailureScreenshotDao

    companion object {
        @Volatile private var instance: AssistantDatabase? = null

        fun get(context: Context): AssistantDatabase = instance ?: synchronized(this) {
            instance ?: Room.databaseBuilder(
                context.applicationContext,
                AssistantDatabase::class.java,
                "daily-automation.db",
            ).addMigrations(object : androidx.room.migration.Migration(1, 2) {
                override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                    db.execSQL("ALTER TABLE app_config ADD COLUMN repeatReminders INTEGER NOT NULL DEFAULT 1")
                    db.execSQL("ALTER TABLE app_config ADD COLUMN repeatMinutes INTEGER NOT NULL DEFAULT 60")
                    db.execSQL("ALTER TABLE cycle ADD COLUMN reminderAnchor INTEGER")
                }
            }).build().also { instance = it }
        }
    }
}
