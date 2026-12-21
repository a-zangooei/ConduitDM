package com.example

import android.app.Application
import com.example.data.local.ConduitDatabase
import com.example.data.repository.AccountRepository
import com.example.data.repository.AutomationRuleRepository
import com.example.data.repository.DownloadHistoryRepository
import com.example.data.repository.DownloadRepository
import com.example.data.repository.LogRepository
import com.example.data.repository.ProxyRepository
import com.example.data.repository.ScheduleRepository
import com.example.data.repository.SchedulerHistoryRepository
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
import com.example.domain.repository.AutomationRuleRepositoryContract
import com.example.domain.repository.DownloadHistoryRepositoryContract
import com.example.domain.repository.DownloadRepositoryContract
import com.example.domain.repository.LogRepositoryContract
import com.example.domain.repository.ProxyRepositoryContract
import com.example.domain.repository.ScheduleRepositoryContract
import com.example.domain.repository.SchedulerHistoryRepositoryContract
import com.example.domain.repository.SettingsRepositoryContract
import com.example.domain.repository.StatsRepositoryContract
import com.example.engine.CompositeProxyEngine
import com.example.engine.TdlibEngineManager
import com.example.engine.proxy.IntelligentProxyCoordinator
import com.example.engine.proxy.RealProxyRouteActivator
import com.example.engine.proxy.SingBoxTunnelEngine
import com.example.engine.download.ConduitDownloadEngine
import com.example.engine.download.TelegramFileGateway
import com.example.engine.scheduler.DownloadAutomationCoordinator
import com.example.monitoring.BatteryStatusMonitor
import com.example.monitoring.ConduitLogger
import com.example.monitoring.NetworkMonitor
import com.example.security.CredentialVault
import com.example.service.AndroidNotificationDispatcher
import com.example.service.ConduitNotificationCoordinator
import com.example.service.DownloadForegroundService
import com.example.service.DownloadRecoveryWorker
import com.example.service.ScheduledDownloadWorker
import com.example.storage.StorageMonitor
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File

class AppContainer(application: Application) {
  val appContext: android.content.Context = application.applicationContext
  val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
  private val startupReconcileMutex = Mutex()
  val config: AppConfig = AppConfig()
  val database: ConduitDatabase = ConduitDatabase.getInstance(application)

  val accountRepository: AccountRepositoryContract =
    AccountRepository(database.apiProfileDao(), database.accountDao())
  val downloadRepository: DownloadRepositoryContract =
    DownloadRepository(database.downloadDao())
  val downloadHistoryRepository: DownloadHistoryRepositoryContract =
    DownloadHistoryRepository(database.downloadHistoryDao())
  val proxyRepository: ProxyRepositoryContract =
    ProxyRepository(database.proxyDao(), database.proxyHealthEventDao())
  val scheduleRepository: ScheduleRepositoryContract =
    ScheduleRepository(database.scheduleDao())
  val automationRuleRepository: AutomationRuleRepositoryContract =
    AutomationRuleRepository(database.automationRuleDao())
  val schedulerHistoryRepository: SchedulerHistoryRepositoryContract =
    SchedulerHistoryRepository(database.schedulerHistoryDao())
  val logRepository: LogRepositoryContract =
    LogRepository(database.logDao())
  val statsRepository: StatsRepositoryContract =
    StatsRepository(database.statsDao())
  val settingsRepository: SettingsRepositoryContract =
    SettingsRepository(database.settingsDao())

  val credentialVault: SecretCipher = CredentialVault()
  val storageMonitor = StorageMonitor(application)
  val networkMonitor = NetworkMonitor(application)
  val batteryMonitor = BatteryStatusMonitor(application)

  @Volatile
  var cachedLogRetention: Int = 500

  @Volatile
  var cachedSettings: com.example.domain.model.AppSettings = com.example.domain.model.AppSettings()

  val logger = ConduitLogger(logRepository) { cachedLogRetention }
  val errorHandler = ErrorHandler { severity, tag, message ->
    logger.log(severity, tag, message)
  }

