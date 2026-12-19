package com.example.ui.screens.downloads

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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Cancel
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.domain.model.DownloadPriority
import com.example.domain.model.DownloadStatus
import com.example.domain.model.DownloadTaskModel
import com.example.domain.util.Formatters
import com.example.ui.components.ConfirmActionDialog
import com.example.ui.components.EmptyStatePanel
import com.example.ui.components.PhaseNoticeBanner
import com.example.ui.components.PillTone
import com.example.ui.components.StatusPill
import com.example.ui.components.TelemetryCard
import com.example.ui.theme.ConduitThemeExtras
import com.example.ui.theme.MonoDataStyle
import com.example.ui.viewmodel.DownloadsViewModel

private enum class QueueFilter(val label: String) {
  ALL("All"),
  QUEUED("Queued"),
  ACTIVE("Active"),
  PAUSED("Paused"),
  COMPLETED("Completed"),
  FAILED("Failed")
}

private enum class QueueSort(val label: String) {
  RECENT("Recent"),
  PRIORITY("Priority"),
  SIZE("Size")
}

@Composable
fun DownloadsScreen(
  viewModel: DownloadsViewModel,
  onMessage: (String) -> Unit,
  modifier: Modifier = Modifier
) {
  val tasks by viewModel.tasks.collectAsStateWithLifecycle()
  val settings by viewModel.settings.collectAsStateWithLifecycle()

  var selectedFilter by remember { mutableStateOf(QueueFilter.ALL) }
  var selectedSort by remember { mutableStateOf(QueueSort.RECENT) }
  var searchQuery by remember { mutableStateOf("") }
  var showAddDialog by remember { mutableStateOf(false) }
  var pendingDelete by remember { mutableStateOf<DownloadTaskModel?>(null) }

  val filtered = remember(tasks, selectedFilter, selectedSort, searchQuery) {
    tasks
      .filter { task ->
        val matchesFilter = when (selectedFilter) {
          QueueFilter.ALL -> true
          QueueFilter.QUEUED -> task.status == DownloadStatus.QUEUED || task.status == DownloadStatus.PREPARING
          QueueFilter.ACTIVE -> task.status == DownloadStatus.ACTIVE || task.status == DownloadStatus.VERIFYING
          QueueFilter.PAUSED -> task.status == DownloadStatus.PAUSED
          QueueFilter.COMPLETED -> task.status == DownloadStatus.COMPLETED
          QueueFilter.FAILED -> task.status == DownloadStatus.FAILED || task.status == DownloadStatus.CANCELLED
        }
        val matchesQuery = searchQuery.isBlank() ||
          task.fileName.contains(searchQuery, ignoreCase = true) ||
          task.sourceReference.contains(searchQuery, ignoreCase = true)
        matchesFilter && matchesQuery
      }
      .let { list ->
        when (selectedSort) {
          QueueSort.RECENT -> list.sortedByDescending { it.updatedAtMillis }
          QueueSort.PRIORITY -> list.sortedByDescending { it.priority.weight }
          QueueSort.SIZE -> list.sortedByDescending { it.totalBytes }
        }
      }
  }

  Scaffold(
    modifier = modifier.fillMaxSize(),
    floatingActionButton = {
      FloatingActionButton(
        onClick = { showAddDialog = true },
        modifier = Modifier.testTag("downloads_add_fab")
      ) {
        Icon(Icons.Filled.Add, contentDescription = "Queue download task")
      }
    }
  ) { innerPadding ->
    LazyColumn(
      modifier = Modifier
        .fillMaxSize()
        .padding(innerPadding),
      contentPadding = PaddingValues(16.dp, 12.dp, 16.dp, 88.dp),
      verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
      item {
        PhaseNoticeBanner(
          badge = "QUEUE ONLY",
          message = "Downloads persist safely in Room with priority, chunk, and retry limits. Real MTProto byte transfers attach in Phase 2 after TDLib linking."
        )
      }

      item {
        OutlinedTextField(
          value = searchQuery,
          onValueChange = { searchQuery = it },
          modifier = Modifier
            .fillMaxWidth()
            .testTag("downloads_search_input"),
          placeholder = { Text("Search queued files or references") },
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
          items(QueueFilter.entries) { filter ->
            FilterChip(
              selected = selectedFilter == filter,
              onClick = { selectedFilter = filter },
              label = { Text(filter.label) }
            )
          }
        }
      }

      item {
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.SpaceBetween,
          verticalAlignment = Alignment.CenterVertically
        ) {
          Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            QueueSort.entries.forEach { sort ->
              FilterChip(
                selected = selectedSort == sort,
                onClick = { selectedSort = sort },
                label = { Text(sort.label) }
              )
            }
          }
          if (tasks.any { it.status == DownloadStatus.COMPLETED || it.status == DownloadStatus.CANCELLED }) {
            TextButton(onClick = {
              viewModel.clearFinished()
              onMessage("Cleared finished records")
            }) {
              Text("Clear done")
            }
          }
        }
      }

      if (filtered.isEmpty()) {
        item {
          EmptyStatePanel(
            icon = Icons.Filled.Download,
            title = if (tasks.isEmpty()) "No queued downloads yet" else "No matching tasks",
            description = if (tasks.isEmpty()) {
              "Add a persistent queue item to test priority ordering, chunk limits, pause/resume states, and retry tracking."
            } else {
              "Try switching filters or clearing your search query."
            },
            actionLabel = if (tasks.isEmpty()) "Queue Task" else null,
            actionTestTag = "downloads_empty_add_button",
            onAction = if (tasks.isEmpty()) ({ showAddDialog = true }) else null
          )
        }
      } else {
        items(filtered, key = { it.id }) { task ->
          DownloadTaskCard(
            task = task,
            onPause = { viewModel.setStatus(task, DownloadStatus.PAUSED) },
            onResume = { viewModel.setStatus(task, DownloadStatus.QUEUED) },
            onCancel = { viewModel.setStatus(task, DownloadStatus.CANCELLED) },
            onRetry = { viewModel.retry(task) },
            onCyclePriority = {
              val next = DownloadPriority.entries[(task.priority.ordinal + 1) % DownloadPriority.entries.size]
              viewModel.setPriority(task, next)
            },
            onDelete = { pendingDelete = task }
          )
        }
      }
    }
  }

  if (showAddDialog) {
    AddDownloadTaskDialog(
      defaultChunkLimit = settings.defaultChunkCeiling,
      defaultSpeedLimitKbps = settings.globalSpeedLimitKbps,
      onDismiss = { showAddDialog = false },
      onSave = { name, ref, sizeMb, priority, chunks, speed ->
        viewModel.addQueuedTask(name, ref, sizeMb, priority, chunks, speed) { result ->
          result.onSuccess {
            showAddDialog = false
            onMessage("Task queued in Room database")
          }.onFailure { err ->
            onMessage(err.message ?: "Failed to queue task")
          }
        }
      }
    )
  }

  pendingDelete?.let { task ->
    ConfirmActionDialog(
      title = "Remove queued task?",
      message = "Remove '${task.fileName}' from the queue database? No files on disk are deleted.",
      confirmLabel = "Remove",
      onConfirm = {
        viewModel.delete(task)
        pendingDelete = null
        onMessage("Task removed")
      },
      onDismiss = { pendingDelete = null }
    )
  }
}

