package com.example.ui.screens.downloads

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.Cancel
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.PriorityHigh
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.VerticalAlignTop
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MenuDefaults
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
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.R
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
import com.example.domain.util.DownloadActionSafety
import com.example.domain.util.DownloadProgressCalculator
import com.example.domain.util.Formatters
import com.example.domain.util.QueueFilterHelper
import com.example.domain.util.summarizeChunks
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
  onActionMessage: (message: String, actionLabel: String, onAction: () -> Unit) -> Unit = { msg, _, _ ->
    onMessage(msg)
  },
  pendingOpenTaskId: Long? = null,
  pendingOpenTaskToken: String? = null,
  onPendingTaskConsumed: (String) -> Unit = {}
) {
  val context = LocalContext.current
  val resources = LocalResources.current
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
  var pendingCancel by remember { mutableStateOf<DownloadTaskModel?>(null) }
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
        onMessage(resources.getString(R.string.downloads_missing_task_msg))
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
        Icon(Icons.Filled.Add, contentDescription = stringResource(R.string.downloads_add_cd))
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
      if (isQueuePaused || activeCount > 0) {
        item {
          val bannerMessage = if (isQueuePaused) {
            stringResource(R.string.downloads_queue_paused_banner)
          } else {
            pluralStringResource(
              R.plurals.downloads_active_transfers_banner,
              activeCount,
              activeCount,
              Formatters.formatBytesPerSecond(aggregateSpeed)
            )
          }
          PhaseNoticeBanner(
            badge = stringResource(
              if (isQueuePaused) R.string.downloads_badge_paused else R.string.downloads_badge_transferring
            ),
            message = bannerMessage,
            tone = if (isQueuePaused) PillTone.WARNING else PillTone.PRIMARY
          )
        }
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
                  onMessage(resources.getString(R.string.downloads_queue_resumed_msg))
                },
                modifier = Modifier.testTag("downloads_resume_queue_button")
              ) {
                Icon(Icons.Filled.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(4.dp))
                Text(stringResource(R.string.downloads_queue_resume))
              }
            } else {
              TextButton(
                onClick = {
                  viewModel.pauseQueue()
                  onMessage(resources.getString(R.string.downloads_queue_paused_msg))
                },
                modifier = Modifier.testTag("downloads_pause_queue_button")
              ) {
                Icon(Icons.Filled.Pause, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(4.dp))
                Text(stringResource(R.string.downloads_queue_pause))
              }
            }
          }
          if (failedCount > 0) {
            item {
              TextButton(
                onClick = {
                  viewModel.retryAllFailed()
                  onMessage(
                    resources.getQuantityString(
                      R.plurals.downloads_retry_queued_msg,
                      failedCount,
                      failedCount
                    )
                  )
                },
                modifier = Modifier.testTag("downloads_retry_failed_button")
              ) {
                Icon(Icons.Filled.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(4.dp))
                Text(stringResource(R.string.downloads_retry_failed, failedCount))
              }
            }
          }
          if (doneCount > 0) {
            item {
              TextButton(
                onClick = {
                  viewModel.clearFinishedWithUndo { snapshot ->
                    if (!snapshot.isEmpty) {
                      onActionMessage(
                        resources.getQuantityString(
                          R.plurals.downloads_cleared_msg,
                          snapshot.count,
                          snapshot.count
                        ),
                        resources.getString(R.string.downloads_undo)
                      ) {
                        viewModel.restoreClearedFinished(snapshot)
                        onMessage(
                          resources.getQuantityString(
                            R.plurals.downloads_restored_msg,
                            snapshot.count,
                            snapshot.count
                          )
                        )
                      }
                    }
                  }
                },
                modifier = Modifier.testTag("downloads_clear_done_button")
              ) {
                Icon(Icons.Filled.Delete, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(4.dp))
                Text(stringResource(R.string.downloads_clear_done_count, doneCount))
              }
            }
          }
          val hasActiveFilters = selectedFilter != QueueFilter.ALL || selectedCategory != null || searchQuery.isNotBlank()
          if (hasActiveFilters) {
            item {
              TextButton(
                onClick = {
                  selectedFilter = QueueFilter.ALL
                  selectedCategory = null
                  searchQuery = ""
                },
                modifier = Modifier.testTag("downloads_clear_filters_inline_button")
              ) {
                Icon(Icons.Filled.Close, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(4.dp))
                Text(stringResource(R.string.action_clear_filters))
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
          placeholder = { Text(stringResource(R.string.downloads_search_hint)) },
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
              label = { Text(stringResource(R.string.downloads_all_types)) }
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
          val activeFilterSummary = QueueFilterHelper.describeActiveFilters(
            statusLabel = selectedFilter.takeIf { it != QueueFilter.ALL }?.label,
            categoryLabel = selectedCategory?.label,
            searchQuery = searchQuery
          )
          val resetFilters = {
            selectedFilter = QueueFilter.ALL
            selectedCategory = null
            searchQuery = ""
          }
          EmptyStatePanel(
            icon = Icons.Filled.Download,
            title = if (tasks.isEmpty()) {
              stringResource(R.string.downloads_empty_title)
            } else {
              stringResource(R.string.downloads_empty_filtered_title)
            },
            description = if (tasks.isEmpty()) {
              stringResource(R.string.downloads_empty_desc)
            } else {
              activeFilterSummary ?: stringResource(R.string.downloads_empty_filtered_fallback)
            },
            actionLabel = if (tasks.isEmpty()) {
              stringResource(R.string.downloads_empty_add)
            } else {
              stringResource(R.string.action_clear_filters)
            },
            actionTestTag = if (tasks.isEmpty()) "downloads_empty_add_button" else "downloads_clear_filters_button",
            onAction = if (tasks.isEmpty()) ({ showAddDialog = true }) else resetFilters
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
            onCancel = {
              if (DownloadActionSafety.shouldConfirmCancel(task)) {
                pendingCancel = task
              } else {
                viewModel.setStatus(task, DownloadStatus.CANCELLED)
                onMessage(resources.getString(R.string.downloads_cancelled_msg, task.fileName))
              }
            },
            onRetry = { viewModel.retry(task) },
            onExport = {
              viewModel.openCompletedTask(context, task) { result ->
                result.onFailure { onMessage(it.message ?: resources.getString(R.string.downloads_open_fail_msg)) }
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
                onMessage(resources.getString(R.string.downloads_queued_msg, file.fileName))
              }
              is EnqueueOutcome.SkippedDuplicate -> {
                showAddDialog = false
                viewModel.clearLinkPreview()
                onMessage(
                  resources.getString(
                    R.string.downloads_skipped_dup_detail,
                    file.fileName,
                    outcome.match.matchType.label
                  )
                )
              }
              is EnqueueOutcome.DuplicateFound -> {
                pendingDuplicate = PendingDuplicateRequest(file, priority, chunks, speed, outcome.match)
              }
            }
          }.onFailure { err ->
            onMessage(err.message ?: resources.getString(R.string.downloads_queue_fail_msg))
          }
        }
      },
      onQueueManualNote = { name, ref, sizeMb, priority, chunks, speed ->
        viewModel.addQueuedTask(name, ref, sizeMb, priority, chunks, speed) { result ->
          result.onSuccess {
            showAddDialog = false
            onMessage(resources.getString(R.string.downloads_manual_saved_msg))
          }.onFailure { err ->
            onMessage(err.message ?: resources.getString(R.string.downloads_manual_fail_msg))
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
      title = { Text(stringResource(R.string.downloads_duplicate_title)) },
      text = {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
          Text(
            text = stringResource(R.string.downloads_duplicate_message, req.file.fileName, match.existingTask.fileName),
            style = MaterialTheme.typography.bodyMedium
          )
          StatusPill(
            text = match.matchType.label,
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
            onMessage(resources.getString(R.string.downloads_skipped_dup_msg, req.file.fileName))
          },
          modifier = Modifier.testTag("duplicate_skip_button")
        ) {
          Text(stringResource(R.string.downloads_duplicate_skip))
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
                onMessage(resources.getString(R.string.downloads_queued_anyway_msg, captured.file.fileName))
              }.onFailure { err ->
                onMessage(err.message ?: resources.getString(R.string.downloads_queue_fail_msg))
              }
            }
          },
          modifier = Modifier.testTag("duplicate_keep_button")
        ) {
          Text(stringResource(R.string.downloads_duplicate_anyway))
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
          onMessage(resources.getString(R.string.downloads_speed_updated_msg, Formatters.formatSpeedKbps(limitKbps)))
        },
        onApplyChunkLimit = { chunkLimit ->
          viewModel.updateTaskChunkLimit(task.id, chunkLimit)
          onMessage(resources.getString(R.string.downloads_chunks_updated_msg, chunkLimit))
        },
        onDismiss = { selectedDetailsTaskId = null }
      )
    }
  }

  pendingCancel?.let { task ->
    ConfirmActionDialog(
      title = stringResource(R.string.downloads_cancel_dialog_title),
      message = DownloadActionSafety.cancelConfirmationMessage(task),
      confirmLabel = stringResource(R.string.downloads_cancel_dialog_confirm),
      confirmTestTag = "confirm_cancel_task_button",
      dismissTestTag = "dismiss_cancel_task_button",
      onConfirm = {
        viewModel.setStatus(task, DownloadStatus.CANCELLED)
        pendingCancel = null
        onMessage(resources.getString(R.string.downloads_cancelled_msg, task.fileName))
      },
      onDismiss = { pendingCancel = null }
    )
  }

  pendingDelete?.let { task ->
    ConfirmActionDialog(
      title = stringResource(R.string.downloads_delete_dialog_title),
      message = stringResource(R.string.downloads_delete_dialog_message, task.fileName),
      confirmLabel = stringResource(R.string.downloads_delete_dialog_confirm),
      confirmTestTag = "confirm_delete_task_button",
      dismissTestTag = "dismiss_delete_task_button",
      onConfirm = {
        viewModel.delete(task)
        pendingDelete = null
        onMessage(resources.getString(R.string.downloads_removed_msg))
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
  var menuExpanded by remember(task.id) { mutableStateOf(false) }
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
  val chunkSummary = remember(chunkStates) { summarizeChunks(chunkStates) }
  val chunksDone = remember(metrics, chunks) {
    metrics?.chunksCompleted ?: chunks.count { it.isComplete }
  }
  val chunksTotal = remember(metrics, chunks) {
    metrics?.chunksTotal ?: chunks.size
  }
  val canReorder = task.status == DownloadStatus.QUEUED || task.status == DownloadStatus.PAUSED
  val canCancel = task.status != DownloadStatus.CANCELLED && task.status != DownloadStatus.COMPLETED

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
          style = MaterialTheme.typography.titleMedium,
          color = MaterialTheme.colorScheme.onSurface,
          maxLines = 2,
          overflow = TextOverflow.Ellipsis
        )
        Spacer(modifier = Modifier.height(4.dp))
        Row(
          horizontalArrangement = Arrangement.spacedBy(8.dp),
          verticalAlignment = Alignment.CenterVertically
        ) {
          Text(
            text = "#${task.queueOrder} · ${task.category.label}",
            style = MaterialTheme.typography.labelMedium,
            color = semantic.mutedText
          )
          if (metrics?.isAgeBoosted == true) {
            StatusPill(text = stringResource(R.string.downloads_badge_boosted), tone = PillTone.WARNING)
          }
          if (!task.hasTelegramSource) {
            StatusPill(text = stringResource(R.string.downloads_badge_note_only), tone = PillTone.NEUTRAL)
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
      StatusPill(text = task.status.label, tone = tone)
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
        summaryDescription = chunkSummary.accessibilityDescription,
        summaryState = chunkSummary.compactBreakdown,
        modifier = Modifier
          .fillMaxWidth()
          .height(8.dp)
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
          stringResource(R.string.downloads_bytes_downloaded, Formatters.formatBytes(progressState.downloadedBytes))
        } else {
          stringResource(
            R.string.downloads_bytes_progress,
            Formatters.formatBytes(progressState.downloadedBytes),
            Formatters.formatBytes(progressState.totalBytes),
            progressState.percent ?: 0
          )
        },
        style = MonoDataStyle,
        color = MaterialTheme.colorScheme.onSurface,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier.weight(1f, fill = false)
      )
      Spacer(modifier = Modifier.width(8.dp))
      Text(
        text = if (task.status == DownloadStatus.ACTIVE && (speedBytesPerSec > 0L || avgBytesPerSec > 0L)) {
          val liveSpeed = Formatters.formatBytesPerSecond(speedBytesPerSec)
          stringResource(R.string.home_eta_format, liveSpeed, Formatters.formatEta(metrics?.etaSeconds))
        } else {
          stringResource(R.string.downloads_chunks_badge, task.chunkLimit)
        },
        style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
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
            val workersSuffix = if (metrics != null && metrics.activeChunkWorkers > 0) {
              pluralStringResource(
                R.plurals.downloads_active_workers_suffix,
                metrics.activeChunkWorkers,
                metrics.activeChunkWorkers,
                metrics.effectiveConcurrency
              )
            } else {
              ""
            }
            Text(
              text = stringResource(R.string.downloads_chunk_progress_summary, chunksDone, chunksTotal) + workersSuffix,
              style = MonoDataStyle,
              color = MaterialTheme.colorScheme.onSurface
            )
            Text(
              text = stringResource(R.string.downloads_chunk_legend, chunkSummary.compactBreakdown),
              style = MaterialTheme.typography.bodySmall,
              color = semantic.mutedText
            )
          }
          if (avgBytesPerSec > 0L) {
            Text(
              text = stringResource(R.string.downloads_avg_speed_line, Formatters.formatBytesPerSecond(avgBytesPerSec)),
              style = MaterialTheme.typography.bodySmall,
              color = semantic.mutedText
            )
          }
          if (task.retryCount > 0) {
            Text(
              text = stringResource(R.string.downloads_retries_line, task.retryCount, task.maxRetries),
              style = MaterialTheme.typography.bodySmall,
              color = semantic.mutedText
            )
          }
          if (!task.sha256Checksum.isNullOrBlank()) {
            Text(
              text = stringResource(
                R.string.downloads_local_sha_line,
                task.sha256Checksum.take(16),
                task.sha256Checksum.takeLast(8)
              ),
              style = MonoDataStyle,
              color = semantic.success
            )
            Text(
              text = task.integrityNote ?: stringResource(R.string.downloads_integrity_note_default),
              style = MaterialTheme.typography.bodySmall,
              color = semantic.mutedText
            )
          } else {
            Text(
              text = stringResource(R.string.downloads_mime_storage_line, task.mimeType),
              style = MaterialTheme.typography.bodySmall,
              color = semantic.mutedText
            )
          }
        }
      }
    }

    Spacer(modifier = Modifier.height(8.dp))
    Row(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.SpaceBetween,
      verticalAlignment = Alignment.CenterVertically
    ) {
      Text(
        text = stringResource(R.string.downloads_priority_format, task.priority.label),
        style = MaterialTheme.typography.labelMedium,
        color = if (task.priority == DownloadPriority.HIGH || task.priority == DownloadPriority.CRITICAL) {
          MaterialTheme.colorScheme.primary
        } else {
          semantic.mutedText
        },
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier.weight(1f, fill = false)
      )

      Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp)
      ) {
        when (task.status) {
          DownloadStatus.QUEUED, DownloadStatus.PREPARING, DownloadStatus.ACTIVE -> {
            FilledTonalButton(
              onClick = onPause,
              modifier = Modifier
                .heightIn(min = 48.dp)
                .testTag("task_pause_${task.id}")
            ) {
              Icon(Icons.Filled.Pause, contentDescription = null, modifier = Modifier.size(18.dp))
              Spacer(Modifier.width(6.dp))
              Text(stringResource(R.string.action_pause))
            }
          }
          DownloadStatus.PAUSED -> {
            FilledTonalButton(
              onClick = onResume,
              modifier = Modifier
                .heightIn(min = 48.dp)
                .testTag("task_resume_${task.id}")
            ) {
              Icon(Icons.Filled.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
              Spacer(Modifier.width(6.dp))
              Text(stringResource(R.string.action_resume))
            }
          }
          DownloadStatus.FAILED, DownloadStatus.CANCELLED -> {
            FilledTonalButton(
              onClick = onRetry,
              modifier = Modifier
                .heightIn(min = 48.dp)
                .testTag("task_retry_${task.id}")
            ) {
              Icon(Icons.Filled.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
              Spacer(Modifier.width(6.dp))
              Text(stringResource(R.string.action_retry))
            }
          }
          DownloadStatus.COMPLETED -> {
            FilledTonalButton(
              onClick = onExport,
              modifier = Modifier
                .heightIn(min = 48.dp)
                .testTag("task_export_${task.id}")
            ) {
              Icon(Icons.AutoMirrored.Filled.OpenInNew, contentDescription = null, modifier = Modifier.size(18.dp))
              Spacer(Modifier.width(6.dp))
              Text(stringResource(R.string.action_open))
            }
          }
          DownloadStatus.VERIFYING -> {
            val verifyingCd = stringResource(R.string.downloads_verifying_cd)
            Row(
              modifier = Modifier
                .heightIn(min = 48.dp)
                .padding(horizontal = 12.dp)
                .semantics(mergeDescendants = true) {
                  contentDescription = verifyingCd
                }
                .testTag("task_verifying_${task.id}"),
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
              CircularProgressIndicator(
                modifier = Modifier.size(16.dp),
                strokeWidth = 2.dp
              )
              Text(
                text = stringResource(R.string.downloads_verifying_label),
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.primary
              )
            }
          }
        }

        Box {
          IconButton(
            onClick = { menuExpanded = true },
            modifier = Modifier.testTag("task_menu_${task.id}")
          ) {
            Icon(
              imageVector = Icons.Filled.MoreVert,
              contentDescription = stringResource(R.string.downloads_more_actions_cd, task.fileName)
            )
          }
          DropdownMenu(
            expanded = menuExpanded,
            onDismissRequest = { menuExpanded = false }
          ) {
            DropdownMenuItem(
              text = { Text(stringResource(R.string.downloads_view_details)) },
              leadingIcon = { Icon(Icons.Filled.Info, contentDescription = null) },
              modifier = Modifier.testTag("task_details_${task.id}"),
              onClick = {
                menuExpanded = false
                onOpenDetails()
              }
            )
            DropdownMenuItem(
              text = {
                Text(
                  stringResource(
                    if (expanded) R.string.downloads_hide_chunks else R.string.downloads_show_chunks
                  )
                )
              },
              leadingIcon = {
                Icon(
                  imageVector = if (expanded) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore,
                  contentDescription = null
                )
              },
              modifier = Modifier.testTag("task_expand_${task.id}"),
              onClick = {
                menuExpanded = false
                expanded = !expanded
              }
            )
            DropdownMenuItem(
              text = { Text(stringResource(R.string.downloads_cycle_priority, task.priority.label)) },
              leadingIcon = { Icon(Icons.Filled.PriorityHigh, contentDescription = null) },
              modifier = Modifier.testTag("task_priority_${task.id}"),
              onClick = {
                menuExpanded = false
                onCyclePriority()
              }
            )

            if (canReorder) {
              HorizontalDivider()
              DropdownMenuItem(
                text = { Text(stringResource(R.string.downloads_move_top)) },
                leadingIcon = { Icon(Icons.Filled.VerticalAlignTop, contentDescription = null) },
                modifier = Modifier.testTag("task_move_top_${task.id}"),
                onClick = {
                  menuExpanded = false
                  onMoveTop()
                }
              )
              DropdownMenuItem(
                text = { Text(stringResource(R.string.downloads_move_up)) },
                leadingIcon = { Icon(Icons.Filled.ArrowUpward, contentDescription = null) },
                modifier = Modifier.testTag("task_move_up_${task.id}"),
                onClick = {
                  menuExpanded = false
                  onMoveUp()
                }
              )
              DropdownMenuItem(
                text = { Text(stringResource(R.string.downloads_move_down)) },
                leadingIcon = { Icon(Icons.Filled.ArrowDownward, contentDescription = null) },
                modifier = Modifier.testTag("task_move_down_${task.id}"),
                onClick = {
                  menuExpanded = false
                  onMoveDown()
                }
              )
            }

            HorizontalDivider()
            if (canCancel) {
              DropdownMenuItem(
                text = { Text(stringResource(R.string.downloads_cancel_action)) },
                leadingIcon = { Icon(Icons.Filled.Cancel, contentDescription = null) },
                colors = MenuDefaults.itemColors(
                  textColor = semantic.warning,
                  leadingIconColor = semantic.warning
                ),
                modifier = Modifier.testTag("task_cancel_${task.id}"),
                onClick = {
                  menuExpanded = false
                  onCancel()
                }
              )
            }
            DropdownMenuItem(
              text = { Text(stringResource(R.string.downloads_delete_action)) },
              leadingIcon = { Icon(Icons.Filled.Delete, contentDescription = null) },
              colors = MenuDefaults.itemColors(
                textColor = semantic.danger,
                leadingIconColor = semantic.danger
              ),
              modifier = Modifier.testTag("task_delete_${task.id}"),
              onClick = {
                menuExpanded = false
                onDelete()
              }
            )
          }
        }
      }
    }
  }
}

