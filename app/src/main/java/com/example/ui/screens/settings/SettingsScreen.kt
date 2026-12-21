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
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.BuildConfig
import com.example.domain.model.AccentPreset
import com.example.domain.model.DownloadCategory
import com.example.domain.model.DuplicatePolicy
import com.example.domain.model.NotificationEventType
import com.example.domain.model.ProxyFailoverScope
import com.example.domain.model.ProxySelectionStrategy
import com.example.domain.model.RetryBackoffMode
import com.example.domain.model.ThemeMode
import com.example.domain.util.Formatters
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
  val settings by viewModel.settings.collectAsStateWithLifecycle()
  val vaultHealth by viewModel.vaultHealth.collectAsStateWithLifecycle()
  val dbReady by viewModel.dbReady.collectAsStateWithLifecycle()
  val tgReadiness by viewModel.telegramReadiness.collectAsStateWithLifecycle()
  val tunnelReadiness by viewModel.tunnelReadiness.collectAsStateWithLifecycle()
  val semantic = ConduitThemeExtras.colors

  var pendingSafCategory by remember { mutableStateOf<DownloadCategory?>(null) }
  var hasNotifPermission by remember {
    mutableStateOf(AndroidNotificationDispatcher.hasNotificationPermission(context))
  }

  val notificationPermissionLauncher = rememberLauncherForActivityResult(
    contract = ActivityResultContracts.RequestPermission()
  ) { granted ->
    hasNotifPermission = granted
    onMessage(
      if (granted) "Notification permission granted"
      else "Notifications denied — enable in Android Settings to receive alerts"
    )
  }

  val folderPickerLauncher = rememberLauncherForActivityResult(
    contract = ActivityResultContracts.OpenDocumentTree()
  ) { uri ->
    val category = pendingSafCategory
    pendingSafCategory = null
    if (uri != null && category != null) {
      runCatching {
        context.contentResolver.takePersistableUriPermission(
          uri,
          Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        )
      }
      viewModel.setCategorySafTreeUri(category, uri.toString())
      onMessage("Linked custom SAF copy folder for ${category.label}")
    }
  }

  LazyColumn(
    modifier = modifier.fillMaxSize(),
    contentPadding = PaddingValues(16.dp),
    verticalArrangement = Arrangement.spacedBy(14.dp)
  ) {
    // Appearance
    item {
      SectionHeader(title = "Appearance")
      Spacer(modifier = Modifier.height(6.dp))
      TelemetryCard {
        Text("Theme mode", style = MaterialTheme.typography.titleSmall)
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
        Text("Accent color preset", style = MaterialTheme.typography.titleSmall)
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
            Text("Material You dynamic colors", style = MaterialTheme.typography.bodyMedium)
            Text("Android 12+ wallpaper palette override", style = MaterialTheme.typography.bodySmall, color = semantic.mutedText)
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
      SectionHeader(title = "Notifications")
      Spacer(modifier = Modifier.height(6.dp))
      TelemetryCard {
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.SpaceBetween,
          verticalAlignment = Alignment.CenterVertically
        ) {
          Column(modifier = Modifier.weight(1f)) {
            Text("System permission", style = MaterialTheme.typography.bodyMedium)
            Text(
              if (hasNotifPermission) "Allowed by Android" else "Required on Android 13+ for event alerts",
              style = MaterialTheme.typography.bodySmall,
              color = semantic.mutedText
            )
          }
          if (!hasNotifPermission && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            OutlinedButton(
              onClick = { notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS) },
              modifier = Modifier.testTag("settings_request_notifications_button")
            ) {
              Text("Allow")
            }
          } else {
            StatusPill(
              text = if (hasNotifPermission) "GRANTED" else "OFF",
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
            Text("Enable event notifications", style = MaterialTheme.typography.titleSmall)
            Text("Master switch for all 7 alert types", style = MaterialTheme.typography.bodySmall, color = semantic.mutedText)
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
      SectionHeader(title = "Concurrency, Speed & Fair Queue")
      Spacer(modifier = Modifier.height(6.dp))
      TelemetryCard {
        Text("Max simultaneous downloads: ${settings.maxConcurrentDownloads}", style = MaterialTheme.typography.titleSmall)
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
          "Unlimited"
        } else {
          "${settings.maxConcurrentDownloadsPerAccount}"
        }
        Text("Max concurrent downloads per account: $perAcctLabel", style = MaterialTheme.typography.titleSmall)
        Text(
          "Caps active downloads per Telegram account so other accounts can continue without head-of-line blocking.",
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
        Text("Global concurrent chunk requests: ${settings.globalMaxChunkRequests}", style = MaterialTheme.typography.titleSmall)
        Text(
          "Caps total in-flight TDLib chunk reads across all active files.",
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
        Text("Default chunks per file: ${settings.defaultChunkCeiling}", style = MaterialTheme.typography.titleSmall)
        Text(
          "Excessive chunks can trigger server rate limits without improving throughput.",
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
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.SpaceBetween,
          verticalAlignment = Alignment.CenterVertically
        ) {
          Column(modifier = Modifier.weight(1f)) {
            Text("Unlimited speed mode", style = MaterialTheme.typography.bodyMedium)
            Text("Disable the global download rate cap", style = MaterialTheme.typography.bodySmall, color = semantic.mutedText)
          }
          Switch(
            checked = settings.globalSpeedLimitKbps == 0,
            onCheckedChange = { unlimited ->
              viewModel.updateSettings {
                it.copy(globalSpeedLimitKbps = if (unlimited) 0 else 2048)
              }
            },
            modifier = Modifier.testTag("settings_unlimited_speed_switch")
          )
        }
        Spacer(modifier = Modifier.height(6.dp))
        Text(
          "Global speed limit: ${Formatters.formatSpeedKbps(settings.globalSpeedLimitKbps)}",
          style = MaterialTheme.typography.titleSmall
        )
        Slider(
          value = (settings.globalSpeedLimitKbps / 512f).coerceIn(0f, 40f),
          onValueChange = { step ->
            val kbps = step.toInt() * 512
            viewModel.updateSettings { it.copy(globalSpeedLimitKbps = kbps) }
          },
          valueRange = 0f..40f,
          modifier = Modifier.testTag("settings_global_speed_slider")
        )

        Spacer(modifier = Modifier.height(6.dp))
        val agingLabel = if (settings.priorityAgingMinutes <= 0) "Disabled" else "Every ${settings.priorityAgingMinutes} min"
        Text("Priority aging boost (starvation prevention): $agingLabel", style = MaterialTheme.typography.titleSmall)
        Text(
          "Low-priority queued tasks gain effective priority while waiting so they are not starved.",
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
        Text("Max retries: ${settings.retryMaxAttempts}", style = MaterialTheme.typography.titleSmall)
        Slider(
          value = settings.retryMaxAttempts.toFloat(),
          onValueChange = { value ->
            viewModel.updateSettings { it.copy(retryMaxAttempts = value.toInt()) }
          },
          valueRange = 0f..15f,
          steps = 14
        )

        Text("Retry backoff policy", style = MaterialTheme.typography.titleSmall)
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
      SectionHeader(title = "Duplicate Detection")
      Spacer(modifier = Modifier.height(6.dp))
      TelemetryCard {
        Text("When queueing a matching file", style = MaterialTheme.typography.titleSmall)
        Text(
          "Identical filenames alone are never treated as duplicates.",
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
            Text("Match by local SHA-256", style = MaterialTheme.typography.bodyMedium)
            Text("Compare against completed task hashes when available", style = MaterialTheme.typography.bodySmall, color = semantic.mutedText)
          }
          Switch(
            checked = settings.duplicateUseContentHash,
            onCheckedChange = { enabled -> viewModel.updateSettings { it.copy(duplicateUseContentHash = enabled) } },
            modifier = Modifier.testTag("settings_dup_hash_switch")
          )
        }
      }
    }

    // Category SAF Copy Folders
    item {
      SectionHeader(title = "Category SAF Copy Folders")
      Spacer(modifier = Modifier.height(6.dp))
      TelemetryCard {
        Text(
          "Downloads always finalize safely inside app-scoped category subfolders. Optionally link a custom SAF folder to receive a copy after finalization.",
          style = MaterialTheme.typography.bodySmall,
          color = semantic.mutedText
        )
        Spacer(modifier = Modifier.height(10.dp))
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
          DownloadCategory.entries.forEachIndexed { index, category ->
            val linked = settings.categorySafTreeUris[category]
            Row(
              modifier = Modifier.fillMaxWidth(),
              horizontalArrangement = Arrangement.SpaceBetween,
              verticalAlignment = Alignment.CenterVertically
            ) {
              Column(modifier = Modifier.weight(1f)) {
                Text(category.label, style = MaterialTheme.typography.titleSmall)
                Text(
                  text = if (linked.isNullOrBlank()) "App-scoped only (${category.folderName}/)" else "Custom SAF copy linked",
                  style = MaterialTheme.typography.bodySmall,
                  color = if (linked.isNullOrBlank()) semantic.mutedText else semantic.success
                )
              }
              Row(verticalAlignment = Alignment.CenterVertically) {
                if (!linked.isNullOrBlank()) {
                  TextButton(
                    onClick = {
                      viewModel.setCategorySafTreeUri(category, null)
                      onMessage("Cleared SAF copy folder for ${category.label}")
                    },
                    modifier = Modifier.testTag("settings_saf_clear_${category.name.lowercase()}")
                  ) {
                    Text("Clear")
                  }
                }
                OutlinedButton(
                  onClick = {
                    pendingSafCategory = category
                    folderPickerLauncher.launch(null)
                  },
                  modifier = Modifier.testTag("settings_saf_pick_${category.name.lowercase()}")
                ) {
                  Text(if (linked.isNullOrBlank()) "Pick Folder" else "Change")
                }
              }
            }
            if (index < DownloadCategory.entries.lastIndex) {
              HorizontalDivider()
            }
          }
        }
      }
    }

    // Intelligent Proxy & Automatic Failover
    item {
      SectionHeader(title = "Intelligent Proxy & Failover")
      Spacer(modifier = Modifier.height(6.dp))
      TelemetryCard {
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.SpaceBetween,
          verticalAlignment = Alignment.CenterVertically
        ) {
          Column(modifier = Modifier.weight(1f)) {
            Text("Automatic proxy failover", style = MaterialTheme.typography.titleSmall)
            Text(
              "Monitors active proxy & Telegram reachability and switches on failure or repeated timeouts.",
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
        Text("Selection strategy", style = MaterialTheme.typography.titleSmall)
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
        Text("Failover routing scope", style = MaterialTheme.typography.titleSmall)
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
          label = { Text("Preferred proxy group (optional)") },
          placeholder = { Text("e.g. Fast-EU") },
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
            Text("Rotate on connection failure", style = MaterialTheme.typography.bodyMedium)
            Text(
              "Switch immediately when DNS, proxy reachability, or Telegram verification fails.",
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
          "Repeated timeouts before rotation: ${settings.proxyTimeoutThreshold}",
          style = MaterialTheme.typography.titleSmall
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

        val intervalLabel = if (settings.proxyRotationIntervalMinutes <= 0) "Disabled" else "Every ${settings.proxyRotationIntervalMinutes} min"
        Text("Interval rotation (optional): $intervalLabel", style = MaterialTheme.typography.titleSmall)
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

        val dataCapLabel = if (settings.proxyRotationDataMb <= 0) "Disabled" else "${settings.proxyRotationDataMb} MB"
        Text("Data-volume rotation (optional): $dataCapLabel", style = MaterialTheme.typography.titleSmall)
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
          "Anti-flap cooldown: ${settings.proxyCooldownSeconds}s",
          style = MaterialTheme.typography.titleSmall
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
          "Note: Existing TCP/MTProto sockets cannot seamlessly migrate mid-connection. During failover, new chunk requests hold safely, Telegram connectivity is verified on the replacement route, and incomplete chunks resume automatically without re-downloading completed chunks.",
          style = MaterialTheme.typography.bodySmall,
          color = semantic.mutedText
        )
      }
    }

    // Download Policies & Automation
    item {
      SectionHeader(title = "Download Policies & Automation")
      Spacer(modifier = Modifier.height(6.dp))
      TelemetryCard {
        Text("Retry interval: ${settings.retryIntervalSeconds}s", style = MaterialTheme.typography.titleSmall)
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
          text = if (settings.maxDailyTransferMb <= 0) "Daily transfer limit: Unlimited"
          else "Daily transfer limit: ${settings.maxDailyTransferMb} MB (pauses until midnight)",
          style = MaterialTheme.typography.titleSmall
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
        Text("Minimum free storage: ${settings.minAvailableStorageMb} MB", style = MaterialTheme.typography.titleSmall)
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
            Text("Pause on Battery Saver", style = MaterialTheme.typography.bodyMedium)
            Text("Hold active/queued downloads when power saving turns on", style = MaterialTheme.typography.bodySmall, color = semantic.mutedText)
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
            Text("Resume when connectivity returns", style = MaterialTheme.typography.bodyMedium)
            Text("Auto-resume policy-held downloads once network conditions match", style = MaterialTheme.typography.bodySmall, color = semantic.mutedText)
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
            Text("Pause during restricted hours", style = MaterialTheme.typography.bodyMedium)
            Text("Respect each schedule's auto-pause outside window toggle", style = MaterialTheme.typography.bodySmall, color = semantic.mutedText)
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
      SectionHeader(title = "Network & Retention")
      Spacer(modifier = Modifier.height(6.dp))
      TelemetryCard {
        Column(modifier = Modifier.fillMaxWidth()) {
          Text("Proxy & Tunnel Routing", style = MaterialTheme.typography.bodyMedium)
          Text(
            "Conduit DM uses multi-sample scoring, Telegram connectivity checks, and optional fallback to a consented embedded libbox tunnel. Configure DNS & dual-stack IPv6 in the Proxies tab.",
            style = MaterialTheme.typography.bodySmall,
            color = semantic.mutedText
          )
          Spacer(modifier = Modifier.height(6.dp))
          StatusPill(
            text = if (settings.tunnelIpv6Enabled) "IPv4+IPv6 · CONDUIT DM ONLY" else "IPv4 ONLY · CONDUIT DM ONLY",
            tone = PillTone.PRIMARY
          )
          Spacer(modifier = Modifier.height(4.dp))
          Text(
            "DNS: ${settings.tunnelPrimaryDns}${if (settings.tunnelFallbackDns.isNotBlank()) ", ${settings.tunnelFallbackDns}" else ""} · MTU ${settings.tunnelMtu}",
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
            Text("Require Wi-Fi by default", style = MaterialTheme.typography.bodyMedium)
            Text("Pause unmetered-only tasks on cellular", style = MaterialTheme.typography.bodySmall, color = semantic.mutedText)
          }
          Switch(
            checked = settings.requireWifiDefault,
            onCheckedChange = { enabled -> viewModel.updateSettings { it.copy(requireWifiDefault = enabled) } }
          )
        }
        Spacer(modifier = Modifier.height(8.dp))
        Text("Log retention limit: ${settings.logRetentionLimit} rows", style = MaterialTheme.typography.titleSmall)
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
      SectionHeader(title = "System Diagnostics & Licenses")
      Spacer(modifier = Modifier.height(6.dp))
      TelemetryCard {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
          ConduitKeyValueRow("Version", "${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})")
          ConduitKeyValueRow(
            "Room Database",
            if (dbReady) "OPEN (v10)" else "CHECK",
            valueColor = if (dbReady) semantic.success else semantic.danger
          )
          ConduitKeyValueRow(
            "Keystore Vault",
            if (vaultHealth.isHealthy) "AES-256-GCM OK" else "ISSUE",
            valueColor = if (vaultHealth.isHealthy) semantic.success else semantic.danger
          )
          ConduitKeyValueRow("Telegram Engine", tgReadiness.phaseLabel)
          ConduitKeyValueRow("TDLib License", tgReadiness.licenseNote)
          ConduitKeyValueRow("Tunnel Engine", tunnelReadiness.phaseLabel)
          ConduitKeyValueRow("libbox License", "GPLv3 (copyleft · 2.1.6)")
        }
        Spacer(modifier = Modifier.height(12.dp))
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.SpaceBetween,
          verticalAlignment = Alignment.CenterVertically
        ) {
          StatusPill(text = "STRICT TLS · NO DCL", tone = PillTone.SUCCESS, showDot = true)
          OutlinedButton(
            onClick = {
              viewModel.runDiagnostics()
              onMessage("Diagnostics refreshed")
            },
            modifier = Modifier.testTag("settings_run_diagnostics_button")
          ) {
            Text("Verify")
          }
        }
      }
    }
  }
}
