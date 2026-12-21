package com.example.ui.viewmodel

import android.content.Context
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.AppContainer
import com.example.R
import com.example.domain.contracts.SecretCipher
import com.example.domain.model.AccountAuthState
import com.example.domain.model.ApiCredentialProfile
import com.example.domain.model.AppSettings
import com.example.domain.model.AutomationRuleModel
import com.example.domain.model.DownloadCategory
import com.example.domain.model.DownloadChunkModel
import com.example.domain.model.DownloadPriority
import com.example.domain.model.DownloadStatus
import com.example.domain.model.DownloadTaskModel
import com.example.domain.model.DuplicatePolicy
import com.example.domain.model.EnqueueOutcome
import com.example.domain.model.LogEntryModel
import com.example.domain.model.LogTag
import com.example.domain.model.ManagedFileInfo
import com.example.domain.model.NetworkSnapshot
import com.example.domain.model.ProbeResult
import com.example.domain.model.ProxyCategory
import com.example.domain.model.ProxyFailoverState
import com.example.domain.model.ProxyFailureKind
import com.example.domain.model.ProxyHealthEventModel
import com.example.domain.model.ProxyHealthStatus
import com.example.domain.model.ProxyProfileModel
import com.example.domain.model.ProxyProtocol
import com.example.domain.model.ProxySelectionStrategy
import com.example.domain.model.QueueReorderDirection
import com.example.domain.model.ResolvedTelegramFile
import com.example.domain.model.SavedMediaItem
import com.example.domain.model.ScheduleRuleModel
import com.example.domain.model.ScheduleType
import com.example.domain.model.SchedulerExecutionEventModel
import com.example.domain.model.SchedulerRuntimeState
import com.example.domain.model.StorageSnapshot
import com.example.domain.model.TelegramAccountModel
import com.example.domain.model.TelegramAccountSessionSnapshot
import com.example.domain.model.TransferMetrics
import com.example.domain.util.CredentialValidator
import com.example.domain.util.DuplicateDetector
import com.example.domain.util.Formatters
import com.example.domain.util.PathConfinement
import com.example.domain.util.ProxyConfigCodec
import com.example.domain.util.ProxyUriParser
import com.example.domain.util.ScheduleCalculator
import com.example.engine.proxy.QrCodeDecoder
import com.example.engine.proxy.SubscriptionFetcher
import com.example.storage.DownloadsExporter
import com.example.storage.ExportOutcome
import com.example.storage.FileActionsHelper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.FileInputStream

class ConduitViewModelFactory(private val container: AppContainer) : ViewModelProvider.Factory {
  @Suppress("UNCHECKED_CAST")
  override fun <T : ViewModel> create(modelClass: Class<T>): T {
    return when {
      modelClass.isAssignableFrom(MainViewModel::class.java) -> MainViewModel(container) as T
      modelClass.isAssignableFrom(DashboardViewModel::class.java) -> DashboardViewModel(container) as T
      modelClass.isAssignableFrom(DownloadsViewModel::class.java) -> DownloadsViewModel(container) as T
      modelClass.isAssignableFrom(AccountsViewModel::class.java) -> AccountsViewModel(container) as T
      modelClass.isAssignableFrom(ProxiesViewModel::class.java) -> ProxiesViewModel(container) as T
      modelClass.isAssignableFrom(SchedulerViewModel::class.java) -> SchedulerViewModel(container) as T
      modelClass.isAssignableFrom(FileManagerViewModel::class.java) -> FileManagerViewModel(container) as T
      modelClass.isAssignableFrom(StatisticsViewModel::class.java) -> StatisticsViewModel(container) as T
      modelClass.isAssignableFrom(LogsViewModel::class.java) -> LogsViewModel(container) as T
      modelClass.isAssignableFrom(SettingsViewModel::class.java) -> SettingsViewModel(container) as T
      else -> throw IllegalArgumentException("Unknown ViewModel class: ${modelClass.name}")
    }
  }
}

class MainViewModel(private val container: AppContainer) : ViewModel() {
  val settings: StateFlow<AppSettings> = container.settingsRepository.settings
    .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), AppSettings())

  init {
    viewModelScope.launch {
      container.settingsRepository.settings.collect {
        container.cachedLogRetention = it.logRetentionLimit
      }
    }
  }
}

class DashboardViewModel(private val container: AppContainer) : ViewModel() {
  val network: StateFlow<NetworkSnapshot> = container.networkMonitor.snapshot
  val telegramEngineReadiness = container.telegramEngine.readiness
  val telegramSessions: StateFlow<Map<Long, TelegramAccountSessionSnapshot>> = container.telegramEngine.sessions
  val downloadEngineReadiness = container.downloadEngine.readiness
  val downloadLiveMetrics: StateFlow<Map<Long, TransferMetrics>> = container.downloadEngine.liveMetrics
  val hasActiveDownloads: StateFlow<Boolean> = container.downloadEngine.hasActiveDownloads
  val isQueuePaused: StateFlow<Boolean> = container.downloadEngine.isQueuePaused
  val tunnelEngineReadiness = container.tunnelEngine.readiness
  val tunnelState = container.tunnelEngine.tunnelState
  val proxyFailoverState: StateFlow<ProxyFailoverState> = container.proxyCoordinator.state

  val accounts = container.accountRepository.accounts
    .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())
  val apiProfiles = container.accountRepository.apiProfiles
    .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())
  val downloads = container.downloadRepository.tasks
    .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())
  val downloadHistory = container.downloadHistoryRepository.history
    .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())
  val dailyStats = container.statsRepository.recentDays
    .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())
  val proxies = container.proxyRepository.proxies
    .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())
  val schedules = container.scheduleRepository.rules
    .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())
  val schedulerRuntimeState: StateFlow<SchedulerRuntimeState> = container.automationCoordinator.runtimeState

  private val _storage = MutableStateFlow(StorageSnapshot())
  val storage: StateFlow<StorageSnapshot> = _storage.asStateFlow()

  private val _vaultHealth = MutableStateFlow(SecretCipher.VaultHealth(true, "Checking…"))
  val vaultHealth: StateFlow<SecretCipher.VaultHealth> = _vaultHealth.asStateFlow()

  init {
    refreshSystemTelemetry()
  }

  fun refreshSystemTelemetry() {
    container.networkMonitor.refresh()
    viewModelScope.launch {
      _storage.value = container.storageMonitor.readSnapshot()
      _vaultHealth.value = container.credentialVault.checkHealth()
    }
  }
}

sealed interface LinkResolveState {
  data object Idle : LinkResolveState
  data object Loading : LinkResolveState
  data class Resolved(val file: ResolvedTelegramFile) : LinkResolveState
  data class Error(val message: String) : LinkResolveState
}

sealed interface SavedMediaState {
  data object Idle : SavedMediaState
  data object Loading : SavedMediaState
  data class Loaded(val items: List<SavedMediaItem>) : SavedMediaState
  data class Error(val message: String) : SavedMediaState
}

class DownloadsViewModel(private val container: AppContainer) : ViewModel() {
  val tasks: StateFlow<List<DownloadTaskModel>> = container.downloadRepository.tasks
    .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

