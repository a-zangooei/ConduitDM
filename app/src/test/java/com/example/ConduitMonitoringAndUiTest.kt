package com.example

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.ConduitDatabase
import com.example.data.repository.LogRepository
import com.example.data.repository.SettingsRepository
import com.example.data.repository.StatsRepository
import com.example.domain.model.AccentPreset
import com.example.domain.model.AppSettings
import com.example.domain.model.DailyStatModel
import com.example.domain.model.DownloadHistoryModel
import com.example.domain.model.DownloadStatus
import com.example.domain.model.DownloadTaskModel
import com.example.domain.model.LogCategory
import com.example.domain.model.LogDateFilter
import com.example.domain.model.LogEntryModel
import com.example.domain.model.LogExportFormat
import com.example.domain.model.LogSeverity
import com.example.domain.model.LogTag
import com.example.domain.model.NotificationEventType
import com.example.domain.model.ProxyCategory
import com.example.domain.model.ProxyHealthStatus
import com.example.domain.model.ProxyProfileModel
import com.example.domain.model.ProxyProtocol
import com.example.domain.model.StatsRange
import com.example.domain.model.ThemeMode
import com.example.domain.model.TransferMetrics
import com.example.domain.util.LogFilterCriteria
import com.example.domain.util.LogFormatterAndFilter
import com.example.domain.util.StatisticsAggregator
import com.example.monitoring.ConduitLogger
import com.example.service.ConduitNotificationCoordinator
import com.example.service.ConduitNotificationPayload
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ConduitMonitoringAndUiTest {

  private lateinit var db: ConduitDatabase
  private lateinit var logRepo: LogRepository
  private lateinit var statsRepo: StatsRepository
  private lateinit var settingsRepo: SettingsRepository

  @Before
  fun setUp() {
    val context = ApplicationProvider.getApplicationContext<Context>()
    db = Room.inMemoryDatabaseBuilder(context, ConduitDatabase::class.java)
      .allowMainThreadQueries()
      .build()
    logRepo = LogRepository(db.logDao())
    statsRepo = StatsRepository(db.statsDao())
    settingsRepo = SettingsRepository(db.settingsDao())
  }

  @After
  fun tearDown() {
    db.close()
  }

  @Test
  fun structuredLoggerCoversAllCategoriesAndRedactsEveryField() = runBlocking {
    val logger = ConduitLogger(logRepo) { 200 }
    LogCategory.entries.forEach { category ->
      logger.logStructured(
        severity = LogSeverity.WARN,
        category = category,
        component = "Comp-${category.name}",
        event = "evt_token=secret123",
        message = "Auth phone +15551234567 bearer my_bearer_token",
        errorCode = "ERR_password=abc",
        diagnosticContext = "api_hash=0123456789abcdef0123456789abcdef"
      )
    }
    delay(250L)
    val stored = logRepo.observeRecent(50).first()
    assertEquals(LogCategory.entries.size, stored.size)
    assertEquals(LogCategory.entries.toSet(), stored.map { it.category }.toSet())
    stored.forEach { entry ->
      assertFalse(entry.event.contains("secret123"))
      assertFalse(entry.message.contains("+15551234567"))
      assertFalse(entry.message.contains("my_bearer_token"))
      assertFalse((entry.errorCode ?: "").contains("abc"))
      assertFalse((entry.diagnosticContext ?: "").contains("0123456789abcdef0123456789abcdef"))
      assertTrue(entry.message.contains("[REDACTED_PHONE]"))
      assertTrue(entry.message.contains("Bearer [REDACTED]"))
    }
  }

  @Test
  fun logFilterAndRedactedPlainTextAndJsonExportsWork() {
    val now = 1_766_000_000_000L
    val entries = listOf(
      LogEntryModel(
        id = 1,
        timestampMillis = now - 60_000L,
        severity = LogSeverity.ERROR,
        tag = LogTag.DOWNLOAD,
        category = LogCategory.DOWNLOAD_ENGINE,
        component = "ConduitDownloadEngine",
        event = "chunk_failed",
        errorCode = "TIMEOUT_504",
        diagnosticContext = "token=supersecretvalue",
        message = "Failed downloading from https://user:pass@example.com/file.bin"
      ),
      LogEntryModel(
        id = 2,
        timestampMillis = now - 3L * 24L * 60L * 60L * 1000L,
        severity = LogSeverity.INFO,
        tag = LogTag.PROXY,
        category = LogCategory.PROXY_ENGINE,
        component = "IntelligentProxyCoordinator",
        event = "proxy_switched",
        message = "Switched to backup node"
      ),
      LogEntryModel(
        id = 3,
        timestampMillis = now - 10L * 24L * 60L * 60L * 1000L,
        severity = LogSeverity.DEBUG,
        tag = LogTag.ENGINE,
        category = LogCategory.DATABASE,
        component = "ConduitDatabase",
        event = "migration_8_9",
        message = "Schema updated to v9"
      )
    )

    val byErrorAndCategory = LogFormatterAndFilter.filter(
      entries,
      LogFilterCriteria(severity = LogSeverity.ERROR, category = LogCategory.DOWNLOAD_ENGINE),
      nowMillis = now
    )
    assertEquals(listOf(1L), byErrorAndCategory.map { it.id })

    val bySearchCode = LogFormatterAndFilter.filter(
      entries,
      LogFilterCriteria(query = "timeout_504"),
      nowMillis = now
    )
    assertEquals(listOf(1L), bySearchCode.map { it.id })

    val last24h = LogFormatterAndFilter.filter(
      entries,
      LogFilterCriteria(dateFilter = LogDateFilter.LAST_24H),
      nowMillis = now
    )
    assertEquals(listOf(1L), last24h.map { it.id })

    val last7d = LogFormatterAndFilter.filter(
      entries,
      LogFilterCriteria(dateFilter = LogDateFilter.LAST_7D),
      nowMillis = now
    )
    assertEquals(listOf(1L, 2L), last7d.map { it.id })

    val plain = LogFormatterAndFilter.export(byErrorAndCategory, LogExportFormat.PLAIN_TEXT)
    assertTrue(plain.contains("TIMEOUT_504"))
    assertFalse(plain.contains("supersecretvalue"))
    assertFalse(plain.contains("user:pass"))
    assertTrue(plain.contains("[REDACTED]"))

    val json = LogFormatterAndFilter.export(byErrorAndCategory, LogExportFormat.JSON)
    assertTrue(json.contains("\"category\": \"DOWNLOAD_ENGINE\""))
    assertTrue(json.contains("\"errorCode\": \"TIMEOUT_504\""))
    assertTrue(json.contains("\"redacted\": true"))
    assertFalse(json.contains("supersecretvalue"))
    assertFalse(json.contains("user:pass"))
  }

  @Test
  fun statisticsAggregatorEliminatesTripleCountingAndBuildsAccurateCharts() {
    val tz = TimeZone.getTimeZone("UTC")
    val isoFmt = SimpleDateFormat("yyyy-MM-dd", Locale.US).apply { timeZone = tz }
    val now = isoFmt.parse("2026-12-20")!!.time + 12L * 3_600_000L
    val todayIso = isoFmt.format(Date(now))
    val yesterdayIso = isoFmt.format(Date(now - 86_400_000L))

    // Same completed 1000-byte task exists in downloads, history, AND dailyStats — must count ONCE!
    val downloads = listOf(
      DownloadTaskModel(id = 1L, fileName = "done.bin", totalBytes = 1000L, downloadedBytes = 1000L, status = DownloadStatus.COMPLETED),
      DownloadTaskModel(id = 2L, fileName = "active.bin", totalBytes = 800L, downloadedBytes = 250L, status = DownloadStatus.ACTIVE, bytesPerSecond = 120L),
      DownloadTaskModel(id = 3L, fileName = "failed.bin", totalBytes = 500L, downloadedBytes = 50L, status = DownloadStatus.FAILED)
    )
    val history = listOf(
      DownloadHistoryModel(id = 10L, taskId = 1L, fileName = "done.bin", totalBytes = 1000L, finalStatus = DownloadStatus.COMPLETED, durationMillis = 2000L)
    )
    val dailyStats = listOf(
      DailyStatModel(
        dateIso = todayIso,
        bytesDownloaded = 1000L,
        filesCompleted = 1,
        filesFailed = 1,
        peakSpeedBps = 500L,
        avgSpeedSumBps = 600L,
        avgSpeedSamples = 2
      ),
      DailyStatModel(
        dateIso = yesterdayIso,
        bytesDownloaded = 400L,
        filesCompleted = 1,
        filesFailed = 0,
        peakSpeedBps = 200L,
        avgSpeedSumBps = 200L,
        avgSpeedSamples = 1
      )
    )
    val liveMetrics = mapOf(
      2L to TransferMetrics(taskId = 2L, bytesPerSecond = 120L, averageBytesPerSecond = 100L)
    )
    val proxies = listOf(
      ProxyProfileModel(
        id = 1L,
        label = "EU-MTProto",
        category = ProxyCategory.TELEGRAM_PROXY,
        protocol = ProxyProtocol.MTPROTO,
        host = "1.2.3.4",
        port = 443,
        healthStatus = ProxyHealthStatus.TELEGRAM_VERIFIED,
        totalConnections = 10,
        successfulConnections = 9,
        failedConnections = 1,
        averageLatencyMs = 80L,
        totalTransferredBytes = 1400L,
        totalUptimeMillis = 60_000L
      )
    )

    val result = StatisticsAggregator.aggregate(
      downloads = downloads,
      history = history,
      dailyStats = dailyStats,
      liveMetrics = liveMetrics,
      proxies = proxies,
      nowMillis = now,
      timeZone = tz
    )

    // dailyTotal (1400) + inFlight (250 + 50 = 300) = 1700 (NOT 1000+1000+1400+300 = 3700!)
    assertEquals(1700L, result.totalTransferredBytes)
    assertEquals(1000L, result.todayBytes)
    assertEquals(1400L, result.last7DaysBytes)
    assertEquals(2, result.totalCompletedCount)
    assertEquals(1, result.totalFailedCount)
    assertEquals(1, result.currentFailedCount)
    assertEquals(1, result.activeCount)
    assertEquals(120L, result.aggregateLiveSpeedBps)
    assertEquals(500L, result.peakSpeedBps)
    assertEquals(800L / 3L, result.averageSpeedBps)
    assertEquals(90, result.proxySummary.successRatePercent)
    assertEquals(1, result.proxySummary.telegramVerifiedCount)

    val dailyChart = StatisticsAggregator.buildChartPoints(StatsRange.DAILY, dailyStats, now, tz)
    assertEquals(14, dailyChart.size)
    assertEquals(1000L, dailyChart.last().bytesDownloaded)
    assertEquals(400L, dailyChart[dailyChart.size - 2].bytesDownloaded)

    val weeklyChart = StatisticsAggregator.buildChartPoints(StatsRange.WEEKLY, dailyStats, now, tz)
    assertEquals(8, weeklyChart.size)
    assertEquals(1400L, weeklyChart.sumOf { it.bytesDownloaded })

    val monthlyChart = StatisticsAggregator.buildChartPoints(StatsRange.MONTHLY, dailyStats, now, tz)
    assertEquals(6, monthlyChart.size)
    assertEquals(1400L, monthlyChart.last().bytesDownloaded)
  }

  @Test
  fun statsRepositoryPreservesSpeedSamplesAndOutcomeDeltas() = runBlocking {
    statsRepo.recordTransferOutcome("2026-12-20", bytesDelta = 2048L, completedDelta = 1, durationMillisDelta = 4000L)
    statsRepo.recordSpeedSample("2026-12-20", 300L)
    statsRepo.recordSpeedSample("2026-12-20", 900L)
    statsRepo.recordTransferOutcome("2026-12-20", bytesDelta = 1024L, completedDelta = 1, failedDelta = 1, durationMillisDelta = 2000L)

    val row = statsRepo.getByDateIso("2026-12-20")!!
    assertEquals(3072L, row.bytesDownloaded)
    assertEquals(2, row.filesCompleted)
    assertEquals(1, row.filesFailed)
    assertEquals(900L, row.peakSpeedBps)
    assertEquals(1200L, row.avgSpeedSumBps)
    assertEquals(2, row.avgSpeedSamples)
    assertEquals(600L, row.averageSpeedBps)
    assertEquals(6000L, row.totalTransferDurationMillis)
  }

  @Test
  fun notificationCoordinatorEnforcesDefaultsGatingThrottlingAndRedaction() {
    var clock = 10_000L
    var currentSettings = AppSettings()
    val delivered = mutableListOf<ConduitNotificationPayload>()
    val coordinator = ConduitNotificationCoordinator(
      settingsProvider = { currentSettings },
      dispatcher = { payload ->
        delivered += payload
        true
      },
      nowMillisProvider = { clock },
      throttleMillis = 10_000L
    )

    // Default: DOWNLOAD_STARTED is OFF; completions, failures, proxy & schedule alerts are ON
    assertFalse(coordinator.notifyDownloadStarted(1L, "file.bin"))
    assertTrue(coordinator.notifyDownloadCompleted(1L, "file.bin", 2048L))
    assertTrue(coordinator.notifyDownloadFailed(2L, "fail.bin", "Error token=leak123"))
    assertTrue(coordinator.notifyProxyDisconnected("EU-1", "timeout"))
    assertTrue(coordinator.notifyProxySwitched("EU-1", "US-2", "failover"))
    assertTrue(coordinator.notifyQueueCompleted(2))
    assertTrue(coordinator.notifyScheduledDownloadStarted("Night Window", 3))
    assertEquals(6, delivered.size)
    assertFalse(delivered[1].body.contains("leak123"))

    // Throttled repeat within 10s
    clock += 2_000L
    assertFalse(coordinator.notifyProxyDisconnected("EU-1", "timeout again"))

    // After throttle window passes, allowed again
    clock += 9_000L
    assertTrue(coordinator.notifyProxyDisconnected("EU-1", "timeout again"))

    // Master switch OFF blocks all 7 events
    currentSettings = currentSettings.copy(notificationsEnabled = false, notifyDownloadStarted = true)
    assertFalse(coordinator.notifyDownloadStarted(99L, "blocked.bin"))
    assertFalse(coordinator.notifyDownloadCompleted(99L, "blocked.bin", 10L))
  }

  @Test
  fun appearanceAndNotificationSettingsPersistAcrossRepositoryReads() = runBlocking {
    val updated = AppSettings(
      themeMode = ThemeMode.LIGHT,
      accentPreset = AccentPreset.EMERALD,
      dynamicColor = true,
      notificationsEnabled = true,
      notifyDownloadStarted = true,
      notifyDownloadCompleted = false,
      notifyDownloadFailed = true,
      notifyProxyDisconnected = false,
      notifyProxySwitched = true,
      notifyQueueCompleted = false,
      notifyScheduledDownloadStarted = true
    )
    settingsRepo.update(updated)
    val loaded = settingsRepo.settings.first()
    assertEquals(ThemeMode.LIGHT, loaded.themeMode)
    assertEquals(AccentPreset.EMERALD, loaded.accentPreset)
    assertTrue(loaded.dynamicColor)
    assertTrue(loaded.notifyDownloadStarted)
    assertFalse(loaded.notifyDownloadCompleted)
    assertTrue(loaded.notifyDownloadFailed)
    assertFalse(loaded.notifyProxyDisconnected)
    assertTrue(loaded.notifyProxySwitched)
    assertFalse(loaded.notifyQueueCompleted)
    assertTrue(loaded.notifyScheduledDownloadStarted)
  }
}
