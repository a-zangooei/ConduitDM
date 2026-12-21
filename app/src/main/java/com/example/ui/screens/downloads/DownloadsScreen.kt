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
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.Cancel
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.FileUpload
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.VerticalAlignTop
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
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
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
import com.example.domain.model.DownloadCategory
import com.example.domain.model.DownloadChunkModel
import com.example.domain.model.DownloadPriority
import com.example.domain.model.DownloadStatus
import com.example.domain.model.DownloadTaskModel
import com.example.domain.model.DuplicateMatch
import com.example.domain.model.DuplicateMatchType
import com.example.domain.model.EnqueueOutcome
import com.example.domain.model.QueueReorderDirection
import com.example.domain.model.ResolvedTelegramFile
import com.example.domain.model.TransferMetrics
import com.example.domain.util.DownloadProgressCalculator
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
  ORDER("Queue Order"),
  RECENT("Recent"),
  PRIORITY("Priority"),
  SIZE("Size")
}

private data class PendingDuplicateRequest(
  val file: ResolvedTelegramFile,
  val priority: DownloadPriority,
  val chunks: Int,
  val speedLimitKbps: Int,
  val match: DuplicateMatch
)

@Composable
fun DownloadsScreen(
  viewModel: DownloadsViewModel,
  onMessage: (String) -> Unit,
  modifier: Modifier = Modifier,
  pendingOpenTaskId: Long? = null,
  pendingOpenTaskToken: String? = null,
  onPendingTaskConsumed: (String) -> Unit = {}
) {
  val context = LocalContext.current
  val tasks by viewModel.tasks.collectAsStateWithLifecycle()
  val settings by viewModel.settings.collectAsStateWithLifecycle()
  val accounts by viewModel.accounts.collectAsStateWithLifecycle()
  val liveMetrics by viewModel.liveMetrics.collectAsStateWithLifecycle()
  val isQueuePaused by viewModel.isQueuePaused.collectAsStateWithLifecycle()
  val activeAccount by viewModel.activeAuthorizedAccount.collectAsStateWithLifecycle()
  val resolveLinkState by viewModel.resolveLinkState.collectAsStateWithLifecycle()
  val savedMediaState by viewModel.savedMediaState.collectAsStateWithLifecycle()

  var selectedFilter by remember { mutableStateOf(QueueFilter.ALL) }
  var selectedCategory by remember { mutableStateOf<DownloadCategory?>(null) }
  var selectedSort by remember { mutableStateOf(QueueSort.ORDER) }
  var searchQuery by remember { mutableStateOf("") }
  var showAddDialog by remember { mutableStateOf(false) }
  var pendingDelete by remember { mutableStateOf<DownloadTaskModel?>(null) }
  var selectedDetailsTaskId by remember { mutableStateOf<Long?>(null) }
  var pendingDuplicate by remember { mutableStateOf<PendingDuplicateRequest?>(null) }

  LaunchedEffect(pendingOpenTaskToken, pendingOpenTaskId, tasks) {
    val token = pendingOpenTaskToken ?: return@LaunchedEffect
    val targetId = pendingOpenTaskId ?: run {
      onPendingTaskConsumed(token)
      return@LaunchedEffect
    }
    if (tasks.any { it.id == targetId }) {
      selectedDetailsTaskId = targetId
      onPendingTaskConsumed(token)
    } else {
      // Allow initial Room Flow emission on cold start before reporting missing task.
      kotlinx.coroutines.delay(250L)
      if (tasks.any { it.id == targetId }) {
        selectedDetailsTaskId = targetId
      } else {
        onMessage("That download is no longer in the queue.")
      }
      onPendingTaskConsumed(token)
    }
  }

  val aggregateSpeed = remember(liveMetrics) {
    liveMetrics.values.sumOf { it.bytesPerSecond }
  }
  val activeCount = remember(tasks) {
    tasks.count { it.status == DownloadStatus.ACTIVE || it.status == DownloadStatus.PREPARING || it.status == DownloadStatus.VERIFYING }
  }
  val failedCount = remember(tasks) {
    tasks.count { it.status == DownloadStatus.FAILED }
  }
  val doneCount = remember(tasks) {
    tasks.count { it.status == DownloadStatus.COMPLETED || it.status == DownloadStatus.CANCELLED }
  }

  val filtered = remember(tasks, selectedFilter, selectedCategory, selectedSort, searchQuery) {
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
        val matchesCategory = selectedCategory == null || task.category == selectedCategory
        val matchesQuery = searchQuery.isBlank() ||
          task.fileName.contains(searchQuery, ignoreCase = true) ||
          task.sourceReference.contains(searchQuery, ignoreCase = true) ||
          task.category.label.contains(searchQuery, ignoreCase = true)
        matchesFilter && matchesCategory && matchesQuery
      }
      .let { list ->
        when (selectedSort) {
          QueueSort.ORDER -> list.sortedWith(compareBy<DownloadTaskModel> { it.queueOrder }.thenByDescending { it.updatedAtMillis })
          QueueSort.RECENT -> list.sortedByDescending { it.updatedAtMillis }
          QueueSort.PRIORITY -> list.sortedWith(compareByDescending<DownloadTaskModel> { it.priority.weight }.thenBy { it.queueOrder })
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
        val bannerMessage = when {
          isQueuePaused -> "Queue is paused. New tasks stay queued until you tap Resume Queue. Global cap: ${settings.globalMaxChunkRequests} chunk req."
          activeCount > 0 -> "$activeCount active transfer${if (activeCount == 1) "" else "s"} at ${Formatters.formatBytesPerSecond(aggregateSpeed)} · Direct single-copy TDLib in Download/ConduitDM/."
          else -> "Fair age-boosted queue writing directly inside Download/ConduitDM/ via single-copy TDLib chunks."
        }
        PhaseNoticeBanner(
          badge = if (isQueuePaused) "QUEUE PAUSED" else "QUEUE MANAGER",
          message = bannerMessage
        )
      }

      // Real queue controls bar
      item {
        LazyRow(
          horizontalArrangement = Arrangement.spacedBy(8.dp),
          verticalAlignment = Alignment.CenterVertically
        ) {
          item {
            if (isQueuePaused) {
              TextButton(
                onClick = {
                  viewModel.resumeQueue()
                  onMessage("Queue resumed")
                },
                modifier = Modifier.testTag("downloads_resume_queue_button")
              ) {
                Icon(Icons.Filled.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(4.dp))
                Text("Resume Queue")
              }
            } else {
              TextButton(
                onClick = {
                  viewModel.pauseQueue()
                  onMessage("Queue paused — preserving saved chunks")
                },
                modifier = Modifier.testTag("downloads_pause_queue_button")
              ) {
                Icon(Icons.Filled.Pause, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(4.dp))
                Text("Pause Queue")
              }
            }
          }
          if (failedCount > 0) {
            item {
              TextButton(
                onClick = {
                  viewModel.retryAllFailed()
                  onMessage("Re-queued $failedCount failed task${if (failedCount == 1) "" else "s"}")
                },
                modifier = Modifier.testTag("downloads_retry_failed_button")
              ) {
                Icon(Icons.Filled.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(4.dp))
                Text("Retry Failed ($failedCount)")
              }
            }
          }
          if (doneCount > 0) {
            item {
              TextButton(
                onClick = {
                  viewModel.clearFinished()
                  onMessage("Cleared finished records")
                },
                modifier = Modifier.testTag("downloads_clear_done_button")
              ) {
                Icon(Icons.Filled.Delete, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(4.dp))
                Text("Clear Done ($doneCount)")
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
          placeholder = { Text("Search queued files, sources, or categories") },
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

      // Status filter chips
      item {
        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
          items(QueueFilter.entries) { filter ->
            FilterChip(
              selected = selectedFilter == filter,
              onClick = { selectedFilter = filter },
              label = { Text(filter.label) },
              modifier = Modifier.testTag("downloads_filter_${filter.name.lowercase()}")
            )
          }
        }
      }

      // Category filter chips
      item {
        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
          item {
            FilterChip(
              selected = selectedCategory == null,
              onClick = { selectedCategory = null },
              label = { Text("All Types") }
            )
          }
          items(DownloadCategory.entries) { category ->
            FilterChip(
              selected = selectedCategory == category,
              onClick = { selectedCategory = if (selectedCategory == category) null else category },
              label = { Text(category.label) },
              modifier = Modifier.testTag("downloads_cat_${category.name.lowercase()}")
            )
          }
        }
      }

      // Sort chips
      item {
        LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
          items(QueueSort.entries) { sort ->
            FilterChip(
              selected = selectedSort == sort,
              onClick = { selectedSort = sort },
              label = { Text(sort.label) },
              modifier = Modifier.testTag("downloads_sort_${sort.name.lowercase()}")
            )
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
              "Try switching status/category filters or clearing your search query."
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
            onOpenDetails = { selectedDetailsTaskId = task.id },
            onMoveTop = { viewModel.moveTask(task.id, QueueReorderDirection.TOP) },
            onMoveUp = { viewModel.moveTask(task.id, QueueReorderDirection.UP) },
            onMoveDown = { viewModel.moveTask(task.id, QueueReorderDirection.DOWN) },
            onPause = { viewModel.setStatus(task, DownloadStatus.PAUSED) },
            onResume = { viewModel.setStatus(task, DownloadStatus.QUEUED) },
            onCancel = { viewModel.setStatus(task, DownloadStatus.CANCELLED) },
            onRetry = { viewModel.retry(task) },
            onExport = {
              viewModel.openCompletedTask(context, task) { result ->
                result.onFailure { onMessage(it.message ?: "Unable to open file") }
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
        viewModel.enqueueResolvedFileWithCheck(file, priority, chunks, speed) { result ->
          result.onSuccess { outcome ->
            when (outcome) {
              is EnqueueOutcome.Enqueued -> {
                showAddDialog = false
                viewModel.clearLinkPreview()
                onMessage("Queued '${file.fileName}' for download")
              }
              is EnqueueOutcome.SkippedDuplicate -> {
                showAddDialog = false
                viewModel.clearLinkPreview()
                onMessage("Skipped duplicate '${file.fileName}' (${outcome.match.matchType.label})")
              }
              is EnqueueOutcome.DuplicateFound -> {
                pendingDuplicate = PendingDuplicateRequest(file, priority, chunks, speed, outcome.match)
              }
            }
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

  pendingDuplicate?.let { req ->
    val match = req.match
    AlertDialog(
      onDismissRequest = { pendingDuplicate = null },
      title = { Text("Possible Duplicate Detected") },
      text = {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
          Text(
            text = "'${req.file.fileName}' matches an existing task: '${match.existingTask.fileName}'.",
            style = MaterialTheme.typography.bodyMedium
          )
          StatusPill(
            text = match.matchType.label.uppercase(),
            tone = if (match.matchType != DuplicateMatchType.SIZE_AND_MIME) PillTone.WARNING else PillTone.NEUTRAL
          )
          Text(
            text = match.detail,
            style = MaterialTheme.typography.bodySmall,
            color = ConduitThemeExtras.colors.mutedText
          )
        }
      },
      dismissButton = {
        TextButton(
          onClick = {
            pendingDuplicate = null
            showAddDialog = false
            viewModel.clearLinkPreview()
            onMessage("Skipped duplicate '${req.file.fileName}'")
          },
          modifier = Modifier.testTag("duplicate_skip_button")
        ) {
          Text("Skip")
        }
      },
      confirmButton = {
        Button(
          onClick = {
            val captured = req
            pendingDuplicate = null
            viewModel.enqueueResolvedFileWithCheck(
              file = captured.file,
              priority = captured.priority,
              chunkLimit = captured.chunks,
              speedLimitKbps = captured.speedLimitKbps,
              allowDuplicate = true
            ) { result ->
              result.onSuccess {
                showAddDialog = false
                viewModel.clearLinkPreview()
                onMessage("Queued '${captured.file.fileName}' anyway")
              }.onFailure { err ->
                onMessage(err.message ?: "Failed to queue download")
              }
            }
          },
          modifier = Modifier.testTag("duplicate_keep_button")
        ) {
          Text("Download Anyway")
        }
      }
    )
  }

  selectedDetailsTaskId?.let { taskId ->
    val task = tasks.firstOrNull { it.id == taskId }
    if (task == null) {
      selectedDetailsTaskId = null
    } else {
      val chunks by viewModel.chunksForTask(task.id).collectAsStateWithLifecycle(initialValue = emptyList())
      val account = accounts.firstOrNull { it.id == task.accountId }
      DownloadDetailsSheet(
        task = task,
        metrics = liveMetrics[task.id],
        chunks = chunks,
        account = account,
        maxChunkCeiling = settings.globalMaxChunkRequests.coerceAtLeast(1),
        onApplySpeedLimit = { limitKbps ->
          viewModel.updateTaskSpeedLimit(task.id, limitKbps)
          onMessage("Updated speed cap to ${Formatters.formatSpeedKbps(limitKbps)}")
        },
        onApplyChunkLimit = { chunkLimit ->
          viewModel.updateTaskChunkLimit(task.id, chunkLimit)
          onMessage("Updated per-task chunks to $chunkLimit")
        },
        onDismiss = { selectedDetailsTaskId = null }
      )
    }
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
  onOpenDetails: () -> Unit,
  onMoveTop: () -> Unit,
  onMoveUp: () -> Unit,
  onMoveDown: () -> Unit,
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
  val avgBytesPerSec = metrics?.averageBytesPerSecond ?: task.averageBytesPerSecond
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
  val canReorder = task.status == DownloadStatus.QUEUED || task.status == DownloadStatus.PAUSED

  TelemetryCard {
    Row(
      modifier = Modifier
        .fillMaxWidth()
        .clickable { onOpenDetails() }
        .testTag("task_card_${task.id}"),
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
        Spacer(modifier = Modifier.height(4.dp))
        Row(
          horizontalArrangement = Arrangement.spacedBy(6.dp),
          verticalAlignment = Alignment.CenterVertically
        ) {
          StatusPill(text = task.category.label.uppercase(), tone = PillTone.NEUTRAL)
          Text(
            text = "#${task.queueOrder}",
            style = MonoDataStyle,
            color = semantic.mutedText
          )
          if (metrics?.isAgeBoosted == true) {
            StatusPill(text = "BOOSTED", tone = PillTone.WARNING)
          }
          if (!task.hasTelegramSource) {
            StatusPill(text = "NOTE ONLY", tone = PillTone.NEUTRAL)
          }
        }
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
    val progressState = remember(task, metrics) {
      DownloadProgressCalculator.computeTaskProgress(task, metrics)
    }
    if (progressState.isIndeterminate || progressState.progressFraction == null) {
      LinearProgressIndicator(
        modifier = Modifier
          .fillMaxWidth()
          .height(5.dp)
          .clip(RoundedCornerShape(999.dp))
          .testTag("task_progress_${task.id}"),
        strokeCap = StrokeCap.Round
      )
    } else {
      LinearProgressIndicator(
        progress = { progressState.progressFraction },
        modifier = Modifier
          .fillMaxWidth()
          .height(5.dp)
          .clip(RoundedCornerShape(999.dp))
          .testTag("task_progress_${task.id}"),
        strokeCap = StrokeCap.Round
      )
    }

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
        text = if (progressState.isIndeterminate || progressState.totalBytes <= 0L) {
          "${Formatters.formatBytes(progressState.downloadedBytes)} downloaded"
        } else {
          "${Formatters.formatBytes(progressState.downloadedBytes)} / ${Formatters.formatBytes(progressState.totalBytes)} · ${progressState.percent}%"
        },
        style = MonoDataStyle,
        color = semantic.mutedText,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier.weight(1f, fill = false)
      )
      Spacer(modifier = Modifier.width(8.dp))
      Text(
        text = if (task.status == DownloadStatus.ACTIVE && (speedBytesPerSec > 0L || avgBytesPerSec > 0L)) {
          "${Formatters.formatBytesPerSecond(speedBytesPerSec)} (avg ${Formatters.formatBytesPerSecond(avgBytesPerSec)}) · ETA ${Formatters.formatEta(metrics?.etaSeconds)}"
        } else {
          "${task.chunkLimit} ch · ${Formatters.formatSpeedKbps(task.speedLimitKbps)}"
        },
        style = MaterialTheme.typography.labelSmall,
        color = if (task.status == DownloadStatus.ACTIVE) MaterialTheme.colorScheme.primary else semantic.mutedText,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis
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
              text = "MIME: ${task.mimeType} · Folder: ${task.category.folderName}",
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
      Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(2.dp)) {
        FilterChip(
          selected = task.priority == DownloadPriority.HIGH || task.priority == DownloadPriority.CRITICAL,
          onClick = onCyclePriority,
          label = { Text(task.priority.label) },
          modifier = Modifier.testTag("task_priority_${task.id}")
        )
        IconButton(
          onClick = onOpenDetails,
          modifier = Modifier.testTag("task_details_${task.id}")
        ) {
          Icon(Icons.Filled.Info, contentDescription = "Download details")
        }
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
      Row(verticalAlignment = Alignment.CenterVertically) {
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
              Icon(Icons.Filled.FileUpload, contentDescription = "Open downloaded file")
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

    if (canReorder) {
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.End,
        verticalAlignment = Alignment.CenterVertically
      ) {
        Text(
          text = "Order",
          style = MaterialTheme.typography.labelSmall,
          color = semantic.mutedText,
          modifier = Modifier.padding(end = 4.dp)
        )
        IconButton(
          onClick = onMoveTop,
          modifier = Modifier.testTag("task_move_top_${task.id}")
        ) {
          Icon(Icons.Filled.VerticalAlignTop, contentDescription = "Move to top of queue")
        }
        IconButton(
          onClick = onMoveUp,
          modifier = Modifier.testTag("task_move_up_${task.id}")
        ) {
          Icon(Icons.Filled.ArrowUpward, contentDescription = "Move up in queue")
        }
        IconButton(
          onClick = onMoveDown,
          modifier = Modifier.testTag("task_move_down_${task.id}")
        ) {
          Icon(Icons.Filled.ArrowDownward, contentDescription = "Move down in queue")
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
