package com.example.domain.util

import com.example.domain.model.ProxyCategory
import com.example.domain.model.ProxyProtocol
import java.io.File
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
    return ProxyConfigCodec.parseShareLinkStructural(raw).map { cfg ->
      ParsedProxyUri(
        label = cfg.label,
        protocol = cfg.protocol,
        category = cfg.category,
        host = cfg.host,
        port = cfg.port,
        username = cfg.username,
        secret = cfg.password.ifBlank { cfg.secret }.ifBlank { cfg.rawSourceUri }.takeIf { it.isNotEmpty() }
      )
    }
  }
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
