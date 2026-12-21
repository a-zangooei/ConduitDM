package com.example.engine

import com.example.domain.model.AccountAuthState
import com.example.domain.model.AuthErrorInfo
import com.example.domain.model.AuthFailureKind
import com.example.domain.model.CodeDeliveryChannel
import com.example.domain.model.TelegramAccountSessionSnapshot
import com.example.domain.model.TelegramAuthStep
import com.example.domain.model.TelegramConnectionState
import com.example.domain.model.TelegramUserProfile
import com.example.domain.util.TelegramErrorParser

/**
 * Transport-level events emitted by TDLib (or fake transport in deterministic tests).
 */
sealed interface TelegramSessionEvent {
  data class ConnectionChanged(val state: TelegramConnectionState) : TelegramSessionEvent
  data object WaitTdlibParameters : TelegramSessionEvent
  data object WaitPhoneNumber : TelegramSessionEvent
  data class WaitCode(
    val maskedPhone: String,
    val deliveryChannel: CodeDeliveryChannel,
    val nextDeliveryChannel: CodeDeliveryChannel?,
    val codeLength: Int,
    val resendTimeoutSeconds: Int
  ) : TelegramSessionEvent
  data class WaitQrCode(
    val link: String,
    val expiresAtMillis: Long
  ) : TelegramSessionEvent
  data class WaitPassword(
    val hint: String,
    val hasRecoveryEmail: Boolean,
    val recoveryEmailPattern: String
  ) : TelegramSessionEvent
  data class WaitEmailAddress(
    val allowAppleId: Boolean = false,
    val allowGoogleId: Boolean = false
  ) : TelegramSessionEvent
  data class WaitEmailCode(
    val emailPattern: String,
    val codeLength: Int = 6,
    val resetAvailableInSeconds: Int = 0,
    val canResetEmail: Boolean = false,
    val allowAppleId: Boolean = false,
    val allowGoogleId: Boolean = false
  ) : TelegramSessionEvent
  data class Authorized(val profile: TelegramUserProfile) : TelegramSessionEvent
  data object LoggingOut : TelegramSessionEvent
  data object Closed : TelegramSessionEvent
  data class Error(val error: AuthErrorInfo) : TelegramSessionEvent
}

/**
 * Pure reducer mapping transport events to observable account session snapshots.
 * Easy to unit test deterministically across every edge case.
 */
