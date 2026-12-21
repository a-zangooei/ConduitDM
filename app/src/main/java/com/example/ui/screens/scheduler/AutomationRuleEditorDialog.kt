package com.example.ui.screens.scheduler

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.domain.model.AutomationActionType
import com.example.domain.model.AutomationRuleModel
import com.example.domain.model.AutomationTriggerType
import com.example.domain.model.ScheduleNetworkMode
import com.example.domain.model.ScheduleRuleModel

@Composable
fun AutomationRuleEditorDialog(
  schedules: List<ScheduleRuleModel>,
  initial: AutomationRuleModel? = null,
  onDismiss: () -> Unit,
  onSave: (AutomationRuleModel) -> Unit
) {
  val resources = LocalResources.current
  var label by remember(initial) { mutableStateOf(initial?.label.orEmpty()) }
  var trigger by remember(initial) { mutableStateOf(initial?.triggerType ?: AutomationTriggerType.SCHEDULE_WINDOW_START) }
  var action by remember(initial) { mutableStateOf(initial?.actionType ?: AutomationActionType.START_QUEUE) }
  var linkedScheduleId by remember(initial) { mutableStateOf(initial?.linkedScheduleId) }
  var networkMode by remember(initial) { mutableStateOf(initial?.networkMode ?: ScheduleNetworkMode.WIFI_ONLY) }
  var requireCharging by remember(initial) { mutableStateOf(initial?.requireCharging ?: false) }
  var pauseInBatterySaver by remember(initial) { mutableStateOf(initial?.pauseInBatterySaver ?: true) }
  var requireActiveWindow by remember(initial) { mutableStateOf(initial?.requireActiveScheduleWindow ?: false) }
  var minStorageMb by remember(initial) { mutableStateOf((initial?.minStorageMb ?: 512).toString()) }
  var maxDailyMb by remember(initial) { mutableStateOf(initial?.maxDailyTransferMb?.takeIf { it > 0 }?.toString().orEmpty()) }
  var speedCap by remember(initial) { mutableStateOf(initial?.speedCapKbps?.takeIf { it > 0 }?.toString().orEmpty()) }
  var maxConcurrent by remember(initial) { mutableStateOf(initial?.maxConcurrent?.takeIf { it > 0 }?.toString().orEmpty()) }
  var error by remember { mutableStateOf<String?>(null) }

  AlertDialog(
    onDismissRequest = onDismiss,
    title = {
      Text(
        text = stringResource(if (initial == null) R.string.scheduler_rule_dialog_new else R.string.scheduler_rule_dialog_edit),
        style = MaterialTheme.typography.headlineSmall
      )
    },
    text = {
      Column(
        modifier = Modifier
          .fillMaxWidth()
          .heightIn(max = 460.dp)
          .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(8.dp)
      ) {
        OutlinedTextField(
          value = label,
          onValueChange = { label = it; error = null },
          label = { Text(stringResource(R.string.scheduler_rule_dialog_name)) },
          placeholder = { Text(stringResource(R.string.scheduler_rule_dialog_name_placeholder)) },
          singleLine = true,
          isError = error != null,
          supportingText = error?.let { msg -> { Text(msg) } },
          modifier = Modifier.fillMaxWidth().testTag("rule_label_input")
        )

        Text(stringResource(R.string.scheduler_rule_dialog_trigger), style = MaterialTheme.typography.labelMedium)
        LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
          items(AutomationTriggerType.entries) { item ->
            FilterChip(
              selected = trigger == item,
              onClick = { trigger = item },
              label = { Text(item.label) }
            )
          }
        }

        if (schedules.isNotEmpty() && trigger == AutomationTriggerType.SCHEDULE_WINDOW_START) {
          Text(stringResource(R.string.scheduler_rule_dialog_link_schedule), style = MaterialTheme.typography.labelMedium)
          LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            item {
              FilterChip(
                selected = linkedScheduleId == null,
                onClick = { linkedScheduleId = null },
                label = { Text(stringResource(R.string.scheduler_rule_dialog_any_schedule)) }
              )
            }
            items(schedules, key = { it.id }) { sched ->
              FilterChip(
                selected = linkedScheduleId == sched.id,
                onClick = { linkedScheduleId = sched.id },
                label = { Text(sched.label) }
              )
            }
          }
        }

        Text(stringResource(R.string.scheduler_rule_dialog_action), style = MaterialTheme.typography.labelMedium)
        LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
          items(AutomationActionType.entries) { item ->
            FilterChip(
              selected = action == item,
              onClick = { action = item },
              label = { Text(item.label) }
            )
          }
        }

        Text(stringResource(R.string.scheduler_dialog_network), style = MaterialTheme.typography.labelMedium)
        LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
          items(ScheduleNetworkMode.entries) { mode ->
            FilterChip(
              selected = networkMode == mode,
              onClick = { networkMode = mode },
              label = { Text(mode.label) }
            )
          }
        }

        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.SpaceBetween,
          verticalAlignment = Alignment.CenterVertically
        ) {
          Text(stringResource(R.string.scheduler_dialog_require_charging), style = MaterialTheme.typography.bodyMedium)
          Switch(checked = requireCharging, onCheckedChange = { requireCharging = it })
        }
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.SpaceBetween,
          verticalAlignment = Alignment.CenterVertically
        ) {
          Text(stringResource(R.string.scheduler_rule_dialog_respect_battery), style = MaterialTheme.typography.bodyMedium)
          Switch(checked = pauseInBatterySaver, onCheckedChange = { pauseInBatterySaver = it })
        }
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.SpaceBetween,
          verticalAlignment = Alignment.CenterVertically
        ) {
          Text(stringResource(R.string.scheduler_rule_dialog_only_active), style = MaterialTheme.typography.bodyMedium)
          Switch(checked = requireActiveWindow, onCheckedChange = { requireActiveWindow = it })
        }

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
          OutlinedTextField(
            value = minStorageMb,
            onValueChange = { minStorageMb = it },
            label = { Text(stringResource(R.string.scheduler_dialog_min_free_mb)) },
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            modifier = Modifier.weight(1f)
          )
          OutlinedTextField(
            value = maxDailyMb,
            onValueChange = { maxDailyMb = it },
            label = { Text(stringResource(R.string.scheduler_dialog_daily_cap_mb)) },
            placeholder = { Text(stringResource(R.string.scheduler_dialog_cap_off_hint)) },
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            modifier = Modifier.weight(1f)
          )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
          OutlinedTextField(
            value = maxConcurrent,
            onValueChange = { maxConcurrent = it },
            label = { Text(stringResource(R.string.scheduler_rule_dialog_parallel_keep)) },
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            modifier = Modifier.weight(1f)
          )
          OutlinedTextField(
            value = speedCap,
            onValueChange = { speedCap = it },
            label = { Text(stringResource(R.string.scheduler_rule_dialog_kbps_keep)) },
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            modifier = Modifier.weight(1f)
          )
        }
      }
    },
    confirmButton = {
      Button(
        onClick = {
          if (label.isBlank()) {
            error = resources.getString(R.string.scheduler_rule_dialog_name_error)
            return@Button
          }
          onSave(
            (initial ?: AutomationRuleModel(label = label.trim())).copy(
              label = label.trim(),
              isEnabled = initial?.isEnabled ?: true,
              triggerType = trigger,
              linkedScheduleId = if (trigger == AutomationTriggerType.SCHEDULE_WINDOW_START) linkedScheduleId else null,
              networkMode = networkMode,
              requireCharging = requireCharging,
              pauseInBatterySaver = pauseInBatterySaver,
              minStorageMb = (minStorageMb.toIntOrNull() ?: 512).coerceAtLeast(0),
              maxDailyTransferMb = (maxDailyMb.toIntOrNull() ?: 0).coerceAtLeast(0),
              requireActiveScheduleWindow = requireActiveWindow,
              actionType = action,
              speedCapKbps = (speedCap.toIntOrNull() ?: 0).coerceAtLeast(0),
              maxConcurrent = (maxConcurrent.toIntOrNull() ?: 0).coerceIn(0, 8)
            )
          )
        },
        modifier = Modifier.testTag("save_rule_button")
      ) {
        Text(stringResource(if (initial == null) R.string.action_save else R.string.action_update))
      }
    },
    dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) } }
  )
}
