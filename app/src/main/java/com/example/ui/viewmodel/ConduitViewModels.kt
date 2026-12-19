package com.example.ui.viewmodel

import android.content.Context
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.AppContainer
import com.example.domain.contracts.SecretCipher
import com.example.domain.model.AccountAuthState
import com.example.domain.model.ApiCredentialProfile
import com.example.domain.model.AppSettings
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
import com.example.domain.model.ProxyHealthStatus
import com.example.domain.model.ProxyProfileModel
import com.example.domain.model.ProxyProtocol
import com.example.domain.model.QueueReorderDirection
import com.example.domain.model.ResolvedTelegramFile
import com.example.domain.model.SavedMediaItem
import com.example.domain.model.ScheduleRuleModel
import com.example.domain.model.StorageSnapshot
import com.example.domain.model.TelegramAccountModel
import com.example.domain.model.TelegramAccountSessionSnapshot
import com.example.domain.model.TransferMetrics
import com.example.domain.util.CredentialValidator
import com.example.domain.util.DuplicateDetector
import com.example.domain.util.Formatters
import com.example.domain.util.PathConfinement
import com.example.domain.util.ProxyUriParser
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

  val accounts = container.accountRepository.accounts
    .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())
  val apiProfiles = container.accountRepository.apiProfiles
    .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())
  val downloads = container.downloadRepository.tasks
    .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())
  val proxies = container.proxyRepository.proxies
    .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())
  val schedules = container.scheduleRepository.rules
    .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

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
        speedLimitKbps = speedLimitKbps.coerceAtLeast(0)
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

  fun exportCompletedTask(
    context: Context,
    task: DownloadTaskModel,
    onResult: (ExportOutcome) -> Unit
  ) {
    viewModelScope.launch {
      val resolved = PathConfinement.resolveSafeChild(
        container.storageMonitor.downloadRoot,
        task.destinationRelativePath
      )
      val file = resolved.getOrNull()
      if (file == null || !file.exists()) {
        onResult(ExportOutcome.Failed("Finalized file not found in app storage."))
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
          val file = PathConfinement.resolveSafeChild(
            container.storageMonitor.downloadRoot,
            task.destinationRelativePath
          ).getOrThrow()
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

  val tunnelReadiness = container.tunnelEngine.readiness

  private val _testingIds = MutableStateFlow<Set<Long>>(emptySet())
  val testingIds: StateFlow<Set<Long>> = _testingIds.asStateFlow()

  fun saveProxy(
    id: Long = 0,
    label: String,
    protocol: ProxyProtocol,
    hostRaw: String,
    portRaw: String,
    username: String,
    secretRaw: String,
    priority: Int,
    onResult: (Result<Unit>) -> Unit
  ) {
    val host = CredentialValidator.validateHost(hostRaw).getOrElse {
      onResult(Result.failure(it))
      return
    }
    val port = CredentialValidator.validatePort(portRaw).getOrElse {
      onResult(Result.failure(it))
      return
    }
    val cleanLabel = label.trim().ifEmpty { "${protocol.label} $host" }

    viewModelScope.launch {
      val encryptedSecret = if (secretRaw.isNotBlank()) {
        container.credentialVault.encrypt(secretRaw.trim()).getOrElse {
          onResult(Result.failure(IllegalStateException("Failed to encrypt proxy secret.")))
          return@launch
        }
      } else null

      val initialHealth = if (protocol.category == ProxyCategory.TUNNEL) {
        ProxyHealthStatus.ENGINE_PENDING
      } else {
        ProxyHealthStatus.UNTESTED
      }

      container.proxyRepository.saveProxy(
        ProxyProfileModel(
          id = id,
          label = cleanLabel,
          category = protocol.category,
          protocol = protocol,
          host = host,
          port = port,
          username = username.trim(),
          secretEncrypted = encryptedSecret,
          hasSecret = encryptedSecret != null,
          healthStatus = initialHealth,
          failoverPriority = priority.coerceIn(1, 999),
          isEnabled = true
        )
      )
      container.logger.info(
        LogTag.PROXY,
        "Saved ${protocol.label} endpoint '$cleanLabel' ($host:$port, priority=$priority)."
      )
      onResult(Result.success(Unit))
    }
  }

  fun importFromUri(rawUri: String, onResult: (Result<String>) -> Unit) {
    val parsed = ProxyUriParser.parse(rawUri).getOrElse {
      onResult(Result.failure(it))
      return
    }
    viewModelScope.launch {
      val encryptedSecret = parsed.secret?.let {
        container.credentialVault.encrypt(it).getOrNull()
      }
      val initialHealth = if (parsed.category == ProxyCategory.TUNNEL) {
        ProxyHealthStatus.ENGINE_PENDING
      } else {
        ProxyHealthStatus.UNTESTED
      }
      container.proxyRepository.saveProxy(
        ProxyProfileModel(
          label = parsed.label,
          category = parsed.category,
          protocol = parsed.protocol,
          host = parsed.host,
          port = parsed.port,
          username = parsed.username,
          secretEncrypted = encryptedSecret,
          hasSecret = encryptedSecret != null,
          healthStatus = initialHealth,
          failoverPriority = (proxies.value.maxOfOrNull { it.failoverPriority } ?: 0) + 10,
          isEnabled = true
        )
      )
      container.logger.info(
        LogTag.PROXY,
        "Imported ${parsed.protocol.label} profile '${parsed.label}' (${parsed.host}:${parsed.port})."
      )
      onResult(Result.success("Imported ${parsed.protocol.label} profile"))
    }
  }

  fun testProxy(proxy: ProxyProfileModel) {
    if (_testingIds.value.contains(proxy.id)) return
    viewModelScope.launch {
      _testingIds.value = _testingIds.value + proxy.id
      container.proxyRepository.updateProbeResult(proxy.id, ProxyHealthStatus.TESTING, null, null)
      val result = container.proxyEngine.testProxy(proxy)
      when (result) {
        is ProbeResult.Reachable -> {
          container.proxyRepository.updateProbeResult(
            proxy.id, ProxyHealthStatus.REACHABLE, result.latencyMs, null
          )
          container.logger.info(
            LogTag.PROXY,
            "TCP probe OK for '${proxy.label}' (${proxy.host}:${proxy.port}) — ${result.latencyMs} ms."
          )
        }
        is ProbeResult.Unreachable -> {
          container.proxyRepository.updateProbeResult(
            proxy.id, ProxyHealthStatus.UNREACHABLE, null, result.reason
          )
          container.logger.warn(
            LogTag.PROXY,
            "TCP probe failed for '${proxy.label}' (${proxy.host}:${proxy.port}): ${result.reason}"
          )
        }
        is ProbeResult.PendingEngine -> {
          container.proxyRepository.updateProbeResult(
            proxy.id, ProxyHealthStatus.ENGINE_PENDING, null, result.message
          )
        }
      }
      _testingIds.value = _testingIds.value - proxy.id
    }
  }

  fun testAllTelegramProxies() {
    proxies.value
      .filter { it.category == ProxyCategory.TELEGRAM_PROXY && it.isEnabled }
      .forEach { testProxy(it) }
  }

  fun toggleEnabled(proxy: ProxyProfileModel, enabled: Boolean) {
    viewModelScope.launch {
      container.proxyRepository.setEnabled(proxy.id, enabled)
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
      container.proxyRepository.deleteProxy(proxy.id)
      container.logger.info(LogTag.PROXY, "Deleted proxy profile '${proxy.label}'.")
    }
  }
}

class SchedulerViewModel(private val container: AppContainer) : ViewModel() {
  val rules: StateFlow<List<ScheduleRuleModel>> = container.scheduleRepository.rules
    .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

  fun saveRule(rule: ScheduleRuleModel, onResult: (Result<Unit>) -> Unit) {
    if (rule.label.isBlank()) {
      onResult(Result.failure(IllegalArgumentException("Rule name is required.")))
      return
    }
    if (rule.daysOfWeekMask == 0) {
      onResult(Result.failure(IllegalArgumentException("Select at least one day of the week.")))
      return
    }
    viewModelScope.launch {
      container.scheduleRepository.saveRule(rule.copy(label = rule.label.trim()))
      container.logger.info(
        LogTag.SCHEDULER,
        "Saved schedule '${rule.label.trim()}' (${Formatters.formatMinuteOfDay(rule.startMinuteOfDay)}–${Formatters.formatMinuteOfDay(rule.endMinuteOfDay)})."
      )
      onResult(Result.success(Unit))
    }
  }

  fun toggleRule(rule: ScheduleRuleModel, enabled: Boolean) {
    viewModelScope.launch {
      container.scheduleRepository.setEnabled(rule.id, enabled)
      container.logger.info(LogTag.SCHEDULER, "Schedule '${rule.label}' ${if (enabled) "enabled" else "disabled"}.")
    }
  }

  fun deleteRule(rule: ScheduleRuleModel) {
    viewModelScope.launch {
      container.scheduleRepository.deleteRule(rule.id)
      container.logger.info(LogTag.SCHEDULER, "Deleted schedule '${rule.label}'.")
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
    val resolved = PathConfinement.resolveSafeChild(container.storageMonitor.downloadRoot, file.relativePath)
    val diskFile = resolved.getOrNull()
    if (diskFile == null) {
      onResult(Result.failure(IllegalStateException("Unsafe or invalid file path.")))
      return
    }
    onResult(FileActionsHelper.openFile(context, diskFile))
  }

  fun shareFile(context: Context, file: ManagedFileInfo, onResult: (Result<Unit>) -> Unit) {
    val resolved = PathConfinement.resolveSafeChild(container.storageMonitor.downloadRoot, file.relativePath)
    val diskFile = resolved.getOrNull()
    if (diskFile == null) {
      onResult(Result.failure(IllegalStateException("Unsafe or invalid file path.")))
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
      val target = PathConfinement.resolveSafeChild(container.storageMonitor.downloadRoot, file.relativePath)
      val diskFile = target.getOrNull()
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
          val diskFile = PathConfinement.resolveSafeChild(
            container.storageMonitor.downloadRoot,
            file.relativePath
          ).getOrThrow()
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
}

class LogsViewModel(private val container: AppContainer) : ViewModel() {
  val logs: StateFlow<List<LogEntryModel>> = container.logRepository.observeRecent(500)
    .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

  val logCount: StateFlow<Int> = container.logRepository.count
    .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), 0)

  fun clearLogs() {
    viewModelScope.launch {
      container.logRepository.clearAll()
      container.logger.info(LogTag.UI, "Diagnostic logs cleared by user.")
    }
  }

  fun formatExportSnapshot(entries: List<LogEntryModel>): String {
    return entries.joinToString("\n") { entry ->
      "[${Formatters.formatDateTime(entry.timestampMillis)}] [${entry.severity.label}] [${entry.tag.label}] ${entry.message}"
    }
  }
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
      val updated = transform(settings.value)
      container.settingsRepository.update(updated)
      container.cachedLogRetention = updated.logRetentionLimit
      container.downloadEngine.applySettingsNow()
    }
  }

  fun setCategorySafTreeUri(category: DownloadCategory, treeUri: String?) {
    updateSettings { current ->
      val next = current.categorySafTreeUris.toMutableMap()
      if (treeUri.isNullOrBlank()) next.remove(category) else next[category] = treeUri
      current.copy(categorySafTreeUris = next)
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
