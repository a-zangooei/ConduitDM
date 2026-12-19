package com.example

import android.app.Application
import com.example.data.local.ConduitDatabase
import com.example.data.repository.AccountRepository
import com.example.data.repository.DownloadRepository
import com.example.data.repository.LogRepository
import com.example.data.repository.ProxyRepository
import com.example.data.repository.ScheduleRepository
import com.example.data.repository.SettingsRepository
import com.example.data.repository.StatsRepository
import com.example.domain.engine.DownloadEngine
import com.example.domain.engine.ProxyEngine
import com.example.domain.engine.TelegramEngine
import com.example.domain.engine.TunnelEngine
import com.example.domain.model.LogTag
import com.example.engine.Phase1DownloadEngine
import com.example.engine.Phase1TelegramEngine
import com.example.engine.Phase1TunnelEngine
import com.example.engine.TcpProxyProbe
import com.example.monitoring.ConduitLogger
import com.example.monitoring.NetworkMonitor
import com.example.security.CredentialVault
import com.example.storage.StorageMonitor

class AppContainer(application: Application) {
  val database: ConduitDatabase = ConduitDatabase.getInstance(application)

  val accountRepository = AccountRepository(database.apiProfileDao(), database.accountDao())
  val downloadRepository = DownloadRepository(database.downloadDao())
  val proxyRepository = ProxyRepository(database.proxyDao())
  val scheduleRepository = ScheduleRepository(database.scheduleDao())
  val logRepository = LogRepository(database.logDao())
  val statsRepository = StatsRepository(database.statsDao())
  val settingsRepository = SettingsRepository(database.settingsDao())

  val credentialVault = CredentialVault()
  val storageMonitor = StorageMonitor(application)
  val networkMonitor = NetworkMonitor(application)

  @Volatile
  var cachedLogRetention: Int = 500

  val logger = ConduitLogger(logRepository) { cachedLogRetention }

  val telegramEngine: TelegramEngine = Phase1TelegramEngine()
  val downloadEngine: DownloadEngine = Phase1DownloadEngine()
  val proxyEngine: ProxyEngine = TcpProxyProbe()
  val tunnelEngine: TunnelEngine = Phase1TunnelEngine()
}

class ConduitApplication : Application() {
  lateinit var container: AppContainer
    private set

  override fun onCreate() {
    super.onCreate()
    container = AppContainer(this)
    container.logger.info(
      LogTag.ENGINE,
      "Conduit DM Phase 1 foundation initialized (TDLib Phase 2 pending, sing-box Phase 3 pending)."
    )
  }
}
