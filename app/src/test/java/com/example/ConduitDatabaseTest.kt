package com.example

import android.content.Context
import androidx.room.Room
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.AccountEntity
import com.example.data.local.ApiProfileEntity
import com.example.data.local.AppSettingEntity
import com.example.data.local.ConduitDatabase
import com.example.data.local.DailyStatEntity
import com.example.data.local.DownloadChunkEntity
import com.example.data.local.DownloadHistoryEntity
import com.example.data.local.DownloadTaskEntity
import com.example.data.local.LogEntryEntity
import com.example.data.local.ProxyProfileEntity
import com.example.data.local.ScheduleRuleEntity
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ConduitDatabaseTest {

  private lateinit var db: ConduitDatabase

  @Before
  fun setUp() {
    val context = ApplicationProvider.getApplicationContext<Context>()
    db = Room.inMemoryDatabaseBuilder(context, ConduitDatabase::class.java)
      .allowMainThreadQueries()
      .build()
  }

  @After
  fun tearDown() {
    db.close()
  }

  @Test
  fun accountsAndApiProfiles_respectSetNullForeignKey() = runTest {
    val profileId = db.apiProfileDao().insert(
      ApiProfileEntity(
        label = "Personal",
        apiId = 12345,
        apiHashEncrypted = "v1:encrypted",
        apiHashMasked = "abcd••••wxyz",
        isActive = true
      )
    )
    val accountId = db.accountDao().insert(
      AccountEntity(
        label = "Main",
        maskedPhone = "+12••••89",
        credentialProfileId = profileId,
        authState = "AWAITING_ENGINE",
        isActive = true,
        sessionDirName = "session_1"
      )
    )

    assertEquals(1, db.accountDao().observeAll().first().size)
    db.apiProfileDao().deleteById(profileId)
    val remaining = db.accountDao().observeAll().first()
    assertEquals(1, remaining.size)
    assertEquals(accountId, remaining.first().id)
    assertNull(remaining.first().credentialProfileId)
  }

  @Test
  fun downloadsAndChunks_respectCascadeDelete() = runTest {
    val now = System.currentTimeMillis()
    val taskId = db.downloadDao().insert(
      DownloadTaskEntity(
        fileName = "archive.tar",
        mimeType = "application/x-tar",
        sourceReference = "t.me/test/1",
        totalBytes = 4096,
        downloadedBytes = 0,
        status = "QUEUED",
        priority = "HIGH",
        chunkLimit = 2,
        speedLimitKbps = 0,
        retryCount = 0,
        maxRetries = 5,
        destinationRelativePath = "archive.tar",
        sha256Checksum = null,
        failureReason = null,
        createdAtMillis = now,
        updatedAtMillis = now
      )
    )
    db.downloadDao().insertChunk(
      DownloadChunkEntity(taskId, 0, 0, 2047, 0, isComplete = false, checksumVerified = false)
    )
    db.downloadDao().insertChunk(
      DownloadChunkEntity(taskId, 1, 2048, 4095, 0, isComplete = false, checksumVerified = false)
    )

    assertEquals(2, db.downloadDao().observeChunksForTask(taskId).first().size)
    db.downloadDao().deleteById(taskId)
    assertTrue(db.downloadDao().observeChunksForTask(taskId).first().isEmpty())
  }

  @Test
  fun remainingEntities_persistAndQueryCorrectly() = runTest {
    val now = System.currentTimeMillis()
    db.downloadHistoryDao().insert(
      DownloadHistoryEntity(
        taskId = 10L,
        fileName = "release.bin",
        totalBytes = 1024L,
        finalStatus = "COMPLETED",
        destinationRelativePath = "release.bin",
        sha256Checksum = "abc123",
        durationMillis = 5000L,
        completedAtMillis = now
      )
    )
    db.proxyDao().insert(
      ProxyProfileEntity(
        label = "EU SOCKS5",
        category = "TELEGRAM_PROXY",
        protocol = "SOCKS5",
        host = "127.0.0.1",
        port = 1080,
        username = "",
        secretEncrypted = null,
        hasSecret = false,
        lastLatencyMs = 42L,
        healthStatus = "REACHABLE",
        lastTestedAtMillis = now,
        lastError = null,
        failoverPriority = 10,
        isEnabled = true,
        createdAtMillis = now
      )
    )
    db.scheduleDao().insert(
      ScheduleRuleEntity(
        label = "Night",
        isEnabled = true,
        startMinuteOfDay = 60,
        endMinuteOfDay = 360,
        daysOfWeekMask = 0b1111111,
        requireUnmeteredWifi = true,
        requireCharging = false,
        maxConcurrent = 2,
        speedCapKbps = 0,
        autoPauseOutsideWindow = true,
        createdAtMillis = now
      )
    )
    db.logDao().insert(LogEntryEntity(timestampMillis = now, severity = "INFO", tag = "ENGINE", message = "Boot"))
    db.statsDao().upsert(DailyStatEntity("2026-12-19", 2048L, 1, 0))
    db.settingsDao().put(AppSettingEntity("theme_mode", "LIGHT"))

    assertEquals(1, db.downloadHistoryDao().observeAll().first().size)
    assertEquals(1, db.proxyDao().observeAll().first().size)
    assertEquals(1, db.scheduleDao().observeAll().first().size)
    assertEquals(1, db.logDao().observeRecent(10).first().size)
    assertEquals(1, db.statsDao().observeRecentDays().first().size)
    assertEquals("LIGHT", db.settingsDao().observeAll().first().first().value)
  }

  @Test
  fun migration1To2_createsDownloadHistoryTableAndIndexes() {
    val context = ApplicationProvider.getApplicationContext<Context>()
    val helper = FrameworkSQLiteOpenHelperFactory().create(
      SupportSQLiteOpenHelper.Configuration.builder(context)
        .name(null)
        .callback(object : SupportSQLiteOpenHelper.Callback(1) {
          override fun onCreate(db: SupportSQLiteDatabase) {
            // Minimal v1 placeholder
          }

          override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
        })
        .build()
    )
    val sqliteDb = helper.writableDatabase
    ConduitDatabase.MIGRATION_1_2.migrate(sqliteDb)

    sqliteDb.query("SELECT name FROM sqlite_master WHERE type='table' AND name='download_history'").use { cursor ->
      assertTrue("download_history table must exist after MIGRATION_1_2", cursor.moveToFirst())
    }
    sqliteDb.query("SELECT name FROM sqlite_master WHERE type='index' AND name='index_download_history_completedAtMillis'").use { cursor ->
      assertTrue("completedAtMillis index must exist after MIGRATION_1_2", cursor.moveToFirst())
    }
    helper.close()
  }

  @Test
  fun migration2To3_addsPhase2ColumnsToAccounts() {
    val context = ApplicationProvider.getApplicationContext<Context>()
    val helper = FrameworkSQLiteOpenHelperFactory().create(
      SupportSQLiteOpenHelper.Configuration.builder(context)
        .name(null)
        .callback(object : SupportSQLiteOpenHelper.Callback(2) {
          override fun onCreate(db: SupportSQLiteDatabase) {
            db.execSQL(
              """
              CREATE TABLE IF NOT EXISTS `accounts` (
                `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                `label` TEXT NOT NULL,
                `maskedPhone` TEXT NOT NULL,
                `credentialProfileId` INTEGER,
                `authState` TEXT NOT NULL,
                `isActive` INTEGER NOT NULL,
                `sessionDirName` TEXT NOT NULL,
                `createdAtMillis` INTEGER NOT NULL
              )
              """.trimIndent()
            )
          }

          override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
        })
        .build()
    )
    val sqliteDb = helper.writableDatabase
    ConduitDatabase.MIGRATION_2_3.migrate(sqliteDb)

    val columns = mutableSetOf<String>()
    sqliteDb.query("PRAGMA table_info(`accounts`)").use { cursor ->
      val nameIdx = cursor.getColumnIndex("name")
      while (cursor.moveToNext()) {
        columns += cursor.getString(nameIdx)
      }
    }
    listOf(
      "dbKeyEncrypted",
      "useTestDc",
      "telegramUserId",
      "displayName",
      "username",
      "lastConnectionState",
      "lastConnectedAtMillis"
    ).forEach { expected ->
      assertTrue("Missing column $expected after MIGRATION_2_3", expected in columns)
    }
    helper.close()
  }

  @Test
  fun migration3To4_addsPhase3DownloadAndChunkColumns() {
    val context = ApplicationProvider.getApplicationContext<Context>()
    val helper = FrameworkSQLiteOpenHelperFactory().create(
      SupportSQLiteOpenHelper.Configuration.builder(context)
        .name(null)
        .callback(object : SupportSQLiteOpenHelper.Callback(3) {
          override fun onCreate(db: SupportSQLiteDatabase) {
            db.execSQL(
              """
              CREATE TABLE IF NOT EXISTS `downloads` (
                `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                `accountId` INTEGER,
                `fileName` TEXT NOT NULL,
                `mimeType` TEXT NOT NULL,
                `sourceReference` TEXT NOT NULL,
                `totalBytes` INTEGER NOT NULL,
                `downloadedBytes` INTEGER NOT NULL,
                `status` TEXT NOT NULL,
                `priority` TEXT NOT NULL,
                `chunkLimit` INTEGER NOT NULL,
                `speedLimitKbps` INTEGER NOT NULL,
                `retryCount` INTEGER NOT NULL,
                `maxRetries` INTEGER NOT NULL,
                `destinationRelativePath` TEXT NOT NULL,
                `sha256Checksum` TEXT,
                `failureReason` TEXT,
                `createdAtMillis` INTEGER NOT NULL,
                `updatedAtMillis` INTEGER NOT NULL
              )
              """.trimIndent()
            )
            db.execSQL(
              """
              CREATE TABLE IF NOT EXISTS `download_chunks` (
                `taskId` INTEGER NOT NULL,
                `chunkIndex` INTEGER NOT NULL,
                `startOffset` INTEGER NOT NULL,
                `endOffset` INTEGER NOT NULL,
                `writtenBytes` INTEGER NOT NULL,
                `isComplete` INTEGER NOT NULL,
                `checksumVerified` INTEGER NOT NULL,
                PRIMARY KEY(`taskId`, `chunkIndex`)
              )
              """.trimIndent()
            )
          }

          override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
        })
        .build()
    )
    val sqliteDb = helper.writableDatabase
    ConduitDatabase.MIGRATION_3_4.migrate(sqliteDb)

    val downloadCols = mutableSetOf<String>()
    sqliteDb.query("PRAGMA table_info(`downloads`)").use { cursor ->
      val idx = cursor.getColumnIndex("name")
      while (cursor.moveToNext()) downloadCols += cursor.getString(idx)
    }
    listOf(
      "chatId",
      "messageId",
      "telegramFileId",
      "remoteFileId",
      "uniqueFileId",
      "tempRelativePath",
      "bytesPerSecond",
      "integrityNote"
    ).forEach { expected ->
      assertTrue("Missing downloads column $expected after MIGRATION_3_4", expected in downloadCols)
    }

    val chunkCols = mutableSetOf<String>()
    sqliteDb.query("PRAGMA table_info(`download_chunks`)").use { cursor ->
      val idx = cursor.getColumnIndex("name")
      while (cursor.moveToNext()) chunkCols += cursor.getString(idx)
    }
    listOf("retryCount", "lastError", "updatedAtMillis").forEach { expected ->
      assertTrue("Missing download_chunks column $expected after MIGRATION_3_4", expected in chunkCols)
    }
    helper.close()
  }

  @Test
  fun migration4To5_addsPhase4ManagementColumnsAndBackfillsOrder() {
    val context = ApplicationProvider.getApplicationContext<Context>()
    val helper = FrameworkSQLiteOpenHelperFactory().create(
      SupportSQLiteOpenHelper.Configuration.builder(context)
        .name(null)
        .callback(object : SupportSQLiteOpenHelper.Callback(4) {
          override fun onCreate(db: SupportSQLiteDatabase) {
            db.execSQL(
              """
              CREATE TABLE IF NOT EXISTS `downloads` (
                `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                `accountId` INTEGER,
                `fileName` TEXT NOT NULL,
                `mimeType` TEXT NOT NULL,
                `sourceReference` TEXT NOT NULL,
                `totalBytes` INTEGER NOT NULL,
                `downloadedBytes` INTEGER NOT NULL,
                `status` TEXT NOT NULL,
                `priority` TEXT NOT NULL,
                `chunkLimit` INTEGER NOT NULL,
                `speedLimitKbps` INTEGER NOT NULL,
                `retryCount` INTEGER NOT NULL,
                `maxRetries` INTEGER NOT NULL,
                `destinationRelativePath` TEXT NOT NULL,
                `sha256Checksum` TEXT,
                `failureReason` TEXT,
                `createdAtMillis` INTEGER NOT NULL,
                `updatedAtMillis` INTEGER NOT NULL,
                `chatId` INTEGER,
                `messageId` INTEGER,
                `telegramFileId` INTEGER,
                `remoteFileId` TEXT,
                `uniqueFileId` TEXT,
                `tempRelativePath` TEXT,
                `bytesPerSecond` INTEGER NOT NULL DEFAULT 0,
                `integrityNote` TEXT
              )
              """.trimIndent()
            )
            db.execSQL(
              """
              INSERT INTO `downloads` (
                `id`, `fileName`, `mimeType`, `sourceReference`, `totalBytes`, `downloadedBytes`,
                `status`, `priority`, `chunkLimit`, `speedLimitKbps`, `retryCount`, `maxRetries`,
                `destinationRelativePath`, `createdAtMillis`, `updatedAtMillis`, `bytesPerSecond`
              ) VALUES (
                7, 'legacy.pdf', 'application/pdf', 't.me/test/7', 4096, 0,
                'QUEUED', 'NORMAL', 2, 0, 0, 5,
                'legacy.pdf', 1700000000000, 1700000000000, 0
              )
              """.trimIndent()
            )
          }

          override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
        })
        .build()
    )
    val sqliteDb = helper.writableDatabase
    ConduitDatabase.MIGRATION_4_5.migrate(sqliteDb)

    val downloadCols = mutableSetOf<String>()
    sqliteDb.query("PRAGMA table_info(`downloads`)").use { cursor ->
      val idx = cursor.getColumnIndex("name")
      while (cursor.moveToNext()) downloadCols += cursor.getString(idx)
    }
    listOf(
      "averageBytesPerSecond",
      "queueOrder",
      "category",
      "queuedAtMillis",
      "startedAtMillis",
      "exportedSafUri"
    ).forEach { expected ->
      assertTrue("Missing downloads column $expected after MIGRATION_4_5", expected in downloadCols)
    }

    sqliteDb.query("SELECT `queueOrder`, `queuedAtMillis`, `category` FROM `downloads` WHERE `id` = 7").use { cursor ->
      assertTrue(cursor.moveToFirst())
      assertEquals(7, cursor.getInt(0))
      assertEquals(1700000000000L, cursor.getLong(1))
      assertEquals("OTHER", cursor.getString(2))
    }
    helper.close()
  }

  @Test
  fun migration5To6_addsPhase5ProxyColumnsAndIndex() {
    val context = ApplicationProvider.getApplicationContext<Context>()
    val helper = FrameworkSQLiteOpenHelperFactory().create(
      SupportSQLiteOpenHelper.Configuration.builder(context)
        .name(null)
        .callback(object : SupportSQLiteOpenHelper.Callback(5) {
          override fun onCreate(db: SupportSQLiteDatabase) {
            db.execSQL(
              """
              CREATE TABLE IF NOT EXISTS `proxies` (
                `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                `label` TEXT NOT NULL,
                `category` TEXT NOT NULL,
                `protocol` TEXT NOT NULL,
                `host` TEXT NOT NULL,
                `port` INTEGER NOT NULL,
                `username` TEXT NOT NULL,
                `secretEncrypted` TEXT,
                `hasSecret` INTEGER NOT NULL,
                `lastLatencyMs` INTEGER,
                `healthStatus` TEXT NOT NULL,
                `lastTestedAtMillis` INTEGER,
                `lastError` TEXT,
                `failoverPriority` INTEGER NOT NULL,
                `isEnabled` INTEGER NOT NULL,
                `createdAtMillis` INTEGER NOT NULL
              )
              """.trimIndent()
            )
            db.execSQL(
              """
              INSERT INTO `proxies` (
                `id`, `label`, `category`, `protocol`, `host`, `port`, `username`,
                `secretEncrypted`, `hasSecret`, `lastLatencyMs`, `healthStatus`,
                `lastTestedAtMillis`, `lastError`, `failoverPriority`, `isEnabled`, `createdAtMillis`
              ) VALUES (
                3, 'Legacy SOCKS', 'TELEGRAM_PROXY', 'SOCKS5', '203.0.113.10', 1080, 'u',
                NULL, 0, 40, 'REACHABLE',
                1700000001000, NULL, 10, 1, 1700000000000
              )
              """.trimIndent()
            )
          }

          override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
        })
        .build()
    )
    val sqliteDb = helper.writableDatabase
    ConduitDatabase.MIGRATION_5_6.migrate(sqliteDb)

    val cols = mutableSetOf<String>()
    sqliteDb.query("PRAGMA table_info(`proxies`)").use { cursor ->
      val idx = cursor.getColumnIndex("name")
      while (cursor.moveToNext()) cols += cursor.getString(idx)
    }
    listOf(
      "groupName",
      "sourceType",
      "configSummary",
      "configMetadataJson",
      "configEncrypted",
      "subscriptionUrlEncrypted",
      "tdlibProxyId",
      "isActiveTunnel",
      "updatedAtMillis"
    ).forEach { expected ->
      assertTrue("Missing proxies column $expected after MIGRATION_5_6", expected in cols)
    }

    sqliteDb.query(
      "SELECT `groupName`, `sourceType`, `isActiveTunnel`, `updatedAtMillis`, `label` FROM `proxies` WHERE `id` = 3"
    ).use { cursor ->
      assertTrue(cursor.moveToFirst())
      assertEquals("Default", cursor.getString(0))
      assertEquals("MANUAL", cursor.getString(1))
      assertEquals(0, cursor.getInt(2))
      assertEquals(1700000000000L, cursor.getLong(3))
      assertEquals("Legacy SOCKS", cursor.getString(4))
    }

    sqliteDb.query("SELECT name FROM sqlite_master WHERE type='index' AND name='index_proxies_groupName'").use { cursor ->
      assertTrue("index_proxies_groupName must exist after MIGRATION_5_6", cursor.moveToFirst())
    }
    helper.close()
  }

  @Test
  fun migration6To7_addsProxyStatsColumnsAndHealthEventsTable() {
    val context = ApplicationProvider.getApplicationContext<Context>()
    val helper = FrameworkSQLiteOpenHelperFactory().create(
      SupportSQLiteOpenHelper.Configuration.builder(context)
        .name(null)
        .callback(object : SupportSQLiteOpenHelper.Callback(6) {
          override fun onCreate(db: SupportSQLiteDatabase) {
            db.execSQL(
              """
              CREATE TABLE IF NOT EXISTS `proxies` (
                `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                `label` TEXT NOT NULL,
                `category` TEXT NOT NULL,
                `protocol` TEXT NOT NULL,
                `host` TEXT NOT NULL,
                `port` INTEGER NOT NULL,
                `username` TEXT NOT NULL,
                `secretEncrypted` TEXT,
                `hasSecret` INTEGER NOT NULL,
                `lastLatencyMs` INTEGER,
                `healthStatus` TEXT NOT NULL,
                `lastTestedAtMillis` INTEGER,
                `lastError` TEXT,
                `failoverPriority` INTEGER NOT NULL,
                `isEnabled` INTEGER NOT NULL,
                `groupName` TEXT NOT NULL,
                `sourceType` TEXT NOT NULL,
                `configSummary` TEXT NOT NULL,
                `configMetadataJson` TEXT,
                `configEncrypted` TEXT,
                `subscriptionUrlEncrypted` TEXT,
                `tdlibProxyId` INTEGER,
                `isActiveTunnel` INTEGER NOT NULL,
                `createdAtMillis` INTEGER NOT NULL,
                `updatedAtMillis` INTEGER NOT NULL
              )
              """.trimIndent()
            )
            db.execSQL(
              """
              INSERT INTO `proxies` (
                `id`, `label`, `category`, `protocol`, `host`, `port`, `username`,
                `secretEncrypted`, `hasSecret`, `lastLatencyMs`, `healthStatus`,
                `lastTestedAtMillis`, `lastError`, `failoverPriority`, `isEnabled`,
                `groupName`, `sourceType`, `configSummary`, `configMetadataJson`,
                `configEncrypted`, `subscriptionUrlEncrypted`, `tdlibProxyId`,
                `isActiveTunnel`, `createdAtMillis`, `updatedAtMillis`
              ) VALUES (
                9, 'V6 Proxy', 'TELEGRAM_PROXY', 'MTPROTO', '198.51.100.2', 443, '',
                NULL, 1, 55, 'TELEGRAM_VERIFIED',
                1700000001000, NULL, 10, 1,
                'Fast-EU', 'MANUAL', 'MTProto · 198.51.100.2:443', NULL,
                NULL, NULL, 1,
                0, 1700000000000, 1700000000000
              )
              """.trimIndent()
            )
          }

          override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
        })
        .build()
    )
    val sqliteDb = helper.writableDatabase
    ConduitDatabase.MIGRATION_6_7.migrate(sqliteDb)

    val cols = mutableSetOf<String>()
    sqliteDb.query("PRAGMA table_info(`proxies`)").use { cursor ->
      val idx = cursor.getColumnIndex("name")
      while (cursor.moveToNext()) cols += cursor.getString(idx)
    }
    listOf(
      "totalConnections",
      "successfulConnections",
      "failedConnections",
      "consecutiveTimeouts",
      "averageLatencyMs",
      "latencySamplesCount",
      "totalTransferredBytes",
      "totalUptimeMillis",
      "lastConnectedAtMillis",
      "lastFailureKind"
    ).forEach { expected ->
      assertTrue("Missing proxies column $expected after MIGRATION_6_7", expected in cols)
    }

    sqliteDb.query("SELECT name FROM sqlite_master WHERE type='table' AND name='proxy_health_events'").use { cursor ->
      assertTrue("proxy_health_events table must exist after MIGRATION_6_7", cursor.moveToFirst())
    }
    sqliteDb.query("SELECT name FROM sqlite_master WHERE type='index' AND name='index_proxy_health_events_proxyId'").use { cursor ->
      assertTrue("index_proxy_health_events_proxyId must exist after MIGRATION_6_7", cursor.moveToFirst())
    }
    sqliteDb.query("SELECT name FROM sqlite_master WHERE type='index' AND name='index_proxy_health_events_timestampMillis'").use { cursor ->
      assertTrue("index_proxy_health_events_timestampMillis must exist after MIGRATION_6_7", cursor.moveToFirst())
    }

    sqliteDb.execSQL("PRAGMA foreign_keys = ON")
    sqliteDb.execSQL(
      """
      INSERT INTO `proxy_health_events` (
        `proxyId`, `proxyLabel`, `eventType`, `failureKind`, `reachabilityOk`,
        `telegramOk`, `latencyMs`, `transferredBytesDelta`, `detail`, `timestampMillis`
      ) VALUES (9, 'V6 Proxy', 'HEALTH_CHECK', 'NONE', 1, 1, 55, 0, 'OK', 1700000002000)
      """.trimIndent()
    )
    sqliteDb.execSQL("DELETE FROM `proxies` WHERE `id` = 9")
    sqliteDb.query("SELECT COUNT(*) FROM `proxy_health_events` WHERE `proxyId` = 9").use { cursor ->
      assertTrue(cursor.moveToFirst())
      assertEquals(0, cursor.getInt(0))
    }
    helper.close()
  }

  @Test
  fun migration7To8_extendsSchedulesAndCreatesAutomationTables() {
    val context = ApplicationProvider.getApplicationContext<Context>()
    val helper = FrameworkSQLiteOpenHelperFactory().create(
      SupportSQLiteOpenHelper.Configuration.builder(context)
        .name(null)
        .callback(object : SupportSQLiteOpenHelper.Callback(7) {
          override fun onCreate(db: SupportSQLiteDatabase) {
            db.execSQL(
              """
              CREATE TABLE IF NOT EXISTS `schedules` (
                `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                `label` TEXT NOT NULL,
                `isEnabled` INTEGER NOT NULL,
                `startMinuteOfDay` INTEGER NOT NULL,
                `endMinuteOfDay` INTEGER NOT NULL,
                `daysOfWeekMask` INTEGER NOT NULL,
                `requireUnmeteredWifi` INTEGER NOT NULL,
                `requireCharging` INTEGER NOT NULL,
                `maxConcurrent` INTEGER NOT NULL,
                `speedCapKbps` INTEGER NOT NULL,
                `autoPauseOutsideWindow` INTEGER NOT NULL,
                `createdAtMillis` INTEGER NOT NULL
              )
              """.trimIndent()
            )
            db.execSQL(
              """
              INSERT INTO `schedules` (
                `id`, `label`, `isEnabled`, `startMinuteOfDay`, `endMinuteOfDay`,
                `daysOfWeekMask`, `requireUnmeteredWifi`, `requireCharging`,
                `maxConcurrent`, `speedCapKbps`, `autoPauseOutsideWindow`, `createdAtMillis`
              ) VALUES
                (1, 'Wifi Legacy', 1, 60, 360, 127, 1, 0, 2, 0, 1, 1700000000000),
                (2, 'Any Net Legacy', 1, 0, 1439, 127, 0, 0, 3, 0, 0, 1700000000000)
              """.trimIndent()
            )
          }

          override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
        })
        .build()
    )
    val sqliteDb = helper.writableDatabase
    ConduitDatabase.MIGRATION_7_8.migrate(sqliteDb)

    val cols = mutableSetOf<String>()
    sqliteDb.query("PRAGMA table_info(`schedules`)").use { cursor ->
      val idx = cursor.getColumnIndex("name")
      while (cursor.moveToNext()) cols += cursor.getString(idx)
    }
    listOf(
      "scheduleType",
      "oneTimeTriggerMillis",
      "repeatIntervalMinutes",
      "timezoneId",
      "networkMode",
      "minStorageMb",
      "maxDailyTransferMb",
      "nextRunAtMillis",
      "lastTriggeredAtMillis",
      "lastExecutedWindowKey"
    ).forEach { expected ->
      assertTrue("Missing schedules column $expected after MIGRATION_7_8", expected in cols)
    }

    // Backfill check
    sqliteDb.query("SELECT `networkMode` FROM `schedules` WHERE `id` = 1").use { cursor ->
      assertTrue(cursor.moveToFirst())
      assertEquals("WIFI_ONLY", cursor.getString(0))
    }
    sqliteDb.query("SELECT `networkMode` FROM `schedules` WHERE `id` = 2").use { cursor ->
      assertTrue(cursor.moveToFirst())
      assertEquals("ANY", cursor.getString(0))
    }

    // Tables & indexes
    listOf("automation_rules", "scheduler_execution_history").forEach { tbl ->
      sqliteDb.query("SELECT name FROM sqlite_master WHERE type='table' AND name='$tbl'").use { cursor ->
        assertTrue("Table $tbl must exist after MIGRATION_7_8", cursor.moveToFirst())
      }
    }
    listOf(
      "index_automation_rules_linkedScheduleId",
      "index_automation_rules_isEnabled",
      "index_automation_rules_triggerType",
      "index_scheduler_execution_history_executedAtMillis",
      "index_scheduler_execution_history_sourceType",
      "index_scheduler_execution_history_sourceId"
    ).forEach { idxName ->
      sqliteDb.query("SELECT name FROM sqlite_master WHERE type='index' AND name='$idxName'").use { cursor ->
        assertTrue("Index $idxName must exist after MIGRATION_7_8", cursor.moveToFirst())
      }
    }

    // Verify FK ON DELETE SET NULL on automation_rules.linkedScheduleId
    sqliteDb.execSQL("PRAGMA foreign_keys = ON")
    sqliteDb.execSQL(
      """
      INSERT INTO `automation_rules` (
        `label`, `isEnabled`, `triggerType`, `linkedScheduleId`, `networkMode`,
        `requireCharging`, `pauseInBatterySaver`, `minStorageMb`, `maxDailyTransferMb`,
        `requireActiveScheduleWindow`, `actionType`, `speedCapKbps`, `maxConcurrent`,
        `lastExecutedAtMillis`, `createdAtMillis`, `updatedAtMillis`
      ) VALUES (
        'Linked Rule', 1, 'SCHEDULE_WINDOW_START', 1, 'WIFI_ONLY',
        0, 1, 512, 0, 0, 'START_QUEUE', 0, 0, NULL, 1700000000000, 1700000000000
      )
      """.trimIndent()
    )
    sqliteDb.execSQL("DELETE FROM `schedules` WHERE `id` = 1")
    sqliteDb.query("SELECT `linkedScheduleId` FROM `automation_rules` WHERE `label` = 'Linked Rule'").use { cursor ->
      assertTrue(cursor.moveToFirst())
      assertTrue(cursor.isNull(0))
    }
    helper.close()
  }

  @Test
  fun migration8To9AddsStructuredLogsAndSpeedStatsColumns() {
    val appContext = ApplicationProvider.getApplicationContext<Context>()
    val helper = FrameworkSQLiteOpenHelperFactory().create(
      SupportSQLiteOpenHelper.Configuration.builder(appContext)
        .name(null)
        .callback(object : SupportSQLiteOpenHelper.Callback(8) {
          override fun onCreate(db: SupportSQLiteDatabase) {
            db.execSQL(
              """
              CREATE TABLE `logs` (
                `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                `timestampMillis` INTEGER NOT NULL,
                `severity` TEXT NOT NULL,
                `tag` TEXT NOT NULL,
                `message` TEXT NOT NULL
              )
              """.trimIndent()
            )
            db.execSQL(
              """
              CREATE TABLE `stats_daily` (
                `dateIso` TEXT PRIMARY KEY NOT NULL,
                `bytesDownloaded` INTEGER NOT NULL,
                `filesCompleted` INTEGER NOT NULL,
                `filesFailed` INTEGER NOT NULL
              )
              """.trimIndent()
            )
            db.execSQL(
              """
              INSERT INTO `logs` (`timestampMillis`, `severity`, `tag`, `message`) VALUES
                (1700000000000, 'INFO', 'DOWNLOAD', 'Legacy download'),
                (1700000001000, 'WARN', 'SECURITY', 'Legacy security'),
                (1700000002000, 'INFO', 'PROXY', 'Legacy proxy'),
                (1700000003000, 'INFO', 'ENGINE', 'Legacy engine')
              """.trimIndent()
            )
            db.execSQL(
              "INSERT INTO `stats_daily` (`dateIso`, `bytesDownloaded`, `filesCompleted`, `filesFailed`) VALUES ('2026-12-19', 4096, 2, 1)"
            )
          }

          override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
        })
        .build()
    )
    val sqliteDb = helper.writableDatabase
    ConduitDatabase.MIGRATION_8_9.migrate(sqliteDb)

    val logCols = mutableSetOf<String>()
    sqliteDb.query("PRAGMA table_info(`logs`)").use { cursor ->
      val idx = cursor.getColumnIndex("name")
      while (cursor.moveToNext()) logCols += cursor.getString(idx)
    }
    listOf("category", "component", "event", "errorCode", "diagnosticContext").forEach { col ->
      assertTrue("Missing logs column $col after MIGRATION_8_9", col in logCols)
    }

    val mappedCategories = mutableMapOf<String, String>()
    sqliteDb.query("SELECT `tag`, `category` FROM `logs`").use { cursor ->
      while (cursor.moveToNext()) {
        mappedCategories[cursor.getString(0)] = cursor.getString(1)
      }
    }
    assertEquals("DOWNLOAD_ENGINE", mappedCategories["DOWNLOAD"])
    assertEquals("AUTHENTICATION", mappedCategories["SECURITY"])
    assertEquals("PROXY_ENGINE", mappedCategories["PROXY"])
    assertEquals("TELEGRAM", mappedCategories["ENGINE"])

    sqliteDb.query("SELECT name FROM sqlite_master WHERE type='index' AND name='index_logs_category'").use { cursor ->
      assertTrue("Index index_logs_category must exist after MIGRATION_8_9", cursor.moveToFirst())
    }

    val statCols = mutableSetOf<String>()
    sqliteDb.query("PRAGMA table_info(`stats_daily`)").use { cursor ->
      val idx = cursor.getColumnIndex("name")
      while (cursor.moveToNext()) statCols += cursor.getString(idx)
    }
    listOf("peakSpeedBps", "avgSpeedSumBps", "avgSpeedSamples", "totalTransferDurationMillis").forEach { col ->
      assertTrue("Missing stats_daily column $col after MIGRATION_8_9", col in statCols)
    }
    sqliteDb.query("SELECT `bytesDownloaded`, `peakSpeedBps`, `avgSpeedSamples` FROM `stats_daily` WHERE `dateIso`='2026-12-19'").use { cursor ->
      assertTrue(cursor.moveToFirst())
      assertEquals(4096L, cursor.getLong(0))
      assertEquals(0L, cursor.getLong(1))
      assertEquals(0, cursor.getInt(2))
    }
    helper.close()
  }

  @Test
  fun migration9To10_addsPolicyHoldReasonsAndBackfillsLegacyHolds() {
    val appContext = ApplicationProvider.getApplicationContext<Context>()
    val helper = FrameworkSQLiteOpenHelperFactory().create(
      SupportSQLiteOpenHelper.Configuration.builder(appContext)
        .name(null)
        .callback(object : SupportSQLiteOpenHelper.Callback(9) {
          override fun onCreate(db: SupportSQLiteDatabase) {
            db.execSQL(
              """
              CREATE TABLE `downloads` (
                `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                `accountId` INTEGER,
                `fileName` TEXT NOT NULL,
                `mimeType` TEXT NOT NULL,
                `sourceReference` TEXT NOT NULL,
                `totalBytes` INTEGER NOT NULL,
                `downloadedBytes` INTEGER NOT NULL,
                `status` TEXT NOT NULL,
                `priority` TEXT NOT NULL,
                `chunkLimit` INTEGER NOT NULL,
                `speedLimitKbps` INTEGER NOT NULL,
                `retryCount` INTEGER NOT NULL,
                `maxRetries` INTEGER NOT NULL,
                `destinationRelativePath` TEXT NOT NULL,
                `sha256Checksum` TEXT,
                `failureReason` TEXT,
                `chatId` INTEGER,
                `messageId` INTEGER,
                `telegramFileId` INTEGER,
                `remoteFileId` TEXT,
                `uniqueFileId` TEXT,
                `tempRelativePath` TEXT,
                `bytesPerSecond` INTEGER NOT NULL DEFAULT 0,
                `averageBytesPerSecond` INTEGER NOT NULL DEFAULT 0,
                `integrityNote` TEXT,
                `queueOrder` INTEGER NOT NULL DEFAULT 0,
                `category` TEXT NOT NULL DEFAULT 'OTHER',
                `queuedAtMillis` INTEGER NOT NULL DEFAULT 0,
                `startedAtMillis` INTEGER,
                `exportedSafUri` TEXT,
                `createdAtMillis` INTEGER NOT NULL,
                `updatedAtMillis` INTEGER NOT NULL
              )
              """.trimIndent()
            )
            val rows = listOf(
              Triple(1, "PAUSED", "'Paused by Battery Saver'"),
              Triple(2, "PAUSED", "'Paused: daily transfer limit reached'"),
              Triple(3, "PAUSED", "'Paused outside scheduled download window'"),
              Triple(4, "PAUSED", "'Waiting for Wi-Fi network'"),
              Triple(5, "PAUSED", "'Waiting for proxy failover...'"),
              Triple(6, "PAUSED", "'Paused by user'"),
              Triple(7, "ACTIVE", "NULL")
            )
            rows.forEach { (id, status, reasonSql) ->
              db.execSQL(
                """
                INSERT INTO `downloads` (
                  `id`, `fileName`, `mimeType`, `sourceReference`, `totalBytes`, `downloadedBytes`,
                  `status`, `priority`, `chunkLimit`, `speedLimitKbps`, `retryCount`, `maxRetries`,
                  `destinationRelativePath`, `failureReason`, `createdAtMillis`, `updatedAtMillis`
                ) VALUES (
                  $id, 'f$id.bin', 'application/octet-stream', 't.me/c/$id', 1024, 0,
                  '$status', 'NORMAL', 2, 0, 0, 5, 'f$id.bin', $reasonSql, 1700000000000, 1700000000000
                )
                """.trimIndent()
              )
            }
          }

          override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
        })
        .build()
    )
    val sqliteDb = helper.writableDatabase
    ConduitDatabase.MIGRATION_9_10.migrate(sqliteDb)

    val cols = mutableSetOf<String>()
    sqliteDb.query("PRAGMA table_info(`downloads`)").use { cursor ->
      val idx = cursor.getColumnIndex("name")
      while (cursor.moveToNext()) cols += cursor.getString(idx)
    }
    assertTrue("policyHoldReasons column must exist after MIGRATION_9_10", "policyHoldReasons" in cols)

    val reasonsById = mutableMapOf<Int, String>()
    sqliteDb.query("SELECT `id`, `policyHoldReasons` FROM `downloads`").use { cursor ->
      while (cursor.moveToNext()) {
        reasonsById[cursor.getInt(0)] = cursor.getString(1)
      }
    }
    assertEquals("BATTERY_SAVER", reasonsById[1])
    assertEquals("DAILY_LIMIT", reasonsById[2])
    assertEquals("SCHEDULE_WINDOW", reasonsById[3])
    assertEquals("CONDITION", reasonsById[4])
    assertEquals("PROXY_FAILOVER", reasonsById[5])
    assertEquals("", reasonsById[6])
    assertEquals("", reasonsById[7])
    helper.close()
  }
}
