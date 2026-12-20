package com.example.ui.screens.scheduler

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.domain.model.AutomationRuleModel
import com.example.domain.model.ScheduleRuleModel
import com.example.domain.model.ScheduleType
import com.example.domain.model.SchedulerEventOutcome
import com.example.domain.model.SchedulerEventSource
import com.example.domain.model.SchedulerExecutionEventModel
import com.example.domain.model.SchedulerRuntimeState
import com.example.domain.util.Formatters
import com.example.domain.util.ScheduleCalculator
import com.example.ui.components.ConfirmActionDialog
import com.example.ui.components.EmptyStatePanel
import com.example.ui.components.PhaseNoticeBanner
import com.example.ui.components.PillTone
import com.example.ui.components.StatusPill
import com.example.ui.components.TelemetryCard
import com.example.ui.theme.ConduitThemeExtras
import com.example.ui.theme.MonoDataStyle
import com.example.ui.viewmodel.SchedulerViewModel

@Composable
fun SchedulerScreen(
  viewModel: SchedulerViewModel,
  onMessage: (String) -> Unit,
  modifier: Modifier = Modifier
) {
  val rules by viewModel.rules.collectAsStateWithLifecycle()
  val automationRules by viewModel.automationRules.collectAsStateWithLifecycle()
  val executionHistory by viewModel.executionHistory.collectAsStateWithLifecycle()
  val runtimeState by viewModel.runtimeState.collectAsStateWithLifecycle()

  var selectedTab by remember { mutableIntStateOf(0) }
  var editingSchedule by remember { mutableStateOf<ScheduleRuleModel?>(null) }
  var showScheduleDialog by remember { mutableStateOf(false) }
  var editingAutomationRule by remember { mutableStateOf<AutomationRuleModel?>(null) }
  var showRuleDialog by remember { mutableStateOf(false) }
  var pendingDeleteSchedule by remember { mutableStateOf<ScheduleRuleModel?>(null) }
  var pendingDeleteRule by remember { mutableStateOf<AutomationRuleModel?>(null) }
  var pendingClearHistory by remember { mutableStateOf(false) }
  var historyFilter by remember { mutableStateOf<SchedulerEventSource?>(null) }

  val filteredHistory = remember(executionHistory, historyFilter) {
    if (historyFilter == null) executionHistory
    else executionHistory.filter { it.sourceType == historyFilter }
  }

  Scaffold(
    modifier = modifier.fillMaxSize(),
    floatingActionButton = {
      if (selectedTab != 2) {
        FloatingActionButton(
          onClick = {
            if (selectedTab == 0) {
              editingSchedule = null
              showScheduleDialog = true
            } else {
              editingAutomationRule = null
              showRuleDialog = true
            }
          },
          modifier = Modifier.testTag(if (selectedTab == 0) "scheduler_add_fab" else "rule_add_fab")
        ) {
          Icon(
            imageVector = Icons.Filled.Add,
            contentDescription = if (selectedTab == 0) "Add schedule" else "Add automation rule"
          )
        }
      }
    }
  ) { innerPadding ->
    Column(
      modifier = Modifier
        .fillMaxSize()
        .padding(innerPadding)
    ) {
      PrimaryTabRow(selectedTabIndex = selectedTab) {
        Tab(
          selected = selectedTab == 0,
          onClick = { selectedTab = 0 },
          text = { Text("Schedules (${rules.size})", maxLines = 1, overflow = TextOverflow.Ellipsis) },
          modifier = Modifier.testTag("scheduler_tab_schedules")
        )
        Tab(
          selected = selectedTab == 1,
          onClick = { selectedTab = 1 },
          text = { Text("Rules (${automationRules.size})", maxLines = 1, overflow = TextOverflow.Ellipsis) },
          modifier = Modifier.testTag("scheduler_tab_rules")
        )
        Tab(
          selected = selectedTab == 2,
          onClick = { selectedTab = 2 },
          text = { Text("History", maxLines = 1, overflow = TextOverflow.Ellipsis) },
          modifier = Modifier.testTag("scheduler_tab_history")
        )
      }

      LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp, 12.dp, 16.dp, 88.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
      ) {
        item {
          SchedulerStatusHeaderCard(
            runtimeState = runtimeState,
            onEvaluateNow = {
              viewModel.evaluateNow { msg -> onMessage(msg) }
            }
          )
        }

        when (selectedTab) {
          0 -> {
            item {
              PhaseNoticeBanner(
                badge = "WORKMANAGER · BEST EFFORT",
                message = "Schedules run through WorkManager and respect Android Doze, battery restrictions, and timezone changes. Exact alarm timing is not requested or guaranteed. Missed runs skip to the next occurrence.",
                tone = PillTone.PRIMARY
              )
            }
            if (rules.isEmpty()) {
              item {
                EmptyStatePanel(
                  icon = Icons.Filled.Schedule,
                  title = "No schedules configured",
                  description = "Create one-time, daily, weekly, or repeating download windows with Wi-Fi, charging, storage, and daily limit policies.",
                  actionLabel = "Add Schedule",
                  actionTestTag = "scheduler_empty_add_button",
                  onAction = {
                    editingSchedule = null
                    showScheduleDialog = true
                  }
                )
              }
            } else {
              items(rules, key = { it.id }) { rule ->
                val isActiveNow = rule.isEnabled && ScheduleCalculator.isWindowActive(rule, System.currentTimeMillis())
                ScheduleRuleCard(
                  rule = rule,
                  isActiveNow = isActiveNow,
                  onToggle = { enabled -> viewModel.toggleRule(rule, enabled) },
                  onEdit = {
                    editingSchedule = rule
                    showScheduleDialog = true
                  },
                  onDelete = { pendingDeleteSchedule = rule }
                )
              }
            }
          }

          1 -> {
            if (automationRules.isEmpty()) {
              item {
                EmptyStatePanel(
                  icon = Icons.Filled.AutoAwesome,
                  title = "No automation rules",
                  description = "Define Trigger -> Conditions -> Action rules, such as starting queued downloads when Wi-Fi connects and storage is sufficient.",
                  actionLabel = "Add Rule",
                  actionTestTag = "rule_empty_add_button",
                  onAction = {
                    editingAutomationRule = null
                    showRuleDialog = true
                  }
                )
              }
            } else {
              items(automationRules, key = { it.id }) { rule ->
                AutomationRuleCard(
                  rule = rule,
                  onToggle = { enabled -> viewModel.toggleAutomationRule(rule, enabled) },
                  onRunNow = {
                    viewModel.runAutomationRuleNow(rule) { summary -> onMessage(summary) }
                  },
                  onEdit = {
                    editingAutomationRule = rule
                    showRuleDialog = true
                  },
                  onDelete = { pendingDeleteRule = rule }
                )
              }
            }
          }

          else -> {
            item {
              Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
              ) {
                LazyRow(
                  modifier = Modifier.weight(1f),
                  horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                  item {
                    FilterChip(
                      selected = historyFilter == null,
                      onClick = { historyFilter = null },
                      label = { Text("All") }
                    )
                  }
                  items(SchedulerEventSource.entries) { src ->
                    FilterChip(
                      selected = historyFilter == src,
                      onClick = { historyFilter = src },
                      label = { Text(src.label) }
                    )
                  }
                }
                if (executionHistory.isNotEmpty()) {
                  IconButton(
                    onClick = { pendingClearHistory = true },
                    modifier = Modifier.testTag("scheduler_clear_history_button")
                  ) {
                    Icon(Icons.Filled.Delete, contentDescription = "Clear scheduler history")
                  }
                }
              }
            }

            if (filteredHistory.isEmpty()) {
              item {
                EmptyStatePanel(
                  icon = Icons.Filled.History,
                  title = "No execution events yet",
                  description = "Schedule triggers, skipped conditions, daily-limit pauses, Battery Saver pauses, reboot reconciliations, and rule actions appear here."
                )
              }
            } else {
              items(filteredHistory, key = { it.id }) { event ->
                ExecutionHistoryCard(event = event)
              }
            }
          }
        }
      }
    }
  }

  if (showScheduleDialog) {
    ScheduleEditorDialog(
      initial = editingSchedule,
      onDismiss = {
        showScheduleDialog = false
        editingSchedule = null
      },
      onSave = { rule ->
        viewModel.saveRule(rule) { result ->
          result.onSuccess {
            showScheduleDialog = false
            editingSchedule = null
            onMessage("Schedule saved")
          }.onFailure { err ->
            onMessage(err.message ?: "Invalid schedule")
          }
        }
      }
    )
  }

  if (showRuleDialog) {
    AutomationRuleEditorDialog(
      schedules = rules,
      initial = editingAutomationRule,
      onDismiss = {
        showRuleDialog = false
        editingAutomationRule = null
      },
      onSave = { rule ->
        viewModel.saveAutomationRule(rule) { result ->
          result.onSuccess {
            showRuleDialog = false
            editingAutomationRule = null
            onMessage("Automation rule saved")
          }.onFailure { err ->
            onMessage(err.message ?: "Invalid rule")
          }
        }
      }
    )
  }

  pendingDeleteSchedule?.let { rule ->
    ConfirmActionDialog(
      title = "Delete schedule?",
      message = "Remove '${rule.label}'?",
      confirmLabel = "Delete",
      onConfirm = {
        viewModel.deleteRule(rule)
        pendingDeleteSchedule = null
        onMessage("Schedule deleted")
      },
      onDismiss = { pendingDeleteSchedule = null }
    )
  }

  pendingDeleteRule?.let { rule ->
    ConfirmActionDialog(
      title = "Delete automation rule?",
      message = "Remove '${rule.label}'?",
      confirmLabel = "Delete",
      onConfirm = {
        viewModel.deleteAutomationRule(rule)
        pendingDeleteRule = null
        onMessage("Rule deleted")
      },
      onDismiss = { pendingDeleteRule = null }
    )
  }

  if (pendingClearHistory) {
    ConfirmActionDialog(
      title = "Clear execution history?",
      message = "Remove all logged scheduler and automation events?",
      confirmLabel = "Clear",
      onConfirm = {
        viewModel.clearHistory()
        pendingClearHistory = false
        onMessage("History cleared")
      },
      onDismiss = { pendingClearHistory = false }
    )
  }
}

