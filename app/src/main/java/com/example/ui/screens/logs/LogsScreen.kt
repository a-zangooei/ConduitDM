package com.example.ui.screens.logs

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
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
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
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
import com.example.domain.model.LogSeverity
import com.example.domain.model.LogTag
import com.example.domain.util.Formatters
import com.example.ui.components.ConfirmActionDialog
import com.example.ui.components.EmptyStatePanel
import com.example.ui.components.PhaseNoticeBanner
import com.example.ui.components.PillTone
import com.example.ui.components.StatusPill
import com.example.ui.components.TelemetryCard
import com.example.ui.theme.ConduitThemeExtras
import com.example.ui.theme.MonoLogStyle
import com.example.ui.viewmodel.LogsViewModel

@Composable
fun LogsScreen(
  viewModel: LogsViewModel,
  onMessage: (String) -> Unit,
  modifier: Modifier = Modifier
) {
  val context = LocalContext.current
  val logs by viewModel.logs.collectAsStateWithLifecycle()

  var selectedSeverity by remember { mutableStateOf<LogSeverity?>(null) }
  var selectedTag by remember { mutableStateOf<LogTag?>(null) }
  var searchQuery by remember { mutableStateOf("") }
  var showClearConfirm by remember { mutableStateOf(false) }

  val filtered = remember(logs, selectedSeverity, selectedTag, searchQuery) {
    logs.filter { entry ->
      val matchesSeverity = selectedSeverity == null || entry.severity == selectedSeverity
      val matchesTag = selectedTag == null || entry.tag == selectedTag
      val matchesQuery = searchQuery.isBlank() ||
        entry.message.contains(searchQuery, ignoreCase = true) ||
        entry.tag.label.contains(searchQuery, ignoreCase = true)
      matchesSeverity && matchesTag && matchesQuery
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
        badge = "REDACTED",
        message = "API hashes, passwords, secrets, auth codes, bearer tokens, and phone numbers are scrubbed automatically before writing to the local log stream.",
        tone = PillTone.SUCCESS
      )
    }

    item {
      OutlinedTextField(
        value = searchQuery,
        onValueChange = { searchQuery = it },
        modifier = Modifier.fillMaxWidth().testTag("logs_search_input"),
        placeholder = { Text("Filter diagnostic messages") },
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
      LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        item {
          FilterChip(
            selected = selectedSeverity == null,
            onClick = { selectedSeverity = null },
            label = { Text("All levels") }
          )
        }
        items(LogSeverity.entries) { severity ->
          FilterChip(
            selected = selectedSeverity == severity,
            onClick = { selectedSeverity = if (selectedSeverity == severity) null else severity },
            label = { Text(severity.label) }
          )
        }
      }
    }

    item {
      LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        item {
          FilterChip(
            selected = selectedTag == null,
            onClick = { selectedTag = null },
            label = { Text("All tags") }
          )
        }
        items(LogTag.entries) { tag ->
          FilterChip(
            selected = selectedTag == tag,
            onClick = { selectedTag = if (selectedTag == tag) null else tag },
            label = { Text(tag.label) }
          )
        }
      }
    }

    item {
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(10.dp)
      ) {
        OutlinedButton(
          onClick = {
            val text = viewModel.formatExportSnapshot(filtered)
            val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            clipboard.setPrimaryClip(ClipData.newPlainText("Conduit DM Logs", text))
            onMessage("Copied ${filtered.size} redacted log line(s)")
          },
          enabled = filtered.isNotEmpty(),
          modifier = Modifier.weight(1f).testTag("logs_copy_button")
        ) {
          Icon(Icons.Filled.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
          Spacer(Modifier.width(6.dp))
          Text("Copy Snapshot")
        }
        OutlinedButton(
          onClick = { showClearConfirm = true },
          enabled = logs.isNotEmpty(),
          modifier = Modifier.weight(1f).testTag("logs_clear_button")
        ) {
          Icon(Icons.Filled.DeleteSweep, contentDescription = null, modifier = Modifier.size(16.dp))
          Spacer(Modifier.width(6.dp))
          Text("Clear")
        }
      }
    }

    if (filtered.isEmpty()) {
      item {
        EmptyStatePanel(
          icon = Icons.Filled.Terminal,
          title = "No matching log entries",
          description = "Structured events from storage checks, credential vault encryption, proxy probes, and queue actions appear here automatically."
        )
      }
    } else {
      items(filtered, key = { it.id }) { entry ->
        val tone = when (entry.severity) {
          LogSeverity.ERROR -> PillTone.DANGER
          LogSeverity.WARN -> PillTone.WARNING
          LogSeverity.INFO -> PillTone.PRIMARY
          LogSeverity.DEBUG -> PillTone.NEUTRAL
        }
        TelemetryCard {
          Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
          ) {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
              StatusPill(text = entry.severity.label, tone = tone)
              StatusPill(text = entry.tag.label, tone = PillTone.NEUTRAL)
            }
            Text(
              text = Formatters.formatTime(entry.timestampMillis),
              style = MaterialTheme.typography.labelSmall,
              color = semantic.mutedText
            )
          }
          Spacer(modifier = Modifier.height(6.dp))
          Text(
            text = entry.message,
            style = MonoLogStyle,
            color = MaterialTheme.colorScheme.onSurface
          )
        }
      }
    }
  }

  if (showClearConfirm) {
    ConfirmActionDialog(
      title = "Clear diagnostic logs?",
      message = "Delete all stored log entries from the local Room database?",
      confirmLabel = "Clear Logs",
      onConfirm = {
        viewModel.clearLogs()
        showClearConfirm = false
        onMessage("Logs cleared")
      },
      onDismiss = { showClearConfirm = false }
    )
  }
}
