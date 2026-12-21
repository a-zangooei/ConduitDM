package com.example.domain.util

import com.example.domain.model.AuthErrorInfo
import com.example.domain.model.AuthFailureKind
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel

data class CountryCodeOption(
  val iso: String,
  val name: String,
  val dialCode: String
)

object CountryCodeCatalog {
  val entries: List<CountryCodeOption> = listOf(
    CountryCodeOption("US", "United States", "+1"),
    CountryCodeOption("CA", "Canada", "+1"),
    CountryCodeOption("GB", "United Kingdom", "+44"),
    CountryCodeOption("DE", "Germany", "+49"),
    CountryCodeOption("FR", "France", "+33"),
    CountryCodeOption("NL", "Netherlands", "+31"),
    CountryCodeOption("IT", "Italy", "+39"),
    CountryCodeOption("ES", "Spain", "+34"),
    CountryCodeOption("PL", "Poland", "+48"),
    CountryCodeOption("UA", "Ukraine", "+380"),
    CountryCodeOption("TR", "Turkey", "+90"),
    CountryCodeOption("IR", "Iran", "+98"),
    CountryCodeOption("AE", "United Arab Emirates", "+971"),
    CountryCodeOption("SA", "Saudi Arabia", "+966"),
    CountryCodeOption("IN", "India", "+91"),
    CountryCodeOption("PK", "Pakistan", "+92"),
    CountryCodeOption("SG", "Singapore", "+65"),
    CountryCodeOption("JP", "Japan", "+81"),
    CountryCodeOption("KR", "South Korea", "+82"),
    CountryCodeOption("CN", "China", "+86"),
    CountryCodeOption("AU", "Australia", "+61"),
    CountryCodeOption("BR", "Brazil", "+55"),
    CountryCodeOption("MX", "Mexico", "+52"),
    CountryCodeOption("RU", "Russia", "+7"),
    CountryCodeOption("KZ", "Kazakhstan", "+7"),
    CountryCodeOption("SE", "Sweden", "+46"),
    CountryCodeOption("NO", "Norway", "+47"),
    CountryCodeOption("CH", "Switzerland", "+41"),
    CountryCodeOption("AT", "Austria", "+43"),
    CountryCodeOption("EG", "Egypt", "+20")
  )

  fun normalizePhone(dialCode: String, localNumber: String): Result<String> {
    val cleanDial = "+" + dialCode.filter { it.isDigit() }
    val cleanLocal = localNumber.filter { it.isDigit() }.trimStart('0')
    if (cleanDial == "+" || cleanLocal.length < 5) {
      return Result.failure(IllegalArgumentException("Enter a valid country code and phone number."))
    }
    val combined = "$cleanDial$cleanLocal"
    if (combined.length > 16) {
      return Result.failure(IllegalArgumentException("Phone number exceeds E.164 length limit."))
    }
    return Result.success(combined)
  }
}

object TelegramErrorParser {
  private val floodWaitRegex = Regex("(?:FLOOD_WAIT_|retry after )(\\d+)", RegexOption.IGNORE_CASE)

