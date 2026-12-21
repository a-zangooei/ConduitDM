package com.example.domain.model

/**
 * Observable Telegram connection states surfaced across Accounts and Dashboard.
 */
enum class TelegramConnectionState(val label: String) {
  INITIALIZING("Initializing"),
  CONNECTING("Connecting"),
  CONNECTED("Connected"),
  WAITING_FOR_AUTH("Waiting for Auth"),
  DISCONNECTED("Disconnected"),
  RECONNECTING("Reconnecting"),
  FAILED("Failed")
}

/**
 * Actual authentication code delivery channel reported by Telegram / TDLib.
 * Never assumes the code arrived by SMS.
 */
enum class CodeDeliveryChannel(val label: String, val instruction: String) {
  TELEGRAM_APP(
    "Telegram App",
    "Telegram sent the code as a message inside an active Telegram app session on another device."
  ),
  SMS(
    "SMS",
    "Telegram sent the verification code via SMS to your phone number."
  ),
  CALL(
    "Phone Call",
    "Telegram will place a voice call that dictates your verification code."
  ),
  FLASH_CALL(
    "Flash Call",
    "Enter the last digits of the incoming phone number from Telegram."
  ),
  MISSED_CALL(
    "Missed Call",
    "Enter the last digits of the missed call number from Telegram."
  ),
  FRAGMENT(
    "Fragment",
    "Telegram sent the code to your Fragment anonymous number inbox."
  ),
  EMAIL(
    "Email",
    "Telegram sent the verification code to your linked email address."
  ),
  FIREBASE_SMS(
    "SMS (Push)",
    "Telegram dispatched the verification code through push-verified SMS."
  ),
  UNKNOWN(
    "Verification Code",
    "Check your active Telegram app, SMS, or phone for the login code."
  )
}

enum class AuthFailureKind(val label: String) {
  INVALID_CODE("Invalid Code"),
  EXPIRED_CODE("Expired Code"),
  INVALID_PASSWORD("Wrong 2FA Password"),
  RATE_LIMITED("Rate Limited"),
  INVALID_PHONE("Invalid Phone Number"),
  INVALID_EMAIL("Invalid Email Address"),
  EMAIL_NOT_ALLOWED("Email Not Allowed"),
  EMAIL_UNCONFIRMED("Email Unconfirmed"),
  INVALID_API_CREDENTIALS("Invalid API Credentials"),
  NETWORK("Network Error"),
  OTHER("Authentication Error")
}

data class AuthErrorInfo(
  val kind: AuthFailureKind,
  val message: String,
  val retryAfterSeconds: Int? = null
)

data class TelegramUserProfile(
  val userId: Long,
  val displayName: String,
  val username: String? = null,
  val maskedPhone: String = "Not linked"
)

/**
 * Real-time authentication step per isolated Telegram account.
 */
sealed interface TelegramAuthStep {
  data object Idle : TelegramAuthStep
  data object Initializing : TelegramAuthStep
  data object WaitPhoneNumber : TelegramAuthStep
  data class WaitCode(
    val maskedPhone: String,
    val deliveryChannel: CodeDeliveryChannel,
    val nextDeliveryChannel: CodeDeliveryChannel? = null,
    val codeLength: Int = 5,
    val resendTimeoutSeconds: Int = 0
  ) : TelegramAuthStep
  data class WaitQrCode(
    val link: String,
    val expiresAtMillis: Long
  ) : TelegramAuthStep
  data class WaitPassword(
    val passwordHint: String = "",
    val hasRecoveryEmail: Boolean = false,
    val recoveryEmailPattern: String = ""
  ) : TelegramAuthStep
  data class WaitEmailAddress(
    val allowAppleId: Boolean = false,
    val allowGoogleId: Boolean = false
  ) : TelegramAuthStep
  data class WaitEmailCode(
    val emailPattern: String,
    val codeLength: Int = 6,
    val resetAvailableInSeconds: Int = 0,
    val canResetEmail: Boolean = false,
    val allowAppleId: Boolean = false,
    val allowGoogleId: Boolean = false
  ) : TelegramAuthStep
  data class Authorized(val profile: TelegramUserProfile) : TelegramAuthStep
  data object LoggingOut : TelegramAuthStep
  data object Closed : TelegramAuthStep
  data class Failed(val error: AuthErrorInfo) : TelegramAuthStep
}

data class TelegramAccountSessionSnapshot(
  val accountId: Long,
  val connectionState: TelegramConnectionState = TelegramConnectionState.DISCONNECTED,
  val authStep: TelegramAuthStep = TelegramAuthStep.Idle,
  val activeError: AuthErrorInfo? = null,
  val isBusy: Boolean = false,
  val rateLimitUntilMillis: Long? = null,
  val lastUpdatedMillis: Long = System.currentTimeMillis()
)
