package com.example.data.local

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase

@Database(
  entities = [
    ApiProfileEntity::class,
    AccountEntity::class,
    DownloadTaskEntity::class,
    DownloadChunkEntity::class,
    ProxyProfileEntity::class,
    ScheduleRuleEntity::class,
    LogEntryEntity::class,
    DailyStatEntity::class,
    AppSettingEntity::class
  ],
  version = 1,
  exportSchema = false
)
abstract class ConduitDatabase : RoomDatabase() {
  abstract fun apiProfileDao(): ApiProfileDao
  abstract fun accountDao(): AccountDao
  abstract fun downloadDao(): DownloadDao
  abstract fun proxyDao(): ProxyDao
  abstract fun scheduleDao(): ScheduleDao
  abstract fun logDao(): LogDao
  abstract fun statsDao(): StatsDao
  abstract fun settingsDao(): SettingsDao

  companion object {
    const val DB_NAME = "conduit_dm.db"

    @Volatile
    private var instance: ConduitDatabase? = null

    fun getInstance(context: Context): ConduitDatabase {
      return instance ?: synchronized(this) {
        instance ?: Room.databaseBuilder(
          context.applicationContext,
          ConduitDatabase::class.java,
          DB_NAME
        )
          .build()
          .also { instance = it }
      }
    }
  }
}
