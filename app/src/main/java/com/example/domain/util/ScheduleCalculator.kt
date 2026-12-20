package com.example.domain.util

import com.example.domain.model.BatterySnapshot
import com.example.domain.model.NetworkSnapshot
import com.example.domain.model.NextScheduledRunInfo
import com.example.domain.model.ScheduleNetworkMode
import com.example.domain.model.ScheduleRuleModel
import com.example.domain.model.ScheduleType
import com.example.domain.model.SystemConditionSnapshot
import java.util.Calendar
import java.util.Locale
import java.util.TimeZone

/**
 * Pure, clock- and timezone-injectable scheduling calculator and condition evaluator.
 * Uses java.util.Calendar/TimeZone so it works consistently on all API levels (minSdk 26+).
 */
object ScheduleCalculator {

  private const val MIN_REPEAT_MINUTES = 15
  private const val MINUTE_MS = 60_000L
  private const val DAY_MS = 86_400_000L

  data class ConditionEvaluation(
    val satisfied: Boolean,
    val failureReason: String? = null
  )

  fun resolveTimeZone(timezoneId: String?): TimeZone {
    if (timezoneId.isNullOrBlank()) return TimeZone.getDefault()
    return TimeZone.getTimeZone(timezoneId)
  }

  fun localDateIso(timeMillis: Long, timezone: TimeZone = TimeZone.getDefault()): String {
    val cal = Calendar.getInstance(timezone).apply { timeInMillis = timeMillis }
    val year = cal.get(Calendar.YEAR)
    val month = cal.get(Calendar.MONTH) + 1
    val day = cal.get(Calendar.DAY_OF_MONTH)
    return String.format(Locale.US, "%04d-%02d-%02d", year, month, day)
  }

  /**
   * Returns day-of-week bit index where Monday = 0 .. Sunday = 6 (matches ScheduleRuleModel.daysOfWeekMask).
   */
  fun dayBitIndex(calendarDayOfWeek: Int): Int = when (calendarDayOfWeek) {
    Calendar.MONDAY -> 0
    Calendar.TUESDAY -> 1
    Calendar.WEDNESDAY -> 2
    Calendar.THURSDAY -> 3
    Calendar.FRIDAY -> 4
    Calendar.SATURDAY -> 5
    Calendar.SUNDAY -> 6
    else -> 0
  }

  fun isDayEnabled(mask: Int, bitIndex: Int): Boolean = ((mask ushr bitIndex) and 1) == 1

  fun windowDurationMinutes(startMinuteOfDay: Int, endMinuteOfDay: Int): Int {
    val s = startMinuteOfDay.coerceIn(0, 1439)
    val e = endMinuteOfDay.coerceIn(0, 1439)
    return when {
      s == e -> 1440
      e > s -> e - s
      else -> (1440 - s) + e
    }
  }

  /**
   * Computes a stable idempotent key representing the currently active or scheduled window instance
   * for duplicate execution prevention.
   */
  fun computeWindowKey(
    rule: ScheduleRuleModel,
    nowMillis: Long,
    timezone: TimeZone = resolveTimeZone(rule.timezoneId)
  ): String {
    return when (rule.scheduleType) {
      ScheduleType.ONE_TIME -> {
        val trigger = rule.oneTimeTriggerMillis ?: nowMillis
        "once:${rule.id}:$trigger"
      }
      ScheduleType.REPEATING -> {
        val intervalMs = rule.repeatIntervalMinutes.coerceAtLeast(MIN_REPEAT_MINUTES) * MINUTE_MS
        val anchor = rule.oneTimeTriggerMillis ?: rule.createdAtMillis
        val bucket = if (nowMillis >= anchor) (nowMillis - anchor) / intervalMs else 0L
        "rep:${rule.id}:${timezone.id}:$bucket"
      }
      ScheduleType.DAILY, ScheduleType.WEEKLY -> {
        val startCal = Calendar.getInstance(timezone).apply { timeInMillis = nowMillis }
        val minuteOfDay = startCal.get(Calendar.HOUR_OF_DAY) * 60 + startCal.get(Calendar.MINUTE)
        val isOvernight = rule.endMinuteOfDay < rule.startMinuteOfDay
        if (isOvernight && minuteOfDay < rule.endMinuteOfDay) {
          startCal.add(Calendar.DAY_OF_MONTH, -1)
        }
        val dateStr = localDateIso(startCal.timeInMillis, timezone)
        "${rule.scheduleType.name.lowercase(Locale.US)}:${rule.id}:${timezone.id}:$dateStr:${rule.startMinuteOfDay}-${rule.endMinuteOfDay}"
      }
    }
  }