  val settings: StateFlow<AppSettings> = container.settingsRepository.settings
    .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), AppSettings())

  val accounts: StateFlow<List<TelegramAccountModel>> = container.accountRepository.accounts
    .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

  val liveMetrics: StateFlow<Map<Long, TransferMetrics>> = container.downloadEngine.liveMetrics
  val hasActiveDownloads: StateFlow<Boolean> = container.downloadEngine.hasActiveDownloads
  val isQueuePaused: StateFlow<Boolean> = container.downloadEngine.isQueuePaused

  val activeAuthorizedAccount: StateFlow<TelegramAccountModel?> = container.accountRepository.accounts
    .map { list ->
      list.firstOrNull { it.isActive && it.authState == AccountAuthState.AUTHORIZED }
        ?: list.firstOrNull { it.authState == AccountAuthState.AUTHORIZED }
    }
    .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)

  private val _resolveLinkState = MutableStateFlow<LinkResolveState>(LinkResolveState.Idle)
  val resolveLinkState: StateFlow<LinkResolveState> = _resolveLinkState.asStateFlow()

  private val _savedMediaState = MutableStateFlow<SavedMediaState>(SavedMediaState.Idle)
  val savedMediaState: StateFlow<SavedMediaState> = _savedMediaState.asStateFlow()

  fun chunksForTask(taskId: Long): Flow<List<DownloadChunkModel>> =
    container.downloadRepository.observeChunksForTask(taskId)

  fun clearLinkPreview() {
    _resolveLinkState.value = LinkResolveState.Idle
  }

  fun resolveMessageLink(link: String) {
    val clean = link.trim()
    if (clean.isEmpty()) {
      _resolveLinkState.value = LinkResolveState.Error("Paste a valid Telegram message link (https://t.me/...).")
      return
    }
    val account = activeAuthorizedAccount.value
    if (account == null) {
      _resolveLinkState.value = LinkResolveState.Error("Sign in to a Telegram account in Accounts before resolving links.")
      return
    }
    _resolveLinkState.value = LinkResolveState.Loading
    viewModelScope.launch {
      container.telegramFileGateway.resolveMessageLink(account.id, clean)
        .onSuccess { file ->
          _resolveLinkState.value = LinkResolveState.Resolved(file)
          container.logger.info(
            LogTag.DOWNLOAD,
            "Resolved Telegram file '${file.fileName}' (${Formatters.formatBytes(file.totalBytes)})."
          )
        }
        .onFailure { err ->
          _resolveLinkState.value = LinkResolveState.Error(
            err.message ?: "Unable to resolve Telegram message link."
          )
        }
    }
  }

  fun loadSavedMedia(fromMessageId: Long = 0L) {
    val account = activeAuthorizedAccount.value
    if (account == null) {
      _savedMediaState.value = SavedMediaState.Error("Sign in to a Telegram account in Accounts to browse Saved Messages.")
      return
    }
    _savedMediaState.value = SavedMediaState.Loading
    viewModelScope.launch {
      container.telegramFileGateway.listSavedMedia(account.id, fromMessageId = fromMessageId, limit = 30)
        .onSuccess { items ->
          _savedMediaState.value = SavedMediaState.Loaded(items)
        }
        .onFailure { err ->
          _savedMediaState.value = SavedMediaState.Error(
            err.message ?: "Unable to load Saved Messages media."
          )
        }
    }
  }

  fun enqueueResolvedFileWithCheck(
    file: ResolvedTelegramFile,
    priority: DownloadPriority,
    chunkLimit: Int,
    speedLimitKbps: Int,
    allowDuplicate: Boolean = false,
    onResult: (Result<EnqueueOutcome>) -> Unit
  ) {
    viewModelScope.launch {
      if (container.storageMonitor.checkReadyOrError().isFailure) {
        onResult(Result.failure(IllegalStateException("Grant All Files Access to download directly into Download/ConduitDM.")))
        return@launch
      }
      val s = settings.value
      if (!allowDuplicate && s.duplicatePolicy != DuplicatePolicy.OFF && s.duplicatePolicy != DuplicatePolicy.ALLOW_WITH_SUFFIX) {
        val existing = tasks.value
        val match = DuplicateDetector.findMatch(
          candidate = file,
          existingTasks = existing,
          useContentHash = s.duplicateUseContentHash
        )
        if (match != null) {
          when (s.duplicatePolicy) {
            DuplicatePolicy.AUTO_SKIP -> {
              container.logger.info(
                LogTag.DOWNLOAD,
                "Auto-skipped duplicate '${file.fileName}' (${match.matchType.label})."
              )
              onResult(Result.success(EnqueueOutcome.SkippedDuplicate(match)))
              return@launch
            }
            DuplicatePolicy.WARN -> {
              onResult(Result.success(EnqueueOutcome.DuplicateFound(match)))
              return@launch
            }
            else -> Unit
          }
        }
      }

      val result = container.downloadEngine.enqueueResolvedFile(
        file = file,
        priority = priority,
        chunkLimit = chunkLimit.coerceIn(1, 16),
        speedLimitKbps = 0
      )
      onResult(result.map { EnqueueOutcome.Enqueued(it) })
    }
  }

  fun startQueue() {
    viewModelScope.launch { container.downloadEngine.startQueue() }
  }

  fun pauseQueue() {
    viewModelScope.launch { container.downloadEngine.pauseQueue() }
  }

  fun resumeQueue() {
    viewModelScope.launch { container.downloadEngine.resumeQueue() }
  }

  fun retryAllFailed() {
    viewModelScope.launch { container.downloadEngine.retryAllFailed() }
  }

  fun moveTask(taskId: Long, direction: QueueReorderDirection) {
    viewModelScope.launch { container.downloadEngine.moveTask(taskId, direction) }
  }

  fun updateTaskSpeedLimit(taskId: Long, speedLimitKbps: Int) {
    viewModelScope.launch { container.downloadEngine.updateTaskSpeedLimit(taskId, speedLimitKbps) }
  }

  fun updateTaskChunkLimit(taskId: Long, chunkLimit: Int) {
    viewModelScope.launch { container.downloadEngine.updateTaskChunkLimit(taskId, chunkLimit) }
  }

  fun enqueueResolvedFile(
    file: ResolvedTelegramFile,
    priority: DownloadPriority,
    chunkLimit: Int,
    speedLimitKbps: Int,
    onResult: (Result<Long>) -> Unit
  ) {
    viewModelScope.launch {
      val result = container.downloadEngine.enqueueResolvedFile(
        file = file,
        priority = priority,
        chunkLimit = chunkLimit.coerceIn(1, 16),
        speedLimitKbps = speedLimitKbps.coerceAtLeast(0)
      )
      onResult(result)
    }
  }

  fun addQueuedTask(
    fileName: String,
    sourceRef: String,
    expectedSizeMb: String,
    priority: DownloadPriority,
    chunkLimit: Int,
    speedLimitKbps: Int,
    onResult: (Result<Unit>) -> Unit
  ) {
    val cleanName = fileName.trim()
    if (cleanName.isEmpty()) {
      onResult(Result.failure(IllegalArgumentException("File name is required.")))
      return
    }
    val expectedBytes = expectedSizeMb.trim().toDoubleOrNull()
      ?.takeIf { it >= 0.0 }
      ?.let { (it * 1024.0 * 1024.0).toLong() } ?: 0L

    val safeRelative = cleanName.replace("/", "_").replace("\\", "_")
    viewModelScope.launch {
      val s = settings.value
      val id = container.downloadRepository.saveTask(
        DownloadTaskModel(
          accountId = accounts.value.firstOrNull { it.isActive }?.id,
          fileName = cleanName,
          sourceReference = sourceRef.trim(),
          totalBytes = expectedBytes,
          downloadedBytes = 0L,
          status = DownloadStatus.QUEUED,
          priority = priority,
          chunkLimit = chunkLimit.coerceIn(1, 16),
          speedLimitKbps = speedLimitKbps.coerceAtLeast(0),
          maxRetries = s.retryMaxAttempts,
          destinationRelativePath = safeRelative
        )
      )
      container.downloadEngine.enqueueTask(id)
      container.logger.info(
        LogTag.DOWNLOAD,
        "Saved manual queue note '$cleanName' (priority=${priority.label}, chunks=$chunkLimit)."
      )
      onResult(Result.success(Unit))
    }
  }

  fun setStatus(task: DownloadTaskModel, status: DownloadStatus) {
    viewModelScope.launch {
      when (status) {
        DownloadStatus.PAUSED -> container.downloadEngine.pauseTask(task.id)
        DownloadStatus.QUEUED -> container.downloadEngine.resumeTask(task.id)
        DownloadStatus.CANCELLED -> container.downloadEngine.cancelTask(task.id)
        else -> container.downloadRepository.updateStatus(task.id, status)
      }
      container.logger.info(LogTag.DOWNLOAD, "Task '${task.fileName}' set to ${status.label}.")
    }
  }

  fun pauseAll() {
    viewModelScope.launch {
      container.downloadEngine.pauseAll()
      container.logger.info(LogTag.DOWNLOAD, "Paused all active and queued downloads.")
    }
  }

  fun resumeAll() {
    viewModelScope.launch {
      container.downloadEngine.resumeAll()
      container.logger.info(LogTag.DOWNLOAD, "Resumed paused downloads.")
    }
  }

  fun setPriority(task: DownloadTaskModel, priority: DownloadPriority) {
    viewModelScope.launch {
      container.downloadRepository.updatePriority(task.id, priority)
      container.logger.info(LogTag.DOWNLOAD, "Task '${task.fileName}' priority updated to ${priority.label}.")
    }
  }

  fun retry(task: DownloadTaskModel) {
    viewModelScope.launch {
      container.downloadRepository.retryTask(task.id)
      if (task.hasTelegramSource) {
        container.downloadEngine.resumeTask(task.id)
      }
      container.logger.info(LogTag.DOWNLOAD, "Re-queued '${task.fileName}' (retry #${task.retryCount + 1}).")
    }
  }

  fun openCompletedTask(
    context: Context,
    task: DownloadTaskModel,
    onResult: (Result<Unit>) -> Unit
  ) {
    val file = container.storageMonitor.resolveExistingFile(task.destinationRelativePath)
    if (file == null || !file.exists()) {
      onResult(Result.failure(IllegalStateException("Finalized file not found on disk.")))
      return
    }
    onResult(FileActionsHelper.openFile(context, file))
  }

  fun exportCompletedTask(
    context: Context,
    task: DownloadTaskModel,
    onResult: (ExportOutcome) -> Unit
  ) {
    viewModelScope.launch {
      val file = container.storageMonitor.resolveExistingFile(task.destinationRelativePath)
      if (file == null || !file.exists()) {
        onResult(ExportOutcome.Failed("Finalized file not found on disk."))
        return@launch
      }
      val outcome = DownloadsExporter.exportToPublicDownloads(context, file, task.mimeType)
      onResult(outcome)
    }
  }

  fun copyTaskToUri(
    context: Context,
    task: DownloadTaskModel,
    destinationUri: Uri,
    onResult: (Result<String>) -> Unit
  ) {
    viewModelScope.launch {
      val outcome = withContext(Dispatchers.IO) {
        runCatching {
          val file = container.storageMonitor.resolveExistingFile(task.destinationRelativePath)
            ?: error("Finalized file not found on disk.")
          context.contentResolver.openOutputStream(destinationUri)?.use { out ->
            FileInputStream(file).use { input -> input.copyTo(out) }
          } ?: error("Could not open selected destination.")
          "Exported '${file.name}'"
        }
      }
      onResult(outcome)
    }
  }

  fun delete(task: DownloadTaskModel) {
    viewModelScope.launch {
      if (task.status == DownloadStatus.ACTIVE || task.status == DownloadStatus.PREPARING) {
        container.downloadEngine.cancelTask(task.id)
      }
      container.downloadRepository.deleteTask(task.id)
      container.logger.info(LogTag.DOWNLOAD, "Removed task '${task.fileName}' from queue.")
    }
  }

  fun clearFinished() {
    viewModelScope.launch {
      container.downloadRepository.clearFinished()
      container.logger.info(LogTag.DOWNLOAD, "Cleared completed and cancelled queue records.")
    }
  }

  fun clearFinishedWithUndo(onCleared: (com.example.domain.util.ClearedFinishedSnapshot) -> Unit) {
    viewModelScope.launch {
      val snapshot = container.downloadRepository.clearFinishedWithSnapshot()
      if (!snapshot.isEmpty) {
        container.logger.info(
          LogTag.DOWNLOAD,
          "Cleared ${snapshot.count} completed/cancelled queue record${if (snapshot.count == 1) "" else "s"}."
        )
      }
      onCleared(snapshot)
    }
  }

  fun restoreClearedFinished(snapshot: com.example.domain.util.ClearedFinishedSnapshot) {
    if (snapshot.isEmpty) return
    viewModelScope.launch {
      container.downloadRepository.restoreFinishedSnapshot(snapshot)
      container.logger.info(
        LogTag.DOWNLOAD,
        "Restored ${snapshot.count} cleared queue record${if (snapshot.count == 1) "" else "s"}."
      )
    }
  }
}

