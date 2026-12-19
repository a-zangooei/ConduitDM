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
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.domain.model.ScheduleRuleModel
import com.example.domain.util.Formatters
import com.example.domain.util.ScheduleEvaluator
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
  var showAddDialog by remember { mutableStateOf(false) }
  var pendingDelete by remember { mutableStateOf<ScheduleRuleModel?>(null) }

  Scaffold(
    modifier = modifier.fillMaxSize(),
    floatingActionButton = {
      FloatingActionButton(
        onClick = { showAddDialog = true },
        modifier = Modifier.testTag("scheduler_add_fab")
      ) {
        Icon(Icons.Filled.Add, contentDescription = "Add schedule rule")
      }
    }
  ) { innerPadding ->
    LazyColumn(
      modifier = Modifier
        .fillMaxSize()
        .padding(innerPadding),
      contentPadding = PaddingValues(16.dp, 12.dp, 16.dp, 88.dp),
      verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
      item {
        PhaseNoticeBanner(
          badge = "RULES ACTIVE",
          message = "Schedule windows evaluate live against device clock and persist in Room. Automated WorkManager execution binds when TDLib transfers activate in Phase 2.",
          tone = PillTone.PRIMARY
        )
      }

      if (rules.isEmpty()) {
        item {
          EmptyStatePanel(
            icon = Icons.Filled.Schedule,
            title = "No schedule rules configured",
            description = "Create overnight or unmetered Wi-Fi download windows with charging constraints and custom speed caps.",
            actionLabel = "Add Schedule",
            actionTestTag = "scheduler_empty_add_button",
            onAction = { showAddDialog = true }
          )
        }
      } else {
        items(rules, key = { it.id }) { rule ->
          val isActiveNow = rule.isEnabled && ScheduleEvaluator.isWindowActiveNow(
            rule.startMinuteOfDay, rule.endMinuteOfDay, rule.daysOfWeekMask
          )
          ScheduleRuleCard(
            rule = rule,
            isActiveNow = isActiveNow,
            onToggle = { enabled -> viewModel.toggleRule(rule, enabled) },
            onDelete = { pendingDelete = rule }
          )
        }
      }
    }
  }

  if (showAddDialog) {
    AddScheduleRuleDialog(
      onDismiss = { showAddDialog = false },
      onSave = { rule ->
        viewModel.saveRule(rule) { result ->
          result.onSuccess {
            showAddDialog = false
            onMessage("Schedule saved")
          }.onFailure { err ->
            onMessage(err.message ?: "Invalid schedule")
          }
        }
      }
    )
  }

  pendingDelete?.let { rule ->
    ConfirmActionDialog(
      title = "Delete schedule rule?",
      message = "Remove '${rule.label}'?",
      confirmLabel = "Delete",
      onConfirm = {
        viewModel.deleteRule(rule)
        pendingDelete = null
        onMessage("Schedule deleted")
      },
      onDismiss = { pendingDelete = null }
    )
  }
}

@Composable
private fun ScheduleRuleCard(
  rule: ScheduleRuleModel,
  isActiveNow: Boolean,
  onToggle: (Boolean) -> Unit,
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
        Spacer(modifier = Modifier.height(4.dp))
        Text(
          text = "${Formatters.formatMinuteOfDay(rule.startMinuteOfDay)} → ${Formatters.formatMinuteOfDay(rule.endMinuteOfDay)} · ${Formatters.formatDaysMask(rule.daysOfWeekMask)}",
          style = MonoDataStyle,
          color = semantic.mutedText
        )
      }
      Switch(checked = rule.isEnabled, onCheckedChange = onToggle)
    }

    Spacer(modifier = Modifier.height(10.dp))
    Row(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.SpaceBetween,
      verticalAlignment = Alignment.CenterVertically
    ) {
      Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        StatusPill(
          text = when {
            !rule.isEnabled -> "DISABLED"
            isActiveNow -> "ACTIVE NOW"
            else -> "STANDBY"
          },
          tone = when {
            !rule.isEnabled -> PillTone.NEUTRAL
            isActiveNow -> PillTone.SUCCESS
            else -> PillTone.WARNING
          },
          showDot = true
        )
        if (rule.requireUnmeteredWifi) {
          StatusPill(text = "WI-FI", tone = PillTone.PRIMARY)
        }
        if (rule.requireCharging) {
          StatusPill(text = "CHARGING", tone = PillTone.NEUTRAL)
        }
      }
      IconButton(onClick = onDelete) {
        Icon(Icons.Filled.Delete, contentDescription = "Delete schedule", tint = semantic.danger)
      }
    }
    Spacer(modifier = Modifier.height(4.dp))
    Text(
      text = "Max parallel: ${rule.maxConcurrent} · Speed cap: ${Formatters.formatSpeedKbps(rule.speedCapKbps)} · Auto-pause: ${if (rule.autoPauseOutsideWindow) "On" else "Off"}",
      style = MaterialTheme.typography.bodySmall,
      color = semantic.mutedText
    )
  }
}

