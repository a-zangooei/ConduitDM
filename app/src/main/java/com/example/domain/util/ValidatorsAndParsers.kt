package com.example.domain.util

import com.example.domain.model.ProxyCategory
import com.example.domain.model.ProxyProtocol
import java.io.File
import java.net.URI
import java.net.URLDecoder
import java.util.Calendar

data class ParsedProxyUri(
  val label: String,
  val protocol: ProxyProtocol,
  val category: ProxyCategory,
  val host: String,
  val port: Int,
  val username: String = "",
  val secret: String? = null
)

object ProxyUriParser {
  fun parse(raw: String): Result<ParsedProxyUri> {
    val trimmed = raw.trim()
    if (trimmed.isEmpty()) {
      return Result.failure(IllegalArgumentException("Proxy URI cannot be empty."))
    }

    return try {
      val uri = URI(trimmed)
      val scheme = uri.scheme?.lowercase()
        ?: return Result.failure(IllegalArgumentException("Missing URI scheme."))

      when {
        scheme == "tg" || (uri.host?.lowercase() in setOf("t.me", "telegram.me") && uri.path?.startsWith("/proxy") == true) -> {
          parseTelegramProxyQuery(uri.rawQuery ?: "")
        }
        scheme == "socks5" || scheme == "socks" -> parseStandardUri(uri, ProxyProtocol.SOCKS5)
        scheme == "http" -> parseStandardUri(uri, ProxyProtocol.HTTP)
        scheme == "https" -> parseStandardUri(uri, ProxyProtocol.HTTPS)
        scheme == "vless" -> parseTunnelUri(uri, ProxyProtocol.VLESS, trimmed)
        scheme == "vmess" -> parseVmessPlaceholder(trimmed)
        scheme == "ss" -> parseTunnelUri(uri, ProxyProtocol.SHADOWSOCKS, trimmed)
        scheme == "trojan" -> parseTunnelUri(uri, ProxyProtocol.TROJAN, trimmed)
        scheme == "hysteria2" || scheme == "hy2" -> parseTunnelUri(uri, ProxyProtocol.HYSTERIA2, trimmed)
        scheme == "tuic" -> parseTunnelUri(uri, ProxyProtocol.TUIC, trimmed)
        scheme == "wireguard" || scheme == "wg" -> parseTunnelUri(uri, ProxyProtocol.WIREGUARD, trimmed)
        else -> Result.failure(IllegalArgumentException("Unsupported scheme: $scheme"))
      }
    } catch (e: Exception) {
      Result.failure(IllegalArgumentException("Invalid proxy URI syntax: ${e.message ?: "parse error"}"))
    }
  }

  private fun parseTelegramProxyQuery(rawQuery: String): Result<ParsedProxyUri> {
    val params = parseQueryParams(rawQuery)
    val host = params["server"]?.trim().orEmpty()
    val port = params["port"]?.toIntOrNull()
    val secret = params["secret"]?.trim()
    if (host.isEmpty() || port == null || port !in 1..65535) {
      return Result.failure(IllegalArgumentException("MTProto link must include valid server and port."))
    }
    return Result.success(
      ParsedProxyUri(
        label = "MTProto $host",
        protocol = ProxyProtocol.MTPROTO,
        category = ProxyCategory.TELEGRAM_PROXY,
        host = host,
        port = port,
        secret = secret?.takeIf { it.isNotEmpty() }
      )
    )
  }

  private fun parseStandardUri(uri: URI, protocol: ProxyProtocol): Result<ParsedProxyUri> {
    val host = uri.host?.trim().orEmpty()
    val port = if (uri.port > 0) uri.port else protocol.defaultPort
    if (host.isEmpty() || port !in 1..65535) {
      return Result.failure(IllegalArgumentException("Proxy link must include a valid host and port."))
    }
    val userInfo = uri.rawUserInfo?.split(":", limit = 2)
    val username = userInfo?.getOrNull(0)?.let { urlDecode(it) }.orEmpty()
    val password = userInfo?.getOrNull(1)?.let { urlDecode(it) }
    val label = uri.rawFragment?.takeIf { it.isNotBlank() }?.let { urlDecode(it) } ?: "${protocol.label} $host"
    return Result.success(
      ParsedProxyUri(
        label = label,
        protocol = protocol,
        category = protocol.category,
        host = host,
        port = port,
        username = username,
        secret = password?.takeIf { it.isNotEmpty() }
      )
    )
  }

  private fun parseTunnelUri(uri: URI, protocol: ProxyProtocol, fullRaw: String): Result<ParsedProxyUri> {
    val host = uri.host?.trim().orEmpty()
    val port = if (uri.port > 0) uri.port else protocol.defaultPort
    val label = uri.rawFragment?.takeIf { it.isNotBlank() }?.let { urlDecode(it) } ?: "${protocol.label} $host"
    if (host.isEmpty()) {
      return Result.failure(IllegalArgumentException("Tunnel link must include a valid server host."))
    }
    return Result.success(
      ParsedProxyUri(
        label = label,
        protocol = protocol,
        category = ProxyCategory.TUNNEL,
        host = host,
        port = port,
        secret = fullRaw
      )
    )
  }