class AccountsViewModel(private val container: AppContainer) : ViewModel() {
  val apiProfiles: StateFlow<List<ApiCredentialProfile>> = container.accountRepository.apiProfiles
    .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

  val accounts: StateFlow<List<TelegramAccountModel>> = container.accountRepository.accounts
    .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

  val engineReadiness = container.telegramEngine.readiness
  val sessions: StateFlow<Map<Long, TelegramAccountSessionSnapshot>> = container.telegramEngine.sessions

  fun saveApiProfile(
    label: String,
    apiIdRaw: String,
    apiHashRaw: String,
    onResult: (Result<Unit>) -> Unit
  ) {
    val cleanLabel = label.trim().ifEmpty { "Primary App Profile" }
    val apiId = CredentialValidator.validateApiId(apiIdRaw).getOrElse {
      onResult(Result.failure(it))
      return
    }
    val apiHash = CredentialValidator.validateApiHash(apiHashRaw).getOrElse {
      onResult(Result.failure(it))
      return
    }

    viewModelScope.launch {
      val encrypted = container.credentialVault.encrypt(apiHash).getOrElse { err ->
        container.logger.error(LogTag.SECURITY, "Failed to encrypt API hash: ${err.javaClass.simpleName}")
        onResult(Result.failure(IllegalStateException("Keystore encryption failed.")))
        return@launch
      }
      val makeActive = apiProfiles.value.isEmpty()
      val id = container.accountRepository.saveApiProfile(
        ApiCredentialProfile(
          label = cleanLabel,
          apiId = apiId,
          apiHashEncrypted = encrypted,
          apiHashMasked = Formatters.maskApiHash(apiHash),
          isActive = makeActive
        )
      )
      if (makeActive) container.accountRepository.setActiveApiProfile(id)
      container.logger.info(LogTag.SECURITY, "Saved encrypted Telegram API profile '$cleanLabel' (apiId=$apiId).")
      onResult(Result.success(Unit))
    }
  }

  fun setActiveApiProfile(id: Long) {
    viewModelScope.launch {
      container.accountRepository.setActiveApiProfile(id)
      container.logger.info(LogTag.ENGINE, "Switched active API credential profile.")
    }
  }

  fun deleteApiProfile(profile: ApiCredentialProfile) {
    viewModelScope.launch {
      container.accountRepository.deleteApiProfile(profile.id)
      container.logger.info(LogTag.SECURITY, "Deleted API profile '${profile.label}'.")
    }
  }