@Composable
private fun SchedulerStatusHeaderCard(
  runtimeState: SchedulerRuntimeState,
  onEvaluateNow: () -> Unit
) {
  val semantic = ConduitThemeExtras.colors
  val nextRun = runtimeState.nextRun
  val conditions = runtimeState.conditions
  val now = System.currentTimeMillis()

  TelemetryCard {
    Row(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.SpaceBetween,
      verticalAlignment = Alignment.CenterVertically
    ) {
      Column(modifier = Modifier.weight(1f)) {
        Text("Next Scheduled Run", style = MaterialTheme.typography.labelMedium, color = semantic.mutedText)
        Text(
          text = when {
            nextRun == null -> "None scheduled"
            nextRun.isActiveNow -> "${nextRun.label} · Active now"
            else -> "${nextRun.label} (${ScheduleCalculator.formatApproximateEta(nextRun.triggerAtMillis, now)})"
          },
          style = MaterialTheme.typography.titleSmall,
          maxLines = 2,
          overflow = TextOverflow.Ellipsis
        )
        if (nextRun != null && !nextRun.isActiveNow) {
          Text(
            text = "${Formatters.formatDateTime(nextRun.triggerAtMillis)} · ${nextRun.timezoneId}",
            style = MonoDataStyle,
            color = semantic.mutedText
          )
        }
      }
      OutlinedButton(
        onClick = onEvaluateNow,
        modifier = Modifier.testTag("scheduler_evaluate_now_button")
      ) {
        Icon(Icons.Filled.Refresh, contentDescription = "Evaluate conditions now")
      }
    }

    Spacer(modifier = Modifier.height(10.dp))
    LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
      item {
        StatusPill(
          text = conditions.network.transportLabel.uppercase(),
          tone = if (conditions.network.isConnected) PillTone.SUCCESS else PillTone.DANGER,
          showDot = true
        )
      }
      item {
        StatusPill(
          text = if (conditions.battery.isCharging) "CHARGING ${conditions.battery.levelPercent}%" else "BATTERY ${conditions.battery.levelPercent}%",
          tone = if (conditions.battery.isCharging) PillTone.SUCCESS else PillTone.NEUTRAL
        )
      }
      if (conditions.battery.isPowerSaveMode) {
        item { StatusPill(text = "BATTERY SAVER", tone = PillTone.WARNING, showDot = true) }
      }
      item {
        StatusPill(
          text = "${conditions.availableStorageMb} MB FREE",
          tone = if (conditions.availableStorageMb in 1..511) PillTone.WARNING else PillTone.PRIMARY
        )
      }
      if (conditions.dailyLimitBytes > 0L) {
        val usedMb = conditions.todayTransferredBytes / (1024L * 1024L)
        val capMb = conditions.dailyLimitBytes / (1024L * 1024L)
        item {
          StatusPill(
            text = "TODAY $usedMb/$capMb MB",
            tone = if (conditions.isDailyLimitReached) PillTone.DANGER else PillTone.NEUTRAL
          )
        }
      }
    }

    runtimeState.activeHoldReason?.let { hold ->
      Spacer(modifier = Modifier.height(8.dp))
      StatusPill(text = hold, tone = PillTone.WARNING, showDot = true)
    }
  }
}