@Composable
private fun DownloadTaskCard(
  task: DownloadTaskModel,
  onPause: () -> Unit,
  onResume: () -> Unit,
  onCancel: () -> Unit,
  onRetry: () -> Unit,
  onCyclePriority: () -> Unit,
  onDelete: () -> Unit
) {
  val semantic = ConduitThemeExtras.colors
  val tone = when (task.status) {
    DownloadStatus.COMPLETED -> PillTone.SUCCESS
    DownloadStatus.ACTIVE, DownloadStatus.VERIFYING -> PillTone.PRIMARY
    DownloadStatus.PAUSED -> PillTone.WARNING
    DownloadStatus.FAILED, DownloadStatus.CANCELLED -> PillTone.DANGER
    DownloadStatus.QUEUED, DownloadStatus.PREPARING -> PillTone.NEUTRAL
  }

  TelemetryCard {
    Row(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.SpaceBetween,
      verticalAlignment = Alignment.Top
    ) {
      Column(modifier = Modifier.weight(1f)) {
        Text(
          text = task.fileName,
          style = MaterialTheme.typography.titleSmall,
          color = MaterialTheme.colorScheme.onSurface,
          maxLines = 2,
          overflow = TextOverflow.Ellipsis
        )
        if (task.sourceReference.isNotBlank()) {
          Spacer(modifier = Modifier.height(2.dp))
          Text(
            text = task.sourceReference,
            style = MaterialTheme.typography.bodySmall,
            color = semantic.mutedText,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
          )
        }
      }
      Spacer(modifier = Modifier.width(8.dp))
      StatusPill(text = task.status.label.uppercase(), tone = tone)
    }

    Spacer(modifier = Modifier.height(10.dp))
    LinearProgressIndicator(
      progress = { task.progressFraction },
      modifier = Modifier
        .fillMaxWidth()
        .height(5.dp)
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
        text = "${Formatters.formatBytes(task.downloadedBytes)} / ${if (task.totalBytes > 0) Formatters.formatBytes(task.totalBytes) else "Unknown"}",
        style = MonoDataStyle,
        color = semantic.mutedText
      )
      Text(
        text = "${task.chunkLimit} ch · ${Formatters.formatSpeedKbps(task.speedLimitKbps)}",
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
      FilterChip(
        selected = task.priority == DownloadPriority.HIGH || task.priority == DownloadPriority.CRITICAL,
        onClick = onCyclePriority,
        label = { Text("Priority: ${task.priority.label}") }
      )
      Row {
        when (task.status) {
          DownloadStatus.QUEUED, DownloadStatus.PREPARING, DownloadStatus.ACTIVE -> {
            IconButton(onClick = onPause) {
              Icon(Icons.Filled.Pause, contentDescription = "Pause task")
            }
          }
          DownloadStatus.PAUSED -> {
            IconButton(onClick = onResume) {
              Icon(Icons.Filled.PlayArrow, contentDescription = "Resume task")
            }
          }
          DownloadStatus.FAILED, DownloadStatus.CANCELLED -> {
            IconButton(onClick = onRetry) {
              Icon(Icons.Filled.Refresh, contentDescription = "Retry task")
            }
          }
          else -> Unit
        }
        if (task.status != DownloadStatus.CANCELLED && task.status != DownloadStatus.COMPLETED) {
          IconButton(onClick = onCancel) {
            Icon(Icons.Filled.Cancel, contentDescription = "Cancel task")
          }
        }
        IconButton(onClick = onDelete) {
          Icon(
            Icons.Filled.Delete,
            contentDescription = "Delete task",
            tint = semantic.danger
          )
        }
      }
    }
  }
}