  fun createAccountSlot(
    label: String,
    phoneRaw: String,
    credentialProfileId: Long?,
    useTestDc: Boolean = false,
    onResult: (Result<Long>) -> Unit
  ) {
    val cleanLabel = label.trim()
    if (cleanLabel.isEmpty()) {
      onResult(Result.failure(IllegalArgumentException("Account label is required.")))
      return
    }
    val masked = Formatters.maskPhone(phoneRaw)
    val safeDir = "session_${System.currentTimeMillis()}_${(1000..9999).random()}"
    viewModelScope.launch {
      val makeActive = accounts.value.isEmpty()
      val id = container.accountRepository.saveAccount(
        TelegramAccountModel(
          label = cleanLabel,
          maskedPhone = masked,
          credentialProfileId = credentialProfileId,
          authState = AccountAuthState.LOGGED_OUT,
          isActive = makeActive,
          sessionDirName = safeDir,
          useTestDc = useTestDc
        )
      )
      if (makeActive) container.accountRepository.setActiveAccount(id)
      container.logger.info(LogTag.ENGINE, "Created isolated account '$cleanLabel' (testDc=$useTestDc).")
      onResult(Result.success(id))
    }
  }

  fun connectAccount(account: TelegramAccountModel, onResult: (Result<Unit>) -> Unit) {
    viewModelScope.launch {
      val profile = account.credentialProfileId?.let { id ->
        apiProfiles.value.firstOrNull { it.id == id }
      } ?: apiProfiles.value.firstOrNull { it.isActive } ?: apiProfiles.value.firstOrNull()

      if (profile == null) {
        onResult(Result.failure(IllegalStateException("Add an API credential profile before signing in.")))
        return@launch
      }

      if (account.credentialProfileId == null) {
        container.accountRepository.saveAccount(account.copy(credentialProfileId = profile.id))
      }

      val apiHash = container.credentialVault.decrypt(profile.apiHashEncrypted).getOrElse { err ->
        container.logger.error(LogTag.SECURITY, "Failed decrypting API hash: ${err.javaClass.simpleName}")
        onResult(Result.failure(IllegalStateException("Could not decrypt API Hash from Android Keystore.")))
        return@launch
      }

      val result = container.telegramEngine.startSession(
        accountId = account.id,
        apiId = profile.apiId,
        apiHash = apiHash,
        sessionDir = account.sessionDirName,
        useTestDc = account.useTestDc
      )
      onResult(result)
    }
  }

  fun submitPhone(accountId: Long, e164Phone: String, onResult: (Result<Unit>) -> Unit) {
    viewModelScope.launch {
      onResult(container.telegramEngine.submitPhoneNumber(accountId, e164Phone))
    }
  }

  fun submitCode(accountId: Long, code: String, onResult: (Result<Unit>) -> Unit) {
    viewModelScope.launch {
      onResult(container.telegramEngine.submitAuthCode(accountId, code))
    }
  }

  fun resendCode(accountId: Long, onResult: (Result<Unit>) -> Unit) {
    viewModelScope.launch {
      onResult(container.telegramEngine.resendAuthCode(accountId))
    }
  }

  fun submitPassword(accountId: Long, password: String, onResult: (Result<Unit>) -> Unit) {
    viewModelScope.launch {
      onResult(container.telegramEngine.submitTwoFactorPassword(accountId, password))
    }
  }

  fun submitEmailAddress(accountId: Long, email: String, onResult: (Result<Unit>) -> Unit) {
    viewModelScope.launch {
      onResult(container.telegramEngine.submitEmailAddress(accountId, email))
    }
  }

  fun submitEmailCode(accountId: Long, code: String, onResult: (Result<Unit>) -> Unit) {
    viewModelScope.launch {
      onResult(container.telegramEngine.submitEmailCode(accountId, code))
    }
  }

  fun resendEmailCode(accountId: Long, onResult: (Result<Unit>) -> Unit) {
    viewModelScope.launch {
      onResult(container.telegramEngine.resendEmailCode(accountId))
    }
  }

  fun resetEmailAddress(accountId: Long, onResult: (Result<Unit>) -> Unit) {
    viewModelScope.launch {
      onResult(container.telegramEngine.resetEmailAddress(accountId))
    }
  }

  fun requestQr(accountId: Long, onResult: (Result<Unit>) -> Unit) {
    viewModelScope.launch {
      onResult(container.telegramEngine.requestQrAuthentication(accountId))
    }
  }

  fun cancelQr(accountId: Long) {
    viewModelScope.launch {
      container.telegramEngine.cancelQrAuthentication(accountId)
    }
  }

  fun reconnectAccount(accountId: Long, onResult: (Result<Unit>) -> Unit) {
    viewModelScope.launch {
      onResult(container.telegramEngine.reconnect(accountId))
    }
  }

  fun logoutAccount(accountId: Long, onResult: (Result<Unit>) -> Unit) {
    viewModelScope.launch {
      onResult(container.telegramEngine.logout(accountId))
    }
  }

  fun setActiveAccount(id: Long) {
    viewModelScope.launch {
      container.accountRepository.setActiveAccount(id)
      container.logger.info(LogTag.ENGINE, "Switched active Telegram account.")
    }
  }

  fun deleteAccount(account: TelegramAccountModel) {
    viewModelScope.launch {
      runCatching { container.telegramEngine.logout(account.id) }
      container.accountRepository.deleteAccount(account.id)
      container.logger.info(LogTag.ENGINE, "Removed Telegram account '${account.label}'.")
    }
  }
}

class ProxiesViewModel(private val container: AppContainer) : ViewModel() {
  val proxies: StateFlow<List<ProxyProfileModel>> = container.proxyRepository.proxies
    .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