@Composable
private fun ScheduleRuleCard(
  rule: ScheduleRuleModel,
  isActiveNow: Boolean,
  onToggle: (Boolean) -> Unit,
  onEdit: () -> Unit,
  onDelete: () -> Unit
) {
  val semantic = ConduitThemeExtras.colors
  val timingLabel = when (rule.scheduleType) {
    ScheduleType.ONE_TIME -> rule.oneTimeTriggerMillis?.let { Formatters.formatDateTime(it) } ?: "No time set"
    ScheduleType.REPEATING -> "Every ${rule.repeatIntervalMinutes} min · Window ${Formatters.formatMinuteOfDay(rule.startMinuteOfDay)}–${Formatters.formatMinuteOfDay(rule.endMinuteOfDay)}"
    ScheduleType.DAILY -> "${Formatters.formatMinuteOfDay(rule.startMinuteOfDay)} → ${Formatters.formatMinuteOfDay(rule.endMinuteOfDay)} · Daily"
    ScheduleType.WEEKLY -> "${Formatters.formatMinuteOfDay(rule.startMinuteOfDay)} → ${Formatters.formatMinuteOfDay(rule.endMinuteOfDay)} · ${Formatters.formatDaysMask(rule.daysOfWeekMask)}"
  }

  TelemetryCard {
    Row(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.SpaceBetween,
      verticalAlignment = Alignment.CenterVertically
    ) {
      Column(modifier = Modifier.weight(1f)) {
        Text(rule.label, style = MaterialTheme.typography.titleSmall)
        Spacer(modifier = Modifier.height(2.dp))
        Text(timingLabel, style = MonoDataStyle, color = semantic.mutedText)
      }
      Switch(checked = rule.isEnabled, onCheckedChange = onToggle)
    }

    Spacer(modifier = Modifier.height(8.dp))
    LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
      item {
        StatusPill(
          text = when {
            !rule.isEnabled -> "DISABLED"
            isActiveNow -> "ACTIVE NOW"
            else -> rule.scheduleType.label.uppercase()
          },
          tone = when {
            !rule.isEnabled -> PillTone.NEUTRAL
            isActiveNow -> PillTone.SUCCESS
            else -> PillTone.PRIMARY
          },
          showDot = true
        )
      }
      item { StatusPill(text = rule.networkMode.label.uppercase(), tone = PillTone.NEUTRAL) }
      if (rule.requireCharging) item { StatusPill(text = "CHARGING", tone = PillTone.NEUTRAL) }
      if (rule.autoPauseOutsideWindow) item { StatusPill(text = "AUTO-PAUSE", tone = PillTone.WARNING) }
      if (rule.maxDailyTransferMb > 0) item { StatusPill(text = "CAP ${rule.maxDailyTransferMb} MB", tone = PillTone.NEUTRAL) }
    }

    Spacer(modifier = Modifier.height(6.dp))
    Row(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.SpaceBetween,
      verticalAlignment = Alignment.CenterVertically
    ) {
      Text(
        text = "Parallel ${rule.maxConcurrent} · Speed ${Formatters.formatSpeedKbps(rule.speedCapKbps)} · Min ${rule.minStorageMb} MB",
        style = MaterialTheme.typography.bodySmall,
        color = semantic.mutedText,
        modifier = Modifier.weight(1f)
      )
      Row {
        IconButton(onClick = onEdit) {
          Icon(Icons.Filled.Edit, contentDescription = "Edit schedule")
        }
        IconButton(onClick = onDelete) {
          Icon(Icons.Filled.Delete, contentDescription = "Delete schedule", tint = semantic.danger)
        }
      }
    }
  }
}

