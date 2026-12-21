package com.example.ui.screens.settings

import android.Manifest
import android.content.Intent
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.BuildConfig
import com.example.R
import com.example.domain.model.AccentPreset
import com.example.domain.model.DuplicatePolicy
import com.example.domain.model.NotificationEventType
import com.example.domain.model.ProxyFailoverScope
import com.example.domain.model.ProxySelectionStrategy
import com.example.domain.model.RetryBackoffMode
import com.example.domain.model.ThemeMode
import com.example.service.AndroidNotificationDispatcher
import com.example.ui.components.ConduitKeyValueRow
import com.example.ui.components.PillTone
import com.example.ui.components.SectionHeader
import com.example.ui.components.StatusPill
import com.example.ui.components.TelemetryCard
import com.example.ui.theme.ConduitThemeExtras
import com.example.ui.theme.accentSwatchColor
import com.example.ui.viewmodel.SettingsViewModel

@Composable
fun SettingsScreen(
  viewModel: SettingsViewModel,
  onMessage: (String) -> Unit,
  modifier: Modifier = Modifier
) {
  val context = LocalContext.current
  val resources = LocalResources.current
  val settings by viewModel.settings.collectAsStateWithLifecycle()
  val vaultHealth by viewModel.vaultHealth.collectAsStateWithLifecycle()
  val dbReady by viewModel.dbReady.collectAsStateWithLifecycle()
  val tgReadiness by viewModel.telegramReadiness.collectAsStateWithLifecycle()
  val dlReadiness by viewModel.downloadReadiness.collectAsStateWithLifecycle()
  val tunnelReadiness by viewModel.tunnelReadiness.collectAsStateWithLifecycle()
  val semantic = ConduitThemeExtras.colors

  var hasNotifPermission by remember {
    mutableStateOf(AndroidNotificationDispatcher.hasNotificationPermission(context))
  }

  val notificationPermissionLauncher = rememberLauncherForActivityResult(
    contract = ActivityResultContracts.RequestPermission()
  ) { granted ->
    hasNotifPermission = granted
    onMessage(
      resources.getString(
        if (granted) R.string.settings_msg_notif_granted else R.string.settings_msg_notif_denied
      )
    )
  }

  LazyColumn(
    modifier = modifier.fillMaxSize(),
    contentPadding = PaddingValues(16.dp),
    verticalArrangement = Arrangement.spacedBy(14.dp)
  ) {
    // Appearance
    item {
      SectionHeader(title = stringResource(R.string.settings_appearance))
      Spacer(modifier = Modifier.height(6.dp))
      TelemetryCard {
        Text(stringResource(R.string.settings_theme_mode), style = MaterialTheme.typography.titleSmall)
        Spacer(modifier = Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
          ThemeMode.entries.forEach { mode ->
            FilterChip(
              selected = settings.themeMode == mode,
              onClick = { viewModel.updateSettings { it.copy(themeMode = mode) } },
              label = { Text(mode.label) },
              modifier = Modifier.testTag("theme_chip_${mode.name.lowercase()}")
            )
          }
        }
        Spacer(modifier = Modifier.height(10.dp))
        Text(stringResource(R.string.settings_accent_preset), style = MaterialTheme.typography.titleSmall)
        Spacer(modifier = Modifier.height(6.dp))
        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
          items(AccentPreset.entries) { preset ->
            val swatch = accentSwatchColor(preset, useDark = settings.themeMode != ThemeMode.LIGHT)
            FilterChip(
              selected = settings.accentPreset == preset,
              onClick = { viewModel.updateSettings { it.copy(accentPreset = preset, dynamicColor = false) } },
              enabled = !settings.dynamicColor || settings.accentPreset != preset,
              leadingIcon = {
                Box(
                  modifier = Modifier
                    .size(12.dp)
                    .clip(CircleShape)
                    .background(swatch)
                )
              },
              label = { Text(preset.label) },
              modifier = Modifier.testTag("accent_chip_${preset.name.lowercase()}")
            )
          }
        }
        Spacer(modifier = Modifier.height(8.dp))
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.SpaceBetween,
          verticalAlignment = Alignment.CenterVertically
        ) {
          Column(modifier = Modifier.weight(1f)) {
            Text(stringResource(R.string.settings_dynamic_color), style = MaterialTheme.typography.bodyMedium)
            Text(
              stringResource(R.string.settings_dynamic_color_sub),
              style = MaterialTheme.typography.bodySmall,
              color = semantic.mutedText
            )
          }
          Switch(
            checked = settings.dynamicColor,
            onCheckedChange = { enabled -> viewModel.updateSettings { it.copy(dynamicColor = enabled) } },
            modifier = Modifier.testTag("settings_dynamic_color_switch")
          )
        }
      }
    }

    // Notifications
    item {
      SectionHeader(title = stringResource(R.string.settings_notifications))
      Spacer(modifier = Modifier.height(6.dp))
      TelemetryCard {
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.SpaceBetween,
          verticalAlignment = Alignment.CenterVertically
        ) {
          Column(modifier = Modifier.weight(1f)) {
            Text(stringResource(R.string.settings_notif_perm_title), style = MaterialTheme.typography.bodyMedium)
            Text(
              stringResource(
                if (hasNotifPermission) R.string.settings_notif_perm_granted else R.string.settings_notif_perm_required
              ),
              style = MaterialTheme.typography.bodySmall,
              color = semantic.mutedText
            )
          }
          if (!hasNotifPermission && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            OutlinedButton(
              onClick = { notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS) },
              modifier = Modifier.testTag("settings_request_notifications_button")
            ) {
              Text(stringResource(R.string.action_allow))
            }
          } else {
            StatusPill(
              text = stringResource(if (hasNotifPermission) R.string.status_granted else R.string.status_off),
              tone = if (hasNotifPermission) PillTone.SUCCESS else PillTone.WARNING
            )
          }
        }
        Spacer(modifier = Modifier.height(8.dp))
        HorizontalDivider(color = semantic.cardBorder)
        Spacer(modifier = Modifier.height(8.dp))
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.SpaceBetween,
          verticalAlignment = Alignment.CenterVertically
        ) {
          Column(modifier = Modifier.weight(1f)) {
            Text(stringResource(R.string.settings_notif_master_title), style = MaterialTheme.typography.titleSmall)
            Text(
              stringResource(R.string.settings_notif_master_sub),
              style = MaterialTheme.typography.bodySmall,
              color = semantic.mutedText
            )
          }
          Switch(
            checked = settings.notificationsEnabled,
            onCheckedChange = { enabled -> viewModel.updateSettings { it.copy(notificationsEnabled = enabled) } },
            modifier = Modifier.testTag("settings_notifications_master_switch")
          )
        }
        Spacer(modifier = Modifier.height(6.dp))
        NotificationEventType.entries.forEach { eventType ->
          val checked = when (eventType) {
            NotificationEventType.DOWNLOAD_STARTED -> settings.notifyDownloadStarted
            NotificationEventType.DOWNLOAD_COMPLETED -> settings.notifyDownloadCompleted
            NotificationEventType.DOWNLOAD_FAILED -> settings.notifyDownloadFailed
            NotificationEventType.QUEUE_COMPLETED -> settings.notifyQueueCompleted
            NotificationEventType.PROXY_DISCONNECTED -> settings.notifyProxyDisconnected
            NotificationEventType.PROXY_SWITCHED -> settings.notifyProxySwitched
            NotificationEventType.SCHEDULED_DOWNLOAD_STARTED -> settings.notifyScheduledDownloadStarted
          }
          Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
          ) {
            Text(
              eventType.label,
              style = MaterialTheme.typography.bodyMedium,
              color = if (settings.notificationsEnabled) MaterialTheme.colorScheme.onSurface else semantic.mutedText,
              modifier = Modifier.weight(1f)
            )
            Switch(
              checked = checked,
              enabled = settings.notificationsEnabled,
              onCheckedChange = { enabled ->
                viewModel.updateSettings { current ->
                  when (eventType) {
                    NotificationEventType.DOWNLOAD_STARTED -> current.copy(notifyDownloadStarted = enabled)
                    NotificationEventType.DOWNLOAD_COMPLETED -> current.copy(notifyDownloadCompleted = enabled)
                    NotificationEventType.DOWNLOAD_FAILED -> current.copy(notifyDownloadFailed = enabled)
                    NotificationEventType.QUEUE_COMPLETED -> current.copy(notifyQueueCompleted = enabled)
                    NotificationEventType.PROXY_DISCONNECTED -> current.copy(notifyProxyDisconnected = enabled)
                    NotificationEventType.PROXY_SWITCHED -> current.copy(notifyProxySwitched = enabled)
                    NotificationEventType.SCHEDULED_DOWNLOAD_STARTED -> current.copy(notifyScheduledDownloadStarted = enabled)
                  }
                }
              },
              modifier = Modifier.testTag("settings_notify_${eventType.name.lowercase()}")
            )
          }
        }
      }
    }

    // Download defaults & Concurrency
    item {
      SectionHeader(title = stringResource(R.string.settings_concurrency_section))
      Spacer(modifier = Modifier.height(6.dp))
      TelemetryCard {
        Text(
          stringResource(R.string.settings_max_concurrent, settings.maxConcurrentDownloads),
          style = MaterialTheme.typography.titleSmall.copy(fontFeatureSettings = "tnum")
        )
        Slider(
          value = settings.maxConcurrentDownloads.toFloat(),
          onValueChange = { value ->
            viewModel.updateSettings { it.copy(maxConcurrentDownloads = value.toInt()) }
          },
          valueRange = 1f..8f,
          steps = 6,
          modifier = Modifier.testTag("settings_max_files_slider")
        )

        Spacer(modifier = Modifier.height(6.dp))
        val perAcctLabel = if (settings.maxConcurrentDownloadsPerAccount <= 0) {
          stringResource(R.string.status_unlimited)
        } else {
          "${settings.maxConcurrentDownloadsPerAccount}"
        }
        Text(
          stringResource(R.string.settings_max_per_account, perAcctLabel),
          style = MaterialTheme.typography.titleSmall.copy(fontFeatureSettings = "tnum")
        )
        Text(
          stringResource(R.string.settings_max_per_account_desc),
          style = MaterialTheme.typography.bodySmall,
          color = semantic.mutedText
        )
        Slider(
          value = settings.maxConcurrentDownloadsPerAccount.coerceIn(0, 6).toFloat(),
          onValueChange = { value ->
            viewModel.updateSettings { it.copy(maxConcurrentDownloadsPerAccount = value.toInt()) }
          },
          valueRange = 0f..6f,
          steps = 5,
          modifier = Modifier.testTag("settings_max_per_account_slider")
        )

        Spacer(modifier = Modifier.height(6.dp))
        Text(
          stringResource(R.string.settings_global_chunks, settings.globalMaxChunkRequests),
          style = MaterialTheme.typography.titleSmall.copy(fontFeatureSettings = "tnum")
        )
        Text(
          stringResource(R.string.settings_global_chunks_desc),
          style = MaterialTheme.typography.bodySmall,
          color = semantic.mutedText
        )
        Slider(
          value = settings.globalMaxChunkRequests.toFloat(),
          onValueChange = { value ->
            viewModel.updateSettings { it.copy(globalMaxChunkRequests = value.toInt()) }
          },
          valueRange = 2f..32f,
          steps = 29,
          modifier = Modifier.testTag("settings_global_chunks_slider")
        )

        Spacer(modifier = Modifier.height(6.dp))
        Text(
          stringResource(R.string.settings_default_chunks, settings.defaultChunkCeiling),
          style = MaterialTheme.typography.titleSmall.copy(fontFeatureSettings = "tnum")
        )
        Text(
          stringResource(R.string.settings_default_chunks_desc),
          style = MaterialTheme.typography.bodySmall,
          color = semantic.mutedText
        )
        Slider(
          value = settings.defaultChunkCeiling.toFloat(),
          onValueChange = { value ->
            viewModel.updateSettings { it.copy(defaultChunkCeiling = value.toInt()) }
          },
          valueRange = 1f..16f,
          steps = 14
        )

        Spacer(modifier = Modifier.height(6.dp))
        Column(
          modifier = Modifier
            .fillMaxWidth()
            .testTag("settings_speed_limit_info"),
          verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
          Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
          ) {
            Text(stringResource(R.string.settings_speed_limit_title), style = MaterialTheme.typography.titleSmall)
            StatusPill(text = stringResource(R.string.status_unlimited), tone = PillTone.NEUTRAL)
          }
          Text(
            stringResource(R.string.settings_speed_limit_desc),
            style = MaterialTheme.typography.bodySmall,
            color = semantic.mutedText
          )
        }

        Spacer(modifier = Modifier.height(6.dp))
        val agingLabel = if (settings.priorityAgingMinutes <= 0) {
          stringResource(R.string.status_disabled)
        } else {
          stringResource(R.string.settings_every_minutes, settings.priorityAgingMinutes)
        }
        Text(
          stringResource(R.string.settings_priority_aging, agingLabel),
          style = MaterialTheme.typography.titleSmall.copy(fontFeatureSettings = "tnum")
        )
        Text(
          stringResource(R.string.settings_priority_aging_desc),
          style = MaterialTheme.typography.bodySmall,
          color = semantic.mutedText
        )
        Slider(
          value = settings.priorityAgingMinutes.toFloat(),
          onValueChange = { value ->
            viewModel.updateSettings { it.copy(priorityAgingMinutes = value.toInt()) }
          },
          valueRange = 0f..60f,
          steps = 11,
          modifier = Modifier.testTag("settings_priority_aging_slider")
        )

        Spacer(modifier = Modifier.height(6.dp))
        Text(
          stringResource(R.string.settings_max_retries, settings.retryMaxAttempts),
          style = MaterialTheme.typography.titleSmall.copy(fontFeatureSettings = "tnum")
        )
        Slider(
          value = settings.retryMaxAttempts.toFloat(),
          onValueChange = { value ->
            viewModel.updateSettings { it.copy(retryMaxAttempts = value.toInt()) }
          },
          valueRange = 0f..15f,
          steps = 14
        )

        Text(stringResource(R.string.settings_retry_backoff), style = MaterialTheme.typography.titleSmall)
        Spacer(modifier = Modifier.height(6.dp))
        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
          items(RetryBackoffMode.entries) { mode ->
            FilterChip(
              selected = settings.retryBackoffMode == mode,
              onClick = { viewModel.updateSettings { it.copy(retryBackoffMode = mode) } },
              label = { Text(mode.label) }
            )
          }
        }
      }
    }

    // Duplicate Detection
    item {
      SectionHeader(title = stringResource(R.string.settings_dup_section))
      Spacer(modifier = Modifier.height(6.dp))
      TelemetryCard {
        Text(stringResource(R.string.settings_dup_heading), style = MaterialTheme.typography.titleSmall)
        Text(
          stringResource(R.string.settings_dup_sub),
          style = MaterialTheme.typography.bodySmall,
          color = semantic.mutedText
        )
        Spacer(modifier = Modifier.height(8.dp))
        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
          items(DuplicatePolicy.entries) { policy ->
            FilterChip(
              selected = settings.duplicatePolicy == policy,
              onClick = { viewModel.updateSettings { it.copy(duplicatePolicy = policy) } },
              label = { Text(policy.label) },
              modifier = Modifier.testTag("settings_dup_policy_${policy.name.lowercase()}")
            )
          }
        }
        Spacer(modifier = Modifier.height(8.dp))
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.SpaceBetween,
          verticalAlignment = Alignment.CenterVertically
        ) {
          Column(modifier = Modifier.weight(1f)) {
            Text(stringResource(R.string.settings_dup_hash_title), style = MaterialTheme.typography.bodyMedium)
            Text(
              stringResource(R.string.settings_dup_hash_sub),
              style = MaterialTheme.typography.bodySmall,
              color = semantic.mutedText
            )
          }
          Switch(
            checked = settings.duplicateUseContentHash,
            onCheckedChange = { enabled -> viewModel.updateSettings { it.copy(duplicateUseContentHash = enabled) } },
            modifier = Modifier.testTag("settings_dup_hash_switch")
          )
        }
      }
    }

    // Direct Public Storage Architecture
    item {
      SectionHeader(title = stringResource(R.string.settings_storage_section))
      Spacer(modifier = Modifier.height(6.dp))
      TelemetryCard {
        Text(stringResource(R.string.settings_storage_heading), style = MaterialTheme.typography.titleSmall)
        Spacer(modifier = Modifier.height(4.dp))
        Text(
          stringResource(R.string.settings_storage_body),
          style = MaterialTheme.typography.bodySmall,
          color = semantic.mutedText
        )
        Spacer(modifier = Modifier.height(6.dp))
        Text(
          stringResource(R.string.settings_storage_sessions),
          style = MaterialTheme.typography.bodySmall,
          color = semantic.mutedText
        )
      }
    }

    // Intelligent Proxy & Automatic Failover
    item {
      SectionHeader(title = stringResource(R.string.settings_proxy_section))
      Spacer(modifier = Modifier.height(6.dp))
      TelemetryCard {
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.SpaceBetween,
          verticalAlignment = Alignment.CenterVertically
        ) {
          Column(modifier = Modifier.weight(1f)) {
            Text(stringResource(R.string.settings_proxy_auto_title), style = MaterialTheme.typography.titleSmall)
            Text(
              stringResource(R.string.settings_proxy_auto_sub),
              style = MaterialTheme.typography.bodySmall,
              color = semantic.mutedText
            )
          }
          Switch(
            checked = settings.autoFailoverProxy,
            onCheckedChange = { enabled ->
              viewModel.updateSettings { it.copy(autoFailoverProxy = enabled) }
            },
            modifier = Modifier.testTag("settings_auto_failover_switch")
          )
        }

        Spacer(modifier = Modifier.height(10.dp))
        Text(stringResource(R.string.settings_proxy_strategy), style = MaterialTheme.typography.titleSmall)
        Text(
          settings.proxySelectionStrategy.summary,
          style = MaterialTheme.typography.bodySmall,
          color = semantic.mutedText
        )
        Spacer(modifier = Modifier.height(6.dp))
        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
          items(ProxySelectionStrategy.entries) { strategy ->
            FilterChip(
              selected = settings.proxySelectionStrategy == strategy,
              onClick = {
                viewModel.updateSettings { it.copy(proxySelectionStrategy = strategy) }
              },
              label = { Text(strategy.label) },
              modifier = Modifier.testTag("settings_strategy_${strategy.name.lowercase()}")
            )
          }
        }

        Spacer(modifier = Modifier.height(10.dp))
        Text(stringResource(R.string.settings_proxy_scope), style = MaterialTheme.typography.titleSmall)
        Text(
          settings.proxyFailoverScope.summary,
          style = MaterialTheme.typography.bodySmall,
          color = semantic.mutedText
        )
        Spacer(modifier = Modifier.height(6.dp))
        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
          items(ProxyFailoverScope.entries) { scope ->
            FilterChip(
              selected = settings.proxyFailoverScope == scope,
              onClick = {
                viewModel.updateSettings { it.copy(proxyFailoverScope = scope) }
              },
              label = { Text(scope.label) },
              modifier = Modifier.testTag("settings_scope_${scope.name.lowercase()}")
            )
          }
        }

        Spacer(modifier = Modifier.height(10.dp))
        OutlinedTextField(
          value = settings.preferredProxyGroup,
          onValueChange = { group ->
            viewModel.updateSettings { it.copy(preferredProxyGroup = group.take(48)) }
          },
          label = { Text(stringResource(R.string.settings_proxy_group_label)) },
          placeholder = { Text(stringResource(R.string.settings_proxy_group_hint)) },
          singleLine = true,
          modifier = Modifier
            .fillMaxWidth()
            .testTag("settings_preferred_group_input")
        )

        Spacer(modifier = Modifier.height(10.dp))
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.SpaceBetween,
          verticalAlignment = Alignment.CenterVertically
        ) {
          Column(modifier = Modifier.weight(1f)) {
            Text(stringResource(R.string.settings_proxy_rotate_failure_title), style = MaterialTheme.typography.bodyMedium)
            Text(
              stringResource(R.string.settings_proxy_rotate_failure_sub),
              style = MaterialTheme.typography.bodySmall,
              color = semantic.mutedText
            )
          }
          Switch(
            checked = settings.proxyRotationOnFailure,
            onCheckedChange = { enabled ->
              viewModel.updateSettings { it.copy(proxyRotationOnFailure = enabled) }
            },
            modifier = Modifier.testTag("settings_rotate_failure_switch")
          )
        }

        Spacer(modifier = Modifier.height(8.dp))
        Text(
          stringResource(R.string.settings_proxy_timeout_threshold, settings.proxyTimeoutThreshold),
          style = MaterialTheme.typography.titleSmall.copy(fontFeatureSettings = "tnum")
        )
        Slider(
          value = settings.proxyTimeoutThreshold.toFloat(),
          onValueChange = { value ->
            viewModel.updateSettings { it.copy(proxyTimeoutThreshold = value.toInt().coerceIn(1, 10)) }
          },
          valueRange = 1f..10f,
          steps = 8,
          modifier = Modifier.testTag("settings_timeout_threshold_slider")
        )

        val intervalLabel = if (settings.proxyRotationIntervalMinutes <= 0) {
          stringResource(R.string.settings_proxy_rotation_disabled)
        } else {
          stringResource(R.string.settings_every_minutes, settings.proxyRotationIntervalMinutes)
        }
        Text(
          stringResource(R.string.settings_proxy_interval_rotation, intervalLabel),
          style = MaterialTheme.typography.titleSmall.copy(fontFeatureSettings = "tnum")
        )
        Slider(
          value = (settings.proxyRotationIntervalMinutes / 5).toFloat().coerceIn(0f, 24f),
          onValueChange = { step ->
            val minutes = step.toInt() * 5
            viewModel.updateSettings { it.copy(proxyRotationIntervalMinutes = minutes) }
          },
          valueRange = 0f..24f,
          steps = 23,
          modifier = Modifier.testTag("settings_rotation_interval_slider")
        )

        val dataCapLabel = if (settings.proxyRotationDataMb <= 0) {
          stringResource(R.string.settings_proxy_rotation_disabled)
        } else {
          stringResource(R.string.unit_mb, settings.proxyRotationDataMb)
        }
        Text(
          stringResource(R.string.settings_proxy_data_rotation, dataCapLabel),
          style = MaterialTheme.typography.titleSmall.copy(fontFeatureSettings = "tnum")
        )
        Slider(
          value = (settings.proxyRotationDataMb / 64).toFloat().coerceIn(0f, 32f),
          onValueChange = { step ->
            val mb = step.toInt() * 64
            viewModel.updateSettings { it.copy(proxyRotationDataMb = mb) }
          },
          valueRange = 0f..32f,
          steps = 31,
          modifier = Modifier.testTag("settings_rotation_data_slider")
        )

        Text(
          stringResource(R.string.settings_proxy_cooldown, settings.proxyCooldownSeconds),
          style = MaterialTheme.typography.titleSmall.copy(fontFeatureSettings = "tnum")
        )
        Slider(
          value = (settings.proxyCooldownSeconds / 5).toFloat().coerceIn(1f, 24f),
          onValueChange = { step ->
            val sec = (step.toInt() * 5).coerceIn(5, 120)
            viewModel.updateSettings { it.copy(proxyCooldownSeconds = sec) }
          },
          valueRange = 1f..24f,
          steps = 22,
          modifier = Modifier.testTag("settings_rotation_cooldown_slider")
        )

        Spacer(modifier = Modifier.height(6.dp))
        Text(
          stringResource(R.string.settings_proxy_failover_note),
          style = MaterialTheme.typography.bodySmall,
          color = semantic.mutedText
        )
      }
    }

    // Download Policies & Automation
    item {
      SectionHeader(title = stringResource(R.string.settings_policies_section))
      Spacer(modifier = Modifier.height(6.dp))
      TelemetryCard {
        Text(
          stringResource(R.string.settings_retry_interval, settings.retryIntervalSeconds),
          style = MaterialTheme.typography.titleSmall.copy(fontFeatureSettings = "tnum")
        )
        Slider(
          value = settings.retryIntervalSeconds.toFloat().coerceIn(5f, 180f),
          onValueChange = { value ->
            val rounded = ((value.toInt() / 5) * 5).coerceIn(5, 180)
            viewModel.updateSettings { it.copy(retryIntervalSeconds = rounded) }
          },
          valueRange = 5f..180f,
          steps = 34,
          modifier = Modifier.testTag("settings_retry_interval_slider")
        )
        Spacer(modifier = Modifier.height(6.dp))
        Text(
          text = if (settings.maxDailyTransferMb <= 0) {
            stringResource(R.string.settings_daily_limit_unlimited)
          } else {
            stringResource(R.string.settings_daily_limit_mb, settings.maxDailyTransferMb)
          },
          style = MaterialTheme.typography.titleSmall.copy(fontFeatureSettings = "tnum")
        )
        Slider(
          value = (settings.maxDailyTransferMb / 250).toFloat().coerceIn(0f, 40f),
          onValueChange = { step ->
            val mb = (step.toInt() * 250).coerceIn(0, 10_000)
            viewModel.updateSettings { it.copy(maxDailyTransferMb = mb) }
          },
          valueRange = 0f..40f,
          steps = 39,
          modifier = Modifier.testTag("settings_daily_limit_slider")
        )
        Spacer(modifier = Modifier.height(6.dp))
        Text(
          stringResource(R.string.settings_min_free_storage, settings.minAvailableStorageMb),
          style = MaterialTheme.typography.titleSmall.copy(fontFeatureSettings = "tnum")
        )
        Slider(
          value = (settings.minAvailableStorageMb / 128).toFloat().coerceIn(1f, 32f),
          onValueChange = { step ->
            val mb = (step.toInt() * 128).coerceIn(128, 4096)
            viewModel.updateSettings { it.copy(minAvailableStorageMb = mb) }
          },
          valueRange = 1f..32f,
          steps = 30,
          modifier = Modifier.testTag("settings_min_storage_slider")
        )
        Spacer(modifier = Modifier.height(8.dp))
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.SpaceBetween,
          verticalAlignment = Alignment.CenterVertically
        ) {
          Column(modifier = Modifier.weight(1f)) {
            Text(stringResource(R.string.settings_battery_saver_title), style = MaterialTheme.typography.bodyMedium)
            Text(
              stringResource(R.string.settings_battery_saver_sub),
              style = MaterialTheme.typography.bodySmall,
              color = semantic.mutedText
            )
          }
          Switch(
            checked = settings.pauseOnBatterySaver,
            onCheckedChange = { enabled -> viewModel.updateSettings { it.copy(pauseOnBatterySaver = enabled) } },
            modifier = Modifier.testTag("settings_battery_saver_switch")
          )
        }
        Spacer(modifier = Modifier.height(6.dp))
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.SpaceBetween,
          verticalAlignment = Alignment.CenterVertically
        ) {
          Column(modifier = Modifier.weight(1f)) {
            Text(stringResource(R.string.settings_resume_conn_title), style = MaterialTheme.typography.bodyMedium)
            Text(
              stringResource(R.string.settings_resume_conn_sub),
              style = MaterialTheme.typography.bodySmall,
              color = semantic.mutedText
            )
          }
          Switch(
            checked = settings.resumeOnConnectivityRestored,
            onCheckedChange = { enabled -> viewModel.updateSettings { it.copy(resumeOnConnectivityRestored = enabled) } },
            modifier = Modifier.testTag("settings_resume_connectivity_switch")
          )
        }
        Spacer(modifier = Modifier.height(6.dp))
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.SpaceBetween,
          verticalAlignment = Alignment.CenterVertically
        ) {
          Column(modifier = Modifier.weight(1f)) {
            Text(stringResource(R.string.settings_restricted_hours_title), style = MaterialTheme.typography.bodyMedium)
            Text(
              stringResource(R.string.settings_restricted_hours_sub),
              style = MaterialTheme.typography.bodySmall,
              color = semantic.mutedText
            )
          }
          Switch(
            checked = settings.enforceRestrictedHoursPause,
            onCheckedChange = { enabled -> viewModel.updateSettings { it.copy(enforceRestrictedHoursPause = enabled) } },
            modifier = Modifier.testTag("settings_restricted_hours_switch")
          )
        }
      }
    }

    // Network & Logging
    item {
      SectionHeader(title = stringResource(R.string.settings_network_section))
      Spacer(modifier = Modifier.height(6.dp))
      TelemetryCard {
        Column(modifier = Modifier.fillMaxWidth()) {
          Text(stringResource(R.string.settings_routing_title), style = MaterialTheme.typography.bodyMedium)
          Text(
            stringResource(R.string.settings_routing_desc),
            style = MaterialTheme.typography.bodySmall,
            color = semantic.mutedText
          )
          Spacer(modifier = Modifier.height(6.dp))
          StatusPill(
            text = stringResource(
              if (settings.tunnelIpv6Enabled) R.string.settings_tunnel_pill_dual else R.string.settings_tunnel_pill_v4
            ),
            tone = PillTone.PRIMARY
          )
          Spacer(modifier = Modifier.height(4.dp))
          val dnsValue = buildString {
            append(settings.tunnelPrimaryDns)
            if (settings.tunnelFallbackDns.isNotBlank()) {
              append(", ")
              append(settings.tunnelFallbackDns)
            }
          }
          Text(
            stringResource(R.string.settings_dns_mtu_line, dnsValue, settings.tunnelMtu),
            style = MaterialTheme.typography.labelSmall,
            color = semantic.mutedText
          )
        }
        Spacer(modifier = Modifier.height(8.dp))
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.SpaceBetween,
          verticalAlignment = Alignment.CenterVertically
        ) {
          Column(modifier = Modifier.weight(1f)) {
            Text(stringResource(R.string.settings_require_wifi_title), style = MaterialTheme.typography.bodyMedium)
            Text(
              stringResource(R.string.settings_require_wifi_sub),
              style = MaterialTheme.typography.bodySmall,
              color = semantic.mutedText
            )
          }
          Switch(
            checked = settings.requireWifiDefault,
            onCheckedChange = { enabled -> viewModel.updateSettings { it.copy(requireWifiDefault = enabled) } }
          )
        }
        Spacer(modifier = Modifier.height(8.dp))
        Text(
          stringResource(R.string.settings_log_retention, settings.logRetentionLimit),
          style = MaterialTheme.typography.titleSmall.copy(fontFeatureSettings = "tnum")
        )
        Slider(
          value = settings.logRetentionLimit.toFloat(),
          onValueChange = { value ->
            viewModel.updateSettings { it.copy(logRetentionLimit = (value.toInt() / 100) * 100) }
          },
          valueRange = 100f..2000f,
          steps = 18
        )
      }
    }

    // Diagnostics & Licenses
    item {
      SectionHeader(title = stringResource(R.string.settings_diagnostics_section))
      Spacer(modifier = Modifier.height(6.dp))
      TelemetryCard {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
          ConduitKeyValueRow(
            stringResource(R.string.settings_diag_version_label),
            stringResource(R.string.settings_diagnostics_version, BuildConfig.VERSION_NAME, BuildConfig.VERSION_CODE)
          )
          ConduitKeyValueRow(
            stringResource(R.string.settings_diag_room_label),
            stringResource(if (dbReady) R.string.settings_diagnostics_db_open else R.string.settings_diagnostics_db_check),
            valueColor = if (dbReady) semantic.success else semantic.danger
          )
          ConduitKeyValueRow(
            stringResource(R.string.settings_diag_vault_label),
            stringResource(if (vaultHealth.isHealthy) R.string.settings_diagnostics_vault_ok else R.string.settings_diagnostics_vault_issue),
            valueColor = if (vaultHealth.isHealthy) semantic.success else semantic.danger
          )
          ConduitKeyValueRow(stringResource(R.string.settings_diag_tg_label), tgReadiness.phaseLabel)
          ConduitKeyValueRow(stringResource(R.string.settings_diag_tdlib_license_label), tgReadiness.licenseNote)
          ConduitKeyValueRow(stringResource(R.string.settings_diag_dl_label), dlReadiness.phaseLabel)
          ConduitKeyValueRow(stringResource(R.string.settings_diag_tunnel_label), tunnelReadiness.phaseLabel)
          ConduitKeyValueRow(
            stringResource(R.string.settings_diag_libbox_license_label),
            stringResource(R.string.settings_diagnostics_libbox_license)
          )
        }
        Spacer(modifier = Modifier.height(12.dp))
        val refreshedMsg = stringResource(R.string.settings_diagnostics_refreshed)
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.SpaceBetween,
          verticalAlignment = Alignment.CenterVertically
        ) {
          StatusPill(text = stringResource(R.string.settings_security_badge), tone = PillTone.SUCCESS, showDot = true)
          OutlinedButton(
            onClick = {
              viewModel.runDiagnostics()
              onMessage(refreshedMsg)
            },
            modifier = Modifier.testTag("settings_run_diagnostics_button")
          ) {
            Text(stringResource(R.string.action_verify))
          }
        }
      }
    }
  }
}
