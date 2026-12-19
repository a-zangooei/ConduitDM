package com.example.data.local

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(
  entities = [
    ApiProfileEntity::class,
    AccountEntity::class,
    DownloadTaskEntity::class,
    DownloadChunkEntity::class,
    DownloadHistoryEntity::class,
    ProxyProfileEntity::class,
    ScheduleRuleEntity::class,
    LogEntryEntity::class,
    DailyStatEntity::class,
    AppSettingEntity::class
  ],
  version = 2,
  exportSchema = false
)
abstract class ConduitDatabase : RoomDatabase() {
  abstract fun apiProfileDao(): ApiProfileDao
  abstract fun accountDao(): AccountDao
  abstract fun downloadDao(): DownloadDao
  abstract fun downloadHistoryDao(): DownloadHistoryDao
  abstract fun proxyDao(): ProxyDao
  abstract fun scheduleDao(): ScheduleDao
  abstract fun logDao(): LogDao
  abstract fun statsDao(): StatsDao
  abstract fun settingsDao(): SettingsDao

  companion object {
    const val DB_NAME = "conduit_dm.db"

    val MIGRATION_1_2 = object : Migration(1, 2) {
      override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL(
          """
          CREATE TABLE IF NOT EXISTS `download_history` (
            `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
            `taskId` INTEGER,
            `fileName` TEXT NOT NULL,
            `totalBytes` INTEGER NOT NULL,
            `finalStatus` TEXT NOT NULL,
            `destinationRelativePath` TEXT NOT NULL,
            `sha256Checksum` TEXT,
            `durationMillis` INTEGER NOT NULL,
            `completedAtMillis` INTEGER NOT NULL
          )
          """.trimIndent()
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_download_history_completedAtMillis` ON `download_history` (`completedAtMillis`)")
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_download_history_finalStatus` ON `download_history` (`finalStatus`)")
      }
    }

    @Volatile
    private var instance: ConduitDatabase? = null

    fun getInstance(context: Context): ConduitDatabase {
      return instance ?: synchronized(this) {
        instance ?: Room.databaseBuilder(
          context.applicationContext,
          ConduitDatabase::class.java,
          DB_NAME
        )
          .addMigrations(MIGRATION_1_2)
          .build()
          .also { instance = it }
      }
    }
  }
}