@Composable
private fun AddDownloadTaskDialog(
  defaultChunkLimit: Int,
  defaultSpeedLimitKbps: Int,
  onDismiss: () -> Unit,
  onSave: (String, String, String, DownloadPriority, Int, Int) -> Unit
) {
  var fileName by remember { mutableStateOf("") }
  var sourceRef by remember { mutableStateOf("") }
  var sizeMb by remember { mutableStateOf("") }
  var priority by remember { mutableStateOf(DownloadPriority.NORMAL) }
  var chunks by remember { mutableFloatStateOf(defaultChunkLimit.toFloat()) }
  var speedKbps by remember { mutableStateOf(if (defaultSpeedLimitKbps > 0) defaultSpeedLimitKbps.toString() else "") }
  var errorText by remember { mutableStateOf<String?>(null) }

  AlertDialog(
    onDismissRequest = onDismiss,
    title = { Text("Queue Download Metadata", style = MaterialTheme.typography.headlineSmall) },
    text = {
      Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        OutlinedTextField(
          value = fileName,
          onValueChange = { fileName = it; errorText = null },
          label = { Text("File name *") },
          singleLine = true,
          isError = errorText != null,
          supportingText = errorText?.let { msg -> { Text(msg) } },
          modifier = Modifier.fillMaxWidth().testTag("add_task_filename")
        )
        OutlinedTextField(
          value = sourceRef,
          onValueChange = { sourceRef = it },
          label = { Text("Telegram message link or note") },
          singleLine = true,
          modifier = Modifier.fillMaxWidth()
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
          OutlinedTextField(
            value = sizeMb,
            onValueChange = { sizeMb = it },
            label = { Text("Size (MB)") },
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
            modifier = Modifier.weight(1f)
          )
          OutlinedTextField(
            value = speedKbps,
            onValueChange = { speedKbps = it },
            label = { Text("Cap (KB/s)") },
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            modifier = Modifier.weight(1f)
          )
        }
        Text("Priority", style = MaterialTheme.typography.labelMedium)
        LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
          items(DownloadPriority.entries) { p ->
            FilterChip(
              selected = priority == p,
              onClick = { priority = p },
              label = { Text(p.label) }
            )
          }
        }
        Text(
          "Parallel chunk ceiling: ${chunks.toInt()} (higher counts do not always improve speed)",
          style = MaterialTheme.typography.bodySmall,
          color = ConduitThemeExtras.colors.mutedText
        )
        Slider(
          value = chunks,
          onValueChange = { chunks = it },
          valueRange = 1f..16f,
          steps = 14
        )
      }
    },
    confirmButton = {
      Button(
        onClick = {
          if (fileName.isBlank()) {
            errorText = "Enter a file name"
          } else {
            onSave(fileName, sourceRef, sizeMb, priority, chunks.toInt(), speedKbps.toIntOrNull() ?: 0)
          }
        },
        modifier = Modifier.testTag("add_task_confirm")
      ) {
        Text("Queue")
      }
    },
    dismissButton = {
      TextButton(onClick = onDismiss) { Text("Cancel") }
    }
  )
}
