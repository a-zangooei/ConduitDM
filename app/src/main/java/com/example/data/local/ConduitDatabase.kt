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
    AutomationRuleEntity::class,
    SchedulerExecutionEventEntity::class,
    LogEntryEntity::class,
    DailyStatEntity::class,
    AppSettingEntity::class
  ],
  version = 10,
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
  abstract fun automationRuleDao(): AutomationRuleDao
  abstract fun schedulerHistoryDao(): SchedulerHistoryDao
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

    val MIGRATION_7_8 = object : Migration(7, 8) {
      override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE `schedules` ADD COLUMN `scheduleType` TEXT NOT NULL DEFAULT 'WEEKLY'")
        db.execSQL("ALTER TABLE `schedules` ADD COLUMN `oneTimeTriggerMillis` INTEGER")
        db.execSQL("ALTER TABLE `schedules` ADD COLUMN `repeatIntervalMinutes` INTEGER NOT NULL DEFAULT 60")
        db.execSQL("ALTER TABLE `schedules` ADD COLUMN `timezoneId` TEXT NOT NULL DEFAULT 'UTC'")
        db.execSQL("ALTER TABLE `schedules` ADD COLUMN `networkMode` TEXT NOT NULL DEFAULT 'WIFI_ONLY'")
        db.execSQL("ALTER TABLE `schedules` ADD COLUMN `minStorageMb` INTEGER NOT NULL DEFAULT 512")
        db.execSQL("ALTER TABLE `schedules` ADD COLUMN `maxDailyTransferMb` INTEGER NOT NULL DEFAULT 0")
        db.execSQL("ALTER TABLE `schedules` ADD COLUMN `nextRunAtMillis` INTEGER")
        db.execSQL("ALTER TABLE `schedules` ADD COLUMN `lastTriggeredAtMillis` INTEGER")
        db.execSQL("ALTER TABLE `schedules` ADD COLUMN `lastExecutedWindowKey` TEXT")
        db.execSQL("UPDATE `schedules` SET `networkMode` = CASE WHEN `requireUnmeteredWifi` = 1 THEN 'WIFI_ONLY' ELSE 'ANY' END")

        db.execSQL(
          """
          CREATE TABLE IF NOT EXISTS `automation_rules` (
            `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
            `label` TEXT NOT NULL,
            `isEnabled` INTEGER NOT NULL,
            `triggerType` TEXT NOT NULL,
            `linkedScheduleId` INTEGER,
            `networkMode` TEXT NOT NULL,
            `requireCharging` INTEGER NOT NULL,
            `pauseInBatterySaver` INTEGER NOT NULL,
            `minStorageMb` INTEGER NOT NULL,
            `maxDailyTransferMb` INTEGER NOT NULL,
            `requireActiveScheduleWindow` INTEGER NOT NULL,
            `actionType` TEXT NOT NULL,
            `speedCapKbps` INTEGER NOT NULL,
            `maxConcurrent` INTEGER NOT NULL,
            `lastExecutedAtMillis` INTEGER,
            `createdAtMillis` INTEGER NOT NULL,
            `updatedAtMillis` INTEGER NOT NULL,
            FOREIGN KEY(`linkedScheduleId`) REFERENCES `schedules`(`id`) ON UPDATE NO ACTION ON DELETE SET NULL
          )
          """.trimIndent()
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_automation_rules_linkedScheduleId` ON `automation_rules` (`linkedScheduleId`)")
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_automation_rules_triggerType` ON `automation_rules` (`triggerType`)")
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_automation_rules_isEnabled` ON `automation_rules` (`isEnabled`)")

        db.execSQL(
          """
          CREATE TABLE IF NOT EXISTS `scheduler_execution_history` (
            `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
            `sourceType` TEXT NOT NULL,
            `sourceId` INTEGER,
            `sourceLabel` TEXT NOT NULL,
            `eventType` TEXT NOT NULL,
            `windowKey` TEXT,
            `outcome` TEXT NOT NULL,
            `detail` TEXT NOT NULL,
            `executedAtMillis` INTEGER NOT NULL
          )
          """.trimIndent()
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_scheduler_execution_history_executedAtMillis` ON `scheduler_execution_history` (`executedAtMillis`)")
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_scheduler_execution_history_sourceType` ON `scheduler_execution_history` (`sourceType`)")
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_scheduler_execution_history_sourceId` ON `scheduler_execution_history` (`sourceId`)")
      }
    }

    val MIGRATION_8_9 = object : Migration(8, 9) {
      override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE `logs` ADD COLUMN `category` TEXT NOT NULL DEFAULT 'APPLICATION'")
        db.execSQL("ALTER TABLE `logs` ADD COLUMN `component` TEXT NOT NULL DEFAULT ''")
        db.execSQL("ALTER TABLE `logs` ADD COLUMN `event` TEXT NOT NULL DEFAULT ''")
        db.execSQL("ALTER TABLE `logs` ADD COLUMN `errorCode` TEXT")
        db.execSQL("ALTER TABLE `logs` ADD COLUMN `diagnosticContext` TEXT")
        db.execSQL(
          """
          UPDATE `logs` SET `category` = CASE `tag`
            WHEN 'ENGINE' THEN 'TELEGRAM'
            WHEN 'DOWNLOAD' THEN 'DOWNLOAD_ENGINE'
            WHEN 'PROXY' THEN 'PROXY_ENGINE'
            WHEN 'SCHEDULER' THEN 'SCHEDULER'
            WHEN 'SECURITY' THEN 'AUTHENTICATION'
            WHEN 'STORAGE' THEN 'STORAGE'
            ELSE 'APPLICATION'
          END,
          `component` = `tag`,
          `event` = 'legacy_entry'
          """.trimIndent()
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_logs_category` ON `logs` (`category`)")

        db.execSQL("ALTER TABLE `stats_daily` ADD COLUMN `peakSpeedBps` INTEGER NOT NULL DEFAULT 0")
        db.execSQL("ALTER TABLE `stats_daily` ADD COLUMN `avgSpeedSumBps` INTEGER NOT NULL DEFAULT 0")
        db.execSQL("ALTER TABLE `stats_daily` ADD COLUMN `avgSpeedSamples` INTEGER NOT NULL DEFAULT 0")
        db.execSQL("ALTER TABLE `stats_daily` ADD COLUMN `totalTransferDurationMillis` INTEGER NOT NULL DEFAULT 0")
      }
    }

    val MIGRATION_9_10 = object : Migration(9, 10) {
      override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE `downloads` ADD COLUMN `policyHoldReasons` TEXT NOT NULL DEFAULT ''")
        db.execSQL(
          """
          UPDATE `downloads`
          SET `policyHoldReasons` = CASE
            WHEN `failureReason` LIKE 'Held for Battery Saver:%' OR `failureReason` LIKE '%Battery Saver%' THEN 'BATTERY_SAVER'
            WHEN `failureReason` LIKE 'Held for daily transfer limit:%' OR `failureReason` LIKE '%daily transfer limit%' THEN 'DAILY_LIMIT'
            WHEN `failureReason` LIKE 'Held by schedule policy:%' OR `failureReason` LIKE '%scheduled download window%' OR `failureReason` LIKE '%schedule window%' THEN 'SCHEDULE_WINDOW'
            WHEN `failureReason` LIKE 'Held for download condition:%' OR `failureReason` LIKE '%Wi-Fi%' OR `failureReason` LIKE '%download condition%' THEN 'CONDITION'
            WHEN `failureReason` LIKE 'Held for proxy failover:%' OR `failureReason` LIKE 'Proxy failover exhausted:%' OR `failureReason` LIKE '%proxy failover%' THEN 'PROXY_FAILOVER'
            ELSE ''
          END
          WHERE `status` = 'PAUSED' AND `failureReason` IS NOT NULL
          """.trimIndent()
        )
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
          .addMigrations(
            MIGRATION_1_2,
            MIGRATION_2_3,
            MIGRATION_3_4,
            MIGRATION_4_5,
            MIGRATION_5_6,
            MIGRATION_6_7,
            MIGRATION_7_8,
            MIGRATION_8_9,
            MIGRATION_9_10
          )
          .build()
          .also { instance = it }
      }
    }
  }
}
