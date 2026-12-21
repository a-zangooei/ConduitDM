package com.example.engine

import com.example.domain.contracts.SecretCipher
import com.example.domain.engine.TelegramEngine
import com.example.domain.model.AccountAuthState
import com.example.domain.model.AuthErrorInfo
import com.example.domain.model.AuthFailureKind
import com.example.domain.model.EngineReadiness
import com.example.domain.model.LogTag
import com.example.domain.model.ResolvedTelegramFile
import com.example.domain.model.SavedMediaItem
import com.example.domain.model.TelegramAccountSessionSnapshot
import com.example.domain.model.TelegramAuthStep
import com.example.domain.model.TelegramConnectionState
import com.example.domain.repository.AccountRepositoryContract
import com.example.engine.download.TelegramFileGateway
import com.example.monitoring.ConduitLogger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.ConcurrentHashMap

/**
 * Multi-account Telegram engine coordinator managing isolated TDLib sessions,
 * Keystore-wrapped random database encryption keys, state reducers, and safe session cleanup.
 */
class TdlibEngineManager(
  private val sessionRootDir: File,
  private val accountRepository: AccountRepositoryContract,
  private val secretCipher: SecretCipher,
  private val logger: ConduitLogger? = null,
  private val tdlibFilesDirProvider: ((sessionDir: String) -> Result<File>)? = null,
  private val tdlibFilesDirCleanup: ((sessionDir: String) -> Unit)? = null,
  private val transportFactory: ((onEvent: (TelegramSessionEvent) -> Unit) -> TelegramSessionTransport)? = null
) : TelegramEngine, TelegramFileGateway {

  private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
  private val keyManager = SessionKeyManager(secretCipher)
  private val transports = ConcurrentHashMap<Long, TelegramSessionTransport>()
  private val pendingParams = ConcurrentHashMap<Long, PendingSessionParams>()

  private data class PendingSessionParams(
    val apiId: Int,
    val apiHash: String,
    val dbDir: String,
    val filesDir: String,
    val dbKey: ByteArray,
    val useTestDc: Boolean
  )

  private val _readiness = MutableStateFlow(
    EngineReadiness(
      name = "Telegram MTProto Engine (TDLib)",
      phaseLabel = "Operational",
      isOperational = true,
      summary = "Real TDLib 1.8.72 (io.github.tdlib-android:core:0.1.6, 16 KB aligned, minSdk 26) with isolated per-account Keystore-encrypted session databases.",
      licenseNote = "Boost Software License 1.0 (TDLib)"
    )
  )
  override val readiness: StateFlow<EngineReadiness> = _readiness.asStateFlow()

  private val _sessions = MutableStateFlow<Map<Long, TelegramAccountSessionSnapshot>>(emptyMap())
  override val sessions: StateFlow<Map<Long, TelegramAccountSessionSnapshot>> = _sessions.asStateFlow()

  override suspend fun startSession(
    accountId: Long,
    apiId: Int,
    apiHash: String,
    sessionDir: String,
    useTestDc: Boolean
  ): Result<Unit> = withContext(Dispatchers.IO) {
    try {
      val account = accountRepository.getAccountById(accountId)
      val (rawDbKey, encryptedKey) = keyManager.getOrGenerateKey(account?.dbKeyEncrypted).getOrElse { err ->
        val authErr = AuthErrorInfo(AuthFailureKind.OTHER, "Keystore session key error: ${err.javaClass.simpleName}")
        updateSession(accountId) { TelegramSessionReducer.reduce(it, TelegramSessionEvent.Error(authErr)) }
        return@withContext Result.failure(err)
      }

      if (account?.dbKeyEncrypted.isNullOrBlank()) {
        accountRepository.updateAccountDbKey(accountId, encryptedKey)
      }

      val safeSessionDir = sanitizeDirName(sessionDir)
      val accountRoot = File(sessionRootDir, safeSessionDir).apply { mkdirs() }
      val dbDir = File(accountRoot, "db").apply { mkdirs() }
      val filesDir = if (tdlibFilesDirProvider != null) {
        tdlibFilesDirProvider.invoke(safeSessionDir).getOrElse { err ->
          val authErr = AuthErrorInfo(
            AuthFailureKind.OTHER,
            err.message ?: "Storage permission required for Download/ConduitDM/.tdlib."
          )
          updateSession(accountId) { TelegramSessionReducer.reduce(it, TelegramSessionEvent.Error(authErr)) }
          logger?.warn(LogTag.STORAGE, "Blocked TDLib session start for account #$accountId: ${err.message}")
          return@withContext Result.failure(err)
        }
      } else {
        File(accountRoot, "files").apply { mkdirs() }
      }

      pendingParams[accountId] = PendingSessionParams(
        apiId = apiId,
        apiHash = apiHash,
        dbDir = dbDir.absolutePath,
        filesDir = filesDir.absolutePath,
        dbKey = rawDbKey,
        useTestDc = useTestDc
      )

      // Reset prior closed transport if present
      transports.remove(accountId)?.close()

      updateSession(accountId) {
        it.copy(
          connectionState = TelegramConnectionState.INITIALIZING,
          authStep = TelegramAuthStep.Initializing,
          activeError = null,
          isBusy = true
        )
      }

      val transport = createTransport(accountId)
      transports[accountId] = transport
      transport.start()
      logger?.info(LogTag.ENGINE, "Started isolated TDLib session for account #$accountId (testDc=$useTestDc).")
      Result.success(Unit)
    } catch (e: Throwable) {
      val info = AuthErrorInfo(AuthFailureKind.OTHER, "Failed starting TDLib session: ${e.javaClass.simpleName}")
      updateSession(accountId) { TelegramSessionReducer.reduce(it, TelegramSessionEvent.Error(info)) }
      logger?.error(LogTag.ENGINE, "Failed starting session for account #$accountId: ${e.javaClass.simpleName}")
      Result.failure(e)
    }
  }

  private fun createTransport(accountId: Long): TelegramSessionTransport {
    val handler: (TelegramSessionEvent) -> Unit = { event ->
      handleTransportEvent(accountId, event)
    }
    return transportFactory?.invoke(handler) ?: TdlibRealTransport(handler)
  }

  private fun handleTransportEvent(accountId: Long, event: TelegramSessionEvent) {
    when (event) {
      TelegramSessionEvent.WaitTdlibParameters -> {
        val params = pendingParams[accountId] ?: return
        val transport = transports[accountId] ?: return
        updateSession(accountId) { TelegramSessionReducer.reduce(it, event) }
        scope.launch {
          val res = transport.setParameters(
            apiId = params.apiId,
            apiHash = params.apiHash,
            dbDir = params.dbDir,
            filesDir = params.filesDir,
            dbEncryptionKey = params.dbKey,
            useTestDc = params.useTestDc
          )
          // Clear plaintext API hash and key reference from memory wrapper map once passed to TDLib.
          pendingParams.remove(accountId)
          res.onFailure { err -> reportTransportFailure(accountId, err) }
        }
      }
      is TelegramSessionEvent.Authorized -> {
        updateSession(accountId) { TelegramSessionReducer.reduce(it, event) }
        // If transport sent placeholder userId=0 (real TDLib Ready), fetch actual profile via GetMe.
        if (event.profile.userId == 0L) {
          val transport = transports[accountId] ?: return
          scope.launch {
            transport.fetchCurrentUser().onSuccess { realProfile ->
              updateSession(accountId) {
                TelegramSessionReducer.reduce(it, TelegramSessionEvent.Authorized(realProfile))
              }
              accountRepository.updateAuthorizedProfile(
                id = accountId,
                userId = realProfile.userId,
                displayName = realProfile.displayName,
                username = realProfile.username,
                maskedPhone = realProfile.maskedPhone
              )
              logger?.info(LogTag.ENGINE, "Account #$accountId authorized and profile synced.")
            }.onFailure { err ->
              reportTransportFailure(accountId, err)
            }
          }
        } else {
          scope.launch {
            accountRepository.updateAuthorizedProfile(
              id = accountId,
              userId = event.profile.userId,
              displayName = event.profile.displayName,
              username = event.profile.username,
              maskedPhone = event.profile.maskedPhone
            )
          }
        }
      }
      TelegramSessionEvent.Closed -> {
        transports.remove(accountId)
        updateSession(accountId) { TelegramSessionReducer.reduce(it, event) }
        scope.launch {
          accountRepository.updateAccountConnectionState(
            id = accountId,
            authState = AccountAuthState.LOGGED_OUT,
            connectionState = TelegramConnectionState.DISCONNECTED,
            connectedAtMillis = null
          )
        }
      }
      else -> {
        val next = updateSession(accountId) { TelegramSessionReducer.reduce(it, event) }
        scope.launch {
          accountRepository.updateAccountConnectionState(
            id = accountId,
            authState = TelegramSessionReducer.toPersistedAuthState(next.authStep),
            connectionState = next.connectionState,
            connectedAtMillis = if (next.connectionState == TelegramConnectionState.CONNECTED) {
              System.currentTimeMillis()
            } else null
          )
        }
      }
    }
  }

  override suspend fun submitPhoneNumber(accountId: Long, phoneNumber: String): Result<Unit> {
    val transport = transports[accountId]
      ?: return Result.failure(IllegalStateException("Start connection before submitting phone number."))
    updateSession(accountId) { it.copy(isBusy = true, activeError = null) }
    return transport.setPhoneNumber(phoneNumber).onFailure { err ->
      reportTransportFailure(accountId, err)
    }
  }

  override suspend fun submitAuthCode(accountId: Long, code: String): Result<Unit> {
    val transport = transports[accountId]
      ?: return Result.failure(IllegalStateException("Start connection before submitting code."))
    updateSession(accountId) { it.copy(isBusy = true, activeError = null) }
    return transport.checkCode(code).onFailure { err ->
      reportTransportFailure(accountId, err)
    }
  }

  override suspend fun resendAuthCode(accountId: Long): Result<Unit> {
    val transport = transports[accountId]
      ?: return Result.failure(IllegalStateException("Session is not active."))
    updateSession(accountId) { it.copy(isBusy = true, activeError = null) }
    return transport.resendCode().onFailure { err ->
      reportTransportFailure(accountId, err)
    }
  }

  override suspend fun submitTwoFactorPassword(accountId: Long, password: String): Result<Unit> {
    val transport = transports[accountId]
      ?: return Result.failure(IllegalStateException("Session is not active."))
    updateSession(accountId) { it.copy(isBusy = true, activeError = null) }
    return transport.checkPassword(password).onFailure { err ->
      reportTransportFailure(accountId, err)
    }
  }

  override suspend fun submitEmailAddress(accountId: Long, email: String): Result<Unit> {
    val cleanEmail = email.trim()
    if (!EMAIL_ADDRESS_REGEX.matches(cleanEmail)) {
      val info = AuthErrorInfo(AuthFailureKind.INVALID_EMAIL, "Enter a valid email address.")
      updateSession(accountId) { TelegramSessionReducer.reduce(it, TelegramSessionEvent.Error(info)) }
      return Result.failure(IllegalArgumentException(info.message))
    }
    val transport = transports[accountId]
      ?: return Result.failure(IllegalStateException("Start connection before submitting an email address."))
    updateSession(accountId) { it.copy(isBusy = true, activeError = null) }
    return transport.setAuthenticationEmailAddress(cleanEmail).onFailure { err ->
      reportTransportFailure(accountId, err)
    }
  }

  override suspend fun submitEmailCode(accountId: Long, code: String): Result<Unit> {
    val cleanCode = code.trim()
    if (cleanCode.length < 4) {
      val info = AuthErrorInfo(AuthFailureKind.INVALID_CODE, "Enter the verification code sent to your email.")
      updateSession(accountId) { TelegramSessionReducer.reduce(it, TelegramSessionEvent.Error(info)) }
      return Result.failure(IllegalArgumentException(info.message))
    }
    val transport = transports[accountId]
      ?: return Result.failure(IllegalStateException("Start connection before verifying the email code."))
    updateSession(accountId) { it.copy(isBusy = true, activeError = null) }
    return transport.checkEmailCode(cleanCode).onFailure { err ->
      reportTransportFailure(accountId, err)
    }
  }

  override suspend fun resendEmailCode(accountId: Long): Result<Unit> {
    val transport = transports[accountId]
      ?: return Result.failure(IllegalStateException("Session is not active."))
    updateSession(accountId) { it.copy(isBusy = true, activeError = null) }
    return transport.resendEmailCode().onFailure { err ->
      reportTransportFailure(accountId, err)
    }
  }

  override suspend fun resetEmailAddress(accountId: Long): Result<Unit> {
    val transport = transports[accountId]
      ?: return Result.failure(IllegalStateException("Session is not active."))
    updateSession(accountId) { it.copy(isBusy = true, activeError = null) }
    return transport.resetEmailAddress().onFailure { err ->
      reportTransportFailure(accountId, err)
    }
  }

  override suspend fun requestQrAuthentication(accountId: Long): Result<Unit> {
    val transport = transports[accountId]
      ?: return Result.failure(IllegalStateException("Start connection before requesting QR login."))
    updateSession(accountId) { it.copy(isBusy = true, activeError = null) }
    return transport.requestQrCode().onFailure { err ->
      reportTransportFailure(accountId, err)
    }
  }

  override suspend fun cancelQrAuthentication(accountId: Long): Result<Unit> = withContext(Dispatchers.IO) {
    // Closing and resetting returns cleanly without leaving orphaned QR state.
    transports.remove(accountId)?.close()
    updateSession(accountId) {
      it.copy(
        connectionState = TelegramConnectionState.DISCONNECTED,
        authStep = TelegramAuthStep.Idle,
        activeError = null,
        isBusy = false
      )
    }
    Result.success(Unit)
  }

  override suspend fun reconnect(accountId: Long): Result<Unit> = withContext(Dispatchers.IO) {
    val existing = transports[accountId]
    if (existing != null) {
      updateSession(accountId) {
        TelegramSessionReducer.reduce(it, TelegramSessionEvent.ConnectionChanged(TelegramConnectionState.RECONNECTING))
      }
      return@withContext existing.reconnectNetwork().onFailure { err ->
        reportTransportFailure(accountId, err)
      }
    }

    val account = accountRepository.getAccountById(accountId)
      ?: return@withContext Result.failure(IllegalArgumentException("Account not found."))
    val profileId = account.credentialProfileId
      ?: return@withContext Result.failure(IllegalStateException("Link an API credential profile first."))
    val profile = accountRepository.apiProfiles.first().firstOrNull { it.id == profileId }
      ?: return@withContext Result.failure(IllegalStateException("Linked API credential profile not found."))
    val apiHash = secretCipher.decrypt(profile.apiHashEncrypted).getOrElse {
      return@withContext Result.failure(IllegalStateException("Unable to decrypt API Hash from Keystore."))
    }
    startSession(account.id, profile.apiId, apiHash, account.sessionDirName, account.useTestDc)
  }

  override suspend fun logout(accountId: Long): Result<Unit> = withContext(Dispatchers.IO) {
    val account = accountRepository.getAccountById(accountId)
    val transport = transports[accountId]
    updateSession(accountId) { TelegramSessionReducer.reduce(it, TelegramSessionEvent.LoggingOut) }
    if (transport != null) {
      runCatching { transport.logOut() }
      runCatching { transport.close() }
      transports.remove(accountId)
    }
    // Remove only THIS account's isolated session directory — never touch sibling accounts.
    if (account != null) {
      val safeDir = sanitizeDirName(account.sessionDirName)
      runCatching {
        File(sessionRootDir, safeDir).deleteRecursively()
      }
      runCatching {
        tdlibFilesDirCleanup?.invoke(safeDir)
      }
      accountRepository.clearAuthorizedSession(accountId)
    }
    updateSession(accountId) {
      it.copy(
        connectionState = TelegramConnectionState.DISCONNECTED,
        authStep = TelegramAuthStep.Idle,
        activeError = null,
        isBusy = false
      )
    }
    logger?.info(LogTag.ENGINE, "Logged out and wiped isolated session for account #$accountId.")
    Result.success(Unit)
  }

  override suspend fun restoreAuthorizedSessions() = withContext(Dispatchers.IO) {
    val allAccounts = accountRepository.accounts.first()
    val profilesById = accountRepository.apiProfiles.first().associateBy { it.id }

    allAccounts
      .filter { it.authState == AccountAuthState.AUTHORIZED && !it.dbKeyEncrypted.isNullOrBlank() }
      .forEach { account ->
        val profile = account.credentialProfileId?.let { profilesById[it] } ?: return@forEach
        val apiHash = secretCipher.decrypt(profile.apiHashEncrypted).getOrNull() ?: return@forEach
        if (!transports.containsKey(account.id)) {
          startSession(account.id, profile.apiId, apiHash, account.sessionDirName, account.useTestDc)
        }
      }
  }

  override suspend fun shutdown() {
    val active = transports.values.toList()
    transports.clear()
    pendingParams.clear()
    active.forEach { runCatching { it.close() } }
  }

  override suspend fun resolveMessageLink(accountId: Long, link: String): Result<ResolvedTelegramFile> {
    val transport = transports[accountId]
      ?: return Result.failure(IllegalStateException("Sign in and connect this Telegram account first."))
    return transport.resolveMessageLink(accountId, link)
  }

  override suspend fun listSavedMedia(
    accountId: Long,
    fromMessageId: Long,
    limit: Int
  ): Result<List<SavedMediaItem>> {
    val transport = transports[accountId]
      ?: return Result.failure(IllegalStateException("Sign in and connect this Telegram account first."))
    return transport.listSavedMedia(accountId, fromMessageId, limit)
  }

  override suspend fun resolveRemoteFile(accountId: Long, remoteFileId: String): Result<Int> {
    val transport = transports[accountId]
      ?: return Result.failure(IllegalStateException("Telegram account #$accountId is not connected."))
    return transport.resolveRemoteFile(remoteFileId)
  }

  override suspend fun acquireFileDownloadLease(
    accountId: Long,
    fileId: Int,
    ownerId: String,
    priority: Int,
    initialStreamOffset: Long
  ): Result<Unit> {
    val transport = transports[accountId]
      ?: return Result.failure(IllegalStateException("Telegram account #$accountId is disconnected."))
    return transport.acquireFileDownloadLease(fileId, ownerId, priority, initialStreamOffset)
  }

  override suspend fun downloadRange(
    accountId: Long,
    fileId: Int,
    priority: Int,
    offset: Long,
    limit: Long
  ): Result<Unit> {
    val transport = transports[accountId]
      ?: return Result.failure(IllegalStateException("Telegram account #$accountId is disconnected."))
    return transport.downloadRange(fileId, priority, offset, limit)
  }

  override suspend fun downloadRange(
    accountId: Long,
    fileId: Int,
    priority: Int,
    offset: Long,
    limit: Long,
    ownerId: String
  ): Result<Unit> {
    val transport = transports[accountId]
      ?: return Result.failure(IllegalStateException("Telegram account #$accountId is disconnected."))
    return transport.downloadRange(fileId, priority, offset, limit, ownerId)
  }

  override suspend fun getFileSnapshot(accountId: Long, fileId: Int): Result<TdFileSnapshot> {
    val transport = transports[accountId]
      ?: return Result.failure(IllegalStateException("Telegram account #$accountId is disconnected."))
    return transport.getFileSnapshot(fileId)
  }

  override suspend fun downloadChunk(
    accountId: Long,
    fileId: Int,
    priority: Int,
    offset: Long,
    limit: Long,
    ownerId: String
  ): Result<TdFileSnapshot> {
    val transport = transports[accountId]
      ?: return Result.failure(IllegalStateException("Telegram account #$accountId is disconnected."))
    return transport.downloadChunk(fileId, priority, offset, limit, ownerId)
  }

  override suspend fun readRangePart(
    accountId: Long,
    fileId: Int,
    offset: Long,
    count: Int
  ): Result<ByteArray> {
    val transport = transports[accountId]
      ?: return Result.failure(IllegalStateException("Telegram account #$accountId is disconnected."))
    return transport.readRangePart(fileId, offset, count)
  }

  override suspend fun cancelFileDownload(accountId: Long, fileId: Int): Result<Unit> {
    val transport = transports[accountId] ?: return Result.success(Unit)
    return transport.cancelFileDownload(fileId)
  }

  override suspend fun deleteCachedFile(accountId: Long, fileId: Int): Result<Unit> {
    val transport = transports[accountId] ?: return Result.success(Unit)
    return transport.deleteCachedFile(fileId)
  }

  override suspend fun releaseFileDownloadLease(
    accountId: Long,
    fileId: Int,
    ownerId: String,
    deleteCachedIfIdle: Boolean
  ): Result<Unit> {
    val transport = transports[accountId] ?: return Result.success(Unit)
    return transport.releaseFileDownloadLease(fileId, ownerId, deleteCachedIfIdle)
  }

  fun hasAnyTransport(): Boolean = transports.isNotEmpty()

  fun hasActiveNetworkCapableTransport(): Boolean {
    if (transports.isEmpty()) return false
    val snapshots = _sessions.value
    return transports.keys.any { accountId ->
      val snap = snapshots[accountId]
      snap != null &&
        snap.connectionState != TelegramConnectionState.INITIALIZING &&
        snap.connectionState != TelegramConnectionState.DISCONNECTED &&
        snap.connectionState != TelegramConnectionState.FAILED
    }
  }

  /**
   * Executes a real TDLib `TestNetwork` round-trip over the active network route (which goes
   * through ConduitVpnService TUN when TDLib proxies are disabled). Never trusts transport existence alone.
   */
  suspend fun verifyActiveTelegramConnectivity(timeoutMs: Int = 4500): Result<Long> {
    val snapshots = _sessions.value
    val preferredEntry = transports.entries.firstOrNull { (id, _) ->
      snapshots[id]?.connectionState == TelegramConnectionState.CONNECTED
    } ?: transports.entries.firstOrNull { (id, _) ->
      val state = snapshots[id]?.connectionState
      state != null && state != TelegramConnectionState.INITIALIZING && state != TelegramConnectionState.DISCONNECTED
    } ?: return Result.failure(IllegalStateException("No initialized TDLib transport available."))

    val res = kotlinx.coroutines.withTimeoutOrNull(timeoutMs.toLong().coerceAtLeast(500L)) {
      preferredEntry.value.testNetwork()
    }
    return res ?: Result.failure(java.net.SocketTimeoutException("TDLib TestNetwork timed out after ${timeoutMs} ms"))
  }

  suspend fun testTelegramProxy(
    protocol: com.example.domain.model.ProxyProtocol,
    host: String,
    port: Int,
    username: String,
    secretOrPassword: String,
    timeoutMs: Int
  ): Result<Long> {
    val transport = transports.values.firstOrNull()
      ?: return Result.failure(IllegalStateException("No active TDLib session available for Telegram proxy check."))
    return transport.testTelegramProxy(protocol, host, port, username, secretOrPassword, timeoutMs)
  }

  suspend fun applyTelegramProxyManually(
    existingTdlibId: Int?,
    protocol: com.example.domain.model.ProxyProtocol,
    host: String,
    port: Int,
    username: String,
    secretOrPassword: String,
    comment: String
  ): Result<Int> {
    val activeTransports = transports.values.toList()
    if (activeTransports.isEmpty()) {
      return Result.failure(IllegalStateException("Connect a Telegram account before enabling a Telegram proxy."))
    }
    var lastId = existingTdlibId ?: 0
    var lastFailure: Throwable? = null
    activeTransports.forEach { transport ->
      transport.addOrUpdateProxy(existingTdlibId, protocol, host, port, username, secretOrPassword, true, comment)
        .onSuccess { lastId = it }
        .onFailure { lastFailure = it }
    }
    return if (lastId > 0) Result.success(lastId)
    else Result.failure(lastFailure ?: IllegalStateException("Failed to apply Telegram proxy."))
  }

  suspend fun disableTelegramProxyManually(): Result<Unit> {
    val activeTransports = transports.values.toList()
    activeTransports.forEach { runCatching { it.disableProxy() } }
    return Result.success(Unit)
  }

  suspend fun removeTelegramProxyManually(tdlibProxyId: Int): Result<Unit> {
    if (tdlibProxyId <= 0) return Result.success(Unit)
    val activeTransports = transports.values.toList()
    activeTransports.forEach { runCatching { it.removeProxy(tdlibProxyId) } }
    return Result.success(Unit)
  }

  private fun reportTransportFailure(accountId: Long, error: Throwable) {
    val parsed = if (error is TdlibRealTransport.TdApiException) {
      parseTdlibError(error.code, error.rawMessage)
    } else {
      parseTdlibError(-1, error.message)
    }
    updateSession(accountId) { TelegramSessionReducer.reduce(it, TelegramSessionEvent.Error(parsed)) }
    // Never log raw error messages that may contain codes, passwords, or tokens.
    logger?.warn(LogTag.ENGINE, "Account #$accountId auth/connection event: ${parsed.kind.label}")
  }

  private fun updateSession(
    accountId: Long,
    transform: (TelegramAccountSessionSnapshot) -> TelegramAccountSessionSnapshot
  ): TelegramAccountSessionSnapshot {
    var updated = TelegramAccountSessionSnapshot(accountId = accountId)
    _sessions.update { map ->
      val current = map[accountId] ?: TelegramAccountSessionSnapshot(accountId = accountId)
      updated = transform(current)
      map + (accountId to updated)
    }
    return updated
  }

  private fun sanitizeDirName(raw: String): String =
    raw.replace(Regex("[^a-zA-Z0-9_-]"), "_").ifBlank { "session_default" }

  companion object {
    private val EMAIL_ADDRESS_REGEX = Regex("^[^\\s@]+@[^\\s@]+\\.[^\\s@]+$")
  }
}
