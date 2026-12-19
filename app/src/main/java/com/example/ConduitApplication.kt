package com.example

import android.app.Application
import com.example.data.local.ConduitDatabase
import com.example.data.repository.AccountRepository
import com.example.data.repository.DownloadHistoryRepository
import com.example.data.repository.DownloadRepository
import com.example.data.repository.LogRepository
import com.example.data.repository.ProxyRepository
import com.example.data.repository.ScheduleRepository
import com.example.data.repository.SettingsRepository
import com.example.data.repository.StatsRepository
import com.example.domain.contracts.AppConfig
import com.example.domain.contracts.SecretCipher
import com.example.domain.contracts.StorageProvider
import com.example.domain.engine.DownloadEngine
import com.example.domain.engine.ProxyEngine
import com.example.domain.engine.TelegramEngine
import com.example.domain.engine.TunnelEngine
import com.example.domain.error.ErrorHandler
import com.example.domain.model.LogTag
import com.example.domain.repository.AccountRepositoryContract
import com.example.domain.repository.DownloadHistoryRepositoryContract
import com.example.domain.repository.DownloadRepositoryContract
import com.example.domain.repository.LogRepositoryContract
import com.example.domain.repository.ProxyRepositoryContract
import com.example.domain.repository.ScheduleRepositoryContract
import com.example.domain.repository.SettingsRepositoryContract
import com.example.domain.repository.StatsRepositoryContract
import com.example.engine.Phase1DownloadEngine
import com.example.engine.Phase1TelegramEngine
import com.example.engine.Phase1TunnelEngine
import com.example.engine.TcpProxyProbe
import com.example.monitoring.ConduitLogger
import com.example.monitoring.NetworkMonitor
import com.example.security.CredentialVault
import com.example.storage.StorageMonitor

class AppContainer(application: Application) {
  val config: AppConfig = AppConfig()
  val database: ConduitDatabase = ConduitDatabase.getInstance(application)

  val accountRepository: AccountRepositoryContract =
    AccountRepository(database.apiProfileDao(), database.accountDao())
  val downloadRepository: DownloadRepositoryContract =
    DownloadRepository(database.downloadDao())
  val downloadHistoryRepository: DownloadHistoryRepositoryContract =
    DownloadHistoryRepository(database.downloadHistoryDao())
  val proxyRepository: ProxyRepositoryContract =
    ProxyRepository(database.proxyDao())
  val scheduleRepository: ScheduleRepositoryContract =
    ScheduleRepository(database.scheduleDao())
  val logRepository: LogRepositoryContract =
    LogRepository(database.logDao())
  val statsRepository: StatsRepositoryContract =
    StatsRepository(database.statsDao())
  val settingsRepository: SettingsRepositoryContract =
    SettingsRepository(database.settingsDao())

  val credentialVault: SecretCipher = CredentialVault()
  val storageMonitor: StorageProvider = StorageMonitor(application)
  val networkMonitor = NetworkMonitor(application)

  @Volatile
  var cachedLogRetention: Int = 500

  val logger = ConduitLogger(logRepository) { cachedLogRetention }
  val errorHandler = ErrorHandler { severity, tag, message ->
    logger.log(severity, tag, message)
  }

  val telegramEngine: TelegramEngine = Phase1TelegramEngine()
  val downloadEngine: DownloadEngine = Phase1DownloadEngine()
  val proxyEngine: ProxyEngine = TcpProxyProbe()
  val tunnelEngine: TunnelEngine = Phase1TunnelEngine()

  fun release() {
    networkMonitor.close()
  }
}

class ConduitApplication : Application() {
  lateinit var container: AppContainer
    private set

  override fun onCreate() {
    super.onCreate()
    container = AppContainer(this)
    container.logger.info(
      LogTag.ENGINE,
      "Conduit DM Phase 1 foundation initialized (DB v2, Keystore AES-256-GCM, TDLib Phase 2 pending, sing-box Phase 3 pending)."
    )
  }

  override fun onTerminate() {
    container.release()
    super.onTerminate()
  }
}
