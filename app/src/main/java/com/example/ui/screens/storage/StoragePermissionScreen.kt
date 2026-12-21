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
import com.example.domain.contracts.StorageErrorKind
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
  onRefresh: () -> StorageAccessState,
  onOpenSettings: () -> Unit,
  onMessage: (String) -> Unit
) {
  val context = LocalContext.current
  val semantic = ConduitThemeExtras.colors

  val reportRefreshResult: (StorageAccessState) -> Unit = { refreshed ->
    when (refreshed) {
      is StorageAccessState.Ready -> {
        val msg = if (refreshed.availableBytes > 0L) {
          "Storage ready for Download/ConduitDM (${Formatters.formatBytes(refreshed.availableBytes)} free)."
        } else {
          "Storage ready for Download/ConduitDM."
        }
        onMessage(msg)
      }
      is StorageAccessState.PermissionRequired -> {
        onMessage(
          if (refreshed.requiresAllFilesSettings) {
            "Still missing All Files Access permission. Grant it in system settings."
          } else {
            "Still missing storage write permission."
          }
        )
      }
      is StorageAccessState.Error -> onMessage(refreshed.message)
    }
  }

  val legacyPermissionLauncher = rememberLauncherForActivityResult(
    contract = ActivityResultContracts.RequestMultiplePermissions()
  ) { results ->
    val writeGranted = results[Manifest.permission.WRITE_EXTERNAL_STORAGE] == true
    val refreshed = onRefresh()
    if (writeGranted) {
      reportRefreshResult(refreshed)
    } else {
      onMessage("Storage permission denied. Downloads stay paused until write access is allowed.")
    }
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
        is StorageAccessState.Error -> {
          val badgeLabel = when (accessState.errorKind) {
            StorageErrorKind.VOLUME_UNAVAILABLE -> "STORAGE UNAVAILABLE"
            StorageErrorKind.DIRECTORY_ACCESS_FAILED -> "FOLDER ERROR"
            StorageErrorKind.WRITE_PROBE_FAILED -> "WRITE TEST FAILED"
            StorageErrorKind.UNKNOWN -> "STORAGE ERROR"
          }
          Triple(badgeLabel, PillTone.DANGER, accessState.message)
        }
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
        if (accessState is StorageAccessState.PermissionRequired) {
          Button(
            onClick = {
              if (accessState.requiresAllFilesSettings) {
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
              if (accessState.requiresAllFilesSettings) "Grant All Files Access"
              else "Grant Storage Permission"
            )
          }
          Spacer(modifier = Modifier.height(8.dp))
        }

        if (accessState is StorageAccessState.Error) {
          Button(
            onClick = { reportRefreshResult(onRefresh()) },
            modifier = Modifier
              .fillMaxWidth()
              .testTag("storage_permission_retry_button")
          ) {
            Icon(Icons.Filled.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(modifier = Modifier.width(8.dp))
            Text("Retry Storage Check")
          }
          Spacer(modifier = Modifier.height(8.dp))
        }

        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
          OutlinedButton(
            onClick = { reportRefreshResult(onRefresh()) },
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
          text = "• Adding new downloads, resuming queued tasks, and background transfers are paused while storage is unavailable.\n" +
            "• Accounts, Proxies, Tunnels, Logs, and Settings remain accessible.\n" +
            "• Tasks paused solely for storage access keep their TDLib cache and resume automatically once Download/ConduitDM is writable again (manual pauses and proxy/policy holds stay paused).",
          style = MaterialTheme.typography.bodySmall,
          color = semantic.mutedText
        )
      }
    }
  }
}
