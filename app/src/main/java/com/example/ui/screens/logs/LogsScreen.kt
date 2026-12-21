package com.example.ui.screens.logs

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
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
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckBox
import androidx.compose.material.icons.filled.CheckBoxOutlineBlank
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.DateRange
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.FileDownload
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.SelectAll
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.DateRangePicker
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDateRangePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.R
import com.example.domain.model.LogCategory
import com.example.domain.model.LogDateFilter
import com.example.domain.model.LogExportFormat
import com.example.domain.model.LogSeverity
import com.example.domain.util.Formatters
import com.example.domain.util.LogFilterCriteria
import com.example.domain.util.LogFormatterAndFilter
import com.example.ui.components.ConfirmActionDialog
import com.example.ui.components.EmptyStatePanel
import com.example.ui.components.PhaseNoticeBanner
import com.example.ui.components.PillTone
import com.example.ui.components.StatusPill
import com.example.ui.components.TelemetryCard
import com.example.ui.theme.ConduitThemeExtras
import com.example.ui.theme.MonoLogStyle
import com.example.ui.viewmodel.LogsViewModel

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LogsScreen(
  viewModel: LogsViewModel,
  onMessage: (String) -> Unit,
  modifier: Modifier = Modifier
) {
  val context = LocalContext.current
  val resources = LocalResources.current
  val logs by viewModel.logs.collectAsStateWithLifecycle()

  var selectedSeverityName by rememberSaveable { mutableStateOf<String?>(null) }
  var selectedCategoryName by rememberSaveable { mutableStateOf<String?>(null) }
  var selectedDateFilterName by rememberSaveable { mutableStateOf(LogDateFilter.ALL.name) }
  var customStartMillis by rememberSaveable { mutableStateOf<Long?>(null) }
  var customEndMillis by rememberSaveable { mutableStateOf<Long?>(null) }
  var searchQuery by rememberSaveable { mutableStateOf("") }

  var selectionMode by rememberSaveable { mutableStateOf(false) }
  var selectedIds by remember { mutableStateOf(setOf<Long>()) }

  var showDateRangeDialog by remember { mutableStateOf(false) }
  var showExportFormatDialog by remember { mutableStateOf(false) }
  var pendingExportFormat by remember { mutableStateOf(LogExportFormat.PLAIN_TEXT) }
  var showClearConfirm by remember { mutableStateOf(false) }

  val selectedSeverity = selectedSeverityName?.let { name -> LogSeverity.entries.firstOrNull { it.name == name } }
  val selectedCategory = selectedCategoryName?.let { name -> LogCategory.entries.firstOrNull { it.name == name } }
  val selectedDateFilter = LogDateFilter.entries.firstOrNull { it.name == selectedDateFilterName } ?: LogDateFilter.ALL

  val criteria = remember(searchQuery, selectedSeverity, selectedCategory, selectedDateFilter, customStartMillis, customEndMillis) {
    LogFilterCriteria(
      query = searchQuery,
      severity = selectedSeverity,
      category = selectedCategory,
      dateFilter = selectedDateFilter,
      customStartMillis = customStartMillis,
      customEndMillis = customEndMillis
    )
  }

  val filtered = remember(logs, criteria) {
    LogFormatterAndFilter.filter(logs, criteria)
  }

  val targetEntries = remember(filtered, selectedIds, selectionMode) {
    if (selectionMode && selectedIds.isNotEmpty()) {
      filtered.filter { it.id in selectedIds }
    } else {
      filtered
    }
  }

  val createDocumentLauncher = rememberLauncherForActivityResult(
    contract = ActivityResultContracts.CreateDocument("*/*")
  ) { uri ->
    if (uri != null) {
      val content = viewModel.formatExportSnapshot(targetEntries, pendingExportFormat)
      runCatching {
        context.contentResolver.openOutputStream(uri)?.use { out ->
          out.write(content.toByteArray(Charsets.UTF_8))
        } ?: error("Unable to open destination file.")
      }.onSuccess {
        onMessage(
          resources.getQuantityString(
            R.plurals.logs_exported_count,
            targetEntries.size,
            targetEntries.size,
            pendingExportFormat.extension.uppercase()
          )
        )
      }.onFailure { err ->
        onMessage(
          resources.getString(
            R.string.logs_export_failed,
            err.message ?: err.javaClass.simpleName
          )
        )
      }
    }
  }

  val semantic = ConduitThemeExtras.colors

  LazyColumn(
    modifier = modifier.fillMaxSize(),
    contentPadding = PaddingValues(16.dp),
    verticalArrangement = Arrangement.spacedBy(10.dp)
  ) {
    item {
      PhaseNoticeBanner(
        badge = stringResource(R.string.logs_redacted_badge),
        message = stringResource(R.string.logs_redacted_banner),
        tone = PillTone.SUCCESS
      )
    }

    item {
      OutlinedTextField(
        value = searchQuery,
        onValueChange = { searchQuery = it },
        modifier = Modifier.fillMaxWidth().testTag("logs_search_input"),
        placeholder = { Text(stringResource(R.string.logs_search_placeholder)) },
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

    // Severity filter chips
    item {
      LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        item {
          FilterChip(
            selected = selectedSeverity == null,
            onClick = { selectedSeverityName = null },
            label = { Text(stringResource(R.string.logs_all_levels)) },
            modifier = Modifier.testTag("logs_severity_all")
          )
        }
        items(LogSeverity.entries) { severity ->
          FilterChip(
            selected = selectedSeverity == severity,
            onClick = { selectedSeverityName = if (selectedSeverity == severity) null else severity.name },
            label = { Text(severity.label) },
            modifier = Modifier.testTag("logs_severity_${severity.name.lowercase()}")
          )
        }
      }
    }

    // 9-Category structured filter chips
    item {
      LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        item {
          FilterChip(
            selected = selectedCategory == null,
            onClick = { selectedCategoryName = null },
            label = { Text(stringResource(R.string.logs_all_categories)) },
            modifier = Modifier.testTag("logs_category_all")
          )
        }
        items(LogCategory.entries) { category ->
          FilterChip(
            selected = selectedCategory == category,
            onClick = { selectedCategoryName = if (selectedCategory == category) null else category.name },
            label = { Text(category.label) },
            modifier = Modifier.testTag("logs_category_${category.name.lowercase()}")
          )
        }
      }
    }

    // Date filter chips
    item {
      LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        items(LogDateFilter.entries) { dateFilter ->
          FilterChip(
            selected = selectedDateFilter == dateFilter,
            onClick = {
              if (dateFilter == LogDateFilter.CUSTOM) {
                showDateRangeDialog = true
              } else {
                selectedDateFilterName = dateFilter.name
                customStartMillis = null
                customEndMillis = null
              }
            },
            leadingIcon = if (dateFilter == LogDateFilter.CUSTOM) {
              { Icon(Icons.Filled.DateRange, contentDescription = null, modifier = Modifier.size(16.dp)) }
            } else null,
            label = { Text(dateFilter.label) },
            modifier = Modifier.testTag("logs_date_${dateFilter.name.lowercase()}")
          )
        }
      }
    }

    // Actions row: Copy, Export, Select, Clear
    item {
      Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
          OutlinedButton(
            onClick = {
              val text = viewModel.formatExportSnapshot(targetEntries, LogExportFormat.PLAIN_TEXT)
              val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
              clipboard.setPrimaryClip(ClipData.newPlainText(resources.getString(R.string.nav_logs), text))
              val scopeLabel = resources.getString(
                if (selectionMode && selectedIds.isNotEmpty()) R.string.logs_label_selected else R.string.logs_label_filtered
              )
              onMessage(
                resources.getQuantityString(
                  R.plurals.logs_copied_count,
                  targetEntries.size,
                  targetEntries.size,
                  scopeLabel
                )
              )
            },
            enabled = targetEntries.isNotEmpty(),
            modifier = Modifier.weight(1f).testTag("logs_copy_button")
          ) {
            Icon(Icons.Filled.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(6.dp))
            Text(
              if (selectionMode && selectedIds.isNotEmpty()) {
                stringResource(R.string.logs_copy_count, selectedIds.size)
              } else {
                stringResource(R.string.action_copy)
              },
              maxLines = 1
            )
          }
          OutlinedButton(
            onClick = { showExportFormatDialog = true },
            enabled = targetEntries.isNotEmpty(),
            modifier = Modifier.weight(1f).testTag("logs_export_button")
          ) {
            Icon(Icons.Filled.FileDownload, contentDescription = null, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(6.dp))
            Text(stringResource(R.string.action_export), maxLines = 1)
          }
        }
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
          OutlinedButton(
            onClick = {
              if (selectionMode) {
                selectionMode = false
                selectedIds = emptySet()
              } else {
                selectionMode = true
              }
            },
            enabled = filtered.isNotEmpty() || selectionMode,
            modifier = Modifier.weight(1f).testTag("logs_select_toggle_button")
          ) {
            Icon(Icons.Filled.SelectAll, contentDescription = null, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(6.dp))
            Text(
              stringResource(if (selectionMode) R.string.action_done else R.string.action_select),
              maxLines = 1
            )
          }
          OutlinedButton(
            onClick = { showClearConfirm = true },
            enabled = logs.isNotEmpty(),
            modifier = Modifier.weight(1f).testTag("logs_clear_button")
          ) {
            Icon(Icons.Filled.DeleteSweep, contentDescription = null, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(6.dp))
            Text(stringResource(R.string.action_clear), maxLines = 1)
          }
        }
        if (selectionMode && filtered.isNotEmpty()) {
          Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
          ) {
            Text(
              stringResource(R.string.logs_selected_count, selectedIds.size, filtered.size),
              style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = "tnum"),
              color = semantic.mutedText
            )
            Row {
              TextButton(onClick = { selectedIds = filtered.map { it.id }.toSet() }) {
                Text(stringResource(R.string.action_select_all))
              }
              TextButton(onClick = { selectedIds = emptySet() }) {
                Text(stringResource(R.string.action_clear))
              }
            }
          }
        }
      }
    }

    if (filtered.isEmpty()) {
      item {
        EmptyStatePanel(
          icon = Icons.Filled.Terminal,
          title = stringResource(R.string.logs_empty_title),
          description = stringResource(R.string.logs_empty_desc)
        )
      }
    } else {
      items(filtered, key = { it.id }) { entry ->
        val isSelected = selectionMode && entry.id in selectedIds
        val tone = when (entry.severity) {
          LogSeverity.ERROR -> PillTone.DANGER
          LogSeverity.WARN -> PillTone.WARNING
          LogSeverity.INFO -> PillTone.PRIMARY
          LogSeverity.DEBUG -> PillTone.NEUTRAL
        }
        Surface(
          onClick = {
            if (selectionMode) {
              selectedIds = if (isSelected) selectedIds - entry.id else selectedIds + entry.id
            }
          },
          modifier = Modifier.fillMaxWidth(),
          shape = MaterialTheme.shapes.large,
          color = if (isSelected) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.25f) else MaterialTheme.colorScheme.surfaceVariant,
          border = BorderStroke(
            width = if (isSelected) 1.5.dp else 1.dp,
            color = if (isSelected) MaterialTheme.colorScheme.primary else semantic.cardBorder
          )
        ) {
          Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp)) {
            Row(
              modifier = Modifier.fillMaxWidth(),
              horizontalArrangement = Arrangement.SpaceBetween,
              verticalAlignment = Alignment.CenterVertically
            ) {
              Row(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.weight(1f)
              ) {
                if (selectionMode) {
                  Icon(
                    imageVector = if (isSelected) Icons.Filled.CheckBox else Icons.Filled.CheckBoxOutlineBlank,
                    contentDescription = stringResource(if (isSelected) R.string.logs_cd_selected else R.string.logs_cd_unselected),
                    tint = if (isSelected) MaterialTheme.colorScheme.primary else semantic.mutedText,
                    modifier = Modifier.size(18.dp)
                  )
                }
                StatusPill(text = entry.severity.label, tone = tone)
                StatusPill(text = entry.category.label, tone = PillTone.NEUTRAL)
                if (!entry.errorCode.isNullOrBlank()) {
                  StatusPill(text = entry.errorCode, tone = PillTone.DANGER)
                }
              }
              Spacer(modifier = Modifier.width(6.dp))
              Text(
                text = Formatters.formatDateTime(entry.timestampMillis),
                style = MaterialTheme.typography.labelSmall,
                color = semantic.mutedText,
                maxLines = 1
              )
            }
            Spacer(modifier = Modifier.height(6.dp))
            Text(
              text = "${entry.component} · ${entry.event}",
              style = MaterialTheme.typography.labelSmall,
              color = MaterialTheme.colorScheme.primary,
              maxLines = 1,
              overflow = TextOverflow.Ellipsis
            )
            Spacer(modifier = Modifier.height(4.dp))
            Text(
              text = entry.message,
              style = MonoLogStyle,
              color = MaterialTheme.colorScheme.onSurface
            )
            if (!entry.diagnosticContext.isNullOrBlank()) {
              Spacer(modifier = Modifier.height(4.dp))
              Text(
                text = "ctx: ${entry.diagnosticContext}",
                style = MaterialTheme.typography.bodySmall,
                color = semantic.mutedText,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
              )
            }
          }
        }
      }
    }
  }

  if (showDateRangeDialog) {
    val pickerState = rememberDateRangePickerState(
      initialSelectedStartDateMillis = customStartMillis,
      initialSelectedEndDateMillis = customEndMillis
    )
    DatePickerDialog(
      onDismissRequest = { showDateRangeDialog = false },
      confirmButton = {
        Button(
          onClick = {
            customStartMillis = pickerState.selectedStartDateMillis
            customEndMillis = pickerState.selectedEndDateMillis?.let { it + 86_399_999L }
            selectedDateFilterName = LogDateFilter.CUSTOM.name
            showDateRangeDialog = false
          },
          enabled = pickerState.selectedStartDateMillis != null
        ) {
          Text(stringResource(R.string.action_apply))
        }
      },
      dismissButton = {
        TextButton(onClick = { showDateRangeDialog = false }) {
          Text(stringResource(R.string.action_cancel))
        }
      }
    ) {
      DateRangePicker(state = pickerState, modifier = Modifier.weight(1f))
    }
  }

  if (showExportFormatDialog) {
    val scopeLabel = stringResource(
      if (selectionMode && selectedIds.isNotEmpty()) R.string.logs_label_selected else R.string.logs_label_filtered
    )
    AlertDialog(
      onDismissRequest = { showExportFormatDialog = false },
      title = { Text(stringResource(R.string.logs_export_dialog_title), style = MaterialTheme.typography.headlineSmall) },
      text = {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
          Text(
            pluralStringResource(R.plurals.logs_export_prompt, targetEntries.size, targetEntries.size, scopeLabel),
            style = MaterialTheme.typography.bodyMedium
          )
          LogExportFormat.entries.forEach { format ->
            OutlinedButton(
              onClick = {
                pendingExportFormat = format
                showExportFormatDialog = false
                val fileName = "conduit_logs_${System.currentTimeMillis()}.${format.extension}"
                createDocumentLauncher.launch(fileName)
              },
              modifier = Modifier
                .fillMaxWidth()
                .testTag("logs_export_${format.extension}")
            ) {
              Text(format.label)
            }
          }
        }
      },
      confirmButton = {},
      dismissButton = {
        TextButton(onClick = { showExportFormatDialog = false }) {
          Text(stringResource(R.string.action_cancel))
        }
      }
    )
  }

  if (showClearConfirm) {
    val logsClearedMsg = stringResource(R.string.logs_cleared_msg)
    ConfirmActionDialog(
      title = stringResource(R.string.logs_clear_title),
      message = stringResource(R.string.logs_clear_message),
      confirmLabel = stringResource(R.string.logs_clear_confirm),
      onConfirm = {
        viewModel.clearLogs()
        selectedIds = emptySet()
        selectionMode = false
        showClearConfirm = false
        onMessage(logsClearedMsg)
      },
      onDismiss = { showClearConfirm = false }
    )
  }
}
