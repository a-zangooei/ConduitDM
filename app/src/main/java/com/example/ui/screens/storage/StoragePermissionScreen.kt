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
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.example.R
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
  val resources = LocalResources.current
  val semantic = ConduitThemeExtras.colors

  val reportRefreshResult: (StorageAccessState) -> Unit = { refreshed ->
    when (refreshed) {
      is StorageAccessState.Ready -> {
        val msg = if (refreshed.availableBytes > 0L) {
          resources.getString(R.string.storage_msg_ready_free, Formatters.formatBytes(refreshed.availableBytes))
        } else {
          resources.getString(R.string.storage_msg_ready)
        }
        onMessage(msg)
      }
      is StorageAccessState.PermissionRequired -> {
        onMessage(
          resources.getString(
            if (refreshed.requiresAllFilesSettings) R.string.storage_msg_missing_all
            else R.string.storage_msg_missing_legacy
          )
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
      onMessage(resources.getString(R.string.storage_msg_denied))
    }
  }

  val openAllFilesSettings: () -> Unit = {
    val primary = StorageMonitor.buildManageAllFilesIntent(context)
    runCatching { context.startActivity(primary) }.onFailure {
      runCatching { context.startActivity(StorageMonitor.buildFallbackManageAllFilesIntent()) }
        .onFailure { onMessage(resources.getString(R.string.storage_msg_settings_fail)) }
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
          stringResource(R.string.status_ready),
          PillTone.SUCCESS,
          stringResource(R.string.storage_ready_banner)
        )
        is StorageAccessState.PermissionRequired -> Triple(
          stringResource(R.string.storage_permission_required_badge),
          PillTone.WARNING,
          accessState.reason
        )
        is StorageAccessState.Error -> {
          val badgeLabel = when (accessState.errorKind) {
            StorageErrorKind.VOLUME_UNAVAILABLE -> stringResource(R.string.storage_unavailable_badge)
            StorageErrorKind.DIRECTORY_ACCESS_FAILED -> stringResource(R.string.storage_folder_error_badge)
            StorageErrorKind.WRITE_PROBE_FAILED -> stringResource(R.string.storage_write_failed_badge)
            StorageErrorKind.UNKNOWN -> stringResource(R.string.storage_error_badge)
          }
          Triple(badgeLabel, PillTone.DANGER, accessState.message)
        }
      }
      PhaseNoticeBanner(badge = badge, message = summary, tone = tone)
    }

    item {
      SectionHeader(title = stringResource(R.string.storage_direct_section))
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
                text = stringResource(R.string.storage_folder_name),
                style = MaterialTheme.typography.titleMedium
              )
              Text(
                text = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                  stringResource(R.string.storage_api_all_files, Build.VERSION.SDK_INT)
                } else {
                  stringResource(R.string.storage_api_legacy, Build.VERSION.SDK_INT)
                },
                style = MonoDataStyle,
                color = semantic.mutedText
              )
            }
          }
          StatusPill(
            text = when (accessState) {
              is StorageAccessState.Ready -> stringResource(R.string.status_verified)
              is StorageAccessState.PermissionRequired -> stringResource(R.string.status_blocked)
              is StorageAccessState.Error -> stringResource(R.string.status_error)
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
          text = stringResource(R.string.storage_how_it_works),
          style = MaterialTheme.typography.bodyMedium,
          color = MaterialTheme.colorScheme.onSurface
        )
        Spacer(modifier = Modifier.height(8.dp))
        Text(
          text = stringResource(R.string.storage_keys_isolation),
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
              text = stringResource(
                R.string.storage_free_of_total,
                Formatters.formatBytes(accessState.availableBytes),
                Formatters.formatBytes(accessState.totalBytes)
              ),
              style = MaterialTheme.typography.bodySmall,
              color = semantic.success
            )
          }
          if (accessState.isLegacyApi29Path) {
            Spacer(modifier = Modifier.height(6.dp))
            Text(
              text = stringResource(R.string.storage_android10_compat),
              style = MaterialTheme.typography.bodySmall,
              color = semantic.mutedText
            )
          }
        }

        if (Build.VERSION.SDK_INT == Build.VERSION_CODES.Q && accessState !is StorageAccessState.Ready) {
          Spacer(modifier = Modifier.height(8.dp))
          Text(
            text = stringResource(R.string.storage_android10_note),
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
              stringResource(
                if (accessState.requiresAllFilesSettings) R.string.storage_grant_all_files
                else R.string.storage_grant_legacy
              )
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
            Text(stringResource(R.string.storage_retry_check))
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
            Text(stringResource(R.string.action_recheck))
          }
          OutlinedButton(
            onClick = onOpenSettings,
            modifier = Modifier
              .weight(1f)
              .testTag("storage_permission_settings_button")
          ) {
            Icon(Icons.Filled.Settings, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(modifier = Modifier.width(6.dp))
            Text(stringResource(R.string.storage_app_settings))
          }
        }
      }
    }

    item {
      SectionHeader(title = stringResource(R.string.storage_blocked_section))
      Spacer(modifier = Modifier.height(6.dp))
      TelemetryCard {
        Text(
          text = stringResource(R.string.storage_blocked_bullets),
          style = MaterialTheme.typography.bodySmall,
          color = semantic.mutedText
        )
      }
    }
  }
}
