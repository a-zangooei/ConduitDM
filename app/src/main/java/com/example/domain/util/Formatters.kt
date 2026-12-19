package com.example.domain.util

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

object Formatters {
  private val timeFormat = ThreadLocal.withInitial {
    SimpleDateFormat("HH:mm:ss", Locale.US)
  }
  private val dateTimeFormat = ThreadLocal.withInitial {
    SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US)
  }
  private val isoDateFormat = ThreadLocal.withInitial {
    SimpleDateFormat("yyyy-MM-dd", Locale.US)
  }

  fun formatBytes(bytes: Long): String {
    if (bytes <= 0L) return "0 B"
    val units = arrayOf("B", "KB", "MB", "GB", "TB")
    var value = bytes.toDouble()
    var unitIdx = 0
    while (value >= 1024.0 && unitIdx < units.lastIndex) {
      value /= 1024.0
      unitIdx++
    }
    return if (unitIdx == 0) {
      "${bytes} B"
    } else {
      String.format(Locale.US, "%.1f %s", value, units[unitIdx])
    }
  }

  fun formatSpeedKbps(kbps: Int): String {
    if (kbps <= 0) return "Unlimited"
    return if (kbps >= 1024) {
      String.format(Locale.US, "%.1f MB/s", kbps / 1024.0)
    } else {
      "$kbps KB/s"
    }
  }

  fun formatBytesPerSecond(bytesPerSec: Long): String {
    if (bytesPerSec <= 0L) return "0 B/s"
    return "${formatBytes(bytesPerSec)}/s"
  }

  fun formatEta(seconds: Long?): String {
    if (seconds == null || seconds <= 0L) return "--"
    val h = seconds / 3600L
    val m = (seconds % 3600L) / 60L
    val s = seconds % 60L
    return when {
      h > 0L -> String.format(Locale.US, "%dh %02dm", h, m)
      m > 0L -> String.format(Locale.US, "%dm %02ds", m, s)
      else -> "${s}s"
    }
  }

  fun formatDurationShort(millis: Long): String {
    if (millis <= 0L) return "0s"
    val totalSec = millis / 1000L
    val h = totalSec / 3600L
    val m = (totalSec % 3600L) / 60L
    val s = totalSec % 60L
    return when {
      h > 0L -> String.format(Locale.US, "%dh %02dm", h, m)
      m > 0L -> String.format(Locale.US, "%dm %02ds", m, s)
      else -> "${s}s"
    }
  }

  fun formatMinuteOfDay(minuteOfDay: Int): String {
    val safe = ((minuteOfDay % 1440) + 1440) % 1440
    val h = safe / 60
    val m = safe % 60
    return String.format(Locale.US, "%02d:%02d", h, m)
  }

  fun formatTime(millis: Long): String = timeFormat.get()?.format(Date(millis)) ?: ""

  fun formatDateTime(millis: Long): String = dateTimeFormat.get()?.format(Date(millis)) ?: ""

  fun todayIso(millis: Long = System.currentTimeMillis()): String =
    isoDateFormat.get()?.format(Date(millis)) ?: "1970-01-01"

  fun formatDaysMask(mask: Int): String {
    val labels = listOf("M", "T", "W", "T", "F", "S", "S")
    val active = labels.mapIndexedNotNull { index, label ->
      if ((mask and (1 shl index)) != 0) label else null
    }
    return when {
      active.size == 7 -> "Every day"
      mask == 0b0011111 -> "Weekdays"
      mask == 0b1100000 -> "Weekends"
      active.isEmpty() -> "No days"
      else -> active.joinToString(" ")
    }
  }

  fun maskApiHash(hash: String): String {
    val clean = hash.trim()
    return if (clean.length <= 8) "••••••••" else "${clean.take(4)}••••${clean.takeLast(4)}"
  }

  fun maskPhone(phone: String): String {
    val clean = phone.trim()
    if (clean.isEmpty()) return "Not linked"
    if (clean.length <= 4) return "••••"
    return "${clean.take(3)}••••${clean.takeLast(2)}"
  }
}
