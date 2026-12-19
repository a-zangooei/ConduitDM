package com.example.ui.screens.files

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CleaningServices
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.FileUpload
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.InsertDriveFile
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Storage
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.domain.model.DownloadCategory
import com.example.domain.model.ManagedFileInfo
import com.example.domain.util.Formatters
import com.example.storage.ExportOutcome
import com.example.ui.components.ConduitKeyValueRow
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

private enum class FileFilterMode {
  ALL,
  PARTIAL,
  CATEGORY
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FileManagerScreen(
  viewModel: FileManagerViewModel,
  onMessage: (String) -> Unit,
  modifier: Modifier = Modifier
) {
  val context = LocalContext.current
  val storage by viewModel.storage.collectAsStateWithLifecycle()
  val files by viewModel.files.collectAsStateWithLifecycle()
  var sort by remember { mutableStateOf(FileSort.DATE) }
  var searchQuery by remember { mutableStateOf("") }
  var filterMode by remember { mutableStateOf(FileFilterMode.ALL) }
  var selectedCategory by remember { mutableStateOf<DownloadCategory?>(null) }
  var pendingDelete by remember { mutableStateOf<ManagedFileInfo?>(null) }
  var pendingSafExport by remember { mutableStateOf<ManagedFileInfo?>(null) }
  var showCleanConfirm by remember { mutableStateOf(false) }
  var detailFile by remember { mutableStateOf<ManagedFileInfo?>(null) }

  val createDocumentLauncher = rememberLauncherForActivityResult(
    contract = ActivityResultContracts.CreateDocument("*/*")
  ) { uri ->
    val target = pendingSafExport
    pendingSafExport = null
    if (uri != null && target != null) {
      viewModel.copyFileToUri(context, target, uri) { result ->
        result.onSuccess { onMessage(it) }
          .onFailure { onMessage(it.message ?: "Export failed") }
      }
    }
  }

  val partialCount = remember(files) { files.count { it.isPartial || it.extension == "part" } }

  val filteredFiles = remember(files, sort, searchQuery, filterMode, selectedCategory) {
    files
      .filter { file ->
        val isPart = file.isPartial || file.extension == "part"
        val matchesMode = when (filterMode) {
          FileFilterMode.ALL -> true
          FileFilterMode.PARTIAL -> isPart
          FileFilterMode.CATEGORY -> selectedCategory == null || file.category == selectedCategory
        }
        val matchesQuery = searchQuery.isBlank() ||
          file.name.contains(searchQuery, ignoreCase = true) ||
          file.relativePath.contains(searchQuery, ignoreCase = true) ||
          file.category.label.contains(searchQuery, ignoreCase = true)
        matchesMode && matchesQuery
      }
      .let { list ->
        when (sort) {
          FileSort.DATE -> list.sortedByDescending { it.lastModifiedMillis }
          FileSort.NAME -> list.sortedBy { it.name.lowercase() }
          FileSort.SIZE -> list.sortedByDescending { it.sizeBytes }
        }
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
          horizontalArrangement = Arrangement.SpaceBetween,
          verticalAlignment = Alignment.CenterVertically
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
        Spacer(modifier = Modifier.height(8.dp))
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.SpaceBetween,
          verticalAlignment = Alignment.CenterVertically
        ) {
          Text(
            "App-scoped category folders with FileProvider open/share and zero-permission MediaStore export.",
            style = MaterialTheme.typography.bodySmall,
            color = semantic.mutedText,
            modifier = Modifier.weight(1f)
          )
          Spacer(Modifier.width(8.dp))
          TextButton(
            onClick = { showCleanConfirm = true },
            modifier = Modifier.testTag("files_clean_part_button")
          ) {
            Icon(Icons.Filled.CleaningServices, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(4.dp))
            Text(if (partialCount > 0) "Clean .part ($partialCount)" else "Clean .part")
          }
        }
      }
    }