  val notificationCoordinator = ConduitNotificationCoordinator(
    settingsProvider = { cachedSettings },
    dispatcher = AndroidNotificationDispatcher(appContext),
    logger = logger,
    context = appContext
  )

  val telegramSessionRootDir: File = File(application.noBackupFilesDir, "tdlib").apply { mkdirs() }

  private val tdlibManager = TdlibEngineManager(
    sessionRootDir = telegramSessionRootDir,
    accountRepository = accountRepository,
    secretCipher = credentialVault,
    logger = logger,
    tdlibFilesDirProvider = { sessionDir -> storageMonitor.ensureTdlibDirectoryLayout(sessionDir) },
    tdlibFilesDirCleanup = { sessionDir ->
      runCatching { storageMonitor.tdlibAccountFilesDir(sessionDir).deleteRecursively() }
    }
  )

  val telegramEngine: TelegramEngine = tdlibManager
  val telegramFileGateway: TelegramFileGateway = tdlibManager

  val singBoxTunnelEngine = SingBoxTunnelEngine(
    context = appContext,
    proxyRepository = proxyRepository,
    settingsRepository = settingsRepository,
    secretCipher = credentialVault,
    logger = logger
  )
  val tunnelEngine: TunnelEngine = singBoxTunnelEngine
  val proxyEngine: ProxyEngine = CompositeProxyEngine(
    tdlibManager = tdlibManager,
    secretCipher = credentialVault,
    tunnelEngine = singBoxTunnelEngine,
    settingsRepository = settingsRepository
  )
  val tdlibProxyCoordinator: TdlibEngineManager = tdlibManager

  private val routeActivator = RealProxyRouteActivator(
    tdlibManager = tdlibManager,
    tunnelEngine = singBoxTunnelEngine,
    secretCipher = credentialVault,
    proxyEngine = proxyEngine
  )

  val proxyCoordinator = IntelligentProxyCoordinator(
    proxyRepository = proxyRepository,
    settingsRepository = settingsRepository,
    proxyEngine = proxyEngine,
    routeActivator = routeActivator,
    logger = logger
  )

  val downloadEngine: DownloadEngine = ConduitDownloadEngine(
    downloadRootProvider = { storageMonitor.downloadRoot },
    availableBytesProvider = {
      if (storageMonitor.isReady()) {
        runCatching { android.os.StatFs(storageMonitor.downloadRoot.absolutePath).availableBytes }.getOrDefault(0L)
      } else 0L
    },
    gateway = telegramFileGateway,
    downloadRepository = downloadRepository,
    historyRepository = downloadHistoryRepository,
    statsRepository = statsRepository,
    settingsRepository = settingsRepository,
    logger = logger,
    storageReadyProvider = { storageMonitor.checkReadyOrError().isSuccess },
    onFileFinalized = { finalizedFile, mimeType ->
      com.example.storage.FileActionsHelper.scanMediaFile(appContext, finalizedFile, mimeType)
    },
    onActiveStateChanged = { isActive ->
      if (isActive) {
        DownloadForegroundService.startSafely(appContext)
      } else {
        DownloadForegroundService.stopSafely(appContext)
      }
    },
    failoverGate = proxyCoordinator,
    onDailyBytesRecorded = {
      automationCoordinator.evaluateNow("daily_stats_updated")
    },
    onDownloadStarted = { taskId, fileName ->
      notificationCoordinator.notifyDownloadStarted(taskId, fileName)
    },
    onDownloadCompleted = { taskId, fileName, totalBytes ->
      notificationCoordinator.notifyDownloadCompleted(taskId, fileName, totalBytes)
    },
    onDownloadFailed = { taskId, fileName, reason ->
      notificationCoordinator.notifyDownloadFailed(taskId, fileName, reason)
    },
    onQueueCompleted = { completedCount ->
      notificationCoordinator.notifyQueueCompleted(completedCount)
    }
  ).also { engine ->
    proxyCoordinator.attachDownloadCallbacks(
      onHold = { reason -> engine.holdForProxyFailover(reason) },
      onResume = { reason -> engine.resumeAfterProxyFailover(reason) },
      onExhausted = { reason -> engine.pauseOnFailoverExhausted(reason) }
    )
    proxyCoordinator.attachNotificationCallbacks(
      onDisconnected = { label, reason -> notificationCoordinator.notifyProxyDisconnected(label, reason) },
      onSwitched = { fromLabel, toLabel, reason -> notificationCoordinator.notifyProxySwitched(fromLabel, toLabel, reason) }
    )
    proxyCoordinator.startMonitoring()
  }

