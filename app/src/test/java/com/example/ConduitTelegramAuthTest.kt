package com.example

import android.content.Context
import android.util.Base64
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.ConduitDatabase
import com.example.data.repository.AccountRepository
import com.example.domain.contracts.SecretCipher
import com.example.domain.model.AccountAuthState
import com.example.domain.model.ApiCredentialProfile
import com.example.domain.model.AuthFailureKind
import com.example.domain.model.CodeDeliveryChannel
import com.example.domain.model.TelegramAccountModel
import com.example.domain.model.TelegramAccountSessionSnapshot
import com.example.domain.model.TelegramAuthStep
import com.example.domain.model.TelegramConnectionState
import com.example.domain.model.TelegramUserProfile
import com.example.domain.util.CountryCodeCatalog
import com.example.domain.util.QrMatrixEncoder
import com.example.domain.util.TelegramErrorParser
import com.example.engine.SessionKeyManager
import com.example.engine.TdlibEngineManager
import com.example.engine.TelegramSessionEvent
import com.example.engine.TelegramSessionReducer
import com.example.engine.TelegramSessionTransport
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import com.example.security.LogRedactor
import com.example.ui.screens.accounts.TelegramAuthDialog
import com.example.ui.theme.ConduitTheme
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.nio.file.Files

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ConduitTelegramAuthTest {

  @get:org.junit.Rule
  val composeRule = createComposeRule()

  private lateinit var db: ConduitDatabase
  private lateinit var accountRepo: AccountRepository
  private lateinit var sessionRoot: File
  private lateinit var fakeCipher: FakeSecretCipher

  @Before
  fun setUp() {
    val context = ApplicationProvider.getApplicationContext<Context>()
    db = Room.inMemoryDatabaseBuilder(context, ConduitDatabase::class.java)
      .allowMainThreadQueries()
      .build()
    accountRepo = AccountRepository(db.apiProfileDao(), db.accountDao())
    sessionRoot = Files.createTempDirectory("conduit_tdlib_test").toFile()
    fakeCipher = FakeSecretCipher()
  }

  @After
  fun tearDown() {
    db.close()
    sessionRoot.deleteRecursively()
  }

  @Test
  fun phoneAuthFlow_withDynamicDeliveryAnd2FA_persistsProfile() = runTest {
    val createdTransports = mutableListOf<FakeSessionTransport>()
    val manager = TdlibEngineManager(
      sessionRootDir = sessionRoot,
      accountRepository = accountRepo,
      secretCipher = fakeCipher,
      transportFactory = { onEvent ->
        FakeSessionTransport(onEvent).also { createdTransports += it }
      }
    )

    val accountId = accountRepo.saveAccount(
      TelegramAccountModel(
        label = "Primary",
        maskedPhone = "Not linked",
        credentialProfileId = null,
        authState = AccountAuthState.LOGGED_OUT,
        isActive = true,
        sessionDirName = "acct_primary",
        useTestDc = false
      )
    )

    val startRes = manager.startSession(accountId, 123456, "0123456789abcdef0123456789abcdef", "acct_primary", false)
    assertTrue(startRes.isSuccess)
    val transport = createdTransports.single()

    // TDLib asks for parameters -> engine passes isolated dir & 32-byte key
    transport.emit(TelegramSessionEvent.WaitTdlibParameters)
    awaitUntil { transport.receivedDbDir != null }
    assertEquals(32, transport.receivedDbKey?.size)
    assertTrue(transport.receivedDbDir!!.contains("acct_primary"))
    assertFalse(transport.receivedUseTestDc)

    // Move to phone entry
    transport.emit(TelegramSessionEvent.WaitPhoneNumber)
    assertEquals(TelegramAuthStep.WaitPhoneNumber, manager.sessions.value[accountId]?.authStep)
    assertEquals(TelegramConnectionState.WAITING_FOR_AUTH, manager.sessions.value[accountId]?.connectionState)

    // Submit phone -> Telegram delivers code via TELEGRAM_APP (not assuming SMS)
    assertTrue(manager.submitPhoneNumber(accountId, "+15551234567").isSuccess)
    transport.emit(
      TelegramSessionEvent.WaitCode(
        maskedPhone = "+15••••67",
        deliveryChannel = CodeDeliveryChannel.TELEGRAM_APP,
        nextDeliveryChannel = CodeDeliveryChannel.SMS,
        codeLength = 5,
        resendTimeoutSeconds = 60
      )
    )
    val waitCode = manager.sessions.value[accountId]?.authStep as TelegramAuthStep.WaitCode
    assertEquals(CodeDeliveryChannel.TELEGRAM_APP, waitCode.deliveryChannel)
    assertEquals(CodeDeliveryChannel.SMS, waitCode.nextDeliveryChannel)

    // Resend code switches delivery channel
    assertTrue(manager.resendAuthCode(accountId).isSuccess)
    assertEquals(1, transport.resendCount)

    // Submit code -> Telegram requires 2FA password
    assertTrue(manager.submitAuthCode(accountId, "12345").isSuccess)
    transport.emit(TelegramSessionEvent.WaitPassword("favorite pet", true, "a***@example.com"))
    val waitPw = manager.sessions.value[accountId]?.authStep as TelegramAuthStep.WaitPassword
    assertEquals("favorite pet", waitPw.passwordHint)

    // Submit 2FA -> Authorized with placeholder userId=0 triggers GetMe profile sync
    assertTrue(manager.submitTwoFactorPassword(accountId, "secret-pass").isSuccess)
    transport.profileToReturn = TelegramUserProfile(
      userId = 987654321L,
      displayName = "Alice Vance",
      username = "alicev",
      maskedPhone = "+15••••67"
    )
    transport.emit(TelegramSessionEvent.Authorized(TelegramUserProfile(0L, "Telegram Account")))

    awaitUntil {
      accountRepo.getAccountById(accountId)?.telegramUserId == 987654321L
    }
    val persisted = accountRepo.getAccountById(accountId)!!
    assertEquals(AccountAuthState.AUTHORIZED, persisted.authState)
    assertEquals("Alice Vance", persisted.displayName)
    assertEquals("alicev", persisted.username)
    assertEquals(TelegramConnectionState.CONNECTED, manager.sessions.value[accountId]?.connectionState)
    manager.shutdown()
  }

  @Test
  fun errorParser_andReducer_handleInvalidExpiredPasswordAndFloodWait() {
    val invalidCode = TelegramErrorParser.parse(400, "PHONE_CODE_INVALID")
    assertEquals(AuthFailureKind.INVALID_CODE, invalidCode.kind)

    val expiredCode = TelegramErrorParser.parse(400, "PHONE_CODE_EXPIRED")
    assertEquals(AuthFailureKind.EXPIRED_CODE, expiredCode.kind)

    val wrongPassword = TelegramErrorParser.parse(400, "PASSWORD_HASH_INVALID")
    assertEquals(AuthFailureKind.INVALID_PASSWORD, wrongPassword.kind)

    val floodWait = TelegramErrorParser.parse(420, "FLOOD_WAIT_45")
    assertEquals(AuthFailureKind.RATE_LIMITED, floodWait.kind)
    assertEquals(45, floodWait.retryAfterSeconds)

    val initial = TelegramAccountSessionSnapshot(accountId = 7L, authStep = TelegramAuthStep.WaitPhoneNumber)
    val now = 1_000_000L
    val reduced = TelegramSessionReducer.reduce(initial, TelegramSessionEvent.Error(floodWait), nowMillis = now)
    assertEquals(now + 45_000L, reduced.rateLimitUntilMillis)
    assertEquals(AuthFailureKind.RATE_LIMITED, reduced.activeError?.kind)

    // Network interruption transitions cleanly
    val connected = TelegramSessionReducer.reduce(
      initial,
      TelegramSessionEvent.ConnectionChanged(TelegramConnectionState.CONNECTED)
    )
    val disconnected = TelegramSessionReducer.reduce(
      connected,
      TelegramSessionEvent.ConnectionChanged(TelegramConnectionState.DISCONNECTED)
    )
    val reconnecting = TelegramSessionReducer.reduce(
      disconnected,
      TelegramSessionEvent.ConnectionChanged(TelegramConnectionState.RECONNECTING)
    )
    assertEquals(TelegramConnectionState.CONNECTED, connected.connectionState)
    assertEquals(TelegramConnectionState.DISCONNECTED, disconnected.connectionState)
    assertEquals(TelegramConnectionState.RECONNECTING, reconnecting.connectionState)
  }

  @Test
  fun qrAuthFlow_andZxingEncoder_renderRefreshAndCancel() = runTest {
    val created = mutableListOf<FakeSessionTransport>()
    val manager = TdlibEngineManager(
      sessionRootDir = sessionRoot,
      accountRepository = accountRepo,
      secretCipher = fakeCipher,
      transportFactory = { onEvent -> FakeSessionTransport(onEvent).also { created += it } }
    )

    val accountId = accountRepo.saveAccount(
      TelegramAccountModel(
        label = "QR User",
        maskedPhone = "Not linked",
        credentialProfileId = null,
        sessionDirName = "acct_qr"
      )
    )
    manager.startSession(accountId, 11111, "abcdefabcdefabcdefabcdefabcdefab", "acct_qr", true)
    val transport = created.single()
    transport.emit(TelegramSessionEvent.WaitTdlibParameters)
    awaitUntil { transport.receivedUseTestDc }

    assertTrue(manager.requestQrAuthentication(accountId).isSuccess)
    val link = "tg://login?token=AQIDBAUGBwgJCgsMDQ4P"
    transport.emit(TelegramSessionEvent.WaitQrCode(link, System.currentTimeMillis() + 30_000L))
    val step = manager.sessions.value[accountId]?.authStep as TelegramAuthStep.WaitQrCode
    assertEquals(link, step.link)

    val matrix = QrMatrixEncoder.encode(step.link, preferredSize = 64).getOrThrow()
    assertTrue(matrix.size >= 21)
    assertTrue((0 until matrix.size).any { x -> (0 until matrix.size).any { y -> matrix.isDark(x, y) } })

    assertTrue(manager.cancelQrAuthentication(accountId).isSuccess)
    assertEquals(TelegramAuthStep.Idle, manager.sessions.value[accountId]?.authStep)
    assertEquals(TelegramConnectionState.DISCONNECTED, manager.sessions.value[accountId]?.connectionState)
    manager.shutdown()
  }

  @Test
  fun multiAccountIsolation_separateKeysDirsAndTargetedLogout() = runTest {
    val transports = mutableMapOf<Int, FakeSessionTransport>()
    val manager = TdlibEngineManager(
      sessionRootDir = sessionRoot,
      accountRepository = accountRepo,
      secretCipher = fakeCipher,
      transportFactory = { onEvent ->
        FakeSessionTransport(onEvent).also { transports[transports.size] = it }
      }
    )

    val a1 = accountRepo.saveAccount(
      TelegramAccountModel(label = "A1", maskedPhone = "Not linked", credentialProfileId = null, sessionDirName = "iso_a1")
    )
    val a2 = accountRepo.saveAccount(
      TelegramAccountModel(label = "A2", maskedPhone = "Not linked", credentialProfileId = null, sessionDirName = "iso_a2")
    )

    manager.startSession(a1, 100, "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa", "iso_a1", false)
    manager.startSession(a2, 200, "bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb", "iso_a2", true)

    val t1 = transports[0]!!
    val t2 = transports[1]!!
    t1.emit(TelegramSessionEvent.WaitTdlibParameters)
    t2.emit(TelegramSessionEvent.WaitTdlibParameters)
    awaitUntil { t1.receivedDbDir != null && t2.receivedDbDir != null }

    assertNotEquals(t1.receivedDbDir, t2.receivedDbDir)
    assertFalse(t1.receivedDbKey.contentEquals(t2.receivedDbKey))
    assertFalse(t1.receivedUseTestDc)
    assertTrue(t2.receivedUseTestDc)

    // Write sentinel files inside each account dir
    val sentinel1 = File(t1.receivedDbDir!!, "session.bin").apply { writeText("a1") }
    val sentinel2 = File(t2.receivedDbDir!!, "session.bin").apply { writeText("a2") }
    assertTrue(sentinel1.exists() && sentinel2.exists())

    // Logout A1 must NOT delete A2's isolated directory or key
    manager.logout(a1)
    assertFalse(File(sessionRoot, "iso_a1").exists())
    assertTrue(sentinel2.exists())
    assertNull(accountRepo.getAccountById(a1)?.dbKeyEncrypted)
    assertNotNull(accountRepo.getAccountById(a2)?.dbKeyEncrypted)
    manager.shutdown()
  }

  @Test
  fun restoreAuthorizedSessions_restartsOnlyAuthorizedAccounts() = runTest {
    val started = mutableListOf<FakeSessionTransport>()
    val manager = TdlibEngineManager(
      sessionRootDir = sessionRoot,
      accountRepository = accountRepo,
      secretCipher = fakeCipher,
      transportFactory = { onEvent -> FakeSessionTransport(onEvent).also { started += it } }
    )

    val profileId = accountRepo.saveApiProfile(
      ApiCredentialProfile(
        label = "Prod API",
        apiId = 424242,
        apiHashEncrypted = fakeCipher.encrypt("0123456789abcdef0123456789abcdef").getOrThrow(),
        apiHashMasked = "0123••••cdef",
        isActive = true
      )
    )
    val (_, wrappedKey) = SessionKeyManager(fakeCipher).getOrGenerateKey(null).getOrThrow()

    accountRepo.saveAccount(
      TelegramAccountModel(
        label = "Authorized",
        maskedPhone = "+15••••11",
        credentialProfileId = profileId,
        authState = AccountAuthState.AUTHORIZED,
        sessionDirName = "restored_auth",
        dbKeyEncrypted = wrappedKey,
        useTestDc = false
      )
    )
    accountRepo.saveAccount(
      TelegramAccountModel(
        label = "LoggedOut",
        maskedPhone = "Not linked",
        credentialProfileId = profileId,
        authState = AccountAuthState.LOGGED_OUT,
        sessionDirName = "restored_out",
        dbKeyEncrypted = null,
        useTestDc = false
      )
    )

    manager.restoreAuthorizedSessions()
    assertEquals(1, started.size)
    manager.shutdown()
  }

  @Test
  fun logRedactor_andCountryCatalog_protectSecretsAndNormalizePhones() {
    val redacted = LogRedactor.redact(
      "login_code=12345 code=99887 encryption_key=abcdef123456 db_key=zzz link=tg://login?token=SECRET_TOKEN"
    )
    assertFalse(redacted.contains("12345"))
    assertFalse(redacted.contains("99887"))
    assertFalse(redacted.contains("SECRET_TOKEN"))
    assertTrue(redacted.contains("[REDACTED]"))

    assertEquals("+15551234567", CountryCodeCatalog.normalizePhone("+1", "(555) 123-4567").getOrThrow())
    assertTrue(CountryCodeCatalog.normalizePhone("+44", "12").isFailure)
  }

  @Test
  fun emailAuthFlow_handlesAddressCodeResendResetAndErrors() = runTest {
    // 1) Email-specific TDLib error parsing
    assertEquals(AuthFailureKind.INVALID_EMAIL, TelegramErrorParser.parse(400, "EMAIL_INVALID").kind)
    assertEquals(AuthFailureKind.EMAIL_NOT_ALLOWED, TelegramErrorParser.parse(400, "EMAIL_NOT_ALLOWED").kind)
    assertEquals(AuthFailureKind.EMAIL_UNCONFIRMED, TelegramErrorParser.parse(400, "EMAIL_UNCONFIRMED").kind)
    assertEquals(AuthFailureKind.INVALID_CODE, TelegramErrorParser.parse(400, "EMAIL_CODE_INVALID").kind)
    assertEquals(AuthFailureKind.EXPIRED_CODE, TelegramErrorParser.parse(400, "EMAIL_HASH_EXPIRED").kind)
    assertEquals(AuthFailureKind.RATE_LIMITED, TelegramErrorParser.parse(400, "RESET_REQUEST_LIMIT").kind)

    val transports = mutableListOf<FakeSessionTransport>()
    val manager = TdlibEngineManager(
      sessionRootDir = sessionRoot,
      accountRepository = accountRepo,
      secretCipher = fakeCipher,
      transportFactory = { onEvent -> FakeSessionTransport(onEvent).also { transports += it } }
    )
    val accountId = accountRepo.saveAccount(
      TelegramAccountModel(
        label = "Email Acct",
        maskedPhone = "+15••••99",
        credentialProfileId = null,
        sessionDirName = "acct_email"
      )
    )
    manager.startSession(accountId, 99999, "0123456789abcdef0123456789abcdef", "acct_email", false)
    val transport = transports.single()
    transport.emit(TelegramSessionEvent.WaitTdlibParameters)
    awaitUntil { transport.receivedDbDir != null }

    // 2) WaitEmailAddress -> local invalid email rejected without invoking transport
    transport.emit(TelegramSessionEvent.WaitEmailAddress(allowAppleId = false, allowGoogleId = true))
    assertTrue(manager.sessions.value[accountId]?.authStep is TelegramAuthStep.WaitEmailAddress)

    val invalidRes = manager.submitEmailAddress(accountId, "not-an-email")
    assertTrue(invalidRes.isFailure)
    assertNull(transport.submittedEmail)
    assertEquals(AuthFailureKind.INVALID_EMAIL, manager.sessions.value[accountId]?.activeError?.kind)

    // 3) Valid email -> transport receives email -> WaitEmailCode -> resend -> reset -> new email -> Verify -> Authorized
    assertTrue(manager.submitEmailAddress(accountId, "user@example.com").isSuccess)
    assertEquals("user@example.com", transport.submittedEmail)

    transport.emit(
      TelegramSessionEvent.WaitEmailCode(
        emailPattern = "u***@example.com",
        codeLength = 6,
        resetAvailableInSeconds = 120,
        canResetEmail = true,
        allowAppleId = false,
        allowGoogleId = false
      )
    )
    val codeStep = manager.sessions.value[accountId]?.authStep as TelegramAuthStep.WaitEmailCode
    assertEquals("u***@example.com", codeStep.emailPattern)
    assertEquals(6, codeStep.codeLength)
    assertTrue(codeStep.canResetEmail)

    assertTrue(manager.resendEmailCode(accountId).isSuccess)
    assertEquals(1, transport.resendEmailCount)

    assertTrue(manager.resetEmailAddress(accountId).isSuccess)
    assertEquals(1, transport.resetEmailCount)
    transport.emit(TelegramSessionEvent.WaitEmailAddress())
    assertTrue(manager.submitEmailAddress(accountId, "backup@example.com").isSuccess)
    assertEquals("backup@example.com", transport.submittedEmail)

    transport.emit(
      TelegramSessionEvent.WaitEmailCode(
        emailPattern = "b***@example.com",
        codeLength = 6,
        resetAvailableInSeconds = 0,
        canResetEmail = true
      )
    )
    assertTrue(manager.submitEmailCode(accountId, "482910").isSuccess)
    assertEquals("482910", transport.submittedEmailCode)

    transport.profileToReturn = TelegramUserProfile(userId = 555666L, displayName = "Email Verified", maskedPhone = "+15••••99")
    transport.emit(TelegramSessionEvent.Authorized(TelegramUserProfile(0L, "Telegram Account")))
    awaitUntil { accountRepo.getAccountById(accountId)?.authState == AccountAuthState.AUTHORIZED }
    assertEquals(TelegramConnectionState.CONNECTED, manager.sessions.value[accountId]?.connectionState)
    manager.shutdown()
  }

  @Test
  fun telegramAuthDialog_emailAddressAndCodeSteps_renderAndInvokeCallbacks() {
    val account = TelegramAccountModel(
      id = 9L,
      label = "UI Email Test",
      maskedPhone = "+15••••88",
      credentialProfileId = 1L,
      sessionDirName = "ui_email"
    )
    var currentSnapshot = androidx.compose.runtime.mutableStateOf(
      TelegramAccountSessionSnapshot(
        accountId = 9L,
        connectionState = TelegramConnectionState.WAITING_FOR_AUTH,
        authStep = TelegramAuthStep.WaitEmailAddress(allowGoogleId = true)
      )
    )
    var sentEmail: String? = null
    var sentEmailCode: String? = null
    var resendClicked = false
    var resetClicked = false

    composeRule.setContent {
      ConduitTheme {
        TelegramAuthDialog(
          account = account,
          session = currentSnapshot.value,
          onSubmitPhone = {},
          onSubmitCode = {},
          onResendCode = {},
          onSubmitPassword = {},
          onSubmitEmailAddress = { sentEmail = it },
          onSubmitEmailCode = { sentEmailCode = it },
          onResendEmailCode = { resendClicked = true },
          onResetEmailAddress = { resetClicked = true },
          onRequestQr = {},
          onCancelQr = {},
          onReconnect = {},
          onMessage = {},
          onDismiss = {}
        )
      }
    }

    composeRule.waitForIdle()
    composeRule.onNodeWithTag("auth_email_input").assertIsDisplayed().performTextInput("alice@example.com")
    composeRule.onNodeWithTag("auth_submit_email_button").assertIsEnabled().performClick()
    composeRule.waitForIdle()
    assertEquals("alice@example.com", sentEmail)

    currentSnapshot.value = TelegramAccountSessionSnapshot(
      accountId = 9L,
      connectionState = TelegramConnectionState.WAITING_FOR_AUTH,
      authStep = TelegramAuthStep.WaitEmailCode(
        emailPattern = "a***@example.com",
        codeLength = 6,
        resetAvailableInSeconds = 0,
        canResetEmail = true
      )
    )
    composeRule.waitForIdle()
    composeRule.onNodeWithTag("auth_email_code_input").performScrollTo().assertIsDisplayed().performTextInput("654321")
    composeRule.onNodeWithTag("auth_verify_email_code_button").performScrollTo().assertIsEnabled().performClick()
    composeRule.onNodeWithTag("auth_resend_email_code_button").performScrollTo().assertIsEnabled().performClick()
    composeRule.onNodeWithTag("auth_reset_email_button").performScrollTo().assertIsEnabled().performClick()
    composeRule.waitForIdle()

    assertEquals("654321", sentEmailCode)
    assertTrue(resendClicked)
    assertTrue(resetClicked)
  }

  private suspend fun awaitUntil(timeoutMs: Long = 2000L, predicate: suspend () -> Boolean) {
    val deadline = System.currentTimeMillis() + timeoutMs
    while (System.currentTimeMillis() < deadline) {
      if (predicate()) return
      delay(15L)
    }
    throw AssertionError("Timed out waiting for async session condition.")
  }

  private class FakeSecretCipher : SecretCipher {
    override fun encrypt(plaintext: String): Result<String> =
      Result.success("fake:" + Base64.encodeToString(plaintext.toByteArray(), Base64.NO_WRAP))

    override fun decrypt(encoded: String): Result<String> {
      val b64 = encoded.removePrefix("fake:")
      return Result.success(String(Base64.decode(b64, Base64.NO_WRAP)))
    }

    override fun checkHealth(): SecretCipher.VaultHealth = SecretCipher.VaultHealth(true, "Fake test cipher")
  }

  private class FakeSessionTransport(
    private val onEvent: (TelegramSessionEvent) -> Unit
  ) : TelegramSessionTransport {
    var receivedDbDir: String? = null
    var receivedDbKey: ByteArray? = null
    var receivedUseTestDc: Boolean = false
    var resendCount: Int = 0
    var submittedEmail: String? = null
    var submittedEmailCode: String? = null
    var resendEmailCount: Int = 0
    var resetEmailCount: Int = 0
    var profileToReturn: TelegramUserProfile = TelegramUserProfile(1L, "Test User")

    fun emit(event: TelegramSessionEvent) = onEvent(event)

    override suspend fun start() {
      onEvent(TelegramSessionEvent.ConnectionChanged(TelegramConnectionState.INITIALIZING))
    }

    override suspend fun setParameters(
      apiId: Int,
      apiHash: String,
      dbDir: String,
      filesDir: String,
      dbEncryptionKey: ByteArray,
      useTestDc: Boolean
    ): Result<Unit> {
      receivedDbDir = dbDir
      receivedDbKey = dbEncryptionKey.copyOf()
      receivedUseTestDc = useTestDc
      return Result.success(Unit)
    }

    override suspend fun setPhoneNumber(phoneNumber: String): Result<Unit> = Result.success(Unit)
    override suspend fun checkCode(code: String): Result<Unit> = Result.success(Unit)
    override suspend fun resendCode(): Result<Unit> {
      resendCount++
      return Result.success(Unit)
    }
    override suspend fun checkPassword(password: String): Result<Unit> = Result.success(Unit)
    override suspend fun setAuthenticationEmailAddress(email: String): Result<Unit> {
      submittedEmail = email
      return Result.success(Unit)
    }
    override suspend fun checkEmailCode(code: String): Result<Unit> {
      submittedEmailCode = code
      return Result.success(Unit)
    }
    override suspend fun resendEmailCode(): Result<Unit> {
      resendEmailCount++
      return Result.success(Unit)
    }
    override suspend fun resetEmailAddress(): Result<Unit> {
      resetEmailCount++
      return Result.success(Unit)
    }
    override suspend fun requestQrCode(): Result<Unit> = Result.success(Unit)
    override suspend fun fetchCurrentUser(): Result<TelegramUserProfile> = Result.success(profileToReturn)
    override suspend fun reconnectNetwork(): Result<Unit> {
      onEvent(TelegramSessionEvent.ConnectionChanged(TelegramConnectionState.CONNECTED))
      return Result.success(Unit)
    }
    override suspend fun logOut(): Result<Unit> = Result.success(Unit)
    override suspend fun close() = Unit
  }
}
