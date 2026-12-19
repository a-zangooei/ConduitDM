package com.example.engine

import android.os.Build
import com.example.BuildConfig
import com.example.domain.model.CodeDeliveryChannel
import com.example.domain.model.TelegramConnectionState
import com.example.domain.model.TelegramUserProfile
import com.example.domain.util.Formatters
import kotlinx.coroutines.suspendCancellableCoroutine
import org.drinkless.tdlib.Client
import org.drinkless.tdlib.TdApi
import java.util.Locale
import kotlin.coroutines.resume

/**
 * Direct JNI bridge to prebuilt TDLib (io.github.tdlib-android:core:0.1.6).
 * Suppresses internal verbose logging and never logs tokens, codes, hashes, or passwords.
 */
class TdlibRealTransport(
  private val onEvent: (TelegramSessionEvent) -> Unit
) : TelegramSessionTransport {

  @Volatile
  private var client: Client? = null

  override suspend fun start() {
    if (client != null) return
    onEvent(TelegramSessionEvent.ConnectionChanged(TelegramConnectionState.INITIALIZING))
    // Disable TDLib's internal file/logcat dumping to prevent sensitive payload leakage.
    runCatching {
      Client.execute(TdApi.SetLogVerbosityLevel(0))
    }
    client = Client.create(
      { obj -> handleUpdate(obj) },
      { throwable ->
        onEvent(
          TelegramSessionEvent.Error(
            parseTdlibError(-1, "TDLib update error (${throwable.javaClass.simpleName})")
          )
        )
      },
      { _ -> /* Intentionally suppressed to prevent credential leakage */ }
    )
  }

  private fun handleUpdate(obj: TdApi.Object) {
    when (obj) {
      is TdApi.UpdateConnectionState -> {
        val mapped = when (obj.state) {
          is TdApi.ConnectionStateWaitingForNetwork -> TelegramConnectionState.DISCONNECTED
          is TdApi.ConnectionStateConnecting -> TelegramConnectionState.CONNECTING
          is TdApi.ConnectionStateConnectingToProxy -> TelegramConnectionState.CONNECTING
          is TdApi.ConnectionStateUpdating -> TelegramConnectionState.RECONNECTING
          is TdApi.ConnectionStateReady -> TelegramConnectionState.CONNECTED
          else -> TelegramConnectionState.CONNECTING
        }
        onEvent(TelegramSessionEvent.ConnectionChanged(mapped))
      }
      is TdApi.UpdateAuthorizationState -> handleAuthState(obj.authorizationState)
    }
  }

  private fun handleAuthState(state: TdApi.AuthorizationState) {
    when (state) {
      is TdApi.AuthorizationStateWaitTdlibParameters -> {
        onEvent(TelegramSessionEvent.WaitTdlibParameters)
      }
      is TdApi.AuthorizationStateWaitPhoneNumber -> {
        onEvent(TelegramSessionEvent.WaitPhoneNumber)
      }
      is TdApi.AuthorizationStateWaitCode -> {
        val info = state.codeInfo
        val channel = mapCodeType(info.type)
        val nextChannel = info.nextType?.let { mapCodeType(it) }
        val length = extractCodeLength(info.type)
        onEvent(
          TelegramSessionEvent.WaitCode(
            maskedPhone = Formatters.maskPhone(info.phoneNumber),
            deliveryChannel = channel,
            nextDeliveryChannel = nextChannel,
            codeLength = length,
            resendTimeoutSeconds = info.timeout
          )
        )
      }
      is TdApi.AuthorizationStateWaitOtherDeviceConfirmation -> {
        // Telegram QR tokens typically rotate quickly (~30s).
        onEvent(
          TelegramSessionEvent.WaitQrCode(
            link = state.link,
            expiresAtMillis = System.currentTimeMillis() + 30_000L
          )
        )
      }
      is TdApi.AuthorizationStateWaitPassword -> {
        onEvent(
          TelegramSessionEvent.WaitPassword(
            hint = state.passwordHint.orEmpty(),
            hasRecoveryEmail = state.hasRecoveryEmailAddress,
            recoveryEmailPattern = state.recoveryEmailAddressPattern.orEmpty()
          )
        )
      }
      is TdApi.AuthorizationStateWaitEmailAddress -> {
        onEvent(TelegramSessionEvent.WaitEmail("Telegram requested email verification for this account."))
      }
      is TdApi.AuthorizationStateWaitEmailCode -> {
        onEvent(TelegramSessionEvent.WaitEmail("Telegram sent a verification code to your email address."))
      }
      is TdApi.AuthorizationStateReady -> {
        // Profile fetch is triggered by TdlibEngineManager on IO after Ready.
        onEvent(TelegramSessionEvent.ConnectionChanged(TelegramConnectionState.CONNECTED))
        onEvent(
          TelegramSessionEvent.Authorized(
            TelegramUserProfile(userId = 0L, displayName = "Telegram Account")
          )
        )
      }
      is TdApi.AuthorizationStateLoggingOut -> {
        onEvent(TelegramSessionEvent.LoggingOut)
      }
      is TdApi.AuthorizationStateClosed -> {
        client = null
        onEvent(TelegramSessionEvent.Closed)
      }
      else -> Unit
    }
  }

  private fun mapCodeType(type: TdApi.AuthenticationCodeType?): CodeDeliveryChannel = when (type) {
    is TdApi.AuthenticationCodeTypeTelegramMessage -> CodeDeliveryChannel.TELEGRAM_APP
    is TdApi.AuthenticationCodeTypeSms -> CodeDeliveryChannel.SMS
    is TdApi.AuthenticationCodeTypeCall -> CodeDeliveryChannel.CALL
    is TdApi.AuthenticationCodeTypeFlashCall -> CodeDeliveryChannel.FLASH_CALL
    is TdApi.AuthenticationCodeTypeMissedCall -> CodeDeliveryChannel.MISSED_CALL
    is TdApi.AuthenticationCodeTypeFragment -> CodeDeliveryChannel.FRAGMENT
    is TdApi.AuthenticationCodeTypeFirebaseAndroid -> CodeDeliveryChannel.FIREBASE_SMS
    else -> CodeDeliveryChannel.UNKNOWN
  }

  private fun extractCodeLength(type: TdApi.AuthenticationCodeType?): Int = when (type) {
    is TdApi.AuthenticationCodeTypeTelegramMessage -> type.length
    is TdApi.AuthenticationCodeTypeSms -> type.length
    is TdApi.AuthenticationCodeTypeCall -> type.length
    is TdApi.AuthenticationCodeTypeMissedCall -> type.length
    is TdApi.AuthenticationCodeTypeFragment -> type.length
    else -> 5
  }

  override suspend fun setParameters(
    apiId: Int,
    apiHash: String,
    dbDir: String,
    filesDir: String,
    dbEncryptionKey: ByteArray,
    useTestDc: Boolean
  ): Result<Unit> {
    val request = TdApi.SetTdlibParameters().apply {
      this.useTestDc = useTestDc
      this.databaseDirectory = dbDir
      this.filesDirectory = filesDir
      this.databaseEncryptionKey = dbEncryptionKey
      this.useFileDatabase = true
      this.useChatInfoDatabase = false
      this.useMessageDatabase = false
      this.useSecretChats = false
      this.apiId = apiId
      this.apiHash = apiHash
      this.systemLanguageCode = Locale.getDefault().language.ifBlank { "en" }
      this.deviceModel = "${Build.MANUFACTURER} ${Build.MODEL}".trim().ifBlank { "Android" }
      this.systemVersion = Build.VERSION.RELEASE ?: "Android"
      this.applicationVersion = BuildConfig.VERSION_NAME
    }
    return sendUnit(request)
  }

  override suspend fun setPhoneNumber(phoneNumber: String): Result<Unit> {
    val settings = TdApi.PhoneNumberAuthenticationSettings().apply {
      allowFlashCall = false
      allowMissedCall = false
      isCurrentPhoneNumber = false
      allowSmsRetrieverApi = false
    }
    return sendUnit(TdApi.SetAuthenticationPhoneNumber(phoneNumber, settings))
  }

  override suspend fun checkCode(code: String): Result<Unit> =
    sendUnit(TdApi.CheckAuthenticationCode(code.trim()))

  override suspend fun resendCode(): Result<Unit> =
    sendUnit(TdApi.ResendAuthenticationCode(null))

  override suspend fun checkPassword(password: String): Result<Unit> =
    sendUnit(TdApi.CheckAuthenticationPassword(password))

  override suspend fun requestQrCode(): Result<Unit> =
    sendUnit(TdApi.RequestQrCodeAuthentication(LongArray(0)))

  override suspend fun fetchCurrentUser(): Result<TelegramUserProfile> {
    return sendObject(TdApi.GetMe()).mapCatching { obj ->
      val user = obj as? TdApi.User ?: error("Unexpected response from GetMe.")
      val fullName = listOfNotNull(
        user.firstName.takeIf { it.isNotBlank() },
        user.lastName.takeIf { it.isNotBlank() }
      ).joinToString(" ").ifBlank { "Telegram User" }
      val username = user.usernames?.activeUsernames?.firstOrNull()
      TelegramUserProfile(
        userId = user.id,
        displayName = fullName,
        username = username,
        maskedPhone = Formatters.maskPhone(user.phoneNumber)
      )
    }
  }

  override suspend fun reconnectNetwork(): Result<Unit> =
    sendUnit(TdApi.SetNetworkType(TdApi.NetworkTypeWiFi()))

  override suspend fun logOut(): Result<Unit> =
    sendUnit(TdApi.LogOut())

  override suspend fun close() {
    val current = client ?: return
    runCatching { sendUnit(TdApi.Close()) }
    if (client === current) {
      client = null
    }
  }

  private suspend fun sendUnit(function: TdApi.Function<*>): Result<Unit> =
    sendObject(function).map { }

  private suspend fun sendObject(function: TdApi.Function<*>): Result<TdApi.Object> {
    val activeClient = client
      ?: return Result.failure(IllegalStateException("Telegram session is not running."))
    return suspendCancellableCoroutine { cont ->
      activeClient.send(function) { response ->
        if (!cont.isActive) return@send
        if (response is TdApi.Error) {
          cont.resume(Result.failure(TdApiException(response.code, response.message)))
        } else {
          cont.resume(Result.success(response))
        }
      }
    }
  }

  class TdApiException(val code: Int, val rawMessage: String) : Exception(rawMessage)
}