  val automationCoordinator: DownloadAutomationCoordinator = DownloadAutomationCoordinator(
    scheduleRepository = scheduleRepository,
    automationRuleRepository = automationRuleRepository,
    historyRepository = schedulerHistoryRepository,
    statsRepository = statsRepository,
    settingsRepository = settingsRepository,
    downloadEngine = downloadEngine,
    networkProvider = { networkMonitor.snapshot.value },
    batteryProvider = { batteryMonitor.snapshot.value },
    availableStorageBytesProvider = {
      if (storageMonitor.isReady()) {
        runCatching { android.os.StatFs(storageMonitor.downloadRoot.absolutePath).availableBytes }.getOrDefault(0L)
      } else 0L
    },
    storageReadyProvider = { storageMonitor.checkReadyOrError().isSuccess },
    logger = logger,
    onWorkRescheduleRequested = { nextMillis ->
      ScheduledDownloadWorker.scheduleNextEvaluation(appContext, nextMillis)
    },
    onScheduleStarted = { scheduleLabel, pendingCount ->
      notificationCoordinator.notifyScheduledDownloadStarted(scheduleLabel, pendingCount)
    }
  ).also { coordinator ->
    coordinator.startObserving(networkMonitor.snapshot, batteryMonitor.snapshot)
  }

  init {
    storageMonitor.onAccessTransition = { isReady ->
      appScope.launch {
        if (isReady) {
          notificationCoordinator.clearStorageAccessLostAlert()
          logger.info(LogTag.STORAGE, "Storage access granted — restoring TDLib sessions and reconciling downloads.")
          runCatching { telegramEngine.restoreAuthorizedSessions() }
            .onFailure { logger.warn(LogTag.ENGINE, "Session restore after storage grant skipped: ${it.javaClass.simpleName}") }
          runCatching { downloadEngine.onStorageAccessGranted() }
            .onFailure { logger.warn(LogTag.DOWNLOAD, "Download resume after storage grant skipped: ${it.javaClass.simpleName}") }
          runCatching { automationCoordinator.evaluateNow("storage_granted") }
        } else {
          val hadActive = downloadEngine.hasActiveDownloads.value
          if (hadActive) {
            notificationCoordinator.notifyStorageAccessLost(
              state = storageMonitor.accessState.value,
              hadActiveDownloads = true
            )
          }
          logger.warn(LogTag.STORAGE, "Storage access unavailable — halting active downloads while keeping TDLib caches.")
          runCatching { downloadEngine.onStorageAccessRevoked() }
            .onFailure { logger.warn(LogTag.DOWNLOAD, "Storage revoke handling skipped: ${it.javaClass.simpleName}") }
        }
      }
    }
    storageMonitor.refreshAccessState()
    appScope.launch {
      settingsRepository.settings.collect { latest ->
        cachedSettings = latest
        cachedLogRetention = latest.logRetentionLimit
      }
    }
  }

  fun reconcileStartupAsync() {
    appScope.launch {
      reconcileStartupSequential(trigger = "app_start", enqueueRecoveryWorker = true)
    }
  }