object TelegramSessionReducer {
  fun reduce(
    current: TelegramAccountSessionSnapshot,
    event: TelegramSessionEvent,
    nowMillis: Long = System.currentTimeMillis()
  ): TelegramAccountSessionSnapshot {
    return when (event) {
      is TelegramSessionEvent.ConnectionChanged -> current.copy(
        connectionState = event.state,
        lastUpdatedMillis = nowMillis
      )
      TelegramSessionEvent.WaitTdlibParameters -> current.copy(
        connectionState = TelegramConnectionState.INITIALIZING,
        authStep = TelegramAuthStep.Initializing,
        activeError = null,
        lastUpdatedMillis = nowMillis
      )
      TelegramSessionEvent.WaitPhoneNumber -> current.copy(
        connectionState = TelegramConnectionState.WAITING_FOR_AUTH,
        authStep = TelegramAuthStep.WaitPhoneNumber,
        isBusy = false,
        lastUpdatedMillis = nowMillis
      )
      is TelegramSessionEvent.WaitCode -> current.copy(
        connectionState = TelegramConnectionState.WAITING_FOR_AUTH,
        authStep = TelegramAuthStep.WaitCode(
          maskedPhone = event.maskedPhone,
          deliveryChannel = event.deliveryChannel,
          nextDeliveryChannel = event.nextDeliveryChannel,
          codeLength = event.codeLength,
          resendTimeoutSeconds = event.resendTimeoutSeconds
        ),
        activeError = null,
        isBusy = false,
        lastUpdatedMillis = nowMillis
      )
      is TelegramSessionEvent.WaitQrCode -> current.copy(
        connectionState = TelegramConnectionState.WAITING_FOR_AUTH,
        authStep = TelegramAuthStep.WaitQrCode(
          link = event.link,
          expiresAtMillis = event.expiresAtMillis
        ),
        activeError = null,
        isBusy = false,
        lastUpdatedMillis = nowMillis
      )
      is TelegramSessionEvent.WaitPassword -> current.copy(
        connectionState = TelegramConnectionState.WAITING_FOR_AUTH,
        authStep = TelegramAuthStep.WaitPassword(
          passwordHint = event.hint,
          hasRecoveryEmail = event.hasRecoveryEmail,
          recoveryEmailPattern = event.recoveryEmailPattern
        ),
        activeError = null,
        isBusy = false,
        lastUpdatedMillis = nowMillis
      )
      is TelegramSessionEvent.WaitEmailAddress -> current.copy(
        connectionState = TelegramConnectionState.WAITING_FOR_AUTH,
        authStep = TelegramAuthStep.WaitEmailAddress(
          allowAppleId = event.allowAppleId,
          allowGoogleId = event.allowGoogleId
        ),
        activeError = null,
        isBusy = false,
        lastUpdatedMillis = nowMillis
      )
      is TelegramSessionEvent.WaitEmailCode -> current.copy(
        connectionState = TelegramConnectionState.WAITING_FOR_AUTH,
        authStep = TelegramAuthStep.WaitEmailCode(
          emailPattern = event.emailPattern,
          codeLength = event.codeLength,
          resetAvailableInSeconds = event.resetAvailableInSeconds,
          canResetEmail = event.canResetEmail,
          allowAppleId = event.allowAppleId,
          allowGoogleId = event.allowGoogleId
        ),
        activeError = null,
        isBusy = false,
        lastUpdatedMillis = nowMillis
      )
      is TelegramSessionEvent.Authorized -> current.copy(
        connectionState = TelegramConnectionState.CONNECTED,
        authStep = TelegramAuthStep.Authorized(event.profile),
        activeError = null,
        rateLimitUntilMillis = null,
        isBusy = false,
        lastUpdatedMillis = nowMillis
      )
      TelegramSessionEvent.LoggingOut -> current.copy(
        connectionState = TelegramConnectionState.DISCONNECTED,
        authStep = TelegramAuthStep.LoggingOut,
        isBusy = true,
        lastUpdatedMillis = nowMillis
      )
      TelegramSessionEvent.Closed -> current.copy(
        connectionState = TelegramConnectionState.DISCONNECTED,
        authStep = TelegramAuthStep.Closed,
        isBusy = false,
        lastUpdatedMillis = nowMillis
      )
      is TelegramSessionEvent.Error -> {
        val rateLimitUntil = if (event.error.kind == AuthFailureKind.RATE_LIMITED) {
          nowMillis + ((event.error.retryAfterSeconds ?: 60) * 1000L)
        } else current.rateLimitUntilMillis

        val nextConnection = if (event.error.kind == AuthFailureKind.NETWORK) {
          TelegramConnectionState.FAILED
        } else {
          current.connectionState
        }

        val nextStep = if (current.authStep is TelegramAuthStep.Initializing &&
          (event.error.kind == AuthFailureKind.INVALID_API_CREDENTIALS || event.error.kind == AuthFailureKind.NETWORK)
        ) {
          TelegramAuthStep.Failed(event.error)
        } else {
          current.authStep
        }

        current.copy(
          connectionState = nextConnection,
          authStep = nextStep,
          activeError = event.error,
          rateLimitUntilMillis = rateLimitUntil,
          isBusy = false,
          lastUpdatedMillis = nowMillis
        )
      }
    }
  }

  fun toPersistedAuthState(step: TelegramAuthStep): AccountAuthState = when (step) {
    TelegramAuthStep.Idle, TelegramAuthStep.Initializing -> AccountAuthState.IDLE
    TelegramAuthStep.WaitPhoneNumber -> AccountAuthState.IDLE
    is TelegramAuthStep.WaitCode -> AccountAuthState.CODE_REQUIRED
    is TelegramAuthStep.WaitQrCode -> AccountAuthState.QR_WAITING
    is TelegramAuthStep.WaitPassword -> AccountAuthState.PASSWORD_REQUIRED
    is TelegramAuthStep.WaitEmailAddress,
    is TelegramAuthStep.WaitEmailCode -> AccountAuthState.CODE_REQUIRED
    is TelegramAuthStep.Authorized -> AccountAuthState.AUTHORIZED
    TelegramAuthStep.LoggingOut, TelegramAuthStep.Closed -> AccountAuthState.LOGGED_OUT
    is TelegramAuthStep.Failed -> AccountAuthState.ERROR
  }
}

/**
 * Low-level per-account transport contract implemented by TdlibRealTransport in production
 * and by fake transports in JVM/Robolectric tests.
 */
interface TelegramSessionTransport {
  suspend fun start()
  suspend fun setParameters(
    apiId: Int,
    apiHash: String,
    dbDir: String,
    filesDir: String,
    dbEncryptionKey: ByteArray,
    useTestDc: Boolean
  ): Result<Unit>
  suspend fun setPhoneNumber(phoneNumber: String): Result<Unit>
  suspend fun checkCode(code: String): Result<Unit>
  suspend fun resendCode(): Result<Unit>
  suspend fun checkPassword(password: String): Result<Unit>
  suspend fun setAuthenticationEmailAddress(email: String): Result<Unit> =
    Result.failure(UnsupportedOperationException("Email address authentication is not supported by this transport."))
  suspend fun checkEmailCode(code: String): Result<Unit> =
    Result.failure(UnsupportedOperationException("Email code verification is not supported by this transport."))
  suspend fun resendEmailCode(): Result<Unit> = resendCode()
  suspend fun resetEmailAddress(): Result<Unit> =
    Result.failure(UnsupportedOperationException("Resetting authentication email is not supported by this transport."))
  suspend fun requestQrCode(): Result<Unit>
  suspend fun fetchCurrentUser(): Result<TelegramUserProfile>
  suspend fun reconnectNetwork(): Result<Unit>
  suspend fun logOut(): Result<Unit>
  suspend fun close()

