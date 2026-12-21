package com.example.engine

import android.os.Build
import com.example.BuildConfig
import com.example.domain.model.CodeDeliveryChannel
import com.example.domain.model.ResolvedTelegramFile
import com.example.domain.model.SavedMediaItem
import com.example.domain.model.TelegramConnectionState
import com.example.domain.model.TelegramUserProfile
import com.example.domain.util.ChunkPlanner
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

  @Volatile
  private var fileCoordinator: TdlibFileDownloadCoordinator = createFileCoordinator()

  private fun createFileCoordinator(): TdlibFileDownloadCoordinator =
    TdlibFileDownloadCoordinator(
      client = object : TdlibFileClient {
        override suspend fun downloadFile(
          fileId: Int,
          priority: Int,
          offset: Long,
          limit: Long,
          synchronous: Boolean
        ): Result<TdFileSnapshot> =
          sendObject(
            TdApi.DownloadFile(
              fileId,
              priority.coerceIn(1, 32),
              offset.coerceAtLeast(0L),
              limit.coerceAtLeast(0L),
              synchronous
            )
          ).mapCatching { obj ->
            val file = obj as? TdApi.File ?: error("Unexpected response from DownloadFile.")
            file.toSnapshot()
          }

        override suspend fun cancelDownloadFile(fileId: Int, onlyIfPending: Boolean): Result<Unit> =
          sendUnit(TdApi.CancelDownloadFile(fileId, onlyIfPending))

        override suspend fun getFile(fileId: Int): Result<TdFileSnapshot> =
          sendObject(TdApi.GetFile(fileId)).mapCatching { obj ->
            val file = obj as? TdApi.File ?: error("Unexpected response from GetFile.")
            file.toSnapshot()
          }

        override suspend fun readFilePart(fileId: Int, offset: Long, count: Int): Result<ByteArray> =
          sendObject(
            TdApi.ReadFilePart(
              fileId,
              offset.coerceAtLeast(0L),
              count.coerceAtLeast(1).toLong()
            )
          ).mapCatching { obj ->
            val part = obj as? TdApi.Data ?: error("Unexpected response from ReadFilePart.")
            part.data
          }

        override suspend fun deleteFile(fileId: Int): Result<Unit> =
          sendUnit(TdApi.DeleteFile(fileId))
      }
    )

  override suspend fun start() {
    if (client != null) return
    fileCoordinator = createFileCoordinator()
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
      is TdApi.UpdateFile -> {
        fileCoordinator.onFileUpdate(obj.file.toSnapshot())
      }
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
        onEvent(
          TelegramSessionEvent.WaitEmailAddress(
            allowAppleId = state.allowAppleId,
            allowGoogleId = state.allowGoogleId
          )
        )
      }
      is TdApi.AuthorizationStateWaitEmailCode -> {
        val codeInfo = state.codeInfo
        val (canReset, resetInSec) = when (val reset = state.emailAddressResetState) {
          is TdApi.EmailAddressResetStateAvailable -> true to reset.waitPeriod.coerceAtLeast(0)
          is TdApi.EmailAddressResetStatePending -> false to reset.resetIn.coerceAtLeast(0)
          else -> false to 0
        }
        onEvent(
          TelegramSessionEvent.WaitEmailCode(
            emailPattern = codeInfo?.emailAddressPattern.orEmpty(),
            codeLength = (codeInfo?.length ?: 6).coerceIn(4, 12),
            resetAvailableInSeconds = resetInSec,
            canResetEmail = canReset,
            allowAppleId = state.allowAppleId,
            allowGoogleId = state.allowGoogleId
          )
        )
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

  override suspend fun setAuthenticationEmailAddress(email: String): Result<Unit> =
    sendUnit(TdApi.SetAuthenticationEmailAddress(email.trim()))

  override suspend fun checkEmailCode(code: String): Result<Unit> =
    sendUnit(
      TdApi.CheckAuthenticationEmailCode(
        TdApi.EmailAddressAuthenticationCode(code.trim())
      )
    )

  override suspend fun resendEmailCode(): Result<Unit> =
    sendUnit(TdApi.ResendAuthenticationCode(null))

  override suspend fun resetEmailAddress(): Result<Unit> =
    sendUnit(TdApi.ResetAuthenticationEmailAddress())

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
    runCatching { fileCoordinator.shutdown() }
    runCatching { sendUnit(TdApi.Close()) }
    if (client === current) {
      client = null
    }
  }

  override suspend fun resolveMessageLink(accountId: Long, link: String): Result<ResolvedTelegramFile> {
    val cleanLink = link.trim()
    if (cleanLink.isEmpty()) {
      return Result.failure(IllegalArgumentException("Enter a Telegram message link (t.me/...)"))
    }
    return sendObject(TdApi.GetMessageLinkInfo(cleanLink)).mapCatching { obj ->
      val info = obj as? TdApi.MessageLinkInfo ?: error("Invalid message link response from Telegram.")
      val message = info.message
        ?: error("No accessible message found at that link. Ensure this account can view the chat.")
      extractMediaFromMessage(accountId, message, cleanLink)
        ?: error("That message does not contain a downloadable file or media attachment.")
    }
  }

  override suspend fun listSavedMedia(
    accountId: Long,
    fromMessageId: Long,
    limit: Int
  ): Result<List<SavedMediaItem>> {
    return runCatching {
      val meObj = sendObject(TdApi.GetMe()).getOrThrow()
      val me = meObj as? TdApi.User ?: error("Unable to read current Telegram account.")
      val chatObj = sendObject(TdApi.CreatePrivateChat(me.id, false)).getOrThrow()
      val savedChat = chatObj as? TdApi.Chat ?: error("Unable to open Saved Messages chat.")
      val historyObj = sendObject(
        TdApi.GetChatHistory(savedChat.id, fromMessageId, 0, limit.coerceIn(1, 50), false)
      ).getOrThrow()
      val messages = (historyObj as? TdApi.Messages)?.messages.orEmpty()
      messages.mapNotNull { msg ->
        val resolved = extractMediaFromMessage(
          accountId = accountId,
          message = msg,
          sourceRef = "saved://chat/${msg.chatId}/msg/${msg.id}"
        ) ?: return@mapNotNull null
        val caption = extractCaption(msg.content)
        SavedMediaItem(
          chatId = msg.chatId,
          messageId = msg.id,
          dateEpochSeconds = msg.date,
          caption = caption,
          resolvedFile = resolved
        )
      }
    }
  }

  override suspend fun resolveRemoteFile(remoteFileId: String): Result<Int> {
    if (remoteFileId.isBlank()) {
      return Result.failure(IllegalArgumentException("Missing durable remoteFileId."))
    }
    return sendObject(TdApi.GetRemoteFile(remoteFileId, null)).mapCatching { obj ->
      val file = obj as? TdApi.File ?: error("Unexpected response from GetRemoteFile.")
      file.id
    }
  }

  override suspend fun acquireFileDownloadLease(
    fileId: Int,
    ownerId: String,
    priority: Int,
    initialStreamOffset: Long
  ): Result<Unit> =
    fileCoordinator.acquireLease(fileId, ownerId, priority, initialStreamOffset)

  override suspend fun downloadRange(fileId: Int, priority: Int, offset: Long, limit: Long): Result<Unit> =
    fileCoordinator.awaitRange(fileId, priority, offset, limit)

  override suspend fun downloadRange(
    fileId: Int,
    priority: Int,
    offset: Long,
    limit: Long,
    ownerId: String
  ): Result<Unit> =
    fileCoordinator.awaitRange(fileId, priority, offset, limit, ownerId)

  override suspend fun getFileSnapshot(fileId: Int): Result<TdFileSnapshot> =
    fileCoordinator.getFileSnapshot(fileId)

  override suspend fun downloadChunk(
    fileId: Int,
    priority: Int,
    offset: Long,
    limit: Long,
    ownerId: String
  ): Result<TdFileSnapshot> =
    fileCoordinator.downloadChunk(fileId, priority, offset, limit, ownerId)

  override suspend fun readRangePart(fileId: Int, offset: Long, count: Int): Result<ByteArray> =
    fileCoordinator.readRangePart(fileId, offset, count)

  override suspend fun cancelFileDownload(fileId: Int): Result<Unit> =
    fileCoordinator.cancelLegacyDownload(fileId)

  override suspend fun deleteCachedFile(fileId: Int): Result<Unit> =
    fileCoordinator.deleteCachedFileIfIdle(fileId)

  override suspend fun releaseFileDownloadLease(
    fileId: Int,
    ownerId: String,
    deleteCachedIfIdle: Boolean
  ): Result<Unit> =
    fileCoordinator.releaseLease(fileId, ownerId, deleteCachedIfIdle)

  private fun TdApi.File.toSnapshot(): TdFileSnapshot {
    val total = if (expectedSize > 0L) expectedSize else size.coerceAtLeast(0L)
    val loc = local
    return TdFileSnapshot(
      fileId = id,
      totalSize = total,
      path = loc?.path.orEmpty(),
      canBeDownloaded = loc?.canBeDownloaded ?: true,
      canBeDeleted = loc?.canBeDeleted ?: true,
      isDownloadingActive = loc?.isDownloadingActive ?: false,
      isDownloadingCompleted = loc?.isDownloadingCompleted ?: false,
      downloadOffset = loc?.downloadOffset ?: 0L,
      downloadedPrefixSize = loc?.downloadedPrefixSize ?: 0L,
      downloadedSize = loc?.downloadedSize ?: 0L
    )
  }

  override suspend fun testTelegramProxy(
    protocol: com.example.domain.model.ProxyProtocol,
    host: String,
    port: Int,
    username: String,
    secretOrPassword: String,
    timeoutMs: Int
  ): Result<Long> {
    val tdProxy = buildTdProxy(protocol, host, port, username, secretOrPassword)
      ?: return Result.failure(IllegalArgumentException("${protocol.label} is not a native TDLib proxy protocol."))
    val timeoutSec = (timeoutMs / 1000.0).coerceIn(2.0, 15.0)
    // First attempt PingProxy (returns real RTT in seconds); if unsupported/error, verify via TestProxy against DC2.
    val pingRes = sendObject(TdApi.PingProxy(tdProxy))
    if (pingRes.isSuccess) {
      val seconds = (pingRes.getOrNull() as? TdApi.Seconds)?.seconds ?: 0.0
      return Result.success((seconds * 1000.0).toLong().coerceAtLeast(1L))
    }
    val startNanos = System.nanoTime()
    return sendUnit(TdApi.TestProxy(tdProxy, 2, timeoutSec)).map {
      ((System.nanoTime() - startNanos) / 1_000_000L).coerceAtLeast(1L)
    }
  }

  override suspend fun addOrUpdateProxy(
    existingProxyId: Int?,
    protocol: com.example.domain.model.ProxyProtocol,
    host: String,
    port: Int,
    username: String,
    secretOrPassword: String,
    enable: Boolean,
    comment: String
  ): Result<Int> {
    val tdProxy = buildTdProxy(protocol, host, port, username, secretOrPassword)
      ?: return Result.failure(IllegalArgumentException("${protocol.label} is not a native TDLib proxy protocol."))
    val fn = if (existingProxyId != null && existingProxyId > 0) {
      TdApi.EditProxy(existingProxyId, tdProxy, enable, comment)
    } else {
      TdApi.AddProxy(tdProxy, enable, comment)
    }
    return sendObject(fn).mapCatching { obj ->
      val added = obj as? TdApi.AddedProxy ?: error("Unexpected response from TDLib AddProxy/EditProxy.")
      added.id
    }
  }

  override suspend fun enableProxy(proxyId: Int): Result<Unit> =
    sendUnit(TdApi.EnableProxy(proxyId))

  override suspend fun disableProxy(): Result<Unit> =
    sendUnit(TdApi.DisableProxy())

  override suspend fun removeProxy(proxyId: Int): Result<Unit> =
    sendUnit(TdApi.RemoveProxy(proxyId))

  override suspend fun testNetwork(): Result<Long> {
    val startNanos = System.nanoTime()
    return sendUnit(TdApi.TestNetwork()).map {
      ((System.nanoTime() - startNanos) / 1_000_000L).coerceAtLeast(1L)
    }
  }

  private fun buildTdProxy(
    protocol: com.example.domain.model.ProxyProtocol,
    host: String,
    port: Int,
    username: String,
    secretOrPassword: String
  ): TdApi.Proxy? {
    val type: TdApi.ProxyType = when (protocol) {
      com.example.domain.model.ProxyProtocol.MTPROTO -> TdApi.ProxyTypeMtproto(secretOrPassword)
      com.example.domain.model.ProxyProtocol.SOCKS5 -> TdApi.ProxyTypeSocks5(username, secretOrPassword)
      com.example.domain.model.ProxyProtocol.HTTP -> TdApi.ProxyTypeHttp(username, secretOrPassword, true)
      com.example.domain.model.ProxyProtocol.HTTPS -> TdApi.ProxyTypeHttp(username, secretOrPassword, false)
      else -> return null
    }
    return TdApi.Proxy(host.trim(), port, type)
  }

  private fun extractMediaFromMessage(
    accountId: Long,
    message: TdApi.Message,
    sourceRef: String
  ): ResolvedTelegramFile? {
    val content = message.content ?: return null
    val (file, name, mime) = when (content) {
      is TdApi.MessageDocument -> Triple(
        content.document.document,
        content.document.fileName,
        content.document.mimeType
      )
      is TdApi.MessageVideo -> Triple(
        content.video.video,
        content.video.fileName,
        content.video.mimeType
      )
      is TdApi.MessageAudio -> Triple(
        content.audio.audio,
        content.audio.fileName,
        content.audio.mimeType
      )
      is TdApi.MessageAnimation -> Triple(
        content.animation.animation,
        content.animation.fileName,
        content.animation.mimeType
      )
      is TdApi.MessageVoiceNote -> Triple(
        content.voiceNote.voice,
        "voice_${message.id}.ogg",
        content.voiceNote.mimeType
      )
      is TdApi.MessagePhoto -> {
        val largest = content.photo.sizes.maxByOrNull { it.width.toLong() * it.height.toLong() }
          ?: return null
        Triple(largest.photo, "photo_${message.id}.jpg", "image/jpeg")
      }
      else -> return null
    }

    val expectedSize = if (file.expectedSize > 0L) file.expectedSize else file.size
    val safeName = ChunkPlanner.sanitizeFileName(
      name.ifBlank { "tg_${message.id}.bin" }
    )
    return ResolvedTelegramFile(
      accountId = accountId,
      chatId = message.chatId,
      messageId = message.id,
      telegramFileId = file.id,
      remoteFileId = file.remote?.id.orEmpty(),
      uniqueFileId = file.remote?.uniqueId.orEmpty(),
      fileName = safeName,
      mimeType = mime.ifBlank { "application/octet-stream" },
      totalBytes = expectedSize,
      sourceReference = sourceRef,
      supportsParallelChunks = true
    )
  }

  private fun extractCaption(content: TdApi.MessageContent?): String = when (content) {
    is TdApi.MessageDocument -> content.caption?.text.orEmpty()
    is TdApi.MessageVideo -> content.caption?.text.orEmpty()
    is TdApi.MessageAudio -> content.caption?.text.orEmpty()
    is TdApi.MessageAnimation -> content.caption?.text.orEmpty()
    is TdApi.MessageVoiceNote -> content.caption?.text.orEmpty()
    is TdApi.MessagePhoto -> content.caption?.text.orEmpty()
    else -> ""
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
