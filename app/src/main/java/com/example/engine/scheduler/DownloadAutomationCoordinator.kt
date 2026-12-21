package com.example.engine.scheduler

import com.example.domain.engine.DownloadEngine
import com.example.domain.model.AppSettings
import com.example.domain.model.AutomationActionType
import com.example.domain.model.AutomationRuleModel
import com.example.domain.model.AutomationTriggerType
import com.example.domain.model.BatterySnapshot
import com.example.domain.model.DownloadHoldReason
import com.example.domain.model.LogTag
import com.example.domain.model.NetworkSnapshot
import com.example.domain.model.ScheduleNetworkMode
import com.example.domain.model.ScheduleRuleModel
import com.example.domain.model.SchedulerEventOutcome
import com.example.domain.model.SchedulerEventSource
import com.example.domain.model.SchedulerEventType
import com.example.domain.model.SchedulerExecutionEventModel
import com.example.domain.model.SchedulerRuntimeState
import com.example.domain.model.SystemConditionSnapshot
import com.example.domain.repository.AutomationRuleRepositoryContract
import com.example.domain.repository.ScheduleRepositoryContract
import com.example.domain.repository.SchedulerHistoryRepositoryContract
import com.example.domain.repository.SettingsRepositoryContract
import com.example.domain.repository.StatsRepositoryContract
import com.example.domain.util.ScheduleCalculator
import com.example.monitoring.ConduitLogger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.TimeZone

/**
 * Coordinates download schedules, rule-based automation (Trigger -> Conditions -> Action),
 * system condition enforcement (network, charging, Battery Saver, storage, daily limit),
 * reboot & timezone reconciliation, missed-schedule skipping, and duplicate execution prevention.
 */