  private fun parseVmessPlaceholder(fullRaw: String): Result<ParsedProxyUri> {
    val payload = fullRaw.removePrefix("vmess://").removePrefix("VMESS://").trim()
    if (payload.length < 8) {
      return Result.failure(IllegalArgumentException("VMess link payload appears incomplete."))
    }
    return Result.success(
      ParsedProxyUri(
        label = "VMess Profile",
        protocol = ProxyProtocol.VMESS,
        category = ProxyCategory.TUNNEL,
        host = "imported.vmess.pending",
        port = ProxyProtocol.VMESS.defaultPort,
        secret = fullRaw
      )
    )
  }

  private fun parseQueryParams(rawQuery: String): Map<String, String> {
    if (rawQuery.isBlank()) return emptyMap()
    return rawQuery.split("&").mapNotNull { pair ->
      val idx = pair.indexOf('=')
      if (idx <= 0) null
      else urlDecode(pair.substring(0, idx)).lowercase() to urlDecode(pair.substring(idx + 1))
    }.toMap()
  }

  private fun urlDecode(value: String): String =
    URLDecoder.decode(value, Charsets.UTF_8.name())
}

object CredentialValidator {
  private val hex32Regex = Regex("^[0-9a-fA-F]{32}$")
  private val hostRegex = Regex("^[a-zA-Z0-9._:\\[\\]-]+$")

  fun validateApiId(raw: String): Result<Int> {
    val id = raw.trim().toIntOrNull()
    return if (id != null && id > 0) Result.success(id)
    else Result.failure(IllegalArgumentException("API ID must be a positive integer."))
  }

  fun validateApiHash(raw: String): Result<String> {
    val clean = raw.trim()
    return if (hex32Regex.matches(clean)) Result.success(clean)
    else Result.failure(IllegalArgumentException("API Hash must be a 32-character hex string."))
  }

  fun validateHost(raw: String): Result<String> {
    val clean = raw.trim()
    return if (clean.isNotEmpty() && hostRegex.matches(clean)) Result.success(clean)
    else Result.failure(IllegalArgumentException("Enter a valid hostname or IP address."))
  }

  fun validatePort(raw: String): Result<Int> {
    val port = raw.trim().toIntOrNull()
    return if (port != null && port in 1..65535) Result.success(port)
    else Result.failure(IllegalArgumentException("Port must be between 1 and 65535."))
  }
}

object PathConfinement {
  /**
   * Resolves a user-provided relative file name strictly inside [baseDir].
   * Blocks directory traversal sequences (e.g., "../", absolute paths).
   */
  fun resolveSafeChild(baseDir: File, fileName: String): Result<File> {
    val sanitized = fileName.trim()
    if (sanitized.isEmpty() || sanitized == "." || sanitized == ".." || sanitized.contains('\u0000')) {
      return Result.failure(IllegalArgumentException("Invalid file name."))
    }
    return try {
      val baseCanonical = baseDir.canonicalFile
      val target = File(baseCanonical, sanitized).canonicalFile
      val basePrefix = if (baseCanonical.path.endsWith(File.separator)) {
        baseCanonical.path
      } else {
        baseCanonical.path + File.separator
      }
      if (!target.path.startsWith(basePrefix)) {
        Result.failure(IllegalArgumentException("Path escapes managed download directory."))
      } else {
        Result.success(target)
      }
    } catch (e: Exception) {
      Result.failure(IllegalArgumentException("Failed to resolve safe path: ${e.message}"))
    }
  }
}

object ScheduleEvaluator {
  /**
   * Evaluates whether a schedule rule is active at the given [timeMillis].
   * Supports overnight windows (e.g., 23:00 -> 05:00).
   */
  fun isWindowActiveNow(
    startMinuteOfDay: Int,
    endMinuteOfDay: Int,
    daysOfWeekMask: Int,
    timeMillis: Long = System.currentTimeMillis()
  ): Boolean {
    if (daysOfWeekMask == 0) return false
    val cal = Calendar.getInstance().apply { timeInMillis = timeMillis }
    val calDay = cal.get(Calendar.DAY_OF_WEEK)
    val bitIndex = when (calDay) {
      Calendar.MONDAY -> 0
      Calendar.TUESDAY -> 1
      Calendar.WEDNESDAY -> 2
      Calendar.THURSDAY -> 3
      Calendar.FRIDAY -> 4
      Calendar.SATURDAY -> 5
      Calendar.SUNDAY -> 6
      else -> 0
    }
    val todayAllowed = (daysOfWeekMask and (1 shl bitIndex)) != 0
    val nowMinutes = cal.get(Calendar.HOUR_OF_DAY) * 60 + cal.get(Calendar.MINUTE)

    return if (startMinuteOfDay <= endMinuteOfDay) {
      todayAllowed && nowMinutes in startMinuteOfDay..endMinuteOfDay
    } else {
      val prevBit = (bitIndex + 6) % 7
      val prevAllowed = (daysOfWeekMask and (1 shl prevBit)) != 0
      (todayAllowed && nowMinutes >= startMinuteOfDay) || (prevAllowed && nowMinutes <= endMinuteOfDay)
    }
  }
}