@Composable
private fun AutomationRuleCard(
  rule: AutomationRuleModel,
  onToggle: (Boolean) -> Unit,
  onRunNow: () -> Unit,
  onEdit: () -> Unit,
  onDelete: () -> Unit
) {
  val semantic = ConduitThemeExtras.colors
  TelemetryCard {
    Row(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.SpaceBetween,
      verticalAlignment = Alignment.CenterVertically
    ) {
      Column(modifier = Modifier.weight(1f)) {
        Text(rule.label, style = MaterialTheme.typography.titleSmall)
        Text(
          text = "WHEN ${rule.triggerType.label} → ${rule.actionType.label}",
          style = MonoDataStyle,
          color = MaterialTheme.colorScheme.primary
        )
      }
      Switch(checked = rule.isEnabled, onCheckedChange = onToggle)
    }

    Spacer(modifier = Modifier.height(8.dp))
    LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
      item { StatusPill(text = rule.networkMode.label.uppercase(), tone = PillTone.PRIMARY) }
      if (rule.requireCharging) item { StatusPill(text = "CHARGING", tone = PillTone.NEUTRAL) }
      if (rule.pauseInBatterySaver) item { StatusPill(text = "NO BATTERY SAVER", tone = PillTone.NEUTRAL) }
      if (rule.requireActiveScheduleWindow) item { StatusPill(text = "IN WINDOW", tone = PillTone.WARNING) }
      item { StatusPill(text = "MIN ${rule.minStorageMb} MB", tone = PillTone.NEUTRAL) }
    }

    Spacer(modifier = Modifier.height(6.dp))
    Row(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.SpaceBetween,
      verticalAlignment = Alignment.CenterVertically
    ) {
      Text(
        text = rule.lastExecutedAtMillis?.let { "Last run: ${Formatters.formatDateTime(it)}" } ?: "Never executed",
        style = MaterialTheme.typography.bodySmall,
        color = semantic.mutedText,
        modifier = Modifier.weight(1f)
      )
      Row {
        IconButton(onClick = onRunNow) {
          Icon(Icons.Filled.PlayArrow, contentDescription = "Run rule now", tint = semantic.success)
        }
        IconButton(onClick = onEdit) {
          Icon(Icons.Filled.Edit, contentDescription = "Edit rule")
        }
        IconButton(onClick = onDelete) {
          Icon(Icons.Filled.Delete, contentDescription = "Delete rule", tint = semantic.danger)
        }
      }
    }
  }
}

@Composable
private fun ExecutionHistoryCard(event: SchedulerExecutionEventModel) {
  val semantic = ConduitThemeExtras.colors
  val tone = when (event.outcome) {
    SchedulerEventOutcome.SUCCESS -> PillTone.SUCCESS
    SchedulerEventOutcome.SKIPPED -> PillTone.NEUTRAL
    SchedulerEventOutcome.PAUSED -> PillTone.WARNING
    SchedulerEventOutcome.FAILED -> PillTone.DANGER
  }
  TelemetryCard {
    Row(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.SpaceBetween,
      verticalAlignment = Alignment.CenterVertically
    ) {
      Column(modifier = Modifier.weight(1f)) {
        Text(event.sourceLabel, style = MaterialTheme.typography.titleSmall)
        Text(
          text = Formatters.formatDateTime(event.executedAtMillis),
          style = MonoDataStyle,
          color = semantic.mutedText
        )
      }
      StatusPill(text = event.eventType.label.uppercase(), tone = tone, showDot = true)
    }
    Spacer(modifier = Modifier.height(6.dp))
    Text(event.detail, style = MaterialTheme.typography.bodySmall, color = semantic.mutedText)
  }
}