  val settings: StateFlow<AppSettings> = container.settingsRepository.settings
    .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), AppSettings())

  val tunnelReadiness = container.tunnelEngine.readiness
  val tunnelState = container.tunnelEngine.tunnelState
  val failoverState: StateFlow<ProxyFailoverState> = container.proxyCoordinator.state
  val recentHealthEvents: StateFlow<List<ProxyHealthEventModel>> =
    container.proxyRepository.observeHealthEvents(100)
      .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

  private val _testingIds = MutableStateFlow<Set<Long>>(emptySet())
  val testingIds: StateFlow<Set<Long>> = _testingIds.asStateFlow()

  fun healthEventsForProxy(proxyId: Long): Flow<List<ProxyHealthEventModel>> =
    container.proxyRepository.observeHealthEventsForProxy(proxyId, 40)

  private val _subscriptionLoading = MutableStateFlow(false)
  val subscriptionLoading: StateFlow<Boolean> = _subscriptionLoading.asStateFlow()

  private val _subscriptionPreview = MutableStateFlow<List<com.example.domain.model.SubscriptionPreviewItem>>(emptyList())
  val subscriptionPreview: StateFlow<List<com.example.domain.model.SubscriptionPreviewItem>> = _subscriptionPreview.asStateFlow()

  private val _subscriptionError = MutableStateFlow<String?>(null)
  val subscriptionError: StateFlow<String?> = _subscriptionError.asStateFlow()

  fun prepareVpnIntent(): android.content.Intent? = container.singBoxTunnelEngine.prepareVpnIntent()

  fun decodeProfileForEdit(proxy: ProxyProfileModel): com.example.domain.model.ParsedProxyConfig {
    return container.singBoxTunnelEngine.decodeProfileConfig(proxy).getOrElse {
      com.example.domain.model.ParsedProxyConfig(
        label = proxy.label,
        protocol = proxy.protocol,
        host = proxy.host,
        port = proxy.port,
        username = proxy.username,
        groupName = proxy.groupName,
        sourceType = proxy.sourceType
      )
    }
  }

  fun saveConfig(
    id: Long = 0,
    config: com.example.domain.model.ParsedProxyConfig,
    priority: Int,
    onResult: (Result<Unit>) -> Unit
  ) {
    val cleanLabel = config.label.trim().ifEmpty { "${config.protocol.label} ${config.host}" }
    val normalized = config.copy(
      label = cleanLabel,
      host = config.host.trim(),
      groupName = config.groupName.trim().ifBlank { "Default" }
    )
    ProxyConfigCodec.validate(normalized).onFailure { err ->
      onResult(Result.failure(err))
      return
    }

    viewModelScope.launch {
      val encryptedJson = container.credentialVault.encrypt(ProxyConfigCodec.toEncryptedJson(normalized)).getOrElse {
        onResult(Result.failure(IllegalStateException("Failed encrypting proxy configuration.")))
        return@launch
      }
      val primarySecret = when (normalized.protocol) {
        ProxyProtocol.MTPROTO -> normalized.secret
        ProxyProtocol.WIREGUARD -> normalized.wgPrivateKey
        ProxyProtocol.VLESS, ProxyProtocol.VMESS -> normalized.uuid
        else -> normalized.password.ifBlank { normalized.secret }
      }
      val encryptedSecret = if (primarySecret.isNotBlank()) {
        container.credentialVault.encrypt(primarySecret).getOrNull()
      } else null

      val existing = if (id > 0L) container.proxyRepository.getById(id) else null
      val summary = normalized.toNonSensitiveSummary()
      container.proxyRepository.saveProxy(
        ProxyProfileModel(
          id = id,
          label = cleanLabel,
          category = normalized.category,
          protocol = normalized.protocol,
          host = normalized.host,
          port = normalized.port,
          username = normalized.username,
          secretEncrypted = encryptedSecret,
          hasSecret = normalized.hasAnySecret(),
          healthStatus = existing?.healthStatus ?: ProxyHealthStatus.UNTESTED,
          lastLatencyMs = existing?.lastLatencyMs,
          lastTestedAtMillis = existing?.lastTestedAtMillis,
          lastError = null,
          failoverPriority = priority.coerceIn(1, 999),
          isEnabled = existing?.isEnabled ?: false,
          groupName = normalized.groupName,
          sourceType = normalized.sourceType,
          configSummary = summary,
          configEncrypted = encryptedJson,
          tdlibProxyId = existing?.tdlibProxyId,
          isActiveTunnel = existing?.isActiveTunnel ?: false,
          createdAtMillis = existing?.createdAtMillis ?: System.currentTimeMillis()
        )
      )
      container.logger.info(
        LogTag.PROXY,
        "${if (id > 0L) "Updated" else "Saved"} ${normalized.protocol.label} profile '$cleanLabel' [${normalized.groupName}]."
      )
      onResult(Result.success(Unit))
    }
  }

  fun importFromRaw(
    raw: String,
    sourceType: com.example.domain.model.ProxySourceType,
    groupName: String,
    onResult: (Result<String>) -> Unit
  ) {
    val parsed = ProxyConfigCodec.parseAny(raw, sourceType).getOrElse {
      onResult(Result.failure(it))
      return
    }
    viewModelScope.launch {
      var saved = 0
      val basePriority = (proxies.value.maxOfOrNull { it.failoverPriority } ?: 0)
      val cleanGroup = groupName.trim().ifBlank { "Imported" }
      parsed.forEachIndexed { idx, cfg ->
        val tagged = cfg.copy(groupName = cleanGroup, sourceType = sourceType)
        val encryptedJson = container.credentialVault.encrypt(ProxyConfigCodec.toEncryptedJson(tagged)).getOrNull()
        val rawSec = when (tagged.protocol) {
          ProxyProtocol.MTPROTO -> tagged.secret
          ProxyProtocol.WIREGUARD -> tagged.wgPrivateKey
          ProxyProtocol.VLESS, ProxyProtocol.VMESS -> tagged.uuid
          else -> tagged.password.ifBlank { tagged.secret }
        }
        val encryptedSec = if (rawSec.isNotBlank()) container.credentialVault.encrypt(rawSec).getOrNull() else null
        container.proxyRepository.saveProxy(
          ProxyProfileModel(
            label = tagged.label.ifBlank { "${tagged.protocol.label} ${tagged.host}" },
            category = tagged.category,
            protocol = tagged.protocol,
            host = tagged.host,
            port = tagged.port,
            username = tagged.username,
            secretEncrypted = encryptedSec,
            hasSecret = tagged.hasAnySecret(),
            healthStatus = ProxyHealthStatus.UNTESTED,
            failoverPriority = basePriority + ((idx + 1) * 10),
            isEnabled = false,
            groupName = cleanGroup,
            sourceType = sourceType,
            configSummary = tagged.toNonSensitiveSummary(),
            configEncrypted = encryptedJson
          )
        )
        saved++
      }
      container.logger.info(LogTag.PROXY, "Imported $saved profile(s) via ${sourceType.label} into '$cleanGroup'.")
      onResult(Result.success(container.appContext.resources.getQuantityString(R.plurals.proxies_imported_count, saved, saved)))
    }
  }

  fun importFromQrImage(context: Context, uri: Uri, groupName: String, onResult: (Result<String>) -> Unit) {
    viewModelScope.launch {
      val decoded = QrCodeDecoder.decodeFromUri(context, uri).getOrElse {
        onResult(Result.failure(it))
        return@launch
      }
      importFromRaw(decoded, com.example.domain.model.ProxySourceType.QR_CODE, groupName, onResult)
    }
  }

  fun fetchSubscription(url: String) {
    _subscriptionLoading.value = true
    _subscriptionError.value = null
    _subscriptionPreview.value = emptyList()
    viewModelScope.launch {
      SubscriptionFetcher.fetchAndPreview(url)
        .onSuccess { items ->
          _subscriptionPreview.value = items
        }
        .onFailure { err ->
          _subscriptionError.value = err.message ?: "Failed to load subscription."
        }
      _subscriptionLoading.value = false
    }
  }

  fun toggleSubscriptionItem(id: Int) {
    _subscriptionPreview.value = _subscriptionPreview.value.map {
      if (it.id == id && it.isValid) it.copy(isSelected = !it.isSelected) else it
    }
  }

  fun clearSubscriptionPreview() {
    _subscriptionPreview.value = emptyList()
    _subscriptionError.value = null
    _subscriptionLoading.value = false
  }

  fun commitSelectedSubscriptionItems(groupName: String, onResult: (Result<String>) -> Unit) {
    val selected = _subscriptionPreview.value.filter { it.isValid && it.isSelected }.mapNotNull { it.config }
    if (selected.isEmpty()) {
      onResult(Result.failure(IllegalArgumentException("Select at least one valid entry to import.")))
      return
    }
    viewModelScope.launch {
      val basePriority = (proxies.value.maxOfOrNull { it.failoverPriority } ?: 0)
      val cleanGroup = groupName.trim().ifBlank { "Subscription" }
      selected.forEachIndexed { idx, cfg ->
        val tagged = cfg.copy(groupName = cleanGroup, sourceType = com.example.domain.model.ProxySourceType.SUBSCRIPTION)
        val encJson = container.credentialVault.encrypt(ProxyConfigCodec.toEncryptedJson(tagged)).getOrNull()
        val rawSec = when (tagged.protocol) {
          ProxyProtocol.MTPROTO -> tagged.secret
          ProxyProtocol.WIREGUARD -> tagged.wgPrivateKey
          ProxyProtocol.VLESS, ProxyProtocol.VMESS -> tagged.uuid
          else -> tagged.password.ifBlank { tagged.secret }
        }
        val encSec = if (rawSec.isNotBlank()) container.credentialVault.encrypt(rawSec).getOrNull() else null
        container.proxyRepository.saveProxy(
          ProxyProfileModel(
            label = tagged.label.ifBlank { "${tagged.protocol.label} ${tagged.host}" },
            category = tagged.category,
            protocol = tagged.protocol,
            host = tagged.host,
            port = tagged.port,
            username = tagged.username,
            secretEncrypted = encSec,
            hasSecret = tagged.hasAnySecret(),
            healthStatus = ProxyHealthStatus.UNTESTED,
            failoverPriority = basePriority + ((idx + 1) * 10),
            isEnabled = false,
            groupName = cleanGroup,
            sourceType = com.example.domain.model.ProxySourceType.SUBSCRIPTION,
            configSummary = tagged.toNonSensitiveSummary(),
            configEncrypted = encJson
          )
        )
      }
      clearSubscriptionPreview()
      container.logger.info(LogTag.PROXY, "Imported ${selected.size} subscription profile(s) into '$cleanGroup'.")
      onResult(Result.success(container.appContext.resources.getQuantityString(R.plurals.proxies_imported_count, selected.size, selected.size)))
    }
  }

  fun duplicateProxy(proxy: ProxyProfileModel, onDone: (String) -> Unit) {
    viewModelScope.launch {
      container.proxyRepository.saveProxy(
        proxy.copy(
          id = 0L,
          label = "${proxy.label} (Copy)",
          isEnabled = false,
          isActiveTunnel = false,
          tdlibProxyId = null,
          failoverPriority = proxy.failoverPriority + 5,
          healthStatus = ProxyHealthStatus.UNTESTED,
          lastLatencyMs = null,
          lastTestedAtMillis = null,
          lastError = null
        )
      )
      onDone("Duplicated '${proxy.label}'")
    }
  }

  fun exportProxy(proxy: ProxyProfileModel, mode: com.example.domain.model.ProxyExportMode): String {
    val cfg = decodeProfileForEdit(proxy)
    return ProxyConfigCodec.toExportText(
      cfg,
      includeSecrets = mode == com.example.domain.model.ProxyExportMode.FULL_CREDENTIALS
    )
  }

  fun testProxy(proxy: ProxyProfileModel) {
    if (_testingIds.value.contains(proxy.id)) return
    viewModelScope.launch {
      _testingIds.value = _testingIds.value + proxy.id
      container.proxyRepository.updateProbeResult(proxy.id, ProxyHealthStatus.TESTING, null, null)
      val probe = container.proxyCoordinator.probeAndRecord(proxy.id, timeoutMs = 4500, countAsConnectionAttempt = true)
      when {
        probe.telegramOk -> container.logger.info(
          LogTag.PROXY,
          "Telegram verified '${proxy.label}' (${proxy.protocol.label}) — ${probe.latencyMs} ms."
        )
        probe.reachabilityOk && proxy.category == ProxyCategory.TUNNEL -> container.logger.info(
          LogTag.PROXY,
          "Tunnel validated '${proxy.label}' (${proxy.protocol.label}): ${probe.note ?: "OK"}"
        )
        probe.reachabilityOk -> container.logger.warn(
          LogTag.PROXY,
          "Proxy reachable but Telegram check failed for '${proxy.label}': ${probe.reason ?: probe.failureKind.label}"
        )
        else -> container.logger.warn(
          LogTag.PROXY,
          "Probe failed for '${proxy.label}' (${probe.failureKind.label}): ${probe.reason ?: "Unreachable"}"
        )
      }
      _testingIds.value = _testingIds.value - proxy.id
    }
  }

  fun testAllTelegramProxies() {
    proxies.value
      .filter { it.category == ProxyCategory.TELEGRAM_PROXY }
      .forEach { testProxy(it) }
  }

  fun rotateNow(onResult: (Result<String>) -> Unit) {
    viewModelScope.launch {
      val res = container.proxyCoordinator.rotateNow(
        reason = "Manual rotation",
        ignoreCooldown = true,
        excludeCurrent = true
      )
      onResult(
        res.map { next -> "Switched active route to '${next.label}' (${next.protocol.label})" }
      )
    }
  }

  fun updateSelectionStrategy(strategy: ProxySelectionStrategy) {
    viewModelScope.launch {
      val current = settings.value
      container.settingsRepository.update(current.copy(proxySelectionStrategy = strategy))
      container.logger.info(LogTag.PROXY, "Proxy selection strategy updated to ${strategy.label}.")
    }
  }

  fun toggleAutoFailover(enabled: Boolean) {
    viewModelScope.launch {
      val current = settings.value
      container.settingsRepository.update(current.copy(autoFailoverProxy = enabled))
      container.logger.info(LogTag.PROXY, "Automatic proxy failover ${if (enabled) "enabled" else "disabled"}.")
    }
  }

  fun clearHealthHistory(proxyId: Long) {
    viewModelScope.launch {
      container.proxyRepository.clearHealthEventsForProxy(proxyId)
    }
  }

  fun toggleEnabled(proxy: ProxyProfileModel, enabled: Boolean, onMessage: (String) -> Unit = {}) {
    viewModelScope.launch {
      if (proxy.category == ProxyCategory.TELEGRAM_PROXY) {
        if (enabled) {
          container.proxyRepository.setEnabled(proxy.id, true)
          if (container.tdlibProxyCoordinator.hasAnyTransport()) {
            val res = container.proxyCoordinator.activateProfile(proxy.id, verifyTelegram = true)
            res.onSuccess {
              onMessage("Verified & activated ${proxy.protocol.label} proxy '${proxy.label}'")
            }.onFailure { err ->
              onMessage("Enabled candidate '${proxy.label}': ${err.message ?: "check Telegram connectivity"}")
            }
          } else {
            onMessage("Enabled '${proxy.label}' (connect a Telegram account to apply)")
          }
        } else {
          container.proxyRepository.setEnabled(proxy.id, false)
          if (failoverState.value.activeProxyId == proxy.id) {
            container.proxyCoordinator.deactivateActiveRoute("Disabled '${proxy.label}'")
          } else if (container.tdlibProxyCoordinator.hasAnyTransport()) {
            container.tdlibProxyCoordinator.disableTelegramProxyManually()
          }
          onMessage("Disabled '${proxy.label}'")
        }
      } else {
        container.proxyRepository.setEnabled(proxy.id, enabled)
        if (!enabled && (proxy.isActiveTunnel || failoverState.value.activeProxyId == proxy.id)) {
          container.proxyCoordinator.deactivateActiveRoute("Disabled tunnel '${proxy.label}'")
        }
      }
    }
  }

  fun startTunnel(proxy: ProxyProfileModel, onResult: (Result<Unit>) -> Unit) {
    viewModelScope.launch {
      container.proxyRepository.setEnabled(proxy.id, true)
      val res = container.proxyCoordinator.activateProfile(proxy.id, verifyTelegram = true)
      onResult(res.map { Unit })
    }
  }

  fun stopTunnel(onDone: () -> Unit = {}) {
    viewModelScope.launch {
      container.proxyCoordinator.deactivateActiveRoute("Tunnel stopped by user")
      onDone()
    }
  }

  fun saveTunnelNetworkSettings(
    ipv6Enabled: Boolean,
    primaryDns: String,
    fallbackDns: String,
    mtu: Int,
    onResult: (Result<Unit>) -> Unit
  ) {
    val pDns = ProxyConfigCodec.validateDnsServer(primaryDns).getOrElse {
      onResult(Result.failure(it))
      return
    }
    val fDns = if (fallbackDns.isNotBlank()) {
      ProxyConfigCodec.validateDnsServer(fallbackDns).getOrElse {
        onResult(Result.failure(it))
        return
      }
    } else ""
    viewModelScope.launch {
      val current = settings.value
      container.settingsRepository.update(
        current.copy(
          tunnelIpv6Enabled = ipv6Enabled,
          tunnelPrimaryDns = pDns,
          tunnelFallbackDns = fDns,
          tunnelMtu = mtu.coerceIn(1280, 1500)
        )
      )
      container.logger.info(
        LogTag.PROXY,
        "Saved tunnel network settings (IPv6=$ipv6Enabled, DNS=$pDns${if (fDns.isNotBlank()) ", $fDns" else ""}, MTU=${mtu.coerceIn(1280, 1500)})."
      )
      onResult(Result.success(Unit))
    }
  }

  fun movePriority(proxy: ProxyProfileModel, delta: Int) {
    viewModelScope.launch {
      val updated = (proxy.failoverPriority + delta).coerceIn(1, 999)
      container.proxyRepository.updatePriority(proxy.id, updated)
    }
  }

  fun deleteProxy(proxy: ProxyProfileModel) {
    viewModelScope.launch {
      if (proxy.isActiveTunnel) {
        container.tunnelEngine.stopTunnel()
      }
      proxy.tdlibProxyId?.let { tdId ->
        if (tdId > 0) container.tdlibProxyCoordinator.removeTelegramProxyManually(tdId)
      }
      container.proxyRepository.deleteProxy(proxy.id)
      container.logger.info(LogTag.PROXY, "Deleted proxy profile '${proxy.label}'.")
    }
  }
}

