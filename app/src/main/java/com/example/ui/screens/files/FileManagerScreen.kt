package com.example.ui.screens.files

import androidx.annotation.StringRes
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.InsertDriveFile
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.CleaningServices
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Info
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
import androidx.compose.material3.PlainTooltip
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TooltipAnchorPosition
import androidx.compose.material3.TooltipBox
import androidx.compose.material3.TooltipDefaults
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.material3.rememberTooltipState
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
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.R
import com.example.domain.model.DownloadCategory
import com.example.domain.model.ManagedFileInfo
import com.example.domain.util.Formatters
import com.example.ui.components.ConduitKeyValueRow
import com.example.ui.components.ConfirmActionDialog
import com.example.ui.components.EmptyStatePanel
import com.example.ui.components.PillTone
import com.example.ui.components.StatusPill
import com.example.ui.components.TelemetryCard
import com.example.ui.theme.ConduitThemeExtras
import com.example.ui.theme.MonoDataStyle
import com.example.ui.viewmodel.FileManagerViewModel

private enum class FileSort(@StringRes val labelRes: Int) {
  DATE(R.string.files_sort_recent),
  NAME(R.string.files_sort_name),
  SIZE(R.string.files_sort_size)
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
  val resources = LocalResources.current
  val storage by viewModel.storage.collectAsStateWithLifecycle()
  val files by viewModel.files.collectAsStateWithLifecycle()
  var sort by remember { mutableStateOf(FileSort.DATE) }
  var searchQuery by remember { mutableStateOf("") }
  var filterMode by remember { mutableStateOf(FileFilterMode.ALL) }
  var selectedCategory by remember { mutableStateOf<DownloadCategory?>(null) }
  var pendingDelete by remember { mutableStateOf<ManagedFileInfo?>(null) }
  var showCleanConfirm by remember { mutableStateOf(false) }
  var detailFile by remember { mutableStateOf<ManagedFileInfo?>(null) }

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
  val cleanTooltipText = stringResource(R.string.files_clean_leftover_desc)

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
            Text(stringResource(R.string.files_directory_title), style = MaterialTheme.typography.titleSmall)
          }
          IconButton(
            onClick = { viewModel.refresh() },
            modifier = Modifier.testTag("files_refresh_button")
          ) {
            Icon(Icons.Filled.Refresh, contentDescription = stringResource(R.string.files_cd_refresh))
          }
        }
        Spacer(modifier = Modifier.height(6.dp))
        Text(
          text = storage.directoryPath.ifEmpty { stringResource(R.string.files_resolving_path) },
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
            text = stringResource(R.string.files_available_space, Formatters.formatBytes(storage.availableBytes)),
            style = MonoDataStyle,
            color = MaterialTheme.colorScheme.onSurface
          )
          StatusPill(
            text = pluralStringResource(
              R.plurals.files_count_summary,
              storage.fileCount,
              storage.fileCount,
              Formatters.formatBytes(storage.usedByAppBytes)
            ),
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
            text = stringResource(R.string.files_directory_summary),
            style = MaterialTheme.typography.bodySmall,
            color = semantic.mutedText,
            modifier = Modifier.weight(1f)
          )
          Spacer(Modifier.width(8.dp))
          TooltipBox(
            positionProvider = TooltipDefaults.rememberTooltipPositionProvider(TooltipAnchorPosition.Above),
            tooltip = {
              PlainTooltip {
                Text(cleanTooltipText)
              }
            },
            state = rememberTooltipState()
          ) {
            TextButton(
              onClick = { showCleanConfirm = true },
              modifier = Modifier
                .testTag("files_clean_part_button")
                .semantics { contentDescription = cleanTooltipText }
            ) {
              Icon(Icons.Filled.CleaningServices, contentDescription = null, modifier = Modifier.size(18.dp))
              Spacer(Modifier.width(4.dp))
              Text(
                if (partialCount > 0) stringResource(R.string.files_clean_leftover_count, partialCount)
                else stringResource(R.string.files_clean_leftover_label)
              )
            }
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
        placeholder = { Text(stringResource(R.string.files_search_placeholder)) },
        leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
        trailingIcon = {
          if (searchQuery.isNotEmpty()) {
            IconButton(onClick = { searchQuery = "" }) {
              Icon(Icons.Filled.Close, contentDescription = stringResource(R.string.cd_clear_search))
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
            label = { Text(stringResource(R.string.files_filter_all)) },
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
            label = { Text(stringResource(R.string.files_filter_partial)) },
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
            label = { Text(stringResource(option.labelRes)) },
            modifier = Modifier.testTag("files_sort_${option.name.lowercase()}")
          )
        }
      }
    }

    if (filteredFiles.isEmpty()) {
      item {
        EmptyStatePanel(
          icon = Icons.Filled.Folder,
          title = if (files.isEmpty()) stringResource(R.string.files_empty_title) else stringResource(R.string.files_empty_filtered_title),
          description = if (files.isEmpty()) {
            stringResource(R.string.files_empty_desc)
          } else {
            stringResource(R.string.files_empty_filtered_desc)
          },
          actionLabel = stringResource(R.string.action_refresh),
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
              imageVector = Icons.AutoMirrored.Filled.InsertDriveFile,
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
                  text = if (isPartial) stringResource(R.string.status_partial) else file.category.label,
                  tone = if (isPartial) PillTone.WARNING else PillTone.NEUTRAL
                )
                Text(
                  text = stringResource(
                    R.string.files_row_meta,
                    Formatters.formatBytes(file.sizeBytes),
                    Formatters.formatDateTime(file.lastModifiedMillis)
                  ),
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
              Icon(Icons.Filled.Info, contentDescription = stringResource(R.string.files_cd_details))
            }
            if (!isPartial) {
              IconButton(
                onClick = {
                  viewModel.openFile(context, file) { res ->
                    res.onFailure { onMessage(it.message ?: resources.getString(R.string.files_open_fail_msg)) }
                  }
                },
                modifier = Modifier.testTag("file_open_${file.name}")
              ) {
                Icon(Icons.AutoMirrored.Filled.OpenInNew, contentDescription = stringResource(R.string.files_cd_open))
              }
              IconButton(
                onClick = {
                  viewModel.shareFile(context, file) { res ->
                    res.onFailure { onMessage(it.message ?: resources.getString(R.string.files_share_fail_msg)) }
                  }
                },
                modifier = Modifier.testTag("file_share_${file.name}")
              ) {
                Icon(Icons.Filled.Share, contentDescription = stringResource(R.string.files_cd_share))
              }
            }
            IconButton(
              onClick = { pendingDelete = file },
              modifier = Modifier.testTag("file_delete_${file.name}")
            ) {
              Icon(Icons.Filled.Delete, contentDescription = stringResource(R.string.files_cd_delete), tint = semantic.danger)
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
          .verticalScroll(rememberScrollState())
          .navigationBarsPadding()
          .imePadding()
          .padding(horizontal = 20.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
      ) {
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.SpaceBetween,
          verticalAlignment = Alignment.Top
        ) {
          Text(
            text = file.name,
            style = MaterialTheme.typography.titleLarge,
            modifier = Modifier.weight(1f)
          )
          IconButton(
            onClick = { detailFile = null },
            modifier = Modifier.testTag("file_detail_close_button")
          ) {
            Icon(Icons.Filled.Close, contentDescription = stringResource(R.string.cd_close_file_details))
          }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
          StatusPill(
            text = if (isPartial) stringResource(R.string.status_partial) else file.category.label,
            tone = if (isPartial) PillTone.WARNING else PillTone.PRIMARY
          )
        }
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
          ConduitKeyValueRow(stringResource(R.string.files_detail_size), Formatters.formatBytes(file.sizeBytes))
          ConduitKeyValueRow(stringResource(R.string.files_detail_category), file.category.label)
          ConduitKeyValueRow(stringResource(R.string.files_detail_path), file.relativePath)
          ConduitKeyValueRow(stringResource(R.string.files_detail_modified), Formatters.formatDateTime(file.lastModifiedMillis))
        }
        if (!file.sha256Checksum.isNullOrBlank()) {
          HorizontalDivider()
          Text(stringResource(R.string.files_sha256_title), style = MaterialTheme.typography.titleSmall)
          Text(file.sha256Checksum, style = MonoDataStyle, color = semantic.success)
          Text(
            stringResource(R.string.files_sha256_note),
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
                  res.onFailure { onMessage(it.message ?: resources.getString(R.string.files_open_fail_msg)) }
                }
              },
              modifier = Modifier
                .weight(1f)
                .heightIn(min = 48.dp)
                .testTag("file_detail_open_button")
            ) {
              Icon(Icons.AutoMirrored.Filled.OpenInNew, contentDescription = null, modifier = Modifier.size(18.dp))
              Spacer(Modifier.width(6.dp))
              Text(stringResource(R.string.action_open))
            }
            Button(
              onClick = {
                viewModel.shareFile(context, file) { res ->
                  res.onFailure { onMessage(it.message ?: resources.getString(R.string.files_share_fail_msg)) }
                }
              },
              modifier = Modifier
                .weight(1f)
                .heightIn(min = 48.dp)
                .testTag("file_detail_share_button")
            ) {
              Icon(Icons.Filled.Share, contentDescription = null, modifier = Modifier.size(18.dp))
              Spacer(Modifier.width(6.dp))
              Text(stringResource(R.string.action_share))
            }
          }
        }
        Spacer(Modifier.height(8.dp))
      }
    }
  }

  if (showCleanConfirm) {
    ConfirmActionDialog(
      title = stringResource(R.string.files_clean_dialog_title),
      message = stringResource(R.string.files_clean_dialog_message),
      confirmLabel = stringResource(R.string.files_clean_action),
      onConfirm = {
        showCleanConfirm = false
        viewModel.cleanOrphanedPartFiles { count ->
          onMessage(
            if (count == 0) resources.getString(R.string.files_clean_none)
            else resources.getQuantityString(R.plurals.files_cleaned_count, count, count)
          )
        }
      },
      onDismiss = { showCleanConfirm = false }
    )
  }

  pendingDelete?.let { file ->
    ConfirmActionDialog(
      title = stringResource(R.string.files_delete_title),
      message = stringResource(R.string.files_delete_message, file.name, Formatters.formatBytes(file.sizeBytes)),
      confirmLabel = stringResource(R.string.action_delete),
      onConfirm = {
        viewModel.deleteFile(file) { result ->
          result.onSuccess { onMessage(resources.getString(R.string.files_deleted_msg, file.name)) }
            .onFailure { err -> onMessage(err.message ?: resources.getString(R.string.files_delete_fail_msg)) }
        }
        pendingDelete = null
      },
      onDismiss = { pendingDelete = null }
    )
  }
}
