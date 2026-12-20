package com.example.domain.util

import com.example.domain.model.LogCategory
import com.example.domain.model.LogDateFilter
import com.example.domain.model.LogEntryModel
import com.example.domain.model.LogExportFormat
import com.example.domain.model.LogSeverity
import com.example.security.LogRedactor
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.TimeZone

data class LogFilterCriteria(
  val query: String = "",
  val severity: LogSeverity? = null,
  val category: LogCategory? = null,
  val dateFilter: LogDateFilter = LogDateFilter.ALL,
  val customStartMillis: Long? = null,
  val customEndMillis: Long? = null
)

object LogFormatterAndFilter {
  fun filter(
    entries: List<LogEntryModel>,
    criteria: LogFilterCriteria,
    nowMillis: Long = System.currentTimeMillis(),
    timeZone: TimeZone = TimeZone.getDefault()
  ): List<LogEntryModel> {
    val needle = criteria.query.trim().lowercase(Locale.ROOT)
    val (minTs, maxTs) = computeDateBounds(criteria, nowMillis, timeZone)

    return entries.filter { entry ->
      val severityOk = criteria.severity == null || entry.severity == criteria.severity
      val categoryOk = criteria.category == null || entry.category == criteria.category
      val dateOk = (minTs == null || entry.timestampMillis >= minTs) &&
        (maxTs == null || entry.timestampMillis <= maxTs)
      val queryOk = needle.isEmpty() ||
        entry.message.lowercase(Locale.ROOT).contains(needle) ||
        entry.component.lowercase(Locale.ROOT).contains(needle) ||
        entry.event.lowercase(Locale.ROOT).contains(needle) ||
        entry.category.label.lowercase(Locale.ROOT).contains(needle) ||
        entry.tag.label.lowercase(Locale.ROOT).contains(needle) ||
        (entry.errorCode?.lowercase(Locale.ROOT)?.contains(needle) == true) ||
        (entry.diagnosticContext?.lowercase(Locale.ROOT)?.contains(needle) == true)
      severityOk && categoryOk && dateOk && queryOk
    }
  }

  private fun computeDateBounds(
    criteria: LogFilterCriteria,
    nowMillis: Long,
    timeZone: TimeZone
  ): Pair<Long?, Long?> = when (criteria.dateFilter) {
    LogDateFilter.ALL -> null to null
    LogDateFilter.LAST_24H -> (nowMillis - 24L * 60L * 60L * 1000L) to nowMillis
    LogDateFilter.LAST_7D -> (nowMillis - 7L * 24L * 60L * 60L * 1000L) to nowMillis
    LogDateFilter.TODAY -> {
      val cal = Calendar.getInstance(timeZone).apply {
        timeInMillis = nowMillis
        set(Calendar.HOUR_OF_DAY, 0)
        set(Calendar.MINUTE, 0)
        set(Calendar.SECOND, 0)
        set(Calendar.MILLISECOND, 0)
      }
      cal.timeInMillis to nowMillis
    }
    LogDateFilter.CUSTOM -> criteria.customStartMillis to criteria.customEndMillis
  }

  fun export(entries: List<LogEntryModel>, format: LogExportFormat): String = when (format) {
    LogExportFormat.PLAIN_TEXT -> formatPlainText(entries)
    LogExportFormat.JSON -> formatJson(entries)
  }

  fun formatPlainText(entries: List<LogEntryModel>): String {
    val isoFmt = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSSXXX", Locale.US)
    val sb = StringBuilder()
    sb.appendLine("# Conduit DM Diagnostic Log Export (Redacted)")
    sb.appendLine("# Entries: ${entries.size}")
    sb.appendLine()
    entries.forEach { entry ->
      val ts = isoFmt.format(Date(entry.timestampMillis))
      val msg = LogRedactor.redact(entry.message)
      val component = LogRedactor.redact(entry.component.ifBlank { entry.category.label })
      val event = LogRedactor.redact(entry.event.ifBlank { "log" })
      val code = entry.errorCode?.takeIf { it.isNotBlank() }?.let { " code=${LogRedactor.redact(it)}" }.orEmpty()
      val ctx = entry.diagnosticContext?.takeIf { it.isNotBlank() }?.let { " ctx={${LogRedactor.redact(it)}}" }.orEmpty()
      sb.appendLine("[$ts] [${entry.severity.label}] [${entry.category.label}] component=$component event=$event$code$ctx | $msg")
    }
    return sb.toString().trimEnd()
  }

  fun formatJson(entries: List<LogEntryModel>): String {
    val isoFmt = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSSXXX", Locale.US)
    val sb = StringBuilder()
    sb.appendLine("{")
    sb.appendLine("  \"application\": \"Conduit DM\",")
    sb.appendLine("  \"redacted\": true,")
    sb.appendLine("  \"count\": ${entries.size},")
    sb.appendLine("  \"entries\": [")
    entries.forEachIndexed { index, entry ->
      val comma = if (index < entries.lastIndex) "," else ""
      val ts = isoFmt.format(Date(entry.timestampMillis))
      val safeMsg = jsonEscape(LogRedactor.redact(entry.message))
      val safeComponent = jsonEscape(LogRedactor.redact(entry.component.ifBlank { entry.category.label }))
      val safeEvent = jsonEscape(LogRedactor.redact(entry.event.ifBlank { "log" }))
      val safeErr = entry.errorCode?.takeIf { it.isNotBlank() }?.let { "\"${jsonEscape(LogRedactor.redact(it))}\"" } ?: "null"
      val safeCtx = entry.diagnosticContext?.takeIf { it.isNotBlank() }?.let { "\"${jsonEscape(LogRedactor.redact(it))}\"" } ?: "null"
      sb.appendLine("    {")
      sb.appendLine("      \"id\": ${entry.id},")
      sb.appendLine("      \"timestamp\": \"$ts\",")
      sb.appendLine("      \"timestampMillis\": ${entry.timestampMillis},")
      sb.appendLine("      \"severity\": \"${entry.severity.name}\",")
      sb.appendLine("      \"category\": \"${entry.category.name}\",")
      sb.appendLine("      \"categoryLabel\": \"${jsonEscape(entry.category.label)}\",")
      sb.appendLine("      \"component\": \"$safeComponent\",")
      sb.appendLine("      \"event\": \"$safeEvent\",")
      sb.appendLine("      \"errorCode\": $safeErr,")
      sb.appendLine("      \"diagnosticContext\": $safeCtx,")
      sb.appendLine("      \"message\": \"$safeMsg\"")
      sb.appendLine("    }$comma")
    }
    sb.appendLine("  ]")
    sb.append("}")
    return sb.toString()
  }

  private fun jsonEscape(raw: String): String {
    val out = StringBuilder(raw.length + 8)
    for (ch in raw) {
      when (ch) {
        '\\' -> out.append("\\\\")
        '"' -> out.append("\\\"")
        '\b' -> out.append("\\b")
        '\u000C' -> out.append("\\f")
        '\n' -> out.append("\\n")
        '\r' -> out.append("\\r")
        '\t' -> out.append("\\t")
        else -> {
          if (ch.code < 0x20) {
            out.append("\\u").append(ch.code.toString(16).padStart(4, '0'))
          } else {
            out.append(ch)
          }
        }
      }
    }
    return out.toString()
  }
}