  /**
   * Returns true if [nowMillis] falls inside the schedule's active window in [timezone].
   */
  fun isWindowActive(
    rule: ScheduleRuleModel,
    nowMillis: Long,
    timezone: TimeZone = resolveTimeZone(rule.timezoneId)
  ): Boolean {
    if (!rule.isEnabled) return false
    return when (rule.scheduleType) {
      ScheduleType.ONE_TIME -> {
        val trigger = rule.oneTimeTriggerMillis ?: return false
        val endMillis = trigger + windowDurationMinutes(rule.startMinuteOfDay, rule.endMinuteOfDay) * MINUTE_MS
        nowMillis in trigger until endMillis
      }
      ScheduleType.REPEATING -> {
        val intervalMs = rule.repeatIntervalMinutes.coerceAtLeast(MIN_REPEAT_MINUTES) * MINUTE_MS
        val anchor = rule.oneTimeTriggerMillis ?: rule.createdAtMillis
        if (nowMillis < anchor) return false
        val durationMs = windowDurationMinutes(rule.startMinuteOfDay, rule.endMinuteOfDay)
          .coerceAtMost(rule.repeatIntervalMinutes.coerceAtLeast(MIN_REPEAT_MINUTES)) * MINUTE_MS
        val offsetInCycle = (nowMillis - anchor) % intervalMs
        offsetInCycle < durationMs
      }
      ScheduleType.DAILY -> {
        isMinuteInWindow(rule.startMinuteOfDay, rule.endMinuteOfDay, nowMillis, timezone, dayMask = 0b1111111)
      }
      ScheduleType.WEEKLY -> {
        isMinuteInWindow(rule.startMinuteOfDay, rule.endMinuteOfDay, nowMillis, timezone, dayMask = rule.daysOfWeekMask)
      }
    }
  }

  private fun isMinuteInWindow(
    startMinute: Int,
    endMinute: Int,
    nowMillis: Long,
    timezone: TimeZone,
    dayMask: Int
  ): Boolean {
    val s = startMinute.coerceIn(0, 1439)
    val e = endMinute.coerceIn(0, 1439)
    val cal = Calendar.getInstance(timezone).apply { timeInMillis = nowMillis }
    val minuteOfDay = cal.get(Calendar.HOUR_OF_DAY) * 60 + cal.get(Calendar.MINUTE)
    val todayBit = dayBitIndex(cal.get(Calendar.DAY_OF_WEEK))
    val yesterdayBit = (todayBit + 6) % 7

    return when {
      s == e -> isDayEnabled(dayMask, todayBit)
      e > s -> isDayEnabled(dayMask, todayBit) && minuteOfDay in s until e
      else -> {
        // Overnight window (e.g., 23:00 -> 05:00)
        (minuteOfDay >= s && isDayEnabled(dayMask, todayBit)) ||
          (minuteOfDay < e && isDayEnabled(dayMask, yesterdayBit))
      }
    }
  }

  /**
   * Computes the next future trigger timestamp strictly after [nowMillis] for [rule].
   * Returns null if disabled, expired ONE_TIME, or no day bits are selected.
   */
  fun computeNextRunAtMillis(
    rule: ScheduleRuleModel,
    nowMillis: Long,
    timezone: TimeZone = resolveTimeZone(rule.timezoneId)
  ): Long? {
    if (!rule.isEnabled) return null
    return when (rule.scheduleType) {
      ScheduleType.ONE_TIME -> {
        val trigger = rule.oneTimeTriggerMillis ?: return null
        if (trigger > nowMillis) trigger else null
      }
      ScheduleType.REPEATING -> {
        val intervalMs = rule.repeatIntervalMinutes.coerceAtLeast(MIN_REPEAT_MINUTES) * MINUTE_MS
        val anchor = rule.oneTimeTriggerMillis ?: rule.createdAtMillis
        if (nowMillis < anchor) {
          anchor
        } else {
          val elapsed = nowMillis - anchor
          val nextSteps = (elapsed / intervalMs) + 1L
          anchor + nextSteps * intervalMs
        }
      }
      ScheduleType.DAILY -> findNextCalendarRun(
        startMinute = rule.startMinuteOfDay,
        dayMask = 0b1111111,
        nowMillis = nowMillis,
        timezone = timezone
      )
      ScheduleType.WEEKLY -> findNextCalendarRun(
        startMinute = rule.startMinuteOfDay,
        dayMask = rule.daysOfWeekMask,
        nowMillis = nowMillis,
        timezone = timezone
      )
    }
  }

