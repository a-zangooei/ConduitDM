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
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.domain.model.ScheduleNetworkMode
import com.example.domain.model.ScheduleRuleModel
import com.example.domain.model.ScheduleType
import java.text.DateFormatSymbols
import java.util.Calendar
import java.util.TimeZone

@Composable
fun ScheduleEditorDialog(
  initial: ScheduleRuleModel? = null,
  onDismiss: () -> Unit,
  onSave: (ScheduleRuleModel) -> Unit
) {
  val resources = LocalResources.current
  var label by remember(initial) { mutableStateOf(initial?.label.orEmpty()) }
  var scheduleType by remember(initial) { mutableStateOf(initial?.scheduleType ?: ScheduleType.WEEKLY) }
  var startHour by remember(initial) { mutableStateOf(((initial?.startMinuteOfDay ?: 60) / 60).toString()) }
  var startMinute by remember(initial) { mutableStateOf(((initial?.startMinuteOfDay ?: 60) % 60).toString().padStart(2, '0')) }
  var endHour by remember(initial) { mutableStateOf(((initial?.endMinuteOfDay ?: 360) / 60).toString()) }
  var endMinute by remember(initial) { mutableStateOf(((initial?.endMinuteOfDay ?: 360) % 60).toString().padStart(2, '0')) }
  var repeatInterval by remember(initial) { mutableStateOf((initial?.repeatIntervalMinutes ?: 60).toString()) }
  var oneTimeHoursAhead by remember(initial) {
    mutableStateOf(
      if (initial?.oneTimeTriggerMillis != null) {
        ((initial.oneTimeTriggerMillis - System.currentTimeMillis()) / 3_600_000L).coerceAtLeast(1L).toString()
      } else "2"
    )
  }
  var daysMask by remember(initial) { mutableIntStateOf(initial?.daysOfWeekMask ?: 0b1111111) }
  var networkMode by remember(initial) { mutableStateOf(initial?.networkMode ?: ScheduleNetworkMode.WIFI_ONLY) }
  var requireCharging by remember(initial) { mutableStateOf(initial?.requireCharging ?: false) }
  var autoPause by remember(initial) { mutableStateOf(initial?.autoPauseOutsideWindow ?: true) }
  var maxConcurrent by remember(initial) { mutableFloatStateOf((initial?.maxConcurrent ?: 2).toFloat().coerceIn(1f, 8f)) }
  var minStorageMb by remember(initial) { mutableStateOf((initial?.minStorageMb ?: 512).toString()) }
  var maxDailyMb by remember(initial) { mutableStateOf(initial?.maxDailyTransferMb?.takeIf { it > 0 }?.toString().orEmpty()) }
  var speedCap by remember(initial) { mutableStateOf(initial?.speedCapKbps?.takeIf { it > 0 }?.toString().orEmpty()) }
  var error by remember { mutableStateOf<String?>(null) }

  val dayLabels = remember {
    val symbols = DateFormatSymbols.getInstance().shortWeekdays
    listOf(
      symbols[Calendar.MONDAY],
      symbols[Calendar.TUESDAY],
      symbols[Calendar.WEDNESDAY],
      symbols[Calendar.THURSDAY],
      symbols[Calendar.FRIDAY],
      symbols[Calendar.SATURDAY],
      symbols[Calendar.SUNDAY]
    )
  }

  AlertDialog(
    onDismissRequest = onDismiss,
    title = {
      Text(
        text = stringResource(if (initial == null) R.string.scheduler_dialog_new_schedule else R.string.scheduler_dialog_edit_schedule),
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
          label = { Text(stringResource(R.string.scheduler_dialog_name_label)) },
          placeholder = { Text(stringResource(R.string.scheduler_dialog_name_placeholder)) },
          singleLine = true,
          isError = error != null,
          supportingText = error?.let { msg -> { Text(msg) } },
          modifier = Modifier.fillMaxWidth().testTag("schedule_label_input")
        )

        Text(stringResource(R.string.scheduler_dialog_type), style = MaterialTheme.typography.labelMedium)
        LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
          items(ScheduleType.entries) { type ->
            FilterChip(
              selected = scheduleType == type,
              onClick = { scheduleType = type },
              label = { Text(type.label) },
              modifier = Modifier.testTag("schedule_type_${type.name.lowercase()}")
            )
          }
        }

        when (scheduleType) {
          ScheduleType.ONE_TIME -> {
            OutlinedTextField(
              value = oneTimeHoursAhead,
              onValueChange = { oneTimeHoursAhead = it },
              label = { Text(stringResource(R.string.scheduler_dialog_run_in_hours)) },
              singleLine = true,
              keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
              modifier = Modifier.fillMaxWidth().testTag("schedule_onetime_hours_input")
            )
          }
          ScheduleType.REPEATING -> {
            OutlinedTextField(
              value = repeatInterval,
              onValueChange = { repeatInterval = it },
              label = { Text(stringResource(R.string.scheduler_dialog_repeat_min)) },
              singleLine = true,
              keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
              modifier = Modifier.fillMaxWidth().testTag("schedule_repeat_input")
            )
          }
          else -> Unit
        }

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
          OutlinedTextField(
            value = startHour,
            onValueChange = { startHour = it },
            label = { Text(stringResource(R.string.scheduler_dialog_start_hr)) },
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            modifier = Modifier.weight(1f)
          )
          OutlinedTextField(
            value = startMinute,
            onValueChange = { startMinute = it },
            label = { Text(stringResource(R.string.scheduler_dialog_start_min)) },
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            modifier = Modifier.weight(1f)
          )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
          OutlinedTextField(
            value = endHour,
            onValueChange = { endHour = it },
            label = { Text(stringResource(R.string.scheduler_dialog_end_hr)) },
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            modifier = Modifier.weight(1f)
          )
          OutlinedTextField(
            value = endMinute,
            onValueChange = { endMinute = it },
            label = { Text(stringResource(R.string.scheduler_dialog_end_min)) },
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            modifier = Modifier.weight(1f)
          )
        }

        if (scheduleType == ScheduleType.WEEKLY) {
          Text(stringResource(R.string.scheduler_dialog_days), style = MaterialTheme.typography.labelMedium)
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
          Column(modifier = Modifier.weight(1f)) {
            Text(stringResource(R.string.scheduler_dialog_auto_pause), style = MaterialTheme.typography.bodyMedium)
            Text(stringResource(R.string.scheduler_dialog_auto_pause_sub), style = MaterialTheme.typography.bodySmall)
          }
          Switch(checked = autoPause, onCheckedChange = { autoPause = it })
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

        Text(
          text = stringResource(R.string.scheduler_dialog_max_concurrent, maxConcurrent.toInt()),
          style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = "tnum")
        )
        Slider(value = maxConcurrent, onValueChange = { maxConcurrent = it }, valueRange = 1f..8f, steps = 6)

        OutlinedTextField(
          value = speedCap,
          onValueChange = { speedCap = it },
          label = { Text(stringResource(R.string.scheduler_dialog_speed_cap)) },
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
          val sm = startMinute.toIntOrNull()?.coerceIn(0, 59) ?: 0
          val eh = endHour.toIntOrNull()?.coerceIn(0, 23) ?: 6
          val em = endMinute.toIntOrNull()?.coerceIn(0, 59) ?: 0
          if (label.isBlank()) {
            error = resources.getString(R.string.scheduler_dialog_name_error)
            return@Button
          }
          if (scheduleType == ScheduleType.WEEKLY && daysMask == 0) {
            error = resources.getString(R.string.scheduler_dialog_days_error)
            return@Button
          }
          val oneTimeMillis = if (scheduleType == ScheduleType.ONE_TIME) {
            val hours = (oneTimeHoursAhead.toLongOrNull() ?: 2L).coerceAtLeast(1L)
            Calendar.getInstance().apply {
              timeInMillis = System.currentTimeMillis() + hours * 3_600_000L
              set(Calendar.SECOND, 0)
              set(Calendar.MILLISECOND, 0)
            }.timeInMillis
          } else null
          onSave(
            (initial ?: ScheduleRuleModel(label = label.trim())).copy(
              label = label.trim(),
              isEnabled = initial?.isEnabled ?: true,
              scheduleType = scheduleType,
              startMinuteOfDay = sh * 60 + sm,
              endMinuteOfDay = eh * 60 + em,
              daysOfWeekMask = if (scheduleType == ScheduleType.DAILY) 0b1111111 else daysMask,
              oneTimeTriggerMillis = oneTimeMillis ?: initial?.oneTimeTriggerMillis?.takeIf { scheduleType == ScheduleType.REPEATING },
              repeatIntervalMinutes = (repeatInterval.toIntOrNull() ?: 60).coerceAtLeast(15),
              timezoneId = TimeZone.getDefault().id,
              networkMode = networkMode,
              requireUnmeteredWifi = networkMode != ScheduleNetworkMode.ANY,
              requireCharging = requireCharging,
              minStorageMb = (minStorageMb.toIntOrNull() ?: 512).coerceAtLeast(0),
              maxDailyTransferMb = (maxDailyMb.toIntOrNull() ?: 0).coerceAtLeast(0),
              maxConcurrent = maxConcurrent.toInt().coerceIn(1, 8),
              speedCapKbps = (speedCap.toIntOrNull() ?: 0).coerceAtLeast(0),
              autoPauseOutsideWindow = autoPause
            )
          )
        },
        modifier = Modifier.testTag("save_schedule_button")
      ) {
        Text(stringResource(if (initial == null) R.string.action_save else R.string.action_update))
      }
    },
    dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) } }
  )
}
