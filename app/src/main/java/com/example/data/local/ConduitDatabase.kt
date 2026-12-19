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
    ProxyHealthEventEntity::class,
    ScheduleRuleEntity::class,
    LogEntryEntity::class,
    DailyStatEntity::class,
    AppSettingEntity::class
  ],
  version = 7,
  exportSchema = false
)
abstract class ConduitDatabase : RoomDatabase() {
  abstract fun apiProfileDao(): ApiProfileDao
  abstract fun accountDao(): AccountDao
  abstract fun downloadDao(): DownloadDao
  abstract fun downloadHistoryDao(): DownloadHistoryDao
  abstract fun proxyDao(): ProxyDao
  abstract fun proxyHealthEventDao(): ProxyHealthEventDao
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

    val MIGRATION_2_3 = object : Migration(2, 3) {
      override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE `accounts` ADD COLUMN `dbKeyEncrypted` TEXT")
        db.execSQL("ALTER TABLE `accounts` ADD COLUMN `useTestDc` INTEGER NOT NULL DEFAULT 0")
        db.execSQL("ALTER TABLE `accounts` ADD COLUMN `telegramUserId` INTEGER")
        db.execSQL("ALTER TABLE `accounts` ADD COLUMN `displayName` TEXT")
        db.execSQL("ALTER TABLE `accounts` ADD COLUMN `username` TEXT")
        db.execSQL("ALTER TABLE `accounts` ADD COLUMN `lastConnectionState` TEXT NOT NULL DEFAULT 'DISCONNECTED'")
        db.execSQL("ALTER TABLE `accounts` ADD COLUMN `lastConnectedAtMillis` INTEGER")
      }
    }

    val MIGRATION_3_4 = object : Migration(3, 4) {
      override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE `downloads` ADD COLUMN `chatId` INTEGER")
        db.execSQL("ALTER TABLE `downloads` ADD COLUMN `messageId` INTEGER")
        db.execSQL("ALTER TABLE `downloads` ADD COLUMN `telegramFileId` INTEGER")
        db.execSQL("ALTER TABLE `downloads` ADD COLUMN `remoteFileId` TEXT")
        db.execSQL("ALTER TABLE `downloads` ADD COLUMN `uniqueFileId` TEXT")
        db.execSQL("ALTER TABLE `downloads` ADD COLUMN `tempRelativePath` TEXT")
        db.execSQL("ALTER TABLE `downloads` ADD COLUMN `bytesPerSecond` INTEGER NOT NULL DEFAULT 0")
        db.execSQL("ALTER TABLE `downloads` ADD COLUMN `integrityNote` TEXT")

        db.execSQL("ALTER TABLE `download_chunks` ADD COLUMN `retryCount` INTEGER NOT NULL DEFAULT 0")
        db.execSQL("ALTER TABLE `download_chunks` ADD COLUMN `lastError` TEXT")
        db.execSQL("ALTER TABLE `download_chunks` ADD COLUMN `updatedAtMillis` INTEGER NOT NULL DEFAULT 0")
      }
    }

    val MIGRATION_4_5 = object : Migration(4, 5) {
      override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE `downloads` ADD COLUMN `averageBytesPerSecond` INTEGER NOT NULL DEFAULT 0")
        db.execSQL("ALTER TABLE `downloads` ADD COLUMN `queueOrder` INTEGER NOT NULL DEFAULT 0")
        db.execSQL("ALTER TABLE `downloads` ADD COLUMN `category` TEXT NOT NULL DEFAULT 'OTHER'")
        db.execSQL("ALTER TABLE `downloads` ADD COLUMN `queuedAtMillis` INTEGER NOT NULL DEFAULT 0")
        db.execSQL("ALTER TABLE `downloads` ADD COLUMN `startedAtMillis` INTEGER")
        db.execSQL("ALTER TABLE `downloads` ADD COLUMN `exportedSafUri` TEXT")
        db.execSQL("UPDATE `downloads` SET `queuedAtMillis` = `createdAtMillis` WHERE `queuedAtMillis` = 0")
        db.execSQL("UPDATE `downloads` SET `queueOrder` = `id` WHERE `queueOrder` = 0")
      }
    }

    val MIGRATION_5_6 = object : Migration(5, 6) {
      override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE `proxies` ADD COLUMN `groupName` TEXT NOT NULL DEFAULT 'Default'")
        db.execSQL("ALTER TABLE `proxies` ADD COLUMN `sourceType` TEXT NOT NULL DEFAULT 'MANUAL'")
        db.execSQL("ALTER TABLE `proxies` ADD COLUMN `configSummary` TEXT NOT NULL DEFAULT ''")
        db.execSQL("ALTER TABLE `proxies` ADD COLUMN `configMetadataJson` TEXT")
        db.execSQL("ALTER TABLE `proxies` ADD COLUMN `configEncrypted` TEXT")
        db.execSQL("ALTER TABLE `proxies` ADD COLUMN `subscriptionUrlEncrypted` TEXT")
        db.execSQL("ALTER TABLE `proxies` ADD COLUMN `tdlibProxyId` INTEGER")
        db.execSQL("ALTER TABLE `proxies` ADD COLUMN `isActiveTunnel` INTEGER NOT NULL DEFAULT 0")
        db.execSQL("ALTER TABLE `proxies` ADD COLUMN `updatedAtMillis` INTEGER NOT NULL DEFAULT 0")
        db.execSQL("UPDATE `proxies` SET `updatedAtMillis` = `createdAtMillis` WHERE `updatedAtMillis` = 0")
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_proxies_groupName` ON `proxies` (`groupName`)")
      }
    }

    val MIGRATION_6_7 = object : Migration(6, 7) {
      override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE `proxies` ADD COLUMN `totalConnections` INTEGER NOT NULL DEFAULT 0")
        db.execSQL("ALTER TABLE `proxies` ADD COLUMN `successfulConnections` INTEGER NOT NULL DEFAULT 0")
        db.execSQL("ALTER TABLE `proxies` ADD COLUMN `failedConnections` INTEGER NOT NULL DEFAULT 0")
        db.execSQL("ALTER TABLE `proxies` ADD COLUMN `consecutiveTimeouts` INTEGER NOT NULL DEFAULT 0")
        db.execSQL("ALTER TABLE `proxies` ADD COLUMN `averageLatencyMs` INTEGER")
        db.execSQL("ALTER TABLE `proxies` ADD COLUMN `latencySamplesCount` INTEGER NOT NULL DEFAULT 0")
        db.execSQL("ALTER TABLE `proxies` ADD COLUMN `totalTransferredBytes` INTEGER NOT NULL DEFAULT 0")
        db.execSQL("ALTER TABLE `proxies` ADD COLUMN `totalUptimeMillis` INTEGER NOT NULL DEFAULT 0")
        db.execSQL("ALTER TABLE `proxies` ADD COLUMN `lastConnectedAtMillis` INTEGER")
        db.execSQL("ALTER TABLE `proxies` ADD COLUMN `lastFailureKind` TEXT NOT NULL DEFAULT 'NONE'")

        db.execSQL(
          """
          CREATE TABLE IF NOT EXISTS `proxy_health_events` (
            `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
            `proxyId` INTEGER NOT NULL,
            `proxyLabel` TEXT NOT NULL,
            `eventType` TEXT NOT NULL,
            `failureKind` TEXT NOT NULL,
            `reachabilityOk` INTEGER NOT NULL,
            `telegramOk` INTEGER NOT NULL,
            `latencyMs` INTEGER,
            `transferredBytesDelta` INTEGER NOT NULL,
            `detail` TEXT NOT NULL,
            `timestampMillis` INTEGER NOT NULL,
            FOREIGN KEY(`proxyId`) REFERENCES `proxies`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE
          )
          """.trimIndent()
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_proxy_health_events_proxyId` ON `proxy_health_events` (`proxyId`)")
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_proxy_health_events_timestampMillis` ON `proxy_health_events` (`timestampMillis`)")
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
          .addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5, MIGRATION_5_6, MIGRATION_6_7)
          .build()
          .also { instance = it }
      }
    }
  }
}
