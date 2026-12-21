package com.example.ui.screens.storage

import android.Manifest
import android.os.Build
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.example.domain.contracts.StorageAccessState
import com.example.domain.util.Formatters
import com.example.storage.StorageMonitor
import com.example.ui.components.PhaseNoticeBanner
import com.example.ui.components.PillTone
import com.example.ui.components.SectionHeader
import com.example.ui.components.StatusPill
import com.example.ui.components.TelemetryCard
import com.example.ui.theme.ConduitSpacing
import com.example.ui.theme.ConduitThemeExtras
import com.example.ui.theme.MonoDataStyle

/**
 * Dedicated storage permission screen for All Files Access (Android 11+) and verified
 * legacy write access (Android 8-10). Only storage-dependent actions are blocked until granted.
 */
@Composable
fun StoragePermissionScreen(
  accessState: StorageAccessState,
  onRefresh: () -> Unit,
  onOpenSettings: () -> Unit,
  onMessage: (String) -> Unit
) {
  val context = LocalContext.current
  val semantic = ConduitThemeExtras.colors

  val legacyPermissionLauncher = rememberLauncherForActivityResult(
    contract = ActivityResultContracts.RequestMultiplePermissions()
  ) { results ->
    val writeGranted = results[Manifest.permission.WRITE_EXTERNAL_STORAGE] == true
    onRefresh()
    onMessage(
      if (writeGranted) "Storage permission granted. Checking Download/ConduitDM…"
      else "Storage permission denied. Downloads remain paused until access is granted."
    )
  }

  val openAllFilesSettings: () -> Unit = {
    val primary = StorageMonitor.buildManageAllFilesIntent(context)
    runCatching { context.startActivity(primary) }.onFailure {
      runCatching { context.startActivity(StorageMonitor.buildFallbackManageAllFilesIntent()) }
        .onFailure { onMessage("Unable to open system storage permission settings.") }
    }
  }

  LazyColumn(
    modifier = Modifier
      .fillMaxSize()
      .padding(horizontal = ConduitSpacing.lg),
    contentPadding = PaddingValues(vertical = ConduitSpacing.lg),
    verticalArrangement = Arrangement.spacedBy(ConduitSpacing.md)
  ) {
    item {
      val (badge, tone, summary) = when (accessState) {
        is StorageAccessState.Ready -> Triple(
          "READY",
          PillTone.SUCCESS,
          "Direct single-copy access to Download/ConduitDM is active and verified."
        )
        is StorageAccessState.PermissionRequired -> Triple(
          "PERMISSION REQUIRED",
          PillTone.WARNING,
          accessState.reason
        )
        is StorageAccessState.Error -> Triple(
          "STORAGE ERROR",
          PillTone.DANGER,
          accessState.message
        )
      }
      PhaseNoticeBanner(badge = badge, message = summary, tone = tone)
    }

    item {
      SectionHeader(title = "Direct Storage Access")
      Spacer(modifier = Modifier.height(6.dp))
      TelemetryCard {
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.SpaceBetween,
          verticalAlignment = Alignment.CenterVertically
        ) {
          Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
            Icon(
              imageVector = when (accessState) {
                is StorageAccessState.Ready -> Icons.Filled.CheckCircle
                is StorageAccessState.PermissionRequired -> Icons.Filled.FolderOpen
                is StorageAccessState.Error -> Icons.Filled.Warning
              },
              contentDescription = null,
              tint = when (accessState) {
                is StorageAccessState.Ready -> semantic.success
                is StorageAccessState.PermissionRequired -> semantic.warning
                is StorageAccessState.Error -> semantic.danger
              },
              modifier = Modifier.size(28.dp)
            )
            Spacer(modifier = Modifier.width(12.dp))
            Column {
              Text(
                text = "Download/ConduitDM",
                style = MaterialTheme.typography.titleMedium
              )
              Text(
                text = "API ${Build.VERSION.SDK_INT} · ${if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) "All Files Access" else "Legacy Storage Write"}",
                style = MonoDataStyle,
                color = semantic.mutedText
              )
            }
          }
          StatusPill(
            text = when (accessState) {
              is StorageAccessState.Ready -> "VERIFIED"
              is StorageAccessState.PermissionRequired -> "BLOCKED"
              is StorageAccessState.Error -> "ERROR"
            },
            tone = when (accessState) {
              is StorageAccessState.Ready -> PillTone.SUCCESS
              is StorageAccessState.PermissionRequired -> PillTone.WARNING
              is StorageAccessState.Error -> PillTone.DANGER
            }
          )
        }

        Spacer(modifier = Modifier.height(12.dp))
        Text(
          text = "Conduit DM stores TDLib's active cache inside Download/ConduitDM/.tdlib/ (with a .nomedia guard) and renames completed files straight into Download/ConduitDM/ without creating a second physical copy or .part file.",
          style = MaterialTheme.typography.bodyMedium,
          color = MaterialTheme.colorScheme.onSurface
        )
        Spacer(modifier = Modifier.height(8.dp))
        Text(
          text = "Sensitive TDLib session databases and encryption keys stay isolated inside private app storage (noBackupFilesDir).",
          style = MaterialTheme.typography.bodySmall,
          color = semantic.mutedText
        )

        if (accessState is StorageAccessState.Ready) {
          Spacer(modifier = Modifier.height(12.dp))
          Text(
            text = accessState.rootPath,
            style = MonoDataStyle,
            color = semantic.mutedText
          )
          if (accessState.availableBytes > 0L) {
            Spacer(modifier = Modifier.height(4.dp))
            Text(
              text = "${Formatters.formatBytes(accessState.availableBytes)} free of ${Formatters.formatBytes(accessState.totalBytes)}",
              style = MaterialTheme.typography.bodySmall,
              color = semantic.success
            )
          }
          if (accessState.isLegacyApi29Path) {
            Spacer(modifier = Modifier.height(6.dp))
            Text(
              text = "Android 10 compatibility mode active via requestLegacyExternalStorage.",
              style = MaterialTheme.typography.bodySmall,
              color = semantic.mutedText
            )
          }
        }

        if (Build.VERSION.SDK_INT == Build.VERSION_CODES.Q && accessState !is StorageAccessState.Ready) {
          Spacer(modifier = Modifier.height(8.dp))
          Text(
            text = "Android 10 note: direct access depends on OS enforcement of requestLegacyExternalStorage and runtime WRITE_EXTERNAL_STORAGE. Conduit DM never silently falls back to private app storage.",
            style = MaterialTheme.typography.bodySmall,
            color = semantic.warning
          )
        }

        Spacer(modifier = Modifier.height(16.dp))
        if (accessState !is StorageAccessState.Ready) {
          Button(
            onClick = {
              if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                openAllFilesSettings()
              } else {
                legacyPermissionLauncher.launch(
                  arrayOf(
                    Manifest.permission.WRITE_EXTERNAL_STORAGE,
                    Manifest.permission.READ_EXTERNAL_STORAGE
                  )
                )
              }
            },
            modifier = Modifier
              .fillMaxWidth()
              .testTag("storage_permission_grant_button")
          ) {
            Icon(Icons.Filled.FolderOpen, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(modifier = Modifier.width(8.dp))
            Text(
              if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) "Grant All Files Access"
              else "Grant Storage Permission"
            )
          }
          Spacer(modifier = Modifier.height(8.dp))
        }

        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
          OutlinedButton(
            onClick = {
              onRefresh()
              onMessage("Checked Download/ConduitDM access status.")
            },
            modifier = Modifier
              .weight(1f)
              .testTag("storage_permission_recheck_button")
          ) {
            Icon(Icons.Filled.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(modifier = Modifier.width(6.dp))
            Text("Re-check")
          }
          OutlinedButton(
            onClick = onOpenSettings,
            modifier = Modifier
              .weight(1f)
              .testTag("storage_permission_settings_button")
          ) {
            Icon(Icons.Filled.Settings, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(modifier = Modifier.width(6.dp))
            Text("App Settings")
          }
        }
      }
    }

    item {
      SectionHeader(title = "What Is Blocked Without Access")
      Spacer(modifier = Modifier.height(6.dp))
      TelemetryCard {
        Text(
          text = "• Adding new downloads, resuming queued tasks, and background workers/services are paused until permission is granted.\n" +
            "• Accounts, Proxies, Tunnels, Logs, and Settings remain fully accessible.\n" +
            "• Revoking access immediately stops active writes without deleting TDLib cache files.",
          style = MaterialTheme.typography.bodySmall,
          color = semantic.mutedText
        )
      }
    }
  }
}
