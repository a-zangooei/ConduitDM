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
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.R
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
  val resources = LocalResources.current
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
            contentDescription = stringResource(
              if (selectedTab == 0) R.string.scheduler_cd_add_schedule else R.string.scheduler_cd_add_rule
            )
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
          text = { Text(stringResource(R.string.scheduler_tab_schedules, rules.size), maxLines = 1, overflow = TextOverflow.Ellipsis) },
          modifier = Modifier.testTag("scheduler_tab_schedules")
        )
        Tab(
          selected = selectedTab == 1,
          onClick = { selectedTab = 1 },
          text = { Text(stringResource(R.string.scheduler_tab_rules, automationRules.size), maxLines = 1, overflow = TextOverflow.Ellipsis) },
          modifier = Modifier.testTag("scheduler_tab_rules")
        )
        Tab(
          selected = selectedTab == 2,
          onClick = { selectedTab = 2 },
          text = { Text(stringResource(R.string.scheduler_tab_history), maxLines = 1, overflow = TextOverflow.Ellipsis) },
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
                badge = stringResource(R.string.scheduler_badge_workmanager),
                message = stringResource(R.string.scheduler_banner),
                tone = PillTone.PRIMARY
              )
            }
            if (rules.isEmpty()) {
              item {
                EmptyStatePanel(
                  icon = Icons.Filled.Schedule,
                  title = stringResource(R.string.scheduler_empty_title),
                  description = stringResource(R.string.scheduler_empty_desc),
                  actionLabel = stringResource(R.string.scheduler_empty_add),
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
                  title = stringResource(R.string.scheduler_empty_rules_title),
                  description = stringResource(R.string.scheduler_empty_rules_desc),
                  actionLabel = stringResource(R.string.scheduler_empty_add_rule),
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
                      label = { Text(stringResource(R.string.scheduler_tab_all)) }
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
                    Icon(Icons.Filled.Delete, contentDescription = stringResource(R.string.scheduler_cd_clear_history))
                  }
                }
              }
            }

            if (filteredHistory.isEmpty()) {
              item {
                EmptyStatePanel(
                  icon = Icons.Filled.History,
                  title = stringResource(R.string.scheduler_empty_history_title),
                  description = stringResource(R.string.scheduler_empty_history_desc)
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
            onMessage(resources.getString(R.string.scheduler_msg_saved))
          }.onFailure { err ->
            onMessage(err.message ?: resources.getString(R.string.scheduler_msg_invalid))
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
            onMessage(resources.getString(R.string.scheduler_msg_rule_saved))
          }.onFailure { err ->
            onMessage(err.message ?: resources.getString(R.string.scheduler_msg_rule_invalid))
          }
        }
      }
    )
  }

  pendingDeleteSchedule?.let { rule ->
    ConfirmActionDialog(
      title = stringResource(R.string.scheduler_delete_schedule_title),
      message = stringResource(R.string.scheduler_delete_item_msg, rule.label),
      confirmLabel = stringResource(R.string.action_delete),
      onConfirm = {
        viewModel.deleteRule(rule)
        pendingDeleteSchedule = null
        onMessage(resources.getString(R.string.scheduler_msg_deleted))
      },
      onDismiss = { pendingDeleteSchedule = null }
    )
  }

  pendingDeleteRule?.let { rule ->
    ConfirmActionDialog(
      title = stringResource(R.string.scheduler_delete_rule_title),
      message = stringResource(R.string.scheduler_delete_item_msg, rule.label),
      confirmLabel = stringResource(R.string.action_delete),
      onConfirm = {
        viewModel.deleteAutomationRule(rule)
        pendingDeleteRule = null
        onMessage(resources.getString(R.string.scheduler_msg_rule_deleted))
      },
      onDismiss = { pendingDeleteRule = null }
    )
  }

  if (pendingClearHistory) {
    ConfirmActionDialog(
      title = stringResource(R.string.scheduler_clear_history_title),
      message = stringResource(R.string.scheduler_clear_history_msg),
      confirmLabel = stringResource(R.string.action_clear),
      onConfirm = {
        viewModel.clearHistory()
        pendingClearHistory = false
        onMessage(resources.getString(R.string.scheduler_msg_history_cleared))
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
        Text(
          text = stringResource(R.string.scheduler_next_run_title),
          style = MaterialTheme.typography.labelMedium,
          color = semantic.mutedText
        )
        Text(
          text = when {
            nextRun == null -> stringResource(R.string.scheduler_none_scheduled)
            nextRun.isActiveNow -> stringResource(R.string.scheduler_active_now_suffix, nextRun.label)
            else -> "${nextRun.label} (${ScheduleCalculator.formatApproximateEta(nextRun.triggerAtMillis, now)})"
          },
          style = MaterialTheme.typography.titleSmall.copy(fontFeatureSettings = "tnum"),
          maxLines = 2,
          overflow = TextOverflow.Ellipsis
        )
        if (nextRun != null && !nextRun.isActiveNow) {
          Text(
            text = stringResource(
              R.string.scheduler_timezone_meta,
              Formatters.formatDateTime(nextRun.triggerAtMillis),
              nextRun.timezoneId
            ),
            style = MonoDataStyle,
            color = semantic.mutedText
          )
        }
      }
      OutlinedButton(
        onClick = onEvaluateNow,
        modifier = Modifier.testTag("scheduler_evaluate_now_button")
      ) {
        Icon(Icons.Filled.Refresh, contentDescription = stringResource(R.string.scheduler_cd_evaluate))
      }
    }

    Spacer(modifier = Modifier.height(10.dp))
    LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
      item {
        StatusPill(
          text = conditions.network.transportLabel,
          tone = if (conditions.network.isConnected) PillTone.SUCCESS else PillTone.DANGER,
          showDot = true
        )
      }
      item {
        StatusPill(
          text = stringResource(
            if (conditions.battery.isCharging) R.string.scheduler_charging_pct else R.string.scheduler_battery_pct,
            conditions.battery.levelPercent
          ),
          tone = if (conditions.battery.isCharging) PillTone.SUCCESS else PillTone.NEUTRAL
        )
      }
      if (conditions.battery.isPowerSaveMode) {
        item {
          StatusPill(
            text = stringResource(R.string.scheduler_battery_saver),
            tone = PillTone.WARNING,
            showDot = true
          )
        }
      }
      item {
        StatusPill(
          text = stringResource(R.string.scheduler_free_mb, conditions.availableStorageMb),
          tone = if (conditions.availableStorageMb in 1..511) PillTone.WARNING else PillTone.PRIMARY
        )
      }
      if (conditions.dailyLimitBytes > 0L) {
        val usedMb = conditions.todayTransferredBytes / (1024L * 1024L)
        val capMb = conditions.dailyLimitBytes / (1024L * 1024L)
        item {
          StatusPill(
            text = stringResource(R.string.scheduler_today_mb, usedMb, capMb),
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
    ScheduleType.ONE_TIME -> rule.oneTimeTriggerMillis?.let { Formatters.formatDateTime(it) }
      ?: stringResource(R.string.scheduler_timing_no_time)
    ScheduleType.REPEATING -> stringResource(
      R.string.scheduler_timing_repeating,
      rule.repeatIntervalMinutes,
      Formatters.formatMinuteOfDay(rule.startMinuteOfDay),
      Formatters.formatMinuteOfDay(rule.endMinuteOfDay)
    )
    ScheduleType.DAILY -> stringResource(
      R.string.scheduler_timing_daily,
      Formatters.formatMinuteOfDay(rule.startMinuteOfDay),
      Formatters.formatMinuteOfDay(rule.endMinuteOfDay)
    )
    ScheduleType.WEEKLY -> stringResource(
      R.string.scheduler_timing_weekly,
      Formatters.formatMinuteOfDay(rule.startMinuteOfDay),
      Formatters.formatMinuteOfDay(rule.endMinuteOfDay),
      Formatters.formatDaysMask(rule.daysOfWeekMask)
    )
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
            !rule.isEnabled -> stringResource(R.string.status_disabled)
            isActiveNow -> stringResource(R.string.status_active_now)
            else -> rule.scheduleType.label
          },
          tone = when {
            !rule.isEnabled -> PillTone.NEUTRAL
            isActiveNow -> PillTone.SUCCESS
            else -> PillTone.PRIMARY
          },
          showDot = true
        )
      }
      item { StatusPill(text = rule.networkMode.label, tone = PillTone.NEUTRAL) }
      if (rule.requireCharging) item { StatusPill(text = stringResource(R.string.scheduler_rule_charging), tone = PillTone.NEUTRAL) }
      if (rule.autoPauseOutsideWindow) item { StatusPill(text = stringResource(R.string.scheduler_rule_auto_pause), tone = PillTone.WARNING) }
      if (rule.maxDailyTransferMb > 0) item { StatusPill(text = stringResource(R.string.scheduler_rule_cap_mb, rule.maxDailyTransferMb), tone = PillTone.NEUTRAL) }
    }

    Spacer(modifier = Modifier.height(6.dp))
    Row(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.SpaceBetween,
      verticalAlignment = Alignment.CenterVertically
    ) {
      Text(
        text = stringResource(
          R.string.scheduler_card_meta,
          rule.maxConcurrent,
          Formatters.formatSpeedKbps(rule.speedCapKbps),
          rule.minStorageMb
        ),
        style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = "tnum"),
        color = semantic.mutedText,
        modifier = Modifier.weight(1f)
      )
      Row {
        IconButton(onClick = onEdit) {
          Icon(Icons.Filled.Edit, contentDescription = stringResource(R.string.scheduler_cd_edit_schedule))
        }
        IconButton(onClick = onDelete) {
          Icon(Icons.Filled.Delete, contentDescription = stringResource(R.string.scheduler_cd_delete_schedule), tint = semantic.danger)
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
          text = stringResource(R.string.scheduler_when_arrow, rule.triggerType.label, rule.actionType.label),
          style = MonoDataStyle,
          color = MaterialTheme.colorScheme.primary
        )
      }
      Switch(checked = rule.isEnabled, onCheckedChange = onToggle)
    }

    Spacer(modifier = Modifier.height(8.dp))
    LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
      item { StatusPill(text = rule.networkMode.label, tone = PillTone.PRIMARY) }
      if (rule.requireCharging) item { StatusPill(text = stringResource(R.string.scheduler_rule_charging), tone = PillTone.NEUTRAL) }
      if (rule.pauseInBatterySaver) item { StatusPill(text = stringResource(R.string.scheduler_rule_no_battery_saver), tone = PillTone.NEUTRAL) }
      if (rule.requireActiveScheduleWindow) item { StatusPill(text = stringResource(R.string.scheduler_rule_in_window), tone = PillTone.WARNING) }
      item { StatusPill(text = stringResource(R.string.scheduler_rule_min_mb, rule.minStorageMb), tone = PillTone.NEUTRAL) }
    }

    Spacer(modifier = Modifier.height(6.dp))
    Row(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.SpaceBetween,
      verticalAlignment = Alignment.CenterVertically
    ) {
      Text(
        text = rule.lastExecutedAtMillis?.let {
          stringResource(R.string.scheduler_rule_last_run, Formatters.formatDateTime(it))
        } ?: stringResource(R.string.scheduler_rule_never_run),
        style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = "tnum"),
        color = semantic.mutedText,
        modifier = Modifier.weight(1f)
      )
      Row {
        IconButton(onClick = onRunNow) {
          Icon(Icons.Filled.PlayArrow, contentDescription = stringResource(R.string.scheduler_cd_run_now), tint = semantic.success)
        }
        IconButton(onClick = onEdit) {
          Icon(Icons.Filled.Edit, contentDescription = stringResource(R.string.scheduler_cd_edit_rule))
        }
        IconButton(onClick = onDelete) {
          Icon(Icons.Filled.Delete, contentDescription = stringResource(R.string.scheduler_cd_delete_rule), tint = semantic.danger)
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
      StatusPill(text = event.eventType.label, tone = tone, showDot = true)
    }
    Spacer(modifier = Modifier.height(6.dp))
    Text(event.detail, style = MaterialTheme.typography.bodySmall, color = semantic.mutedText)
  }
}