class DownloadAutomationCoordinator(
  private val scheduleRepository: ScheduleRepositoryContract,
  private val automationRuleRepository: AutomationRuleRepositoryContract,
  private val historyRepository: SchedulerHistoryRepositoryContract,
  private val statsRepository: StatsRepositoryContract,
  private val settingsRepository: SettingsRepositoryContract,
  private val downloadEngine: DownloadEngine,
  private val networkProvider: () -> NetworkSnapshot,
  private val batteryProvider: () -> BatterySnapshot,
  private val availableStorageBytesProvider: () -> Long,
  private val logger: ConduitLogger? = null,
  private val clockMillis: () -> Long = { System.currentTimeMillis() },
  private val timezoneProvider: () -> TimeZone = { TimeZone.getDefault() },
  private val onWorkRescheduleRequested: ((nextTriggerAtMillis: Long?) -> Unit)? = null,
  private val onScheduleStarted: ((scheduleLabel: String, pendingCount: Int) -> Unit)? = null,
  private val storageReadyProvider: () -> Boolean = { true }
) {
  companion object {
    const val SCHEDULE_HOLD_PREFIX = "Held by schedule policy: "
    const val DAILY_LIMIT_HOLD_PREFIX = "Held for daily transfer limit: "
    const val BATTERY_SAVER_HOLD_PREFIX = "Held for Battery Saver: "
    const val CONDITION_HOLD_PREFIX = "Held for download condition: "
  }

  private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
  private val evalMutex = Mutex()

  private val _runtimeState = MutableStateFlow(SchedulerRuntimeState())
  val runtimeState: StateFlow<SchedulerRuntimeState> = _runtimeState.asStateFlow()

  @Volatile private var previousNetwork: NetworkSnapshot? = null
  @Volatile private var previousBattery: BatterySnapshot? = null
  @Volatile private var lastObservedDateIso: String? = null
  @Volatile private var lastObservedTimezoneId: String? = null
  @Volatile private var dailyLimitPausedActive: Boolean = false
  @Volatile private var batterySaverPausedActive: Boolean = false
  @Volatile private var windowRestrictedPausedActive: Boolean = false
  @Volatile private var connectivityPausedActive: Boolean = false
  @Volatile private var lastKnownDailyLimitDateIso: String? = null

  /**
   * Starts lightweight reactive monitoring for network, battery, and schedule changes.
   */
  fun startObserving(
    networkFlow: StateFlow<NetworkSnapshot>,
    batteryFlow: StateFlow<BatterySnapshot>
  ) {
    scope.launch {
      networkFlow.collect {
        runCatching { evaluateNow("network_change") }
      }
    }
    scope.launch {
      batteryFlow.collect {
        runCatching { evaluateNow("battery_change") }
      }
    }
    scope.launch {
      scheduleRepository.rules.collect {
        runCatching {
          val now = clockMillis()
          val tz = timezoneProvider()
          val rules = scheduleRepository.getAll()
          val next = ScheduleCalculator.findNextScheduledRun(rules, now, tz)
          _runtimeState.value = _runtimeState.value.copy(nextRun = next)
          onWorkRescheduleRequested?.invoke(next?.triggerAtMillis)
        }
      }
    }
  }

  suspend fun onDeviceReboot() = evalMutex.withLock {
    val now = clockMillis()
    val tz = timezoneProvider()
    val schedules = scheduleRepository.getAll()
    var skippedCount = 0
    for (rule in schedules) {
      if (!rule.isEnabled) continue
      val wasMissed = rule.nextRunAtMillis != null &&
        rule.nextRunAtMillis < now &&
        !ScheduleCalculator.isWindowActive(rule, now, tz) &&
        (rule.lastTriggeredAtMillis == null || rule.lastTriggeredAtMillis < rule.nextRunAtMillis)
      val nextRun = ScheduleCalculator.computeNextRunAtMillis(rule, now, tz)
      if (wasMissed) {
        skippedCount++
        historyRepository.record(
          SchedulerExecutionEventModel(
            sourceType = SchedulerEventSource.SCHEDULE,
            sourceId = rule.id,
            sourceLabel = rule.label,
            eventType = SchedulerEventType.SKIPPED_MISSED,
            windowKey = ScheduleCalculator.computeWindowKey(rule, rule.nextRunAtMillis, tz),
            outcome = SchedulerEventOutcome.SKIPPED,
            detail = "Missed while device was off; skipped per policy and waiting for next run.",
            executedAtMillis = now
          )
        )
      }
      scheduleRepository.updateExecutionState(
        id = rule.id,
        nextRunAtMillis = nextRun,
        lastTriggeredAtMillis = rule.lastTriggeredAtMillis,
        lastExecutedWindowKey = rule.lastExecutedWindowKey,
        timezoneId = tz.id
      )
    }
    historyRepository.record(
      SchedulerExecutionEventModel(
        sourceType = SchedulerEventSource.POLICY,
        sourceId = null,
        sourceLabel = "System Reboot",
        eventType = SchedulerEventType.RESCHEDULED_REBOOT,
        outcome = SchedulerEventOutcome.SUCCESS,
        detail = "Reconciled ${schedules.count { it.isEnabled }} enabled schedule(s) after reboot (skipped $skippedCount missed).",
        executedAtMillis = now
      )
    )
    lastObservedTimezoneId = tz.id
    logger?.info(LogTag.SCHEDULER, "Reboot reconciliation complete (skipped $skippedCount missed schedule(s)).")
    evaluateLocked("reboot")
  }

  suspend fun onTimezoneChanged() = evalMutex.withLock {
    val now = clockMillis()
    val tz = timezoneProvider()
    val oldTzId = lastObservedTimezoneId
    val schedules = scheduleRepository.getAll()
    for (rule in schedules) {
      val nextRun = if (rule.isEnabled) ScheduleCalculator.computeNextRunAtMillis(rule, now, tz) else null
      scheduleRepository.updateExecutionState(
        id = rule.id,
        nextRunAtMillis = nextRun,
        lastTriggeredAtMillis = rule.lastTriggeredAtMillis,
        lastExecutedWindowKey = rule.lastExecutedWindowKey,
        timezoneId = tz.id
      )
    }
    historyRepository.record(
      SchedulerExecutionEventModel(
        sourceType = SchedulerEventSource.POLICY,
        sourceId = null,
        sourceLabel = "Timezone Changed",
        eventType = SchedulerEventType.RESCHEDULED_TIMEZONE,
        outcome = SchedulerEventOutcome.SUCCESS,
        detail = "Recalculated ${schedules.count { it.isEnabled }} schedule(s) from ${oldTzId ?: "previous"} to ${tz.id}.",
        executedAtMillis = now
      )
    )
    lastObservedTimezoneId = tz.id
    logger?.info(LogTag.SCHEDULER, "Timezone changed to ${tz.id}; recalculated active schedules.")
    evaluateLocked("timezone_change")
  }

  suspend fun evaluateNow(reason: String = "manual"): SchedulerRuntimeState = evalMutex.withLock {
    evaluateLocked(reason)
  }

  /**
   * Manually triggers a specific automation rule immediately (bypasses trigger matching, still checks conditions).
   */
  suspend fun runAutomationRuleNow(ruleId: Long): SchedulerExecutionEventModel = evalMutex.withLock {
    val now = clockMillis()
    val tz = timezoneProvider()
    val rule = automationRuleRepository.getById(ruleId)
      ?: return@withLock SchedulerExecutionEventModel(
        sourceType = SchedulerEventSource.RULE,
        sourceId = ruleId,
        sourceLabel = "Rule #$ruleId",
        eventType = SchedulerEventType.SKIPPED_CONDITION,
        outcome = SchedulerEventOutcome.FAILED,
        detail = "Rule no longer exists.",
        executedAtMillis = now
      )
    val settings = currentSettings()
    val snapshot = buildConditionSnapshot(now, tz, settings)
    val schedules = scheduleRepository.getAll()
    val activeSchedules = schedules.filter { it.isEnabled && ScheduleCalculator.isWindowActive(it, now, tz) }
    val event = executeRuleIfConditionsMatch(rule, snapshot, activeSchedules.isNotEmpty(), now, tz, "manual")
    evaluateLocked("rule_manual_run")
    event
  }

  fun close() {
    scope.cancel()
  }

  private suspend fun evaluateLocked(reason: String): SchedulerRuntimeState {
    val now = clockMillis()
    val tz = timezoneProvider()
    var settings = currentSettings()
    val dateIso = ScheduleCalculator.localDateIso(now, tz)

    // Hydrate runtime flags from persisted settings so restarts remember active holds & midnight rollover
    var wasBatteryHeld = batterySaverPausedActive || DownloadHoldReason.BATTERY_SAVER in settings.activePolicyHoldReasons
    var wasDailyLimitHeld = dailyLimitPausedActive ||
      DownloadHoldReason.DAILY_LIMIT in settings.activePolicyHoldReasons ||
      settings.lastDailyLimitHoldDateIso != null
    val persistedDailyDateIso = lastKnownDailyLimitDateIso ?: settings.lastDailyLimitHoldDateIso
    var wasWindowHeld = windowRestrictedPausedActive || DownloadHoldReason.SCHEDULE_WINDOW in settings.activePolicyHoldReasons
    var wasConditionHeld = connectivityPausedActive || DownloadHoldReason.CONDITION in settings.activePolicyHoldReasons

    batterySaverPausedActive = wasBatteryHeld
    dailyLimitPausedActive = wasDailyLimitHeld
    lastKnownDailyLimitDateIso = persistedDailyDateIso
    windowRestrictedPausedActive = wasWindowHeld
    connectivityPausedActive = wasConditionHeld

    // Detect timezone drift even without broadcast
    if (lastObservedTimezoneId != null && lastObservedTimezoneId != tz.id) {
      val schedules = scheduleRepository.getAll()
      for (rule in schedules) {
        val nextRun = if (rule.isEnabled) ScheduleCalculator.computeNextRunAtMillis(rule, now, tz) else null
        scheduleRepository.updateExecutionState(
          id = rule.id,
          nextRunAtMillis = nextRun,
          lastTriggeredAtMillis = rule.lastTriggeredAtMillis,
          lastExecutedWindowKey = rule.lastExecutedWindowKey,
          timezoneId = tz.id
        )
      }
      historyRepository.record(
        SchedulerExecutionEventModel(
          sourceType = SchedulerEventSource.POLICY,
          sourceLabel = "Timezone Sync",
          eventType = SchedulerEventType.RESCHEDULED_TIMEZONE,
          outcome = SchedulerEventOutcome.SUCCESS,
          detail = "Detected timezone change ${lastObservedTimezoneId} -> ${tz.id}; updated next runs.",
          executedAtMillis = now
        )
      )
    }
    lastObservedTimezoneId = tz.id

    // Handle midnight rollover for daily transfer limit pause reset (including across restarts)
    val rolledPastPersistedDate = persistedDailyDateIso != null && persistedDailyDateIso != dateIso
    val rolledWhileAlive = lastObservedDateIso != null && lastObservedDateIso != dateIso && wasDailyLimitHeld
    if (rolledPastPersistedDate || rolledWhileAlive) {
      dailyLimitPausedActive = false
      wasDailyLimitHeld = false
      lastKnownDailyLimitDateIso = null
      persistDailyLimitDateIso(null)
      downloadEngine.resumeByPolicy(DAILY_LIMIT_HOLD_PREFIX, "Midnight reset ($dateIso)")
      historyRepository.record(
        SchedulerExecutionEventModel(
          sourceType = SchedulerEventSource.POLICY,
          sourceLabel = "Daily Transfer Limit",
          eventType = SchedulerEventType.RESUMED_MIDNIGHT_RESET,
          outcome = SchedulerEventOutcome.SUCCESS,
          detail = "Local date rolled over to $dateIso; daily transfer pause cleared.",
          executedAtMillis = now
        )
      )
      logger?.info(LogTag.SCHEDULER, "Midnight reset ($dateIso): resumed daily-limit-held downloads.")
      settings = currentSettings()
    }
    lastObservedDateIso = dateIso

    val snapshot = buildConditionSnapshot(now, tz, settings, dateIso)
    val prevNet = previousNetwork
    val prevBat = previousBattery
    previousNetwork = snapshot.network
    previousBattery = snapshot.battery

    val allSchedules = scheduleRepository.getAll()
    val enabledSchedules = allSchedules.filter { it.isEnabled }
    val activeSchedules = mutableListOf<ScheduleRuleModel>()

    // 1. Reconcile missed schedules and track currently active windows
    for (rule in enabledSchedules) {
      val isActive = ScheduleCalculator.isWindowActive(rule, now, tz)
      if (isActive) {
        activeSchedules.add(rule)
      } else if (
        rule.nextRunAtMillis != null &&
        rule.nextRunAtMillis < now &&
        (rule.lastTriggeredAtMillis == null || rule.lastTriggeredAtMillis < rule.nextRunAtMillis)
      ) {
        // Missed while off or in Doze -> Skip and wait for next run
        val nextRun = ScheduleCalculator.computeNextRunAtMillis(rule, now, tz)
        historyRepository.record(
          SchedulerExecutionEventModel(
            sourceType = SchedulerEventSource.SCHEDULE,
            sourceId = rule.id,
            sourceLabel = rule.label,
            eventType = SchedulerEventType.SKIPPED_MISSED,
            windowKey = ScheduleCalculator.computeWindowKey(rule, rule.nextRunAtMillis, tz),
            outcome = SchedulerEventOutcome.SKIPPED,
            detail = "Schedule window missed; skipped per policy and waiting for next run.",
            executedAtMillis = now
          )
        )
        scheduleRepository.updateExecutionState(
          id = rule.id,
          nextRunAtMillis = nextRun,
          lastTriggeredAtMillis = rule.lastTriggeredAtMillis,
          lastExecutedWindowKey = rule.lastExecutedWindowKey,
          timezoneId = tz.id
        )
      } else {
        val computedNext = ScheduleCalculator.computeNextRunAtMillis(rule, now, tz)
        if (computedNext != rule.nextRunAtMillis || rule.timezoneId != tz.id) {
          scheduleRepository.updateExecutionState(
            id = rule.id,
            nextRunAtMillis = computedNext,
            lastTriggeredAtMillis = rule.lastTriggeredAtMillis,
            lastExecutedWindowKey = rule.lastExecutedWindowKey,
            timezoneId = tz.id
          )
        }
      }
    }

    // 2. Enforce global Battery Saver restriction
    var activeHoldReason: String? = null
    if (settings.pauseOnBatterySaver && snapshot.battery.isPowerSaveMode) {
      activeHoldReason = "Paused: Battery Saver is enabled"
      batterySaverPausedActive = true
      downloadEngine.holdByPolicy(BATTERY_SAVER_HOLD_PREFIX, "Battery Saver enabled")
      if (!wasBatteryHeld) {
        historyRepository.record(
          SchedulerExecutionEventModel(
            sourceType = SchedulerEventSource.POLICY,
            sourceLabel = "Battery Saver Policy",
            eventType = SchedulerEventType.PAUSED_BATTERY_SAVER,
            outcome = SchedulerEventOutcome.PAUSED,
            detail = "Battery Saver enabled; held active/queued downloads without touching user-paused items.",
            executedAtMillis = now
          )
        )
        fireAutomationRulesForTrigger(AutomationTriggerType.BATTERY_SAVER_ON, snapshot, activeSchedules.isNotEmpty(), now, tz)
      }
    } else if (wasBatteryHeld) {
      batterySaverPausedActive = false
      downloadEngine.resumeByPolicy(BATTERY_SAVER_HOLD_PREFIX, "Battery Saver disabled")
      fireAutomationRulesForTrigger(AutomationTriggerType.BATTERY_SAVER_OFF, snapshot, activeSchedules.isNotEmpty(), now, tz)
    }

    // 3. Enforce daily transfer limit (pause queue until midnight reset)
    if (snapshot.isDailyLimitReached) {
      val limitMb = snapshot.dailyLimitBytes / (1024L * 1024L)
      activeHoldReason = activeHoldReason ?: "Paused until midnight: daily limit ($limitMb MB) reached"
      dailyLimitPausedActive = true
      lastKnownDailyLimitDateIso = dateIso
      persistDailyLimitDateIso(dateIso)
      downloadEngine.holdByPolicy(DAILY_LIMIT_HOLD_PREFIX, "Daily limit $limitMb MB reached (resets at midnight)")
      if (!wasDailyLimitHeld) {
        historyRepository.record(
          SchedulerExecutionEventModel(
            sourceType = SchedulerEventSource.POLICY,
            sourceLabel = "Daily Transfer Limit",
            eventType = SchedulerEventType.PAUSED_DAILY_LIMIT,
            outcome = SchedulerEventOutcome.PAUSED,
            detail = "Reached $limitMb MB today; pausing queue until local midnight reset.",
            executedAtMillis = now
          )
        )
        fireAutomationRulesForTrigger(AutomationTriggerType.DAILY_LIMIT_REACHED, snapshot, activeSchedules.isNotEmpty(), now, tz)
      }
    } else if (wasDailyLimitHeld) {
      dailyLimitPausedActive = false
      lastKnownDailyLimitDateIso = null
      persistDailyLimitDateIso(null)
      downloadEngine.resumeByPolicy(DAILY_LIMIT_HOLD_PREFIX, "Below daily transfer limit")
    }

    // 4. Enforce global low-storage check
    if (settings.minAvailableStorageMb > 0 && snapshot.availableStorageBytes > 0L) {
      val required = settings.minAvailableStorageMb.toLong() * 1024L * 1024L
      if (snapshot.availableStorageBytes < required) {
        activeHoldReason = activeHoldReason
          ?: "Paused: Low storage (${snapshot.availableStorageMb} MB < ${settings.minAvailableStorageMb} MB)"
        fireAutomationRulesForTrigger(AutomationTriggerType.STORAGE_LOW, snapshot, activeSchedules.isNotEmpty(), now, tz)
      }
    }

    // 5. Enforce schedule window restriction (follow each schedule's autoPauseOutsideWindow toggle)
    val anyEnforcingWindow = enabledSchedules.any { it.autoPauseOutsideWindow }
    if (settings.enforceRestrictedHoursPause && anyEnforcingWindow && activeSchedules.isEmpty()) {
      activeHoldReason = activeHoldReason ?: "Paused outside allowed schedule window"
      windowRestrictedPausedActive = true
      downloadEngine.holdByPolicy(SCHEDULE_HOLD_PREFIX, "Outside allowed schedule window")
      if (!wasWindowHeld) {
        historyRepository.record(
          SchedulerExecutionEventModel(
            sourceType = SchedulerEventSource.POLICY,
            sourceLabel = "Schedule Window",
            eventType = SchedulerEventType.PAUSED_WINDOW_ENDED,
            outcome = SchedulerEventOutcome.PAUSED,
            detail = "No active window open for schedules with auto-pause enabled.",
            executedAtMillis = now
          )
        )
        fireAutomationRulesForTrigger(AutomationTriggerType.SCHEDULE_WINDOW_END, snapshot, false, now, tz)
      }
    } else if (wasWindowHeld && (!settings.enforceRestrictedHoursPause || !anyEnforcingWindow || activeSchedules.isNotEmpty())) {
      windowRestrictedPausedActive = false
      downloadEngine.resumeByPolicy(SCHEDULE_HOLD_PREFIX, "Allowed schedule window opened")
    }

    // 6. Enforce global Wi-Fi default & connectivity restoration independently of other holds
    val requiredGlobalNetwork = if (settings.requireWifiDefault) ScheduleNetworkMode.WIFI_ONLY else ScheduleNetworkMode.ANY
    val globalNetCheck = ScheduleCalculator.evaluateConditions(
      snapshot = snapshot,
      networkMode = requiredGlobalNetwork,
      requireCharging = false,
      pauseInBatterySaver = false,
      minStorageMb = settings.minAvailableStorageMb
    )
    if (!globalNetCheck.satisfied) {
      activeHoldReason = activeHoldReason ?: (globalNetCheck.failureReason ?: "Waiting for network conditions")
      if (!snapshot.network.isConnected || settings.requireWifiDefault) {
        connectivityPausedActive = true
        downloadEngine.holdByPolicy(CONDITION_HOLD_PREFIX, globalNetCheck.failureReason ?: "Condition unmet")
        if (!wasConditionHeld) {
          historyRepository.record(
            SchedulerExecutionEventModel(
              sourceType = SchedulerEventSource.POLICY,
              sourceLabel = "Download Conditions",
              eventType = SchedulerEventType.PAUSED_CONDITION,
              outcome = SchedulerEventOutcome.PAUSED,
              detail = globalNetCheck.failureReason ?: "Paused due to unmet condition.",
              executedAtMillis = now
            )
          )
        }
      }
    } else if (wasConditionHeld) {
      connectivityPausedActive = false
      if (settings.resumeOnConnectivityRestored) {
        downloadEngine.resumeByPolicy(CONDITION_HOLD_PREFIX, "Connectivity/conditions restored")
        historyRepository.record(
          SchedulerExecutionEventModel(
            sourceType = SchedulerEventSource.POLICY,
            sourceLabel = "Download Conditions",
            eventType = SchedulerEventType.RESUMED_CONNECTIVITY,
            outcome = SchedulerEventOutcome.SUCCESS,
            detail = "Conditions satisfied (${snapshot.network.transportLabel}); resumed held downloads.",
            executedAtMillis = now
          )
        )
      }
    }

    // 7. Execute active schedule windows once per unique windowKey (duplicate execution prevention)
    val storageReady = storageReadyProvider()
    if (!storageReady) {
      activeHoldReason = activeHoldReason ?: "Paused: Storage permission required for Download/ConduitDM"
    }
    val blockingGlobalHold = batterySaverPausedActive || dailyLimitPausedActive || !storageReady
    if (!blockingGlobalHold) {
      for (rule in activeSchedules) {
        val windowKey = ScheduleCalculator.computeWindowKey(rule, now, tz)
        val alreadyRan = rule.lastExecutedWindowKey == windowKey ||
          historyRepository.countExecutedForWindow(SchedulerEventSource.SCHEDULE, rule.id, windowKey) > 0
        if (alreadyRan) {
          continue
        }
        val eval = ScheduleCalculator.evaluateConditions(
          snapshot = snapshot,
          networkMode = rule.networkMode,
          requireCharging = rule.requireCharging,
          pauseInBatterySaver = settings.pauseOnBatterySaver,
          minStorageMb = maxOf(rule.minStorageMb, settings.minAvailableStorageMb),
          ruleMaxDailyTransferMb = rule.maxDailyTransferMb
        )
        if (!eval.satisfied) {
          historyRepository.record(
            SchedulerExecutionEventModel(
              sourceType = SchedulerEventSource.SCHEDULE,
              sourceId = rule.id,
              sourceLabel = rule.label,
              eventType = SchedulerEventType.SKIPPED_CONDITION,
              windowKey = windowKey,
              outcome = SchedulerEventOutcome.SKIPPED,
              detail = eval.failureReason ?: "Conditions not met.",
              executedAtMillis = now
            )
          )
          continue
        }
        // Apply per-schedule concurrency / speed cap if configured
        applyScheduleLimitsIfNeeded(settings, rule)
        downloadEngine.resumeByPolicy(SCHEDULE_HOLD_PREFIX, "Schedule '${rule.label}' active")
        downloadEngine.resumeByPolicy(CONDITION_HOLD_PREFIX, "Schedule '${rule.label}' conditions met")
        downloadEngine.resumeScheduledQueue()

        val nextRun = ScheduleCalculator.computeNextRunAtMillis(rule, now, tz)
        scheduleRepository.updateExecutionState(
          id = rule.id,
          nextRunAtMillis = nextRun,
          lastTriggeredAtMillis = now,
          lastExecutedWindowKey = windowKey,
          timezoneId = tz.id
        )
        historyRepository.record(
          SchedulerExecutionEventModel(
            sourceType = SchedulerEventSource.SCHEDULE,
            sourceId = rule.id,
            sourceLabel = rule.label,
            eventType = SchedulerEventType.EXECUTED,
            windowKey = windowKey,
            outcome = SchedulerEventOutcome.SUCCESS,
            detail = "Started queue via download engine (window=$windowKey, net=${snapshot.network.transportLabel}).",
            executedAtMillis = now
          )
        )
        logger?.infoStructured(
          category = com.example.domain.model.LogCategory.SCHEDULER,
          component = "DownloadAutomationCoordinator",
          event = "schedule_executed",
          message = "Executed schedule '${rule.label}' ($windowKey).",
          diagnosticContext = "scheduleId=${rule.id}, net=${snapshot.network.transportLabel}"
        )
        runCatching { onScheduleStarted?.invoke(rule.label, 0) }
        fireAutomationRulesForTrigger(
          trigger = AutomationTriggerType.SCHEDULE_WINDOW_START,
          snapshot = snapshot,
          hasActiveScheduleWindow = true,
          now = now,
          tz = tz,
          linkedScheduleIdFilter = rule.id
        )
      }
    }

    // 8. Fire transition-based automation triggers
    if (prevNet != null && !prevNet.isConnected && snapshot.network.isConnected) {
      fireAutomationRulesForTrigger(AutomationTriggerType.CONNECTIVITY_RESTORED, snapshot, activeSchedules.isNotEmpty(), now, tz)
    }
    if (prevNet != null && !prevNet.isWifi && snapshot.network.isWifi) {
      fireAutomationRulesForTrigger(AutomationTriggerType.WIFI_CONNECTED, snapshot, activeSchedules.isNotEmpty(), now, tz)
    }
    if (prevBat != null && !prevBat.isCharging && snapshot.battery.isCharging) {
      fireAutomationRulesForTrigger(AutomationTriggerType.CHARGING_STARTED, snapshot, activeSchedules.isNotEmpty(), now, tz)
    }

    val updatedSchedules = scheduleRepository.getAll()
    val nextRunInfo = ScheduleCalculator.findNextScheduledRun(updatedSchedules, now, tz)
    onWorkRescheduleRequested?.invoke(nextRunInfo?.triggerAtMillis)

    val state = SchedulerRuntimeState(
      nextRun = nextRunInfo,
      activeScheduleLabels = activeSchedules.map { it.label },
      conditions = snapshot,
      activeHoldReason = activeHoldReason,
      isBatterySaverPaused = batterySaverPausedActive,
      isDailyLimitPaused = dailyLimitPausedActive,
      isWindowRestrictedPaused = windowRestrictedPausedActive,
      isConnectivityPaused = connectivityPausedActive,
      lastReconcileNote = "Evaluated ($reason) · ${snapshot.network.transportLabel}",
      lastEvaluatedAtMillis = now
    )
    _runtimeState.value = state
    return state
  }

  private suspend fun fireAutomationRulesForTrigger(
    trigger: AutomationTriggerType,
    snapshot: SystemConditionSnapshot,
    hasActiveScheduleWindow: Boolean,
    now: Long,
    tz: TimeZone,
    linkedScheduleIdFilter: Long? = null
  ) {
    val rules = automationRuleRepository.getAll().filter { rule ->
      rule.isEnabled &&
        rule.triggerType == trigger &&
        (linkedScheduleIdFilter == null || rule.linkedScheduleId == null || rule.linkedScheduleId == linkedScheduleIdFilter)
    }
    for (rule in rules) {
      executeRuleIfConditionsMatch(rule, snapshot, hasActiveScheduleWindow, now, tz, trigger.label)
    }
  }

  private suspend fun executeRuleIfConditionsMatch(
    rule: AutomationRuleModel,
    snapshot: SystemConditionSnapshot,
    hasActiveScheduleWindow: Boolean,
    now: Long,
    tz: TimeZone,
    triggerLabel: String
  ): SchedulerExecutionEventModel {
    if (rule.requireActiveScheduleWindow && !hasActiveScheduleWindow) {
      val skipped = SchedulerExecutionEventModel(
        sourceType = SchedulerEventSource.RULE,
        sourceId = rule.id,
        sourceLabel = rule.label,
        eventType = SchedulerEventType.SKIPPED_CONDITION,
        outcome = SchedulerEventOutcome.SKIPPED,
        detail = "Skipped ($triggerLabel): no active schedule window.",
        executedAtMillis = now
      )
      historyRepository.record(skipped)
      return skipped
    }

    val needsEnvironmentConditions = rule.actionType == AutomationActionType.START_QUEUE ||
      rule.actionType == AutomationActionType.RESUME_HELD ||
      rule.actionType == AutomationActionType.RETRY_FAILED

    if (needsEnvironmentConditions && !storageReadyProvider()) {
      val skipped = SchedulerExecutionEventModel(
        sourceType = SchedulerEventSource.RULE,
        sourceId = rule.id,
        sourceLabel = rule.label,
        eventType = SchedulerEventType.SKIPPED_CONDITION,
        outcome = SchedulerEventOutcome.SKIPPED,
        detail = "Skipped ($triggerLabel): storage permission required for Download/ConduitDM.",
        executedAtMillis = now
      )
      historyRepository.record(skipped)
      return skipped
    }

    if (needsEnvironmentConditions) {
      val check = ScheduleCalculator.evaluateConditions(
        snapshot = snapshot,
        networkMode = rule.networkMode,
        requireCharging = rule.requireCharging,
        pauseInBatterySaver = rule.pauseInBatterySaver,
        minStorageMb = rule.minStorageMb,
        ruleMaxDailyTransferMb = rule.maxDailyTransferMb
      )
      if (!check.satisfied) {
        val skipped = SchedulerExecutionEventModel(
          sourceType = SchedulerEventSource.RULE,
          sourceId = rule.id,
          sourceLabel = rule.label,
          eventType = SchedulerEventType.SKIPPED_CONDITION,
          outcome = SchedulerEventOutcome.SKIPPED,
          detail = "Skipped ($triggerLabel): ${check.failureReason}",
          executedAtMillis = now
        )
        historyRepository.record(skipped)
        return skipped
      }
    }

    // Apply optional rule overrides when starting/resuming downloads
    if (needsEnvironmentConditions && (rule.maxConcurrent > 0 || rule.speedCapKbps > 0)) {
      val settings = currentSettings()
      val updated = settings.copy(
        maxConcurrentDownloads = if (rule.maxConcurrent > 0) rule.maxConcurrent.coerceIn(1, 8) else settings.maxConcurrentDownloads,
        globalSpeedLimitKbps = if (rule.speedCapKbps > 0) rule.speedCapKbps else settings.globalSpeedLimitKbps
      )
      if (updated != settings) {
        settingsRepository.update(updated)
        downloadEngine.applySettingsNow()
      }
    }

    when (rule.actionType) {
      AutomationActionType.START_QUEUE -> downloadEngine.startQueue()
      AutomationActionType.RESUME_HELD -> {
        downloadEngine.resumeByPolicy(SCHEDULE_HOLD_PREFIX, "Rule '${rule.label}'")
        downloadEngine.resumeByPolicy(CONDITION_HOLD_PREFIX, "Rule '${rule.label}'")
        downloadEngine.resumeByPolicy(BATTERY_SAVER_HOLD_PREFIX, "Rule '${rule.label}'")
      }
      AutomationActionType.PAUSE_QUEUE -> downloadEngine.pauseQueue()
      AutomationActionType.PAUSE_ACTIVE_ONLY -> downloadEngine.pauseActiveByPolicy(SCHEDULE_HOLD_PREFIX, "Rule '${rule.label}'")
      AutomationActionType.RETRY_FAILED -> downloadEngine.retryAllFailed()
      AutomationActionType.NOTIFY_ONLY -> logger?.info(LogTag.SCHEDULER, "Automation rule '${rule.label}' fired ($triggerLabel).")
    }

    automationRuleRepository.markExecuted(rule.id, now)
    val event = SchedulerExecutionEventModel(
      sourceType = SchedulerEventSource.RULE,
      sourceId = rule.id,
      sourceLabel = rule.label,
      eventType = SchedulerEventType.EXECUTED,
      windowKey = "rule:${rule.id}:${ScheduleCalculator.localDateIso(now, tz)}",
      outcome = SchedulerEventOutcome.SUCCESS,
      detail = "Action '${rule.actionType.label}' executed on trigger '$triggerLabel'.",
      executedAtMillis = now
    )
    historyRepository.record(event)
    logger?.info(LogTag.SCHEDULER, "Executed rule '${rule.label}' -> ${rule.actionType.label}.")
    return event
  }

  private suspend fun applyScheduleLimitsIfNeeded(settings: AppSettings, rule: ScheduleRuleModel) {
    val targetConcurrent = rule.maxConcurrent.coerceIn(1, 8)
    val targetSpeed = rule.speedCapKbps.coerceAtLeast(0)
    if (settings.maxConcurrentDownloads != targetConcurrent || (targetSpeed > 0 && settings.globalSpeedLimitKbps != targetSpeed)) {
      settingsRepository.update(
        settings.copy(
          maxConcurrentDownloads = targetConcurrent,
          globalSpeedLimitKbps = if (targetSpeed > 0) targetSpeed else settings.globalSpeedLimitKbps
        )
      )
      downloadEngine.applySettingsNow()
    }
  }

  private suspend fun buildConditionSnapshot(
    now: Long,
    tz: TimeZone,
    settings: AppSettings,
    dateIso: String = ScheduleCalculator.localDateIso(now, tz)
  ): SystemConditionSnapshot {
    val todayBytes = runCatching {
      statsRepository.recentDays.first().firstOrNull { it.dateIso == dateIso }?.bytesDownloaded ?: 0L
    }.getOrDefault(0L)
    return SystemConditionSnapshot(
      network = networkProvider(),
      battery = batteryProvider(),
      availableStorageBytes = availableStorageBytesProvider(),
      todayTransferredBytes = todayBytes,
      dailyLimitBytes = if (settings.maxDailyTransferMb > 0) settings.maxDailyTransferMb.toLong() * 1024L * 1024L else 0L,
      timezoneId = tz.id,
      evaluatedAtMillis = now
    )
  }

  private suspend fun persistDailyLimitDateIso(dateIso: String?) {
    val latest = currentSettings()
    if (latest.lastDailyLimitHoldDateIso != dateIso) {
      settingsRepository.update(latest.copy(lastDailyLimitHoldDateIso = dateIso))
    }
  }

  private suspend fun currentSettings(): AppSettings =
    runCatching { settingsRepository.settings.first() }.getOrDefault(AppSettings())
}