  fun parse(code: Int, rawMessage: String?): AuthErrorInfo {
    val msg = rawMessage.orEmpty().trim()
    val upper = msg.uppercase()

    val floodMatch = floodWaitRegex.find(msg)
    if (code == 420 || upper.contains("FLOOD_WAIT") || floodMatch != null) {
      val waitSec = floodMatch?.groupValues?.getOrNull(1)?.toIntOrNull() ?: 60
      return AuthErrorInfo(
        kind = AuthFailureKind.RATE_LIMITED,
        message = "Telegram rate limit active. Please wait $waitSec seconds before trying again.",
        retryAfterSeconds = waitSec
      )
    }

    return when {
      upper.contains("PHONE_CODE_EXPIRED") || upper.contains("EMAIL_HASH_EXPIRED") || upper.contains("EMAIL_VERIFY_EXPIRED") -> AuthErrorInfo(
        kind = AuthFailureKind.EXPIRED_CODE,
        message = "This verification code has expired. Request a new code and try again."
      )
      upper.contains("PHONE_CODE_INVALID") || upper.contains("PHONE_CODE_EMPTY") ||
        upper.contains("EMAIL_CODE_INVALID") || upper.contains("CODE_INVALID") -> AuthErrorInfo(
        kind = AuthFailureKind.INVALID_CODE,
        message = "Invalid verification code. Double-check the characters and try again."
      )
      upper.contains("EMAIL_INVALID") -> AuthErrorInfo(
        kind = AuthFailureKind.INVALID_EMAIL,
        message = "Invalid email address format. Check the address and try again."
      )
      upper.contains("EMAIL_NOT_ALLOWED") -> AuthErrorInfo(
        kind = AuthFailureKind.EMAIL_NOT_ALLOWED,
        message = "This email provider or address is not accepted by Telegram."
      )
      upper.contains("EMAIL_UNCONFIRMED") -> AuthErrorInfo(
        kind = AuthFailureKind.EMAIL_UNCONFIRMED,
        message = "This email address has not been confirmed yet. Enter the verification code sent to it."
      )
      upper.contains("RESET_REQUEST_LIMIT") -> AuthErrorInfo(
        kind = AuthFailureKind.RATE_LIMITED,
        message = "Email reset limit reached. Please wait before requesting another reset."
      )
      upper.contains("PASSWORD_HASH_INVALID") || upper.contains("PASSWORD_EMPTY") -> AuthErrorInfo(
        kind = AuthFailureKind.INVALID_PASSWORD,
        message = "Incorrect two-step verification password."
      )
      upper.contains("PHONE_NUMBER_INVALID") || upper.contains("PHONE_NUMBER_BANNED") -> AuthErrorInfo(
        kind = AuthFailureKind.INVALID_PHONE,
        message = if (upper.contains("BANNED")) {
          "This phone number is restricted by Telegram."
        } else {
          "Invalid phone number format. Check the country code and digits."
        }
      )
      upper.contains("API_ID_INVALID") || upper.contains("API_HASH") -> AuthErrorInfo(
        kind = AuthFailureKind.INVALID_API_CREDENTIALS,
        message = "Telegram rejected the configured API ID / API Hash."
      )
      code == 408 || upper.contains("NETWORK") || upper.contains("TIMEOUT") -> AuthErrorInfo(
        kind = AuthFailureKind.NETWORK,
        message = "Network interruption while contacting Telegram servers."
      )
      else -> AuthErrorInfo(
        kind = AuthFailureKind.OTHER,
        message = if (msg.isNotBlank() && !msg.contains("token", ignoreCase = true) && !msg.contains("hash", ignoreCase = true)) {
          msg.take(140)
        } else {
          "Telegram returned an error (code $code)."
        }
      )
    }
  }
}

data class QrMatrix(
  val size: Int,
  val modules: BooleanArray
) {
  fun isDark(x: Int, y: Int): Boolean = modules[y * size + x]

  override fun equals(other: Any?): Boolean {
    if (this === other) return true
    if (other !is QrMatrix) return false
    return size == other.size && modules.contentEquals(other.modules)
  }

  override fun hashCode(): Int = 31 * size + modules.contentHashCode()
}

object QrMatrixEncoder {
  fun encode(content: String, preferredSize: Int = 256): Result<QrMatrix> = runCatching {
    require(content.isNotBlank()) { "QR content cannot be empty." }
    val hints = mapOf(
      EncodeHintType.ERROR_CORRECTION to ErrorCorrectionLevel.M,
      EncodeHintType.MARGIN to 2,
      EncodeHintType.CHARACTER_SET to "UTF-8"
    )
    val bitMatrix = QRCodeWriter().encode(content, BarcodeFormat.QR_CODE, preferredSize, preferredSize, hints)
    val w = bitMatrix.width
    val h = bitMatrix.height
    val size = minOf(w, h)
    val modules = BooleanArray(size * size)
    for (y in 0 until size) {
      for (x in 0 until size) {
        modules[y * size + x] = bitMatrix.get(x, y)
      }
    }
    QrMatrix(size = size, modules = modules)
  }
}
