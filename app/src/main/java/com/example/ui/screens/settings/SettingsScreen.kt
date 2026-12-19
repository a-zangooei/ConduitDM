package com.example.ui.screens.settings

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
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.BuildConfig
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
  val settings by viewModel.settings.collectAsStateWithLifecycle()
  val vaultHealth by viewModel.vaultHealth.collectAsStateWithLifecycle()
  val dbReady by viewModel.dbReady.collectAsStateWithLifecycle()
  val tgReadiness by viewModel.telegramReadiness.collectAsStateWithLifecycle()
  val tunnelReadiness by viewModel.tunnelReadiness.collectAsStateWithLifecycle()
  val semantic = ConduitThemeExtras.colors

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

    // Download defaults
    item {
      SectionHeader(title = "Download & Retry Defaults")
      Spacer(modifier = Modifier.height(6.dp))
      TelemetryCard {
        Text("Max simultaneous downloads: ${settings.maxConcurrentDownloads}", style = MaterialTheme.typography.titleSmall)
        Slider(
          value = settings.maxConcurrentDownloads.toFloat(),
          onValueChange = { value ->
            viewModel.updateSettings { it.copy(maxConcurrentDownloads = value.toInt()) }
          },
          valueRange = 1f..8f,
          steps = 6
        )

        Spacer(modifier = Modifier.height(6.dp))
        Text("Default chunk ceiling: ${settings.defaultChunkCeiling}", style = MaterialTheme.typography.titleSmall)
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
        Text("Global speed limit: ${Formatters.formatSpeedKbps(settings.globalSpeedLimitKbps)}", style = MaterialTheme.typography.titleSmall)
        Slider(
          value = (settings.globalSpeedLimitKbps / 512f).coerceIn(0f, 40f),
          onValueChange = { step ->
            val kbps = step.toInt() * 512
            viewModel.updateSettings { it.copy(globalSpeedLimitKbps = kbps) }
          },
          valueRange = 0f..40f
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

    // Network & Logging
    item {
      SectionHeader(title = "Network & Retention")
      Spacer(modifier = Modifier.height(6.dp))
      TelemetryCard {
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.SpaceBetween,
          verticalAlignment = Alignment.CenterVertically
        ) {
          Column(modifier = Modifier.weight(1f)) {
            Text("Automatic proxy failover", style = MaterialTheme.typography.bodyMedium)
            Text("Promote next healthy proxy on failure", style = MaterialTheme.typography.bodySmall, color = semantic.mutedText)
          }
          Switch(
            checked = settings.autoFailoverProxy,
            onCheckedChange = { enabled -> viewModel.updateSettings { it.copy(autoFailoverProxy = enabled) } }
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
          ConduitKeyValueRow("sing-box License", "GPLv3 (copyleft)")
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