@Composable
private fun ChunkProgressStrip(
  chunkStates: List<ChunkState>,
  summaryDescription: String,
  summaryState: String,
  modifier: Modifier = Modifier
) {
  val semantic = ConduitThemeExtras.colors
  val completedColor = semantic.success
  val activeColor = MaterialTheme.colorScheme.primary
  val failedColor = semantic.danger
  val pendingColor = MaterialTheme.colorScheme.outline
  val cutoutColor = MaterialTheme.colorScheme.surfaceVariant

  Canvas(
    modifier = modifier.semantics {
      contentDescription = summaryDescription
      stateDescription = summaryState
    }
  ) {
    if (chunkStates.isEmpty()) return@Canvas
    val maxSlots = chunkStates.size.coerceAtMost(96)
    val gap = if (maxSlots > 48) 1.5f else 2.5f
    val slotWidth = ((size.width - gap * (maxSlots - 1)) / maxSlots).coerceAtLeast(1.5f)
    for (slot in 0 until maxSlots) {
      val startIdx = (slot * chunkStates.size) / maxSlots
      val endIdx = (((slot + 1) * chunkStates.size) / maxSlots).coerceAtLeast(startIdx + 1)
      val slice = chunkStates.subList(startIdx, endIdx.coerceAtMost(chunkStates.size))
      val x = slot * (slotWidth + gap)
      when {
        // Failed: full-height danger bar with a center horizontal notch cutout for non-color distinction
        slice.any { it == ChunkState.FAILED } -> {
          drawRect(
            color = failedColor,
            topLeft = Offset(x, 0f),
            size = Size(slotWidth, size.height)
          )
          val notchHeight = (size.height * 0.24f).coerceAtLeast(2f)
          drawRect(
            color = cutoutColor,
            topLeft = Offset(x, (size.height - notchHeight) / 2f),
            size = Size(slotWidth, notchHeight)
          )
        }
        // Active: mid-height bar plus crisp top cap indicator
        slice.any { it == ChunkState.ACTIVE } -> {
          val barHeight = size.height * 0.72f
          drawRect(
            color = activeColor,
            topLeft = Offset(x, size.height - barHeight),
            size = Size(slotWidth, barHeight)
          )
          val capHeight = (size.height * 0.16f).coerceAtLeast(1.5f)
          drawRect(
            color = activeColor,
            topLeft = Offset(x, 0f),
            size = Size(slotWidth, capHeight)
          )
        }
        // Completed: solid full-height bar
        slice.all { it == ChunkState.COMPLETED } -> {
          drawRect(
            color = completedColor,
            topLeft = Offset(x, 0f),
            size = Size(slotWidth, size.height)
          )
        }
        // Pending: low bottom-aligned tick in high-contrast outline color
        else -> {
          val tickHeight = (size.height * 0.34f).coerceAtLeast(2f)
          drawRect(
            color = pendingColor,
            topLeft = Offset(x, size.height - tickHeight),
            size = Size(slotWidth, tickHeight)
          )
        }
      }
    }
  }
}