  private fun findNextCalendarRun(
    startMinute: Int,
    dayMask: Int,
    nowMillis: Long,
    timezone: TimeZone
  ): Long? {
    if (dayMask and 0b1111111 == 0) return null
    val hour = (startMinute.coerceIn(0, 1439)) / 60
    val minute = (startMinute.coerceIn(0, 1439)) % 60
    val probe = Calendar.getInstance(timezone).apply {
      timeInMillis = nowMillis
      set(Calendar.SECOND, 0)
      set(Calendar.MILLISECOND, 0)
      set(Calendar.HOUR_OF_DAY, hour)
      set(Calendar.MINUTE, minute)
    }
    for (dayOffset in 0..8) {
      val candidate = (probe.clone() as Calendar).apply {
        add(Calendar.DAY_OF_MONTH, dayOffset)
      }
      val bit = dayBitIndex(candidate.get(Calendar.DAY_OF_WEEK))
      if (isDayEnabled(dayMask, bit) && candidate.timeInMillis > nowMillis) {
        return candidate.timeInMillis
      }
    }
    return null
  }

  /**
   * Computes the next local midnight reset timestamp in [timezone].
   */
  fun nextLocalMidnightMillis(nowMillis: Long, timezone: TimeZone = TimeZone.getDefault()): Long {
    val cal = Calendar.getInstance(timezone).apply {
      timeInMillis = nowMillis
      add(Calendar.DAY_OF_MONTH, 1)
      set(Calendar.HOUR_OF_DAY, 0)
      set(Calendar.MINUTE, 0)
      set(Calendar.SECOND, 0)
      set(Calendar.MILLISECOND, 0)
    }
    return cal.timeInMillis
  }

  /**
   * Identifies schedules whose persisted [ScheduleRuleModel.nextRunAtMillis] fell in the past
   * while the device was off or in Doze and are no longer inside their active window.
   */
  fun detectMissedSchedules(
    rules: List<ScheduleRuleModel>,
    nowMillis: Long,
    timezone: TimeZone = TimeZone.getDefault()
  ): List<ScheduleRuleModel> = rules.filter { rule ->
    if (!rule.isEnabled) return@filter false
    val expected = rule.nextRunAtMillis ?: return@filter false
    expected < nowMillis &&
      !isWindowActive(rule, nowMillis, timezone) &&
      rule.lastTriggeredAtMillis?.let { it < expected } != false
  }