@Composable
private fun AddScheduleRuleDialog(
  onDismiss: () -> Unit,
  onSave: (ScheduleRuleModel) -> Unit
) {
  var label by remember { mutableStateOf("") }
  var startHour by remember { mutableStateOf("1") }
  var endHour by remember { mutableStateOf("6") }
  var daysMask by remember { mutableIntStateOf(0b1111111) }
  var requireWifi by remember { mutableStateOf(true) }
  var requireCharging by remember { mutableStateOf(false) }
  var autoPause by remember { mutableStateOf(true) }
  var maxConcurrent by remember { mutableFloatStateOf(2f) }
  var speedCap by remember { mutableStateOf("") }
  var error by remember { mutableStateOf<String?>(null) }

  val dayLabels = listOf("Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun")

  AlertDialog(
    onDismissRequest = onDismiss,
    title = { Text("New Schedule Rule", style = MaterialTheme.typography.headlineSmall) },
    text = {
      Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedTextField(
          value = label,
          onValueChange = { label = it; error = null },
          label = { Text("Rule name *") },
          placeholder = { Text("e.g., Night Unmetered") },
          singleLine = true,
          isError = error != null,
          supportingText = error?.let { msg -> { Text(msg) } },
          modifier = Modifier.fillMaxWidth().testTag("schedule_label_input")
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
          OutlinedTextField(
            value = startHour,
            onValueChange = { startHour = it },
            label = { Text("Start hour (0-23)") },
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            modifier = Modifier.weight(1f)
          )
          OutlinedTextField(
            value = endHour,
            onValueChange = { endHour = it },
            label = { Text("End hour (0-23)") },
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            modifier = Modifier.weight(1f)
          )
        }
        Text("Days", style = MaterialTheme.typography.labelMedium)
        LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
          items(dayLabels.indices.toList()) { idx ->
            val selected = (daysMask and (1 shl idx)) != 0
            FilterChip(
              selected = selected,
              onClick = { daysMask = daysMask xor (1 shl idx) },
              label = { Text(dayLabels[idx]) }
            )
          }
        }
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.SpaceBetween,
          verticalAlignment = Alignment.CenterVertically
        ) {
          Text("Require unmetered Wi-Fi", style = MaterialTheme.typography.bodyMedium)
          Switch(checked = requireWifi, onCheckedChange = { requireWifi = it })
        }
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.SpaceBetween,
          verticalAlignment = Alignment.CenterVertically
        ) {
          Text("Require charging", style = MaterialTheme.typography.bodyMedium)
          Switch(checked = requireCharging, onCheckedChange = { requireCharging = it })
        }
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.SpaceBetween,
          verticalAlignment = Alignment.CenterVertically
        ) {
          Text("Auto-pause outside window", style = MaterialTheme.typography.bodyMedium)
          Switch(checked = autoPause, onCheckedChange = { autoPause = it })
        }
        Text("Max concurrent: ${maxConcurrent.toInt()}", style = MaterialTheme.typography.bodySmall)
        Slider(value = maxConcurrent, onValueChange = { maxConcurrent = it }, valueRange = 1f..6f, steps = 4)
        OutlinedTextField(
          value = speedCap,
          onValueChange = { speedCap = it },
          label = { Text("Speed cap KB/s (blank = unlimited)") },
          singleLine = true,
          keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
          modifier = Modifier.fillMaxWidth()
        )
      }
    },
    confirmButton = {
      Button(
        onClick = {
          val sh = startHour.toIntOrNull()?.coerceIn(0, 23) ?: 1
          val eh = endHour.toIntOrNull()?.coerceIn(0, 23) ?: 6
          if (label.isBlank()) {
            error = "Enter a rule name"
          } else {
            onSave(
              ScheduleRuleModel(
                label = label,
                isEnabled = true,
                startMinuteOfDay = sh * 60,
                endMinuteOfDay = eh * 60,
                daysOfWeekMask = daysMask,
                requireUnmeteredWifi = requireWifi,
                requireCharging = requireCharging,
                maxConcurrent = maxConcurrent.toInt(),
                speedCapKbps = speedCap.toIntOrNull() ?: 0,
                autoPauseOutsideWindow = autoPause
              )
            )
          }
        },
        modifier = Modifier.testTag("save_schedule_button")
      ) {
        Text("Save")
      }
    },
    dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
  )
}
