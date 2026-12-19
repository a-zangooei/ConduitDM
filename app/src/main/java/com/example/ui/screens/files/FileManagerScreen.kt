package com.example.ui.screens.files

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.InsertDriveFile
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Storage
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.domain.model.ManagedFileInfo
import com.example.domain.util.Formatters
import com.example.ui.components.ConfirmActionDialog
import com.example.ui.components.EmptyStatePanel
import com.example.ui.components.PillTone
import com.example.ui.components.StatusPill
import com.example.ui.components.TelemetryCard
import com.example.ui.theme.ConduitThemeExtras
import com.example.ui.theme.MonoDataStyle
import com.example.ui.viewmodel.FileManagerViewModel

private enum class FileSort(val label: String) {
  DATE("Recent"),
  NAME("Name"),
  SIZE("Size")
}

@Composable
fun FileManagerScreen(
  viewModel: FileManagerViewModel,
  onMessage: (String) -> Unit,
  modifier: Modifier = Modifier
) {
  val storage by viewModel.storage.collectAsStateWithLifecycle()
  val files by viewModel.files.collectAsStateWithLifecycle()
  var sort by remember { mutableStateOf(FileSort.DATE) }
  var pendingDelete by remember { mutableStateOf<ManagedFileInfo?>(null) }

  val sortedFiles = remember(files, sort) {
    when (sort) {
      FileSort.DATE -> files.sortedByDescending { it.lastModifiedMillis }
      FileSort.NAME -> files.sortedBy { it.name.lowercase() }
      FileSort.SIZE -> files.sortedByDescending { it.sizeBytes }
    }
  }

  val semantic = ConduitThemeExtras.colors

  LazyColumn(
    modifier = modifier.fillMaxSize(),
    contentPadding = PaddingValues(16.dp),
    verticalArrangement = Arrangement.spacedBy(12.dp)
  ) {
    item {
      TelemetryCard {
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.SpaceBetween,
          verticalAlignment = Alignment.CenterVertically
        ) {
          Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Icon(Icons.Filled.Storage, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
            Text("Scoped Download Directory", style = MaterialTheme.typography.titleSmall)
          }
          IconButton(
            onClick = { viewModel.refresh() },
            modifier = Modifier.testTag("files_refresh_button")
          ) {
            Icon(Icons.Filled.Refresh, contentDescription = "Refresh directory listing")
          }
        }
        Spacer(modifier = Modifier.height(6.dp))
        Text(
          text = storage.directoryPath.ifEmpty { "Resolving path…" },
          style = MaterialTheme.typography.labelSmall,
          color = semantic.mutedText,
          maxLines = 2,
          overflow = TextOverflow.Ellipsis
        )
        Spacer(modifier = Modifier.height(10.dp))
        LinearProgressIndicator(
          progress = { storage.usedFraction },
          modifier = Modifier
            .fillMaxWidth()
            .height(6.dp)
            .clip(RoundedCornerShape(999.dp)),
          strokeCap = StrokeCap.Round
        )
        Spacer(modifier = Modifier.height(8.dp))
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.SpaceBetween
        ) {
          Text(
            "${Formatters.formatBytes(storage.availableBytes)} available",
            style = MonoDataStyle,
            color = MaterialTheme.colorScheme.onSurface
          )
          StatusPill(
            text = "${storage.fileCount} FILES · ${Formatters.formatBytes(storage.usedByAppBytes)}",
            tone = PillTone.NEUTRAL
          )
        }
        Spacer(modifier = Modifier.height(6.dp))
        Text(
          "Uses app-scoped storage only — zero broad READ_MEDIA_* or MANAGE_EXTERNAL_STORAGE permissions requested.",
          style = MaterialTheme.typography.bodySmall,
          color = semantic.mutedText
        )
      }
    }

    item {
      Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        FileSort.entries.forEach { option ->
          FilterChip(
            selected = sort == option,
            onClick = { sort = option },
            label = { Text(option.label) }
          )
        }
      }
    }

    if (sortedFiles.isEmpty()) {
      item {
        EmptyStatePanel(
          icon = Icons.Filled.Folder,
          title = "Directory is empty",
          description = "Files downloaded into Conduit DM's managed scoped folder will appear here with sizes, timestamps, and safe delete controls.",
          actionLabel = "Refresh",
          onAction = { viewModel.refresh() }
        )
      }
    } else {
      items(sortedFiles, key = { it.relativePath }) { file ->
        TelemetryCard {
          Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
          ) {
            Icon(
              imageVector = Icons.Filled.InsertDriveFile,
              contentDescription = null,
              tint = MaterialTheme.colorScheme.primary,
              modifier = Modifier.size(22.dp)
            )
            Spacer(modifier = Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
              Text(
                text = file.name,
                style = MaterialTheme.typography.titleSmall,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
              )
              Text(
                text = "${Formatters.formatBytes(file.sizeBytes)} · ${Formatters.formatDateTime(file.lastModifiedMillis)}",
                style = MaterialTheme.typography.labelSmall,
                color = semantic.mutedText
              )
            }
            IconButton(onClick = { pendingDelete = file }) {
              Icon(Icons.Filled.Delete, contentDescription = "Delete file", tint = semantic.danger)
            }
          }
        }
      }
    }
  }

  pendingDelete?.let { file ->
    ConfirmActionDialog(
      title = "Delete file from disk?",
      message = "Permanently delete '${file.name}' (${Formatters.formatBytes(file.sizeBytes)})?",
      confirmLabel = "Delete",
      onConfirm = {
        viewModel.deleteFile(file) { result ->
          result.onSuccess { onMessage("Deleted '${file.name}'") }
            .onFailure { err -> onMessage(err.message ?: "Delete failed") }
        }
        pendingDelete = null
      },
      onDismiss = { pendingDelete = null }
    )
  }
}