  /**
   * Evaluates network, battery, storage, and daily transfer conditions against a rule or policy.
   */
  fun evaluateConditions(
    snapshot: SystemConditionSnapshot,
    networkMode: ScheduleNetworkMode,
    requireCharging: Boolean,
    pauseInBatterySaver: Boolean,
    minStorageMb: Int,
    ruleMaxDailyTransferMb: Int = 0
  ): ConditionEvaluation {
    if (!snapshot.network.isConnected) {
      return ConditionEvaluation(false, "Offline — waiting for network")
    }
    when (networkMode) {
      ScheduleNetworkMode.WIFI_ONLY -> {
        if (!snapshot.network.isWifi) {
          return ConditionEvaluation(false, "Waiting for Wi-Fi connection")
        }
      }
      ScheduleNetworkMode.UNMETERED_ONLY -> {
        if (snapshot.network.isMetered) {
          return ConditionEvaluation(false, "Waiting for unmetered network")
        }
      }
      ScheduleNetworkMode.ANY -> Unit
    }
    if (requireCharging && !snapshot.battery.isCharging) {
      return ConditionEvaluation(false, "Waiting for charger")
    }
    if (pauseInBatterySaver && snapshot.battery.isPowerSaveMode) {
      return ConditionEvaluation(false, "Paused while Battery Saver is enabled")
    }
    if (minStorageMb > 0 && snapshot.availableStorageBytes > 0L) {
      val requiredBytes = minStorageMb.toLong() * 1024L * 1024L
      if (snapshot.availableStorageBytes < requiredBytes) {
        return ConditionEvaluation(
          false,
          "Insufficient storage (${snapshot.availableStorageMb} MB free, need $minStorageMb MB)"
        )
      }
    }
    val effectiveLimitBytes = when {
      ruleMaxDailyTransferMb > 0 -> ruleMaxDailyTransferMb.toLong() * 1024L * 1024L
      else -> snapshot.dailyLimitBytes
    }
    if (effectiveLimitBytes > 0L && snapshot.todayTransferredBytes >= effectiveLimitBytes) {
      return ConditionEvaluation(
        false,
        "Daily transfer limit reached (${effectiveLimitBytes / (1024L * 1024L)} MB)"
      )
    }
    return ConditionEvaluation(true)
  }

  /**
   * Convenience overload for unit tests passing individual primitives.
   */
  fun evaluateConditions(
    network: NetworkSnapshot,
    battery: BatterySnapshot,
    availableStorageBytes: Long,
    todayTransferredBytes: Long,
    dailyLimitBytes: Long,
    networkMode: ScheduleNetworkMode,
    requireCharging: Boolean,
    pauseInBatterySaver: Boolean,
    minStorageMb: Int
  ): ConditionEvaluation = evaluateConditions(
    snapshot = SystemConditionSnapshot(
      network = network,
      battery = battery,
      availableStorageBytes = availableStorageBytes,
      todayTransferredBytes = todayTransferredBytes,
      dailyLimitBytes = dailyLimitBytes
    ),
    networkMode = networkMode,
    requireCharging = requireCharging,
    pauseInBatterySaver = pauseInBatterySaver,
    minStorageMb = minStorageMb
  )

  fun findNextScheduledRun(
    rules: List<ScheduleRuleModel>,
    nowMillis: Long,
    timezone: TimeZone = TimeZone.getDefault()
  ): NextScheduledRunInfo? {
    val activeRule = rules.firstOrNull { rule ->
      rule.isEnabled && isWindowActive(rule, nowMillis, timezone)
    }
    val candidates = rules.filter { it.isEnabled }.mapNotNull { rule ->
      val next = computeNextRunAtMillis(rule, nowMillis, timezone) ?: return@mapNotNull null
      NextScheduledRunInfo(
        scheduleId = rule.id,
        label = rule.label,
        scheduleType = rule.scheduleType,
        triggerAtMillis = next,
        timezoneId = timezone.id,
        isActiveNow = activeRule?.id == rule.id
      )
    }
    if (activeRule != null) {
      val matchingNext = candidates.firstOrNull { it.scheduleId == activeRule.id }
      return matchingNext ?: NextScheduledRunInfo(
        scheduleId = activeRule.id,
        label = activeRule.label,
        scheduleType = activeRule.scheduleType,
        triggerAtMillis = nowMillis,
        timezoneId = timezone.id,
        isActiveNow = true
      )
    }
    return candidates.minByOrNull { it.triggerAtMillis }
  }

  /**
   * Formats a compact human-readable label for approximate delay (e.g., "in 2h 15m", "in 40m", "Now").
   */
  fun formatApproximateEta(triggerAtMillis: Long, nowMillis: Long): String {
    val diffMs = triggerAtMillis - nowMillis
    if (diffMs <= MINUTE_MS) return "Within 1 min"
    val totalMinutes = diffMs / MINUTE_MS
    val days = totalMinutes / (24 * 60)
    val hours = (totalMinutes % (24 * 60)) / 60
    val minutes = totalMinutes % 60
    return when {
      days > 0 -> "in ${days}d ${hours}h"
      hours > 0 && minutes > 0 -> "in ${hours}h ${minutes}m"
      hours > 0 -> "in ${hours}h"
      else -> "in ${minutes}m"
    }
  }
}
