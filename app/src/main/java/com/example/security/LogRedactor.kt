package com.example.security

/**
 * Scrubs sensitive credentials, auth codes, secrets, encryption keys, QR tokens,
 * phone numbers, and URL userinfo before messages are stored in Room or displayed/exported in Logs.
 */
object LogRedactor {
  private val keyValueSecretRegex = Regex(
    "(?i)(api[_-]?hash|secret|password|passcode|token|auth[_-]?code|login[_-]?code|code|encryption[_-]?key|db[_-]?key|bearer|session)\\s*([:=])\\s*([^\\s,;\"'&]+)"
  )
  private val uriCredsRegex = Regex("(://)([^/@\\s:]+):([^/@\\s]+)@")
  private val tgLoginTokenRegex = Regex("(?i)(tg://login\\?token=)[^\\s\"'&]+")
  private val hexSecretRegex = Regex("\\b[0-9a-fA-F]{32,64}\\b")
  private val phoneRegex = Regex("(?<!\\d)\\+\\d{7,15}(?!\\d)")
  private val bearerHeaderRegex = Regex("(?i)\\bBearer\\s+[A-Za-z0-9\\-._~+/]+=*")

  fun redact(raw: String): String {
    if (raw.isEmpty()) return raw
    var output = raw
    output = uriCredsRegex.replace(output) { "${it.groupValues[1]}[REDACTED]@" }
    output = tgLoginTokenRegex.replace(output) { "${it.groupValues[1]}[REDACTED]" }
    output = bearerHeaderRegex.replace(output, "Bearer [REDACTED]")
    output = keyValueSecretRegex.replace(output) {
      "${it.groupValues[1]}${it.groupValues[2]}[REDACTED]"
    }
    output = hexSecretRegex.replace(output, "[REDACTED_HEX]")
    output = phoneRegex.replace(output, "[REDACTED_PHONE]")
    return output
  }
}
