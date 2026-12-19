package com.example.ui.screens.downloads

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Cancel
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.FileUpload
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.domain.model.ChunkState
import com.example.domain.model.DownloadChunkModel
import com.example.domain.model.DownloadPriority
import com.example.domain.model.DownloadStatus
import com.example.domain.model.DownloadTaskModel
import com.example.domain.model.TransferMetrics
import com.example.domain.util.Formatters
import com.example.storage.ExportOutcome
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
  val context = LocalContext.current
  val tasks by viewModel.tasks.collectAsStateWithLifecycle()
  val settings by viewModel.settings.collectAsStateWithLifecycle()
  val liveMetrics by viewModel.liveMetrics.collectAsStateWithLifecycle()
  val activeAccount by viewModel.activeAuthorizedAccount.collectAsStateWithLifecycle()
  val resolveLinkState by viewModel.resolveLinkState.collectAsStateWithLifecycle()
  val savedMediaState by viewModel.savedMediaState.collectAsStateWithLifecycle()

  var selectedFilter by remember { mutableStateOf(QueueFilter.ALL) }
  var selectedSort by remember { mutableStateOf(QueueSort.RECENT) }
  var searchQuery by remember { mutableStateOf("") }
  var showAddDialog by remember { mutableStateOf(false) }
  var pendingDelete by remember { mutableStateOf<DownloadTaskModel?>(null) }
  var pendingSafExport by remember { mutableStateOf<DownloadTaskModel?>(null) }

  val createDocumentLauncher = rememberLauncherForActivityResult(
    contract = ActivityResultContracts.CreateDocument("*/*")
  ) { uri ->
    val target = pendingSafExport
    pendingSafExport = null
    if (uri != null && target != null) {
      viewModel.copyTaskToUri(context, target, uri) { result ->
        result.onSuccess { onMessage(it) }
          .onFailure { onMessage(it.message ?: "Export failed") }
      }
    }
  }

  val aggregateSpeed = remember(liveMetrics) {
    liveMetrics.values.sumOf { it.bytesPerSecond }
  }
  val activeCount = remember(tasks) {
    tasks.count { it.status == DownloadStatus.ACTIVE || it.status == DownloadStatus.PREPARING || it.status == DownloadStatus.VERIFYING }
  }
  val pausedCount = remember(tasks) {
    tasks.count { it.status == DownloadStatus.PAUSED && it.hasTelegramSource }
  }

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
        Icon(Icons.Filled.Add, contentDescription = "Add Telegram download")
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
        val bannerMessage = if (activeCount > 0) {
          "$activeCount active transfer${if (activeCount == 1) "" else "s"} at ${Formatters.formatBytesPerSecond(aggregateSpeed)} · Aligned TDLib chunks with Room recovery."
        } else {
          "Paste a t.me message link or pick from Saved Messages. Downloads write aligned chunks safely to app storage with local SHA-256 verification."
        }
        PhaseNoticeBanner(
          badge = "PHASE 3 · TDLIB CHUNKS",
          message = bannerMessage
        )
      }

      if (activeCount > 0 || pausedCount > 0) {
        item {
          Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
          ) {
            if (activeCount > 0) {
              TextButton(
                onClick = {
                  viewModel.pauseAll()
                  onMessage("Pausing active downloads")
                },
                modifier = Modifier.testTag("downloads_pause_all_button")
              ) {
                Icon(Icons.Filled.Pause, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(4.dp))
                Text("Pause All")
              }
            }
            if (pausedCount > 0) {
              TextButton(
                onClick = {
                  viewModel.resumeAll()
                  onMessage("Resuming paused downloads")
                },
                modifier = Modifier.testTag("downloads_resume_all_button")
              ) {
                Icon(Icons.Filled.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(4.dp))
                Text("Resume All")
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
            title = if (tasks.isEmpty()) "No downloads queued yet" else "No matching tasks",
            description = if (tasks.isEmpty()) {
              "Add a Telegram message link or pick a file from Saved Messages to start chunked, resumable transfers."
            } else {
              "Try switching filters or clearing your search query."
            },
            actionLabel = if (tasks.isEmpty()) "Add Download" else null,
            actionTestTag = "downloads_empty_add_button",
            onAction = if (tasks.isEmpty()) ({ showAddDialog = true }) else null
          )
        }
      } else {
        items(filtered, key = { it.id }) { task ->
          val metrics = liveMetrics[task.id]
          val chunks by viewModel.chunksForTask(task.id).collectAsStateWithLifecycle(initialValue = emptyList())
          DownloadTaskCard(
            task = task,
            metrics = metrics,
            chunks = chunks,
            onPause = { viewModel.setStatus(task, DownloadStatus.PAUSED) },
            onResume = { viewModel.setStatus(task, DownloadStatus.QUEUED) },
            onCancel = { viewModel.setStatus(task, DownloadStatus.CANCELLED) },
            onRetry = { viewModel.retry(task) },
            onExport = {
              viewModel.exportCompletedTask(context, task) { outcome ->
                when (outcome) {
                  is ExportOutcome.Exported -> onMessage("Exported to ${outcome.displayPath}")
                  ExportOutcome.RequiresDocumentPicker -> {
                    pendingSafExport = task
                    createDocumentLauncher.launch(task.fileName)
                  }
                  is ExportOutcome.Failed -> onMessage(outcome.reason)
                }
              }
            },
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
    AddTelegramDownloadDialog(
      activeAccount = activeAccount,
      resolveState = resolveLinkState,
      savedMediaState = savedMediaState,
      defaultChunkLimit = settings.defaultChunkCeiling,
      defaultSpeedLimitKbps = settings.globalSpeedLimitKbps,
      onResolveLink = viewModel::resolveMessageLink,
      onClearLinkPreview = viewModel::clearLinkPreview,
      onLoadSavedMedia = { viewModel.loadSavedMedia() },
      onQueueResolvedFile = { file, priority, chunks, speed ->
        viewModel.enqueueResolvedFile(file, priority, chunks, speed) { result ->
          result.onSuccess {
            showAddDialog = false
            viewModel.clearLinkPreview()
            onMessage("Queued '${file.fileName}' for download")
          }.onFailure { err ->
            onMessage(err.message ?: "Failed to queue download")
          }
        }
      },
      onQueueManualNote = { name, ref, sizeMb, priority, chunks, speed ->
        viewModel.addQueuedTask(name, ref, sizeMb, priority, chunks, speed) { result ->
          result.onSuccess {
            showAddDialog = false
            onMessage("Saved manual queue note")
          }.onFailure { err ->
            onMessage(err.message ?: "Failed to save queue note")
          }
        }
      },
      onDismiss = {
        showAddDialog = false
        viewModel.clearLinkPreview()
      }
    )
  }

  pendingDelete?.let { task ->
    ConfirmActionDialog(
      title = "Remove task from queue?",
      message = "Remove '${task.fileName}' from the queue database? Finalized files in app storage are kept.",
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
  metrics: TransferMetrics?,
  chunks: List<DownloadChunkModel>,
  onPause: () -> Unit,
  onResume: () -> Unit,
  onCancel: () -> Unit,
  onRetry: () -> Unit,
  onExport: () -> Unit,
  onCyclePriority: () -> Unit,
  onDelete: () -> Unit
) {
  val semantic = ConduitThemeExtras.colors
  var expanded by remember(task.id) { mutableStateOf(false) }
  val tone = when (task.status) {
    DownloadStatus.COMPLETED -> PillTone.SUCCESS
    DownloadStatus.ACTIVE, DownloadStatus.VERIFYING -> PillTone.PRIMARY
    DownloadStatus.PAUSED -> PillTone.WARNING
    DownloadStatus.FAILED, DownloadStatus.CANCELLED -> PillTone.DANGER
    DownloadStatus.QUEUED, DownloadStatus.PREPARING -> PillTone.NEUTRAL
  }

  val speedBytesPerSec = metrics?.bytesPerSecond ?: task.bytesPerSecond
  val chunkStates = remember(metrics, chunks) {
    when {
      metrics != null && metrics.chunkStates.isNotEmpty() -> metrics.chunkStates
      chunks.isNotEmpty() -> chunks.map { chunk ->
        when {
          chunk.isComplete -> ChunkState.COMPLETED
          chunk.lastError != null -> ChunkState.FAILED
          else -> ChunkState.PENDING
        }
      }
      else -> emptyList()
    }
  }
  val chunksDone = remember(metrics, chunks) {
    metrics?.chunksCompleted ?: chunks.count { it.isComplete }
  }
  val chunksTotal = remember(metrics, chunks) {
    metrics?.chunksTotal ?: chunks.size
  }

  TelemetryCard {
    Row(
      modifier = Modifier
        .fillMaxWidth()
        .clickable { expanded = !expanded },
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
      Column(horizontalAlignment = Alignment.End) {
        StatusPill(text = task.status.label.uppercase(), tone = tone)
        if (!task.hasTelegramSource) {
          Spacer(Modifier.height(4.dp))
          StatusPill(text = "NOTE ONLY", tone = PillTone.NEUTRAL)
        }
      }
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

    if (chunkStates.isNotEmpty()) {
      Spacer(modifier = Modifier.height(6.dp))
      ChunkProgressStrip(
        chunkStates = chunkStates,
        modifier = Modifier
          .fillMaxWidth()
          .height(6.dp)
          .clip(RoundedCornerShape(4.dp))
          .testTag("chunk_strip_${task.id}")
      )
    }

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
        text = if (task.status == DownloadStatus.ACTIVE && speedBytesPerSec > 0L) {
          "${Formatters.formatBytesPerSecond(speedBytesPerSec)} · ETA ${Formatters.formatEta(metrics?.etaSeconds)}"
        } else {
          "${task.chunkLimit} ch · ${Formatters.formatSpeedKbps(task.speedLimitKbps)}"
        },
        style = MaterialTheme.typography.labelSmall,
        color = if (task.status == DownloadStatus.ACTIVE) MaterialTheme.colorScheme.primary else semantic.mutedText
      )
    }

    if (!task.failureReason.isNullOrBlank()) {
      Spacer(modifier = Modifier.height(4.dp))
      Text(
        text = task.failureReason,
        style = MaterialTheme.typography.bodySmall,
        color = if (task.status == DownloadStatus.FAILED) semantic.danger else semantic.warning,
        maxLines = 2,
        overflow = TextOverflow.Ellipsis
      )
    }

    AnimatedVisibility(visible = expanded) {
      Surface(
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f),
        shape = MaterialTheme.shapes.small,
        modifier = Modifier
          .fillMaxWidth()
          .padding(top = 8.dp)
      ) {
        Column(
          modifier = Modifier.padding(10.dp),
          verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
          if (chunksTotal > 0) {
            Text(
              text = "Chunks: $chunksDone / $chunksTotal completed" +
                if (metrics != null && metrics.activeChunkWorkers > 0) {
                  " · ${metrics.activeChunkWorkers} active worker${if (metrics.activeChunkWorkers == 1) "" else "s"} (cap ${metrics.effectiveConcurrency})"
                } else "",
              style = MonoDataStyle,
              color = MaterialTheme.colorScheme.onSurface
            )
          }
          if (task.retryCount > 0) {
            Text(
              text = "Retries: ${task.retryCount} / ${task.maxRetries}",
              style = MaterialTheme.typography.bodySmall,
              color = semantic.mutedText
            )
          }
          if (!task.sha256Checksum.isNullOrBlank()) {
            Text(
              text = "Local SHA-256: ${task.sha256Checksum.take(16)}…${task.sha256Checksum.takeLast(8)}",
              style = MonoDataStyle,
              color = semantic.success
            )
            Text(
              text = task.integrityNote ?: "Local SHA-256 only (Telegram does not supply a source hash).",
              style = MaterialTheme.typography.bodySmall,
              color = semantic.mutedText
            )
          } else {
            Text(
              text = "MIME: ${task.mimeType}",
              style = MaterialTheme.typography.bodySmall,
              color = semantic.mutedText
            )
          }
        }
      }
    }

    Spacer(modifier = Modifier.height(6.dp))
    Row(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.SpaceBetween,
      verticalAlignment = Alignment.CenterVertically
    ) {
      Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        FilterChip(
          selected = task.priority == DownloadPriority.HIGH || task.priority == DownloadPriority.CRITICAL,
          onClick = onCyclePriority,
          label = { Text("Priority: ${task.priority.label}") }
        )
        IconButton(
          onClick = { expanded = !expanded },
          modifier = Modifier.testTag("task_expand_${task.id}")
        ) {
          Icon(
            imageVector = if (expanded) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore,
            contentDescription = if (expanded) "Hide chunk details" else "Show chunk details"
          )
        }
      }
      Row {
        when (task.status) {
          DownloadStatus.QUEUED, DownloadStatus.PREPARING, DownloadStatus.ACTIVE -> {
            IconButton(
              onClick = onPause,
              modifier = Modifier.testTag("task_pause_${task.id}")
            ) {
              Icon(Icons.Filled.Pause, contentDescription = "Pause task")
            }
          }
          DownloadStatus.PAUSED -> {
            IconButton(
              onClick = onResume,
              modifier = Modifier.testTag("task_resume_${task.id}")
            ) {
              Icon(Icons.Filled.PlayArrow, contentDescription = "Resume task")
            }
          }
          DownloadStatus.FAILED, DownloadStatus.CANCELLED -> {
            IconButton(
              onClick = onRetry,
              modifier = Modifier.testTag("task_retry_${task.id}")
            ) {
              Icon(Icons.Filled.Refresh, contentDescription = "Retry task")
            }
          }
          DownloadStatus.COMPLETED -> {
            IconButton(
              onClick = onExport,
              modifier = Modifier.testTag("task_export_${task.id}")
            ) {
              Icon(Icons.Filled.FileUpload, contentDescription = "Export to Downloads")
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
private fun ChunkProgressStrip(
  chunkStates: List<ChunkState>,
  modifier: Modifier = Modifier
) {
  val semantic = ConduitThemeExtras.colors
  val completedColor = semantic.success
  val activeColor = MaterialTheme.colorScheme.primary
  val failedColor = semantic.danger
  val pendingColor = MaterialTheme.colorScheme.surfaceVariant

  Canvas(modifier = modifier) {
    if (chunkStates.isEmpty()) return@Canvas
    val maxSlots = chunkStates.size.coerceAtMost(96)
    val gap = if (maxSlots > 48) 1f else 2f
    val slotWidth = ((size.width - gap * (maxSlots - 1)) / maxSlots).coerceAtLeast(1f)
    for (slot in 0 until maxSlots) {
      val startIdx = (slot * chunkStates.size) / maxSlots
      val endIdx = (((slot + 1) * chunkStates.size) / maxSlots).coerceAtLeast(startIdx + 1)
      val slice = chunkStates.subList(startIdx, endIdx.coerceAtMost(chunkStates.size))
      val color = when {
        slice.any { it == ChunkState.FAILED } -> failedColor
        slice.any { it == ChunkState.ACTIVE } -> activeColor
        slice.all { it == ChunkState.COMPLETED } -> completedColor
        else -> pendingColor
      }
      drawRect(
        color = color,
        topLeft = Offset(slot * (slotWidth + gap), 0f),
        size = Size(slotWidth, size.height)
      )
    }
  }
}