class SchedulerViewModel(private val container: AppContainer) : ViewModel() {
  val rules: StateFlow<List<ScheduleRuleModel>> = container.scheduleRepository.rules
    .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

  val automationRules: StateFlow<List<AutomationRuleModel>> = container.automationRuleRepository.rules
    .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

  val executionHistory: StateFlow<List<SchedulerExecutionEventModel>> =
    container.schedulerHistoryRepository.observeRecent(200)
      .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

  val runtimeState: StateFlow<SchedulerRuntimeState> = container.automationCoordinator.runtimeState

  fun saveRule(rule: ScheduleRuleModel, onResult: (Result<Unit>) -> Unit) {
    if (rule.label.isBlank()) {
      onResult(Result.failure(IllegalArgumentException("Schedule name is required.")))
      return
    }
    if (rule.scheduleType == ScheduleType.WEEKLY && rule.daysOfWeekMask == 0) {
      onResult(Result.failure(IllegalArgumentException("Select at least one day of the week.")))
      return
    }
    if (rule.scheduleType == ScheduleType.ONE_TIME && rule.oneTimeTriggerMillis == null) {
      onResult(Result.failure(IllegalArgumentException("Select a trigger time for one-time schedule.")))
      return
    }
    viewModelScope.launch {
      val tz = java.util.TimeZone.getDefault()
      val normalized = rule.copy(
        label = rule.label.trim(),
        timezoneId = tz.id,
        repeatIntervalMinutes = rule.repeatIntervalMinutes.coerceAtLeast(15),
        nextRunAtMillis = if (rule.isEnabled) {
          ScheduleCalculator.computeNextRunAtMillis(rule.copy(timezoneId = tz.id), System.currentTimeMillis(), tz)
        } else null
      )
      container.scheduleRepository.saveRule(normalized)
      container.automationCoordinator.evaluateNow("schedule_saved")
      container.logger.info(
        LogTag.SCHEDULER,
        "Saved ${normalized.scheduleType.label} schedule '${normalized.label}' (${Formatters.formatMinuteOfDay(normalized.startMinuteOfDay)}–${Formatters.formatMinuteOfDay(normalized.endMinuteOfDay)})."
      )
      onResult(Result.success(Unit))
    }
  }