  // File transfer hooks (default unsupported so auth-only test fakes stay minimal)
  suspend fun resolveMessageLink(accountId: Long, link: String): Result<com.example.domain.model.ResolvedTelegramFile> =
    Result.failure(UnsupportedOperationException("Link resolution not supported by this transport."))

  suspend fun listSavedMedia(
    accountId: Long,
    fromMessageId: Long,
    limit: Int
  ): Result<List<com.example.domain.model.SavedMediaItem>> =
    Result.failure(UnsupportedOperationException("Saved Messages browsing not supported by this transport."))

  suspend fun resolveRemoteFile(remoteFileId: String): Result<Int> =
    Result.failure(UnsupportedOperationException("Remote file lookup not supported by this transport."))

  suspend fun acquireFileDownloadLease(
    fileId: Int,
    ownerId: String,
    priority: Int,
    initialStreamOffset: Long = 0L
  ): Result<Unit> = Result.success(Unit)

  suspend fun downloadRange(fileId: Int, priority: Int, offset: Long, limit: Long): Result<Unit> =
    Result.failure(UnsupportedOperationException("Range download not supported by this transport."))

  suspend fun downloadRange(
    fileId: Int,
    priority: Int,
    offset: Long,
    limit: Long,
    ownerId: String
  ): Result<Unit> = downloadRange(fileId, priority, offset, limit)

  suspend fun getFileSnapshot(fileId: Int): Result<TdFileSnapshot> =
    Result.failure(UnsupportedOperationException("File snapshot query not supported by this transport."))

  suspend fun downloadChunk(
    fileId: Int,
    priority: Int,
    offset: Long,
    limit: Long,
    ownerId: String
  ): Result<TdFileSnapshot> =
    downloadRange(fileId, priority, offset, limit, ownerId).map {
      getFileSnapshot(fileId).getOrElse {
        TdFileSnapshot(
          fileId = fileId,
          totalSize = 0L,
          isDownloadingCompleted = true,
          downloadOffset = offset,
          downloadedPrefixSize = limit,
          downloadedSize = limit
        )
      }
    }

  suspend fun readRangePart(fileId: Int, offset: Long, count: Int): Result<ByteArray> =
    Result.failure(UnsupportedOperationException("Range read not supported by this transport."))

  suspend fun cancelFileDownload(fileId: Int): Result<Unit> = Result.success(Unit)
  suspend fun deleteCachedFile(fileId: Int): Result<Unit> = Result.success(Unit)

  suspend fun releaseFileDownloadLease(
    fileId: Int,
    ownerId: String,
    deleteCachedIfIdle: Boolean = false
  ): Result<Unit> = if (deleteCachedIfIdle) deleteCachedFile(fileId) else cancelFileDownload(fileId)

  // Telegram proxy adapter hooks (MTProto, SOCKS5, HTTP, HTTPS)
  suspend fun testTelegramProxy(
    protocol: com.example.domain.model.ProxyProtocol,
    host: String,
    port: Int,
    username: String,
    secretOrPassword: String,
    timeoutMs: Int
  ): Result<Long> =
    Result.failure(UnsupportedOperationException("Telegram proxy testing not supported by this transport."))

  suspend fun addOrUpdateProxy(
    existingProxyId: Int?,
    protocol: com.example.domain.model.ProxyProtocol,
    host: String,
    port: Int,
    username: String,
    secretOrPassword: String,
    enable: Boolean,
    comment: String
  ): Result<Int> =
    Result.failure(UnsupportedOperationException("Proxy management not supported by this transport."))

  suspend fun enableProxy(proxyId: Int): Result<Unit> =
    Result.failure(UnsupportedOperationException("Proxy enable not supported by this transport."))

  suspend fun disableProxy(): Result<Unit> = Result.success(Unit)

  suspend fun removeProxy(proxyId: Int): Result<Unit> = Result.success(Unit)

  suspend fun testNetwork(): Result<Long> =
    Result.failure(UnsupportedOperationException("TDLib TestNetwork not supported by this transport."))
}

internal fun parseTdlibError(code: Int, message: String?): AuthErrorInfo =
  TelegramErrorParser.parse(code, message)
