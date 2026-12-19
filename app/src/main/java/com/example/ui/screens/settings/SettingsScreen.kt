package com.example.ui.screens.settings

import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.BuildConfig
import com.example.domain.model.DownloadCategory
import com.example.domain.model.DuplicatePolicy
import com.example.domain.model.RetryBackoffMode
import com.example.domain.model.ThemeMode
import com.example.domain.util.Formatters
import com.example.ui.components.ConduitKeyValueRow
import com.example.ui.components.PillTone
import com.example.ui.components.SectionHeader
import com.example.ui.components.StatusPill
import com.example.ui.components.TelemetryCard
import com.example.ui.theme.ConduitThemeExtras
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
            onCheckedChange = { enabled -> viewModel.updateSettings { it.copy(dynamicColor = enabled) } }
          )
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

    // Network & Logging
    item {
      SectionHeader(title = "Network & Retention")
      Spacer(modifier = Modifier.height(6.dp))
      TelemetryCard {
        Column(modifier = Modifier.fillMaxWidth()) {
          Text("Proxy & Tunnel Routing", style = MaterialTheme.typography.bodyMedium)
          Text(
            "Manual selection only — automatic proxy rotation is intentionally excluded in Phase 5. Configure DNS & dual-stack IPv6 in the Proxies tab.",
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
            if (dbReady) "OPEN" else "CHECK",
            valueColor = if (dbReady) semantic.success else semantic.danger
          )
          ConduitKeyValueRow(
            "Keystore Vault",
            if (vaultHealth.isHealthy) "AES-256-GCM OK" else "ISSUE",
            valueColor = if (vaultHealth.isHealthy) semantic.success else semantic.danger
          )
          ConduitKeyValueRow("Telegram Engine", tgReadiness.phaseLabel)
          ConduitKeyValueRow("TDLib Eval License", tgReadiness.licenseNote)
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