  fun toggleRule(rule: ScheduleRuleModel, enabled: Boolean) {
    viewModelScope.launch {
      container.scheduleRepository.setEnabled(rule.id, enabled)
      container.automationCoordinator.evaluateNow("schedule_toggled")
      container.logger.info(LogTag.SCHEDULER, "Schedule '${rule.label}' ${if (enabled) "enabled" else "disabled"}.")
    }
  }

  fun deleteRule(rule: ScheduleRuleModel) {
    viewModelScope.launch {
      container.scheduleRepository.deleteRule(rule.id)
      container.automationCoordinator.evaluateNow("schedule_deleted")
      container.logger.info(LogTag.SCHEDULER, "Deleted schedule '${rule.label}'.")
    }
  }

  fun saveAutomationRule(rule: AutomationRuleModel, onResult: (Result<Unit>) -> Unit) {
    if (rule.label.isBlank()) {
      onResult(Result.failure(IllegalArgumentException("Rule name is required.")))
      return
    }
    viewModelScope.launch {
      container.automationRuleRepository.saveRule(rule.copy(label = rule.label.trim()))
      container.automationCoordinator.evaluateNow("rule_saved")
      container.logger.info(
        LogTag.SCHEDULER,
        "Saved automation rule '${rule.label.trim()}' (${rule.triggerType.label} → ${rule.actionType.label})."
      )
      onResult(Result.success(Unit))
    }
  }

  fun toggleAutomationRule(rule: AutomationRuleModel, enabled: Boolean) {
    viewModelScope.launch {
      container.automationRuleRepository.setEnabled(rule.id, enabled)
      container.logger.info(LogTag.SCHEDULER, "Automation rule '${rule.label}' ${if (enabled) "enabled" else "disabled"}.")
    }
  }

  fun runAutomationRuleNow(rule: AutomationRuleModel, onResult: (String) -> Unit) {
    viewModelScope.launch {
      val event = container.automationCoordinator.runAutomationRuleNow(rule.id)
      onResult("${event.outcome.label}: ${event.detail}")
    }
  }

  fun deleteAutomationRule(rule: AutomationRuleModel) {
    viewModelScope.launch {
      container.automationRuleRepository.deleteRule(rule.id)
      container.logger.info(LogTag.SCHEDULER, "Deleted automation rule '${rule.label}'.")
    }
  }

  fun evaluateNow(onDone: ((String) -> Unit)? = null) {
    viewModelScope.launch {
      val state = container.automationCoordinator.evaluateNow("manual_ui")
      onDone?.invoke(state.activeHoldReason ?: "Conditions evaluated (${state.conditions.network.transportLabel})")
    }
  }

  fun clearHistory() {
    viewModelScope.launch {
      container.schedulerHistoryRepository.clearAll()
      container.logger.info(LogTag.SCHEDULER, "Cleared scheduler execution history.")
    }
  }
}

class FileManagerViewModel(private val container: AppContainer) : ViewModel() {
  private val _storage = MutableStateFlow(StorageSnapshot())
  val storage: StateFlow<StorageSnapshot> = _storage.asStateFlow()

  private val _files = MutableStateFlow<List<ManagedFileInfo>>(emptyList())
  val files: StateFlow<List<ManagedFileInfo>> = _files.asStateFlow()

  private val _isRefreshing = MutableStateFlow(false)
  val isRefreshing: StateFlow<Boolean> = _isRefreshing.asStateFlow()

  init {
    refresh()
  }

