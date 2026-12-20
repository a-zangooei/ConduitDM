package com.example.domain.model

enum class ScheduleType(val label: String) {
  ONE_TIME("One-Time"),
  DAILY("Daily"),
  WEEKLY("Weekly"),
  REPEATING("Repeating")
}

enum class ScheduleNetworkMode(val label: String) {
  WIFI_ONLY("Wi-Fi Only"),
  UNMETERED_ONLY("Unmetered"),
  ANY("Any Network")
}

enum class AutomationTriggerType(val label: String) {
  SCHEDULE_WINDOW_START("Schedule Start"),
  SCHEDULE_WINDOW_END("Schedule End"),
  CONNECTIVITY_RESTORED("Network Restored"),
  WIFI_CONNECTED("Wi-Fi Connected"),
  CHARGING_STARTED("Charging Started"),
  BATTERY_SAVER_ON("Battery Saver On"),
  BATTERY_SAVER_OFF("Battery Saver Off"),
  DAILY_LIMIT_REACHED("Daily Limit Hit"),
  STORAGE_LOW("Storage Low"),
  MANUAL("Manual Run")
}

enum class AutomationActionType(val label: String) {
  START_QUEUE("Start Queue"),
  RESUME_HELD("Resume Held"),
  PAUSE_QUEUE("Pause Queue"),
  PAUSE_ACTIVE_ONLY("Pause Active"),
  RETRY_FAILED("Retry Failed"),
  NOTIFY_ONLY("Log / Notify")
}

enum class SchedulerEventSource(val label: String) {
  SCHEDULE("Schedule"),
  RULE("Rule"),
  POLICY("Policy")
}

enum class SchedulerEventType(val label: String) {
  TRIGGERED("Triggered"),
  EXECUTED("Executed"),
  SKIPPED_CONDITION("Skipped (Condition)"),
  SKIPPED_MISSED("Skipped (Missed)"),
  SKIPPED_DUPLICATE("Skipped (Duplicate)"),
  PAUSED_DAILY_LIMIT("Paused (Daily Limit)"),
  PAUSED_BATTERY_SAVER("Paused (Battery Saver)"),
  PAUSED_WINDOW_ENDED("Paused (Window Ended)"),
  PAUSED_CONDITION("Paused (Condition)"),
  RESUMED_CONNECTIVITY("Resumed (Network)"),
  RESUMED_MIDNIGHT_RESET("Reset (Midnight)"),
  RESCHEDULED_TIMEZONE("Rescheduled (TZ)"),
  RESCHEDULED_REBOOT("Rescheduled (Reboot)")
}

enum class SchedulerEventOutcome(val label: String) {
  SUCCESS("Success"),
  SKIPPED("Skipped"),
  PAUSED("Paused"),
  FAILED("Failed")
}

data class AutomationRuleModel(
  val id: Long = 0,
  val label: String,
  val isEnabled: Boolean = true,
  val triggerType: AutomationTriggerType = AutomationTriggerType.SCHEDULE_WINDOW_START,
  val linkedScheduleId: Long? = null,
  val networkMode: ScheduleNetworkMode = ScheduleNetworkMode.WIFI_ONLY,
  val requireCharging: Boolean = false,
  val pauseInBatterySaver: Boolean = true,
  val minStorageMb: Int = 512,
  val maxDailyTransferMb: Int = 0,
  val requireActiveScheduleWindow: Boolean = false,
  val actionType: AutomationActionType = AutomationActionType.START_QUEUE,
  val speedCapKbps: Int = 0,
  val maxConcurrent: Int = 0,
  val lastExecutedAtMillis: Long? = null,
  val createdAtMillis: Long = System.currentTimeMillis(),
  val updatedAtMillis: Long = createdAtMillis
)

data class SchedulerExecutionEventModel(
  val id: Long = 0,
  val sourceType: SchedulerEventSource,
  val sourceId: Long? = null,
  val sourceLabel: String,
  val eventType: SchedulerEventType,
  val windowKey: String? = null,
  val outcome: SchedulerEventOutcome,
  val detail: String,
  val executedAtMillis: Long = System.currentTimeMillis()
)

data class BatterySnapshot(
  val isCharging: Boolean = false,
  val levelPercent: Int = 100,
  val isPowerSaveMode: Boolean = false
)

data class SystemConditionSnapshot(
  val network: NetworkSnapshot = NetworkSnapshot(),
  val battery: BatterySnapshot = BatterySnapshot(),
  val availableStorageBytes: Long = 0L,
  val todayTransferredBytes: Long = 0L,
  val dailyLimitBytes: Long = 0L,
  val timezoneId: String = "UTC",
  val evaluatedAtMillis: Long = System.currentTimeMillis()
) {
  val availableStorageMb: Long get() = availableStorageBytes / (1024L * 1024L)
  val isDailyLimitReached: Boolean get() = dailyLimitBytes > 0L && todayTransferredBytes >= dailyLimitBytes
}

data class NextScheduledRunInfo(
  val scheduleId: Long,
  val label: String,
  val scheduleType: ScheduleType,
  val triggerAtMillis: Long,
  val timezoneId: String,
  val isActiveNow: Boolean
)

data class SchedulerRuntimeState(
  val nextRun: NextScheduledRunInfo? = null,
  val activeScheduleLabels: List<String> = emptyList(),
  val conditions: SystemConditionSnapshot = SystemConditionSnapshot(),
  val activeHoldReason: String? = null,
  val isBatterySaverPaused: Boolean = false,
  val isDailyLimitPaused: Boolean = false,
  val isWindowRestrictedPaused: Boolean = false,
  val isConnectivityPaused: Boolean = false,
  val lastReconcileNote: String? = null,
  val lastEvaluatedAtMillis: Long? = null
)