    item {
      OutlinedTextField(
        value = searchQuery,
        onValueChange = { searchQuery = it },
        modifier = Modifier
          .fillMaxWidth()
          .testTag("files_search_input"),
        placeholder = { Text("Search files by name, path, or category") },
        leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
        trailingIcon = {
          if (searchQuery.isNotEmpty()) {
            IconButton(onClick = { searchQuery = "" }) {
              Icon(Icons.Filled.Close, contentDescription = "Clear search")
            }
          }
        },
        singleLine = true,
        shape = MaterialTheme.shapes.medium
      )
    }

    item {
      LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        item {
          FilterChip(
            selected = filterMode == FileFilterMode.ALL,
            onClick = {
              filterMode = FileFilterMode.ALL
              selectedCategory = null
            },
            label = { Text("All") },
            modifier = Modifier.testTag("files_filter_all")
          )
        }
        items(DownloadCategory.entries) { category ->
          FilterChip(
            selected = filterMode == FileFilterMode.CATEGORY && selectedCategory == category,
            onClick = {
              filterMode = FileFilterMode.CATEGORY
              selectedCategory = category
            },
            label = { Text(category.label) },
            modifier = Modifier.testTag("files_cat_${category.name.lowercase()}")
          )
        }
        item {
          FilterChip(
            selected = filterMode == FileFilterMode.PARTIAL,
            onClick = {
              filterMode = FileFilterMode.PARTIAL
              selectedCategory = null
            },
            label = { Text("Partial") },
            modifier = Modifier.testTag("files_filter_partial")
          )
        }
      }
    }

    item {
      Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        FileSort.entries.forEach { option ->
          FilterChip(
            selected = sort == option,
            onClick = { sort = option },
            label = { Text(option.label) },
            modifier = Modifier.testTag("files_sort_${option.name.lowercase()}")
          )
        }
      }
    }

    if (filteredFiles.isEmpty()) {
      item {
        EmptyStatePanel(
          icon = Icons.Filled.Folder,
          title = if (files.isEmpty()) "Directory is empty" else "No matching files",
          description = if (files.isEmpty()) {
            "Files downloaded into Conduit DM's category folders will appear here with Open, Share, Export, and Delete controls."
          } else {
            "Try adjusting your search query or category filter."
          },
          actionLabel = "Refresh",
          onAction = { viewModel.refresh() }
        )
      }
    } else {
      items(filteredFiles, key = { it.relativePath }) { file ->
        val isPartial = file.isPartial || file.extension == "part"
        TelemetryCard {
          Row(
            modifier = Modifier
              .fillMaxWidth()
              .clickable { detailFile = file },
            verticalAlignment = Alignment.CenterVertically
          ) {
            Icon(
              imageVector = Icons.Filled.InsertDriveFile,
              contentDescription = null,
              tint = if (isPartial) semantic.warning else MaterialTheme.colorScheme.primary,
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
              Spacer(Modifier.height(3.dp))
              Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
              ) {
                StatusPill(
                  text = if (isPartial) "PARTIAL" else file.category.label.uppercase(),
                  tone = if (isPartial) PillTone.WARNING else PillTone.NEUTRAL
                )
                Text(
                  text = "${Formatters.formatBytes(file.sizeBytes)} · ${Formatters.formatDateTime(file.lastModifiedMillis)}",
                  style = MaterialTheme.typography.labelSmall,
                  color = semantic.mutedText,
                  maxLines = 1,
                  overflow = TextOverflow.Ellipsis
                )
              }
            }
          }
          Spacer(modifier = Modifier.height(6.dp))
          Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.End,
            verticalAlignment = Alignment.CenterVertically
          ) {
            IconButton(
              onClick = { detailFile = file },
              modifier = Modifier.testTag("file_details_${file.name}")
            ) {
              Icon(Icons.Filled.Info, contentDescription = "File details")
            }
            if (!isPartial) {
              IconButton(
                onClick = {
                  viewModel.openFile(context, file) { res ->
                    res.onFailure { onMessage(it.message ?: "No compatible app found") }
                  }
                },
                modifier = Modifier.testTag("file_open_${file.name}")
              ) {
                Icon(Icons.AutoMirrored.Filled.OpenInNew, contentDescription = "Open file")
              }
              IconButton(
                onClick = {
                  viewModel.shareFile(context, file) { res ->
                    res.onFailure { onMessage(it.message ?: "Unable to share file") }
                  }
                },
                modifier = Modifier.testTag("file_share_${file.name}")
              ) {
                Icon(Icons.Filled.Share, contentDescription = "Share file")
              }
              IconButton(
                onClick = {
                  viewModel.exportFile(context, file) { outcome ->
                    when (outcome) {
                      is ExportOutcome.Exported -> onMessage("Exported to ${outcome.displayPath}")
                      ExportOutcome.RequiresDocumentPicker -> {
                        pendingSafExport = file
                        createDocumentLauncher.launch(file.name)
                      }
                      is ExportOutcome.Failed -> onMessage(outcome.reason)
                    }
                  }
                },
                modifier = Modifier.testTag("file_export_${file.name}")
              ) {
                Icon(Icons.Filled.FileUpload, contentDescription = "Export file to Downloads")
              }
            }
            IconButton(
              onClick = { pendingDelete = file },
              modifier = Modifier.testTag("file_delete_${file.name}")
            ) {
              Icon(Icons.Filled.Delete, contentDescription = "Delete file", tint = semantic.danger)
            }
          }
        }
      }
    }
  }

  detailFile?.let { file ->
    val isPartial = file.isPartial || file.extension == "part"
    ModalBottomSheet(
      onDismissRequest = { detailFile = null },
      sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ) {
      Column(
        modifier = Modifier
          .fillMaxWidth()
          .navigationBarsPadding()
          .padding(horizontal = 20.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
      ) {
        Text(file.name, style = MaterialTheme.typography.titleLarge)
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
          StatusPill(
            text = if (isPartial) "PARTIAL" else file.category.label.uppercase(),
            tone = if (isPartial) PillTone.WARNING else PillTone.PRIMARY
          )
        }
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
          ConduitKeyValueRow("Size", Formatters.formatBytes(file.sizeBytes))
          ConduitKeyValueRow("Category", file.category.label)
          ConduitKeyValueRow("Relative Path", file.relativePath)
          ConduitKeyValueRow("Modified", Formatters.formatDateTime(file.lastModifiedMillis))
        }
        if (!file.sha256Checksum.isNullOrBlank()) {
          HorizontalDivider()
          Text("Local SHA-256 Checksum", style = MaterialTheme.typography.titleSmall)
          Text(file.sha256Checksum, style = MonoDataStyle, color = semantic.success)
          Text(
            "Computed locally after download finalization. Telegram does not provide a source hash.",
            style = MaterialTheme.typography.bodySmall,
            color = semantic.mutedText
          )
        }
        if (!isPartial) {
          Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
          ) {
            Button(
              onClick = {
                viewModel.openFile(context, file) { res ->
                  res.onFailure { onMessage(it.message ?: "No compatible app found") }
                }
              },
              modifier = Modifier.weight(1f)
            ) {
              Icon(Icons.AutoMirrored.Filled.OpenInNew, contentDescription = null, modifier = Modifier.size(18.dp))
              Spacer(Modifier.width(6.dp))
              Text("Open")
            }
            Button(
              onClick = {
                viewModel.shareFile(context, file) { res ->
                  res.onFailure { onMessage(it.message ?: "Unable to share file") }
                }
              },
              modifier = Modifier.weight(1f)
            ) {
              Icon(Icons.Filled.Share, contentDescription = null, modifier = Modifier.size(18.dp))
              Spacer(Modifier.width(6.dp))
              Text("Share")
            }
          }
        }
        Spacer(Modifier.height(8.dp))
      }
    }
  }

  if (showCleanConfirm) {
    ConfirmActionDialog(
      title = "Clean orphaned .part files?",
      message = "Removes incomplete temporary files that are NOT linked to any queued, active, or paused download task. Resumable tasks are protected.",
      confirmLabel = "Clean Up",
      onConfirm = {
        showCleanConfirm = false
        viewModel.cleanOrphanedPartFiles { count ->
          onMessage(
            if (count == 0) "No orphaned .part files found"
            else "Removed $count orphaned .part file${if (count == 1) "" else "s"}"
          )
        }
      },
      onDismiss = { showCleanConfirm = false }
    )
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