  suspend fun reconcileStartupSequential(
    trigger: String = "app_start",
    enqueueRecoveryWorker: Boolean = false
  ) {
    startupReconcileMutex.withLock {
      runCatching { tunnelEngine.reconcileAfterRestart() }
        .onFailure { logger.warn(LogTag.PROXY, "Tunnel reconcile skipped: ${it.javaClass.simpleName}") }
      val storageReady = storageMonitor.checkReadyOrError().isSuccess
      if (storageReady) {
        runCatching { telegramEngine.restoreAuthorizedSessions() }
          .onFailure { logger.warn(LogTag.ENGINE, "Session restore skipped: ${it.javaClass.simpleName}") }
        runCatching { downloadEngine.reconcileAfterRestart() }
          .onFailure { logger.warn(LogTag.DOWNLOAD, "Download reconcile skipped: ${it.javaClass.simpleName}") }
        runCatching { automationCoordinator.evaluateNow(trigger) }
          .onFailure { logger.warn(LogTag.SCHEDULER, "Scheduler reconcile skipped: ${it.javaClass.simpleName}") }
      } else {
        logger.warn(LogTag.STORAGE, "Startup storage check requires permission; deferring TDLib session restore and download dispatch.")
        runCatching { downloadEngine.onStorageAccessRevoked() }
          .onFailure { logger.warn(LogTag.DOWNLOAD, "Storage hold reconciliation skipped: ${it.javaClass.simpleName}") }
      }
      if (enqueueRecoveryWorker) {
        val currentSettings = runCatching { settingsRepository.settings.first() }.getOrNull()
        DownloadRecoveryWorker.enqueue(
          appContext,
          requireUnmetered = currentSettings?.requireWifiDefault ?: false
        )
        ScheduledDownloadWorker.ensurePeriodic(appContext)
      }
    }
  }

  fun restoreSessionsAsync() {
    appScope.launch {
      runCatching { telegramEngine.restoreAuthorizedSessions() }
        .onFailure { logger.warn(LogTag.ENGINE, "Session restore skipped: ${it.javaClass.simpleName}") }
    }
  }

  fun reconcileDownloadsAsync() {
    appScope.launch {
      runCatching { downloadEngine.reconcileAfterRestart() }
        .onFailure { logger.warn(LogTag.DOWNLOAD, "Download reconcile skipped: ${it.javaClass.simpleName}") }
      DownloadRecoveryWorker.enqueue(appContext)
    }
  }

  fun reconcileTunnelAsync() {
    appScope.launch {
      runCatching { tunnelEngine.reconcileAfterRestart() }
        .onFailure { logger.warn(LogTag.PROXY, "Tunnel reconcile skipped: ${it.javaClass.simpleName}") }
    }
  }

  fun reconcileSchedulerAsync() {
    ScheduledDownloadWorker.ensurePeriodic(appContext)
    appScope.launch {
      runCatching { automationCoordinator.evaluateNow("app_start") }
        .onFailure { logger.warn(LogTag.SCHEDULER, "Scheduler reconcile skipped: ${it.javaClass.simpleName}") }
    }
  }

  fun release() {
    networkMonitor.close()
    batteryMonitor.close()
    automationCoordinator.close()
    proxyCoordinator.shutdown()
    appScope.launch {
      runCatching { proxyCoordinator.flushPendingTelemetry() }
      runCatching { tunnelEngine.stopTunnel() }
      runCatching { downloadEngine.shutdown() }
      runCatching { telegramEngine.shutdown() }
    }
  }
}

class ConduitApplication : Application() {
  lateinit var container: AppContainer
    private set

  override fun onCreate() {
    super.onCreate()
    container = AppContainer(this)
    container.logger.infoStructured(
      category = com.example.domain.model.LogCategory.APPLICATION,
      component = "ConduitApplication",
      event = "app_initialized",
      message = "Conduit DM initialized (version=${BuildConfig.VERSION_NAME}, versionCode=${BuildConfig.VERSION_CODE}, TDLib 1.8.72, libbox 2.1.6, DB v10).",
      diagnosticContext = "version=${BuildConfig.VERSION_NAME}, versionCode=${BuildConfig.VERSION_CODE}, dbVersion=10"
    )
    container.reconcileStartupAsync()
  }

  override fun onTerminate() {
    if (::container.isInitialized) {
      container.release()
    }
    super.onTerminate()
  }
}