  fun refresh() {
    viewModelScope.launch {
      _isRefreshing.value = true
      _storage.value = container.storageMonitor.readSnapshot()
      val rawFiles = container.storageMonitor.listManagedFiles()
      val hashesByPath = runCatching {
        container.downloadRepository.tasks.first()
          .filter { !it.sha256Checksum.isNullOrBlank() && it.destinationRelativePath.isNotBlank() }
          .associate { it.destinationRelativePath.replace('\\', '/') to it.sha256Checksum }
      }.getOrDefault(emptyMap())
      _files.value = rawFiles.map { info ->
        info.copy(sha256Checksum = hashesByPath[info.relativePath])
      }
      _isRefreshing.value = false
    }
  }

  fun openFile(context: Context, file: ManagedFileInfo, onResult: (Result<Unit>) -> Unit) {
    val diskFile = container.storageMonitor.resolveExistingFile(file.relativePath)
    if (diskFile == null) {
      onResult(Result.failure(IllegalStateException("File no longer exists on disk.")))
      return
    }
    onResult(FileActionsHelper.openFile(context, diskFile))
  }

  fun shareFile(context: Context, file: ManagedFileInfo, onResult: (Result<Unit>) -> Unit) {
    val diskFile = container.storageMonitor.resolveExistingFile(file.relativePath)
    if (diskFile == null) {
      onResult(Result.failure(IllegalStateException("File no longer exists on disk.")))
      return
    }
    onResult(FileActionsHelper.shareFile(context, diskFile))
  }

  fun cleanOrphanedPartFiles(onResult: (Int) -> Unit) {
    viewModelScope.launch {
      val protected = runCatching {
        container.downloadRepository.tasks.first()
          .filter {
            it.status == DownloadStatus.QUEUED ||
              it.status == DownloadStatus.PREPARING ||
              it.status == DownloadStatus.ACTIVE ||
              it.status == DownloadStatus.VERIFYING ||
              it.status == DownloadStatus.PAUSED
          }
          .mapNotNull { it.tempRelativePath?.takeIf { p -> p.isNotBlank() } }
          .toSet()
      }.getOrDefault(emptySet())
      val removed = container.storageMonitor.deleteOrphanedPartialFiles(protected)
      if (removed > 0) {
        container.logger.info(LogTag.STORAGE, "Cleaned $removed orphaned .part temporary file(s).")
      }
      refresh()
      onResult(removed)
    }
  }

  fun exportFile(
    context: Context,
    file: ManagedFileInfo,
    onResult: (ExportOutcome) -> Unit
  ) {
    viewModelScope.launch {
      val diskFile = container.storageMonitor.resolveExistingFile(file.relativePath)
      if (diskFile == null || !diskFile.exists()) {
        onResult(ExportOutcome.Failed("File no longer exists on disk."))
        return@launch
      }
      val outcome = DownloadsExporter.exportToPublicDownloads(context, diskFile)
      if (outcome is ExportOutcome.Exported) {
        container.logger.info(LogTag.STORAGE, "Exported '${file.name}' to ${outcome.displayPath}.")
      }
      onResult(outcome)
    }
  }

  fun copyFileToUri(
    context: Context,
    file: ManagedFileInfo,
    destinationUri: Uri,
    onResult: (Result<String>) -> Unit
  ) {
    viewModelScope.launch {
      val outcome = withContext(Dispatchers.IO) {
        runCatching {
          val diskFile = container.storageMonitor.resolveExistingFile(file.relativePath)
            ?: error("File no longer exists on disk.")
          context.contentResolver.openOutputStream(destinationUri)?.use { out ->
            FileInputStream(diskFile).use { input -> input.copyTo(out) }
          } ?: error("Could not open selected destination.")
          "Exported '${diskFile.name}'"
        }
      }
      onResult(outcome)
    }
  }

  fun deleteFile(file: ManagedFileInfo, onResult: (Result<Unit>) -> Unit) {
    viewModelScope.launch {
      val result = container.storageMonitor.deleteManagedFile(file.relativePath)
      result.onSuccess {
        container.logger.info(LogTag.STORAGE, "Deleted managed file '${file.name}'.")
        refresh()
      }.onFailure { err ->
        container.logger.warn(LogTag.STORAGE, "Failed deleting '${file.name}': ${err.message}")
      }
      onResult(result)
    }
  }
}

data class StatisticsSnapshot(
  val totalDownloadedBytes: Long = 0L,
  val totalQueuedCount: Int = 0,
  val completedCount: Int = 0,
  val failedCount: Int = 0,
  val pausedCount: Int = 0,
  val telegramProxyCount: Int = 0,
  val reachableProxyCount: Int = 0,
  val tunnelProfileCount: Int = 0,
  val averageLatencyMs: Long? = null,
  val measuredLatencies: List<Pair<String, Long>> = emptyList()
)

class StatisticsViewModel(private val container: AppContainer) : ViewModel() {
  val downloads = container.downloadRepository.tasks
    .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())
  val downloadHistory = container.downloadHistoryRepository.history
    .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())
  val proxies = container.proxyRepository.proxies
    .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())
  val dailyStats = container.statsRepository.recentDays
    .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())
  val proxyHealthEvents = container.proxyRepository.observeHealthEvents(100)
    .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())
  val downloadLiveMetrics: StateFlow<Map<Long, TransferMetrics>> = container.downloadEngine.liveMetrics
  val failoverState = container.proxyCoordinator.state
}

class LogsViewModel(private val container: AppContainer) : ViewModel() {
  val logs: StateFlow<List<LogEntryModel>> = container.logRepository.observeRecent(1000)
    .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

  val logCount: StateFlow<Int> = container.logRepository.count
    .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), 0)

  fun clearLogs() {
    viewModelScope.launch {
      container.logRepository.clearAll()
      container.logger.infoStructured(
        category = com.example.domain.model.LogCategory.APPLICATION,
        component = "LogsViewModel",
        event = "logs_cleared",
        message = "Diagnostic logs cleared by user."
      )
    }
  }

  fun formatExportSnapshot(
    entries: List<LogEntryModel>,
    format: com.example.domain.model.LogExportFormat = com.example.domain.model.LogExportFormat.PLAIN_TEXT
  ): String = com.example.domain.util.LogFormatterAndFilter.export(entries, format)
}

class SettingsViewModel(private val container: AppContainer) : ViewModel() {
  val settings: StateFlow<AppSettings> = container.settingsRepository.settings
    .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), AppSettings())

  val telegramReadiness = container.telegramEngine.readiness
  val downloadReadiness = container.downloadEngine.readiness
  val tunnelReadiness = container.tunnelEngine.readiness

  private val _vaultHealth = MutableStateFlow(SecretCipher.VaultHealth(true, "Checking…"))
  val vaultHealth: StateFlow<SecretCipher.VaultHealth> = _vaultHealth.asStateFlow()

  private val _dbReady = MutableStateFlow(true)
  val dbReady: StateFlow<Boolean> = _dbReady.asStateFlow()

  init {
    runDiagnostics()
  }

  fun updateSettings(transform: (AppSettings) -> AppSettings) {
    viewModelScope.launch {
      val latest = container.settingsRepository.settings.first()
      val updated = transform(latest)
      container.settingsRepository.update(updated)
      container.cachedLogRetention = updated.logRetentionLimit
      container.downloadEngine.applySettingsNow()
    }
  }

  fun runDiagnostics() {
    viewModelScope.launch {
      _vaultHealth.value = container.credentialVault.checkHealth()
      _dbReady.value = container.database.isOpen || runCatching {
        container.database.openHelper.readableDatabase
        true
      }.getOrDefault(false)
    }
  }
}
