package com.example

import android.app.Application
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.ConduitDatabase
import com.example.data.repository.AccountRepository
import com.example.data.repository.DownloadHistoryRepository
import com.example.data.repository.DownloadRepository
import com.example.data.repository.LogRepository
import com.example.data.repository.ProxyRepository
import com.example.data.repository.ScheduleRepository
import com.example.data.repository.SettingsRepository
import com.example.data.repository.StatsRepository
import com.example.domain.error.AppError
import com.example.domain.error.ErrorHandler
import com.example.domain.model.ApiCredentialProfile
import com.example.domain.model.AppSettings
import com.example.domain.model.DailyStatModel
import com.example.domain.model.DownloadHistoryModel
import com.example.domain.model.DownloadPriority
import com.example.domain.model.DownloadStatus
import com.example.domain.model.DownloadTaskModel
import com.example.domain.model.LogEntryModel
import com.example.domain.model.LogSeverity
import com.example.domain.model.LogTag
import com.example.domain.model.ProxyCategory
import com.example.domain.model.ProxyHealthStatus
import com.example.domain.model.ProxyProfileModel
import com.example.domain.model.ProxyProtocol
import com.example.domain.model.ScheduleRuleModel
import com.example.domain.model.TelegramAccountModel
import com.example.domain.model.ThemeMode
import com.example.ui.viewmodel.AccountsViewModel
import com.example.ui.viewmodel.ConduitViewModelFactory
import com.example.ui.viewmodel.DashboardViewModel
import com.example.ui.viewmodel.DownloadsViewModel
import com.example.ui.viewmodel.FileManagerViewModel
import com.example.ui.viewmodel.LogsViewModel
import com.example.ui.viewmodel.MainViewModel
import com.example.ui.viewmodel.ProxiesViewModel
import com.example.ui.viewmodel.SchedulerViewModel
import com.example.ui.viewmodel.SettingsViewModel
import com.example.ui.viewmodel.StatisticsViewModel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.net.SocketTimeoutException

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ConduitRepositoryAndDiTest {

  private lateinit var db: ConduitDatabase

  @Before
  fun setUp() {
    val context = ApplicationProvider.getApplicationContext<Application>()
    db = Room.inMemoryDatabaseBuilder(context, ConduitDatabase::class.java)
      .allowMainThreadQueries()
      .build()
  }

  @After
  fun tearDown() {
    db.close()
  }

  @Test
  fun repositories_roundTripDomainModelsReactively() = runTest {
    val accountRepo = AccountRepository(db.apiProfileDao(), db.accountDao())
    val downloadRepo = DownloadRepository(db.downloadDao())
    val historyRepo = DownloadHistoryRepository(db.downloadHistoryDao())
    val proxyRepo = ProxyRepository(db.proxyDao())
    val scheduleRepo = ScheduleRepository(db.scheduleDao())
    val logRepo = LogRepository(db.logDao())
    val statsRepo = StatsRepository(db.statsDao())
    val settingsRepo = SettingsRepository(db.settingsDao())

    val apiId = accountRepo.saveApiProfile(
      ApiCredentialProfile(label = "App", apiId = 1001, apiHashEncrypted = "v1:ct", apiHashMasked = "1234••••abcd")
    )
    accountRepo.setActiveApiProfile(apiId)
    accountRepo.saveAccount(
      TelegramAccountModel(label = "Primary", maskedPhone = "+10••••00", credentialProfileId = apiId, sessionDirName = "s1")
    )
    assertTrue(accountRepo.apiProfiles.first().first().isActive)
    assertEquals("Primary", accountRepo.accounts.first().first().label)

    val taskId = downloadRepo.saveTask(
      DownloadTaskModel(fileName = "doc.pdf", totalBytes = 2000L, priority = DownloadPriority.NORMAL)
    )
    downloadRepo.updateStatus(taskId, DownloadStatus.PAUSED)
    downloadRepo.updatePriority(taskId, DownloadPriority.CRITICAL)
    downloadRepo.retryTask(taskId)
    val task = downloadRepo.getById(taskId)!!
    assertEquals(DownloadStatus.QUEUED, task.status)
    assertEquals(DownloadPriority.CRITICAL, task.priority)
    assertEquals(1, task.retryCount)

    historyRepo.record(DownloadHistoryModel(taskId = taskId, fileName = "doc.pdf", totalBytes = 2000L, finalStatus = DownloadStatus.COMPLETED))
    assertEquals(1, historyRepo.history.first().size)

    val proxyId = proxyRepo.saveProxy(
      ProxyProfileModel(
        label = "Proxy1",
        category = ProxyCategory.TELEGRAM_PROXY,
        protocol = ProxyProtocol.SOCKS5,
        host = "1.1.1.1",
        port = 1080
      )
    )
    proxyRepo.updateProbeResult(proxyId, ProxyHealthStatus.REACHABLE, 55L, null)
    assertEquals(55L, proxyRepo.proxies.first().first().lastLatencyMs)

    val schedId = scheduleRepo.saveRule(ScheduleRuleModel(label = "Overnight"))
    scheduleRepo.setEnabled(schedId, false)
    assertEquals(false, scheduleRepo.rules.first().first().isEnabled)

    logRepo.insert(LogEntryModel(severity = LogSeverity.INFO, tag = LogTag.UI, message = "Test"), retentionLimit = 100)
    assertEquals(1, logRepo.count.first())

    statsRepo.upsert(DailyStatModel("2026-12-19", 5000L, 2, 0))
    assertEquals(5000L, statsRepo.recentDays.first().first().bytesDownloaded)

    settingsRepo.update(AppSettings(themeMode = ThemeMode.LIGHT, maxConcurrentDownloads = 5))
    val loadedSettings = settingsRepo.settings.first()
    assertEquals(ThemeMode.LIGHT, loadedSettings.themeMode)
    assertEquals(5, loadedSettings.maxConcurrentDownloads)
  }

  @Test
  fun errorHandler_mapsAndLogsSafely() {
    val recorded = mutableListOf<Triple<LogSeverity, LogTag, String>>()
    val handler = ErrorHandler { sev, tag, msg -> recorded.add(Triple(sev, tag, msg)) }

    val validation = handler.report(IllegalArgumentException("bad input"), "Form")
    val timeout = handler.report(SocketTimeoutException("timed out"), "Probe")
    val pending = handler.report(IllegalStateException("Phase 2"), "Engine")

    assertTrue(validation is AppError.Validation)
    assertTrue(timeout is AppError.Network)
    assertTrue(pending is AppError.EnginePending)
    assertEquals(3, recorded.size)
    assertEquals(LogSeverity.WARN, recorded[0].first)
    assertEquals(LogSeverity.ERROR, recorded[1].first)
  }

  @Test
  fun appContainerAndViewModelFactory_resolveAllDependencies() {
    val app = ApplicationProvider.getApplicationContext<Application>()
    val container = AppContainer(app)
    val factory = ConduitViewModelFactory(container)

    assertNotNull(container.config)
    assertNotNull(container.database)
    assertNotNull(container.credentialVault)
    assertNotNull(container.storageMonitor)
    assertNotNull(container.networkMonitor)
    assertNotNull(container.errorHandler)
    assertNotNull(container.logger)

    assertNotNull(factory.create(MainViewModel::class.java))
    assertNotNull(factory.create(DashboardViewModel::class.java))
    assertNotNull(factory.create(DownloadsViewModel::class.java))
    assertNotNull(factory.create(AccountsViewModel::class.java))
    assertNotNull(factory.create(ProxiesViewModel::class.java))
    assertNotNull(factory.create(SchedulerViewModel::class.java))
    assertNotNull(factory.create(FileManagerViewModel::class.java))
    assertNotNull(factory.create(StatisticsViewModel::class.java))
    assertNotNull(factory.create(LogsViewModel::class.java))
    assertNotNull(factory.create(SettingsViewModel::class.java))

    container.release()
  }
}
