package com.example.engine.download

import com.example.domain.engine.DownloadEngine
import com.example.domain.engine.DownloadFailoverGate
import com.example.domain.model.AppSettings
import com.example.domain.model.ChunkState
import com.example.domain.model.DailyStatModel
import com.example.domain.model.DownloadChunkModel
import com.example.domain.model.DownloadHistoryModel
import com.example.domain.model.DownloadHoldReason
import com.example.domain.model.DownloadPriority
import com.example.domain.model.DownloadStatus
import com.example.domain.model.DownloadTaskModel
import com.example.domain.model.EngineReadiness
import com.example.domain.model.IntegrityVerificationResult
import com.example.domain.model.LogTag
import com.example.domain.model.QueueReorderDirection
import com.example.domain.model.ResolvedTelegramFile
import com.example.domain.model.TransferMetrics
import com.example.domain.repository.DownloadHistoryRepositoryContract
import com.example.domain.repository.DownloadRepositoryContract
import com.example.domain.repository.SettingsRepositoryContract
import com.example.domain.repository.StatsRepositoryContract
import com.example.domain.util.ChunkPlanner
import com.example.domain.util.DownloadCategoryResolver
import com.example.domain.util.FairQueueScheduler
import com.example.domain.util.PathConfinement
import com.example.engine.TdFileSnapshot
import com.example.engine.TdlibFileDownloadCoordinator
import com.example.monitoring.ConduitLogger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

/**
 * Single-copy Telegram download orchestrator powered directly by TDLib's hidden
 * `Download/ConduitDM/.tdlib/<account>/` storage and flat `Download/ConduitDM/` finalization.
 *
 * Drives sequential bounded `DownloadFile(offset, limit)` chunks per fileId (zero overlapping
 * RPCs per file, full concurrency across distinct files), strictly distinguishes `downloadedSize`
 * from `downloadOffset + downloadedPrefixSize`, and finalizes via same-volume rename with zero
 * `.part` files and zero `ReadFilePart` copy loop.
 */
class ConduitDownloadEngine(
  private val downloadRootProvider: () -> File,
  private val availableBytesProvider: () -> Long,
  private val gateway: TelegramFileGateway,
  private val downloadRepository: DownloadRepositoryContract,
  private val historyRepository: DownloadHistoryRepositoryContract,
  private val statsRepository: StatsRepositoryContract,
  private val settingsRepository: SettingsRepositoryContract,
  private val logger: ConduitLogger? = null,
  private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
  private val storageSafetyHeadroomBytes: Long = 16L * 1024L * 1024L,
  private val nowMillisProvider: () -> Long = { System.currentTimeMillis() },
  private val storageReadyProvider: () -> Boolean = { true },
  private val onStorageAccessDenied: (() -> Unit)? = null,
  private val onFileFinalized: ((File, String?) -> Unit)? = null,
  private val onActiveStateChanged: ((Boolean) -> Unit)? = null,
  private val failoverGate: DownloadFailoverGate? = null,
  private val onDailyBytesRecorded: (suspend () -> Unit)? = null,
  private val onDownloadStarted: ((taskId: Long, fileName: String) -> Unit)? = null,
  private val onDownloadCompleted: ((taskId: Long, fileName: String, totalBytes: Long) -> Unit)? = null,
  private val onDownloadFailed: ((taskId: Long, fileName: String, reason: String) -> Unit)? = null,
  private val onQueueCompleted: ((completedCount: Int) -> Unit)? = null
) : DownloadEngine {

  companion object {
    const val FAILOVER_HOLD_PREFIX = "Held for proxy failover: "
    const val STORAGE_PERMISSION_PREFIX = "Held for storage permission: "
  }

  private val engineScope = CoroutineScope(SupervisorJob() + ioDispatcher)
  private val schedulerMutex = Mutex()
  private val policyHoldMutex = Mutex()
  private val reconcileMutex = Mutex()
  private val globalRequestMutex = Mutex()
  private val globalActiveRequests = AtomicInteger(0)
  private val globalMaxRequests = AtomicInteger(8)
  private val activeJobs = ConcurrentHashMap<Long, Job>()
  private val fileFinalizeMutexes = ConcurrentHashMap<String, Mutex>()
  private val finalizedFileByKey = ConcurrentHashMap<String, File>()
  private val activePolicyHolds = ConcurrentHashMap.newKeySet<DownloadHoldReason>()
  private val maxChunkRetries = 3
  private val completedThisSession = AtomicInteger(0)
  @Volatile private var hadActiveSinceIdle = false
  @Volatile private var isShutDown = false

  private val _readiness = MutableStateFlow(
    EngineReadiness(
      name = "Download Orchestrator (Single-Copy TDLib)",
      phaseLabel = "Operational",
      isOperational = true,
      summary = "Sequential bounded TDLib chunk engine writing directly inside Download/ConduitDM/.tdlib and finalizing by same-volume rename into flat Download/ConduitDM/.",
      licenseNote = "Internal Conduit DM engine (TDLib Boost 1.0)"
    )
  )
  override val readiness: StateFlow<EngineReadiness> = _readiness.asStateFlow()

  private val _liveMetrics = MutableStateFlow<Map<Long, TransferMetrics>>(emptyMap())
  override val liveMetrics: StateFlow<Map<Long, TransferMetrics>> = _liveMetrics.asStateFlow()

  private val _hasActiveDownloads = MutableStateFlow(false)
  override val hasActiveDownloads: StateFlow<Boolean> = _hasActiveDownloads.asStateFlow()

  private val _isQueuePaused = MutableStateFlow(false)
  override val isQueuePaused: StateFlow<Boolean> = _isQueuePaused.asStateFlow()

  override suspend fun enqueueResolvedFile(
    file: ResolvedTelegramFile,
    priority: DownloadPriority,
    chunkLimit: Int,
    speedLimitKbps: Int
  ): Result<Long> = withContext(ioDispatcher) {
    if (!storageReadyProvider()) {
      onStorageAccessDenied?.invoke()
      return@withContext Result.failure(
        IllegalStateException("Storage permission is required to download directly into Download/ConduitDM.")
      )
    }
    runCatching {
      val settings = currentSettings()
      val root = downloadRootProvider().apply { mkdirs() }
      val category = DownloadCategoryResolver.resolve(file.mimeType, file.fileName)
      val safeFinalName = ChunkPlanner.sanitizeFileName(file.fileName)
      val uniqueTarget = ChunkPlanner.resolveUniqueFile(root, safeFinalName)
      val finalRelativePath = uniqueTarget.name
      val now = nowMillisProvider()

      val blockingHolds = (settings.activePolicyHoldReasons + activePolicyHolds) - DownloadHoldReason.PROXY_FAILOVER
      val initialStatus = if (blockingHolds.isNotEmpty()) DownloadStatus.PAUSED else DownloadStatus.QUEUED
      val initialReason = if (blockingHolds.isNotEmpty()) formatHoldSummary(blockingHolds) else null

      val taskId = downloadRepository.saveTask(
        DownloadTaskModel(
          accountId = file.accountId,
          fileName = uniqueTarget.name,
          mimeType = file.mimeType,
          sourceReference = file.sourceReference,
          totalBytes = file.totalBytes,
          downloadedBytes = 0L,
          status = initialStatus,
          priority = priority,
          chunkLimit = chunkLimit.coerceIn(1, settings.defaultChunkCeiling.coerceAtLeast(1)),
          speedLimitKbps = 0, // Transparently disabled in single-copy TDLib mode
          maxRetries = settings.retryMaxAttempts,
          destinationRelativePath = finalRelativePath,
          failureReason = initialReason,
          policyHoldReasons = blockingHolds,
          chatId = file.chatId,
          messageId = file.messageId,
          telegramFileId = file.telegramFileId,
          remoteFileId = file.remoteFileId,
          uniqueFileId = file.uniqueFileId,
          tempRelativePath = null,
          category = category,
          queuedAtMillis = now,
          createdAtMillis = now,
          updatedAtMillis = now
        )
      )

      if (file.totalBytes > 0L) {
        val chunks = ChunkPlanner.planChunks(taskId, file.totalBytes)
        downloadRepository.replaceChunksForTask(taskId, chunks)
      }

      logger?.info(
        LogTag.DOWNLOAD,
        "Enqueued '${uniqueTarget.name}' (${file.totalBytes} B, single-copy TDLib, priority=${priority.label})."
      )
      dispatchPendingTasks()
      taskId
    }
  }

  override suspend fun enqueueTask(taskId: Long): Result<Unit> = withContext(ioDispatcher) {
    val task = downloadRepository.getById(taskId)
      ?: return@withContext Result.failure(IllegalArgumentException("Download task #$taskId not found."))
    if (!task.hasTelegramSource) {
      return@withContext Result.success(Unit)
    }
    if (!storageReadyProvider()) {
      onStorageAccessDenied?.invoke()
      holdSingleTaskForStorage(task)
      return@withContext Result.failure(
        IllegalStateException("Storage permission is required to start downloads.")
      )
    }
    if (task.status != DownloadStatus.QUEUED || task.policyHoldReasons.isNotEmpty() || task.failureReason != null) {
      downloadRepository.updateStatusAndHolds(taskId, DownloadStatus.QUEUED, null, emptySet())
    }
    dispatchPendingTasks()
    Result.success(Unit)
  }

  override suspend fun pauseTask(taskId: Long): Result<Unit> = withContext(ioDispatcher) {
    val job = activeJobs.remove(taskId)
    job?.cancel()
    withTimeoutOrNull(2_000L) { job?.join() }
    val task = downloadRepository.getById(taskId)
    if (task != null && task.status != DownloadStatus.COMPLETED && task.status != DownloadStatus.FAILED && task.status != DownloadStatus.CANCELLED) {
      downloadRepository.updateStatusAndHolds(taskId, DownloadStatus.PAUSED, null, emptySet())
    }
    if (task?.accountId != null && task.telegramFileId != null && task.telegramFileId != 0) {
      runCatching {
        gateway.releaseFileDownloadLease(
          accountId = task.accountId,
          fileId = task.telegramFileId,
          ownerId = taskOwnerId(taskId),
          deleteCachedIfIdle = false
        )
      }
    }
    clearMetricsSpeed(taskId)
    refreshActiveFlag()
    logger?.info(LogTag.DOWNLOAD, "Paused task #$taskId (TDLib cache & completed chunks preserved).")
    dispatchPendingTasks()
    Result.success(Unit)
  }

  override suspend fun resumeTask(taskId: Long): Result<Unit> = withContext(ioDispatcher) {
    val task = downloadRepository.getById(taskId)
      ?: return@withContext Result.failure(IllegalArgumentException("Task #$taskId not found."))
    if (!task.hasTelegramSource) {
      downloadRepository.updateStatusAndHolds(taskId, DownloadStatus.QUEUED, null, emptySet())
      return@withContext Result.success(Unit)
    }
    if (!storageReadyProvider()) {
      onStorageAccessDenied?.invoke()
      holdSingleTaskForStorage(task)
      return@withContext Result.failure(
        IllegalStateException("Storage permission is required to resume downloads.")
      )
    }
    downloadRepository.updateStatusAndHolds(taskId, DownloadStatus.QUEUED, null, emptySet())
    dispatchPendingTasks()
    Result.success(Unit)
  }

  override suspend fun cancelTask(taskId: Long): Result<Unit> = withContext(ioDispatcher) {
    val job = activeJobs.remove(taskId)
    job?.cancel()
    withTimeoutOrNull(2_000L) { job?.join() }
    downloadRepository.updateStatusAndHolds(taskId, DownloadStatus.CANCELLED, null, emptySet())
    val task = downloadRepository.getById(taskId)
    if (task != null) {
      if (task.accountId != null && task.telegramFileId != null && task.telegramFileId != 0) {
        runCatching {
          gateway.releaseFileDownloadLease(
            accountId = task.accountId,
            fileId = task.telegramFileId,
            ownerId = taskOwnerId(taskId),
            deleteCachedIfIdle = true
          )
        }
      }
      // Clean up legacy .part file only if referenced by a pre-migration task
      task.tempRelativePath?.takeIf { it.endsWith(".part", ignoreCase = true) }?.let { tempRel ->
        PathConfinement.resolveSafeChild(downloadRootProvider(), tempRel).getOrNull()?.let { f ->
          if (f.exists()) f.delete()
        }
      }
    }
    _liveMetrics.update { it - taskId }
    refreshActiveFlag()
    logger?.info(LogTag.DOWNLOAD, "Cancelled task #$taskId and released TDLib file lease.")
    dispatchPendingTasks()
    Result.success(Unit)
  }

  override suspend fun startQueue() {
    resumeQueue()
  }

  override suspend fun pauseQueue() {
    withContext(ioDispatcher) {
      _isQueuePaused.value = true
      val settings = currentSettings()
      if (!settings.queuePaused) {
        settingsRepository.update(settings.copy(queuePaused = true))
      }
      pauseAll()
      logger?.info(LogTag.DOWNLOAD, "Queue paused globally.")
    }
  }

  override suspend fun resumeQueue() {
    withContext(ioDispatcher) {
      if (!storageReadyProvider()) {
        onStorageAccessDenied?.invoke()
        onStorageAccessRevoked()
        return@withContext
      }
      _isQueuePaused.value = false
      val settings = currentSettings()
      if (settings.queuePaused) {
        settingsRepository.update(settings.copy(queuePaused = false))
      }
      resumeAll()
      logger?.info(LogTag.DOWNLOAD, "Queue resumed.")
    }
  }

  override suspend fun resumeScheduledQueue() {
    withContext(ioDispatcher) {
      if (!storageReadyProvider()) {
        onStorageAccessDenied?.invoke()
        onStorageAccessRevoked()
        return@withContext
      }
      _isQueuePaused.value = false
      val settings = currentSettings()
      if (settings.queuePaused) {
        settingsRepository.update(settings.copy(queuePaused = false))
      }
      dispatchPendingTasks()
      logger?.info(LogTag.DOWNLOAD, "Scheduled queue dispatch triggered (manual user pauses preserved).")
    }
  }

  override suspend fun pauseAll() = withContext(ioDispatcher) {
    val pending = downloadRepository.getPendingOrActiveTasks()
    pending.forEach { task ->
      if (task.hasTelegramSource) {
        val job = activeJobs.remove(task.id)
        job?.cancel()
        withTimeoutOrNull(2_000L) { job?.join() }
        val latest = downloadRepository.getById(task.id)
        if (latest != null && latest.status != DownloadStatus.COMPLETED && latest.status != DownloadStatus.FAILED && latest.status != DownloadStatus.CANCELLED) {
          downloadRepository.updateStatusAndHolds(task.id, DownloadStatus.PAUSED, "Paused by user", emptySet())
        }
        if (task.accountId != null && task.telegramFileId != null && task.telegramFileId != 0) {
          runCatching {
            gateway.releaseFileDownloadLease(
              accountId = task.accountId,
              fileId = task.telegramFileId,
              ownerId = taskOwnerId(task.id),
              deleteCachedIfIdle = false
            )
          }
        }
        clearMetricsSpeed(task.id)
      }
    }
    refreshActiveFlag()
  }

  override suspend fun resumeAll() = withContext(ioDispatcher) {
    if (!storageReadyProvider()) {
      onStorageAccessDenied?.invoke()
      onStorageAccessRevoked()
      return@withContext
    }
    val tasks = downloadRepository.tasks.first()
    tasks
      .filter { it.hasTelegramSource && it.status == DownloadStatus.PAUSED }
      .forEach { downloadRepository.updateStatusAndHolds(it.id, DownloadStatus.QUEUED, null, emptySet()) }
    dispatchPendingTasks()
  }

  override suspend fun retryAllFailed() = withContext(ioDispatcher) {
    if (!storageReadyProvider()) {
      onStorageAccessDenied?.invoke()
      return@withContext
    }
    val failed = downloadRepository.getFailedTasks()
    failed.forEach { task ->
      if (task.hasTelegramSource) {
        downloadRepository.retryTask(task.id)
      }
    }
    if (failed.isNotEmpty()) {
      logger?.info(LogTag.DOWNLOAD, "Re-queued ${failed.count { it.hasTelegramSource }} failed download(s).")
      dispatchPendingTasks()
    }
  }

  override suspend fun moveTask(taskId: Long, direction: QueueReorderDirection) {
    withContext(ioDispatcher) {
      val all = downloadRepository.tasks.first()
        .sortedWith(compareBy<DownloadTaskModel> { it.queueOrder }.thenBy { it.createdAtMillis }.thenBy { it.id })
      val idx = all.indexOfFirst { it.id == taskId }
      if (idx < 0) return@withContext

      val reindexed = all.toMutableList()
      val target = reindexed.removeAt(idx)
      val newIdx = when (direction) {
        QueueReorderDirection.UP -> (idx - 1).coerceAtLeast(0)
        QueueReorderDirection.DOWN -> (idx + 1).coerceAtMost(reindexed.size)
        QueueReorderDirection.TOP -> 0
      }
      reindexed.add(newIdx, target)
      reindexed.forEachIndexed { pos, item ->
        val desired = pos + 1
        if (item.queueOrder != desired) {
          downloadRepository.updateQueueOrder(item.id, desired)
        }
      }
      logger?.info(LogTag.DOWNLOAD, "Moved '${target.fileName}' ${direction.name.lowercase(Locale.US)} in queue.")
    }
  }

  override suspend fun updateTaskSpeedLimit(taskId: Long, speedLimitKbps: Int) {
    // Transparently disabled in single-copy TDLib mode — persist 0 so UI reflects unlimited stream.
    withContext(ioDispatcher) {
      downloadRepository.updateSpeedLimit(taskId, 0)
    }
  }

  override suspend fun updateTaskChunkLimit(taskId: Long, chunkLimit: Int) {
    withContext(ioDispatcher) {
      val settings = currentSettings()
      val ceiling = settings.globalMaxChunkRequests.coerceIn(1, 16)
      val safeLimit = chunkLimit.coerceIn(1, ceiling)
      downloadRepository.updateChunkLimit(taskId, safeLimit)
    }
  }

  override suspend fun applySettingsNow() = withContext(ioDispatcher) {
    val settings = currentSettings()
    _isQueuePaused.value = settings.queuePaused
    globalMaxRequests.set(settings.globalMaxChunkRequests.coerceIn(2, 32))
    dispatchPendingTasks()
  }

  override suspend fun onStorageAccessRevoked() {
    holdByPolicy(STORAGE_PERMISSION_PREFIX, "All Files Access required for Download/ConduitDM")
  }

  override suspend fun onStorageAccessGranted() {
    resumeByPolicy(STORAGE_PERMISSION_PREFIX, "Storage permission granted")
    reconcileAfterRestart()
  }

  override suspend fun reconcileAfterRestart() = withContext(ioDispatcher) {
    if (!storageReadyProvider()) {
      onStorageAccessRevoked()
      return@withContext
    }
    var shouldDispatch = false
    reconcileMutex.withLock {
      val settings = currentSettings()
      _isQueuePaused.value = settings.queuePaused
      globalMaxRequests.set(settings.globalMaxChunkRequests.coerceIn(2, 32))

      val persistedGlobalHolds = settings.activePolicyHoldReasons - DownloadHoldReason.PROXY_FAILOVER - DownloadHoldReason.STORAGE_PERMISSION
      if (DownloadHoldReason.STORAGE_PERMISSION in settings.activePolicyHoldReasons) {
        persistGlobalHoldChange { it - DownloadHoldReason.STORAGE_PERMISSION }
      }
      activePolicyHolds.clear()
      activePolicyHolds.addAll(persistedGlobalHolds)

      val allTasks = downloadRepository.tasks.first()
      var requeuedCount = 0
      var heldCount = 0

      for (task in allTasks) {
        if (!task.hasTelegramSource) continue
        when {
          task.status in listOf(DownloadStatus.PREPARING, DownloadStatus.ACTIVE, DownloadStatus.VERIFYING) &&
            !activeJobs.containsKey(task.id) -> {
            val activeHolds = persistedGlobalHolds + (task.effectiveHoldReasons - DownloadHoldReason.PROXY_FAILOVER - DownloadHoldReason.STORAGE_PERMISSION)
            if (activeHolds.isNotEmpty()) {
              downloadRepository.updateStatusAndHolds(
                id = task.id,
                status = DownloadStatus.PAUSED,
                reason = formatHoldSummary(activeHolds),
                policyHoldReasons = activeHolds
              )
              heldCount++
            } else {
              downloadRepository.updateStatusAndHolds(
                id = task.id,
                status = DownloadStatus.QUEUED,
                reason = null,
                policyHoldReasons = emptySet()
              )
              requeuedCount++
            }
          }
          task.status == DownloadStatus.PAUSED &&
            DownloadHoldReason.STORAGE_PERMISSION in task.effectiveHoldReasons -> {
            val remaining = (task.effectiveHoldReasons - DownloadHoldReason.STORAGE_PERMISSION) + persistedGlobalHolds
            if (remaining.isEmpty()) {
              downloadRepository.updateStatusAndHolds(task.id, DownloadStatus.QUEUED, null, emptySet())
              requeuedCount++
            } else {
              downloadRepository.updateStatusAndHolds(
                id = task.id,
                status = DownloadStatus.PAUSED,
                reason = formatHoldSummary(remaining),
                policyHoldReasons = remaining
              )
            }
          }
          task.status == DownloadStatus.PAUSED &&
            task.policyHoldReasons.isEmpty() &&
            task.effectiveHoldReasons.isNotEmpty() -> {
            val backfilled = task.effectiveHoldReasons
            downloadRepository.updateStatusAndHolds(
              id = task.id,
              status = DownloadStatus.PAUSED,
              reason = task.failureReason ?: formatHoldSummary(backfilled),
              policyHoldReasons = backfilled
            )
          }
        }
      }

      if (requeuedCount > 0 || heldCount > 0) {
        logger?.info(
          LogTag.DOWNLOAD,
          "Restart recovery reconciled $requeuedCount interrupted task(s) to queue and retained $heldCount under active policy holds."
        )
      }
      refreshActiveFlag()
      shouldDispatch = !settings.queuePaused &&
        failoverGate?.isHolding?.value != true &&
        persistedGlobalHolds.isEmpty()
    }
    if (shouldDispatch) {
      dispatchPendingTasks()
    }
  }

  override suspend fun holdForProxyFailover(reason: String) = withContext(ioDispatcher) {
    val activeIds = activeJobs.keys.toList()
    var heldCount = 0
    activeIds.forEach { taskId ->
      val current = downloadRepository.getById(taskId)
      if (current == null || current.status == DownloadStatus.COMPLETED || current.status == DownloadStatus.CANCELLED || current.status == DownloadStatus.FAILED) {
        return@forEach
      }
      if (current.status == DownloadStatus.VERIFYING) {
        withTimeoutOrNull(2_000L) { activeJobs[taskId]?.join() }
        return@forEach
      }
      val job = activeJobs.remove(taskId)
      job?.cancel()
      withTimeoutOrNull(2_000L) { job?.join() }
      val task = downloadRepository.getById(taskId)
      if (task == null || task.status == DownloadStatus.COMPLETED || task.status == DownloadStatus.CANCELLED || task.status == DownloadStatus.FAILED) {
        return@forEach
      }
      val updatedHolds = task.effectiveHoldReasons + DownloadHoldReason.PROXY_FAILOVER
      downloadRepository.updateStatusAndHolds(
        id = taskId,
        status = DownloadStatus.PAUSED,
        reason = formatHoldFailureReason(FAILOVER_HOLD_PREFIX, reason, updatedHolds),
        policyHoldReasons = updatedHolds
      )
      if (task.accountId != null && task.telegramFileId != null && task.telegramFileId != 0) {
        runCatching {
          gateway.releaseFileDownloadLease(
            accountId = task.accountId,
            fileId = task.telegramFileId,
            ownerId = taskOwnerId(taskId),
            deleteCachedIfIdle = false
          )
        }
      }
      clearMetricsSpeed(taskId)
      heldCount++
    }
    refreshActiveFlag()
    if (heldCount > 0) {
      logger?.info(
        LogTag.DOWNLOAD,
        "Held $heldCount active transfer(s) during proxy failover ($reason); TDLib cache & completed chunks preserved."
      )
    }
  }

  override suspend fun resumeAfterProxyFailover(reason: String) = withContext(ioDispatcher) {
    var resumedCount = 0
    policyHoldMutex.withLock {
      val settings = currentSettings()
      val activeGlobal = (settings.activePolicyHoldReasons + activePolicyHolds) - DownloadHoldReason.PROXY_FAILOVER
      val allTasks = downloadRepository.tasks.first()
      for (task in allTasks) {
        if (!task.hasTelegramSource || task.status != DownloadStatus.PAUSED) continue
        val taskHolds = task.effectiveHoldReasons
        if (DownloadHoldReason.PROXY_FAILOVER !in taskHolds) continue
        val remaining = (taskHolds - DownloadHoldReason.PROXY_FAILOVER) + activeGlobal
        if (remaining.isEmpty()) {
          downloadRepository.updateStatusAndHolds(task.id, DownloadStatus.QUEUED, null, emptySet())
          resumedCount++
        } else {
          downloadRepository.updateStatusAndHolds(
            id = task.id,
            status = DownloadStatus.PAUSED,
            reason = formatHoldSummary(remaining),
            policyHoldReasons = remaining
          )
        }
      }
    }
    if (resumedCount > 0) {
      logger?.info(
        LogTag.DOWNLOAD,
        "Auto-resuming $resumedCount held transfer(s) after route verification ($reason)."
      )
      dispatchPendingTasks()
    }
  }

  override suspend fun pauseOnFailoverExhausted(reason: String) = withContext(ioDispatcher) {
    val allTasks = downloadRepository.tasks.first()
    allTasks
      .filter { it.status == DownloadStatus.PAUSED && DownloadHoldReason.PROXY_FAILOVER in it.effectiveHoldReasons }
      .forEach { task ->
        val holds = task.effectiveHoldReasons + DownloadHoldReason.PROXY_FAILOVER
        downloadRepository.updateStatusAndHolds(
          id = task.id,
          status = DownloadStatus.PAUSED,
          reason = "Proxy failover exhausted: $reason".take(240),
          policyHoldReasons = holds
        )
      }
  }

  override suspend fun holdByPolicy(reasonPrefix: String, reason: String) = withContext(ioDispatcher) {
    val holdKey = holdReasonFromPrefix(reasonPrefix)
    var heldCount = 0
    policyHoldMutex.withLock {
      activePolicyHolds.add(holdKey)
      persistGlobalHoldChange { current -> current + holdKey }

      val allTasks = downloadRepository.tasks.first()
      for (task in allTasks) {
        if (!task.hasTelegramSource) continue
        val eligible = task.status in listOf(DownloadStatus.QUEUED, DownloadStatus.PREPARING, DownloadStatus.ACTIVE) ||
          (task.status == DownloadStatus.PAUSED && task.isHeldByPolicy)
        if (!eligible) continue

        if (task.status == DownloadStatus.VERIFYING) {
          withTimeoutOrNull(2_000L) { activeJobs[task.id]?.join() }
          val latest = downloadRepository.getById(task.id)
          if (latest?.status == DownloadStatus.COMPLETED || latest?.status == DownloadStatus.FAILED) continue
        }

        val job = activeJobs.remove(task.id)
        job?.cancel()
        withTimeoutOrNull(2_000L) { job?.join() }
        val latestTask = downloadRepository.getById(task.id) ?: continue
        if (latestTask.status == DownloadStatus.COMPLETED || latestTask.status == DownloadStatus.FAILED || latestTask.status == DownloadStatus.CANCELLED) {
          continue
        }
        val existingHolds = latestTask.effectiveHoldReasons
        val updatedHolds = existingHolds + holdKey
        val nextReason = formatHoldFailureReason(reasonPrefix, reason, updatedHolds)
        if (job != null || latestTask.status != DownloadStatus.PAUSED || existingHolds != updatedHolds || latestTask.failureReason != nextReason) {
          downloadRepository.updateStatusAndHolds(
            id = task.id,
            status = DownloadStatus.PAUSED,
            reason = nextReason,
            policyHoldReasons = updatedHolds
          )
        }
        if (job != null && latestTask.accountId != null && latestTask.telegramFileId != null && latestTask.telegramFileId != 0) {
          runCatching {
            gateway.releaseFileDownloadLease(
              accountId = latestTask.accountId,
              fileId = latestTask.telegramFileId,
              ownerId = taskOwnerId(task.id),
              deleteCachedIfIdle = false
            )
          }
        }
        clearMetricsSpeed(task.id)
        heldCount++
      }
      refreshActiveFlag()
    }
    if (heldCount > 0) {
      logger?.info(LogTag.SCHEDULER, "Held $heldCount download(s) [$holdKey]: $reasonPrefix$reason")
    }
  }

  override suspend fun pauseActiveByPolicy(reasonPrefix: String, reason: String) = withContext(ioDispatcher) {
    val holdKey = holdReasonFromPrefix(reasonPrefix)
    val activeIds = activeJobs.keys.toList()
    for (taskId in activeIds) {
      val job = activeJobs.remove(taskId)
      job?.cancel()
      withTimeoutOrNull(2_000L) { job?.join() }
      val current = downloadRepository.getById(taskId) ?: continue
      if (current.status == DownloadStatus.COMPLETED || current.status == DownloadStatus.FAILED || current.status == DownloadStatus.CANCELLED) {
        continue
      }
      val updatedHolds = current.effectiveHoldReasons + holdKey
      downloadRepository.updateStatusAndHolds(
        id = taskId,
        status = DownloadStatus.PAUSED,
        reason = formatHoldFailureReason(reasonPrefix, reason, updatedHolds),
        policyHoldReasons = updatedHolds
      )
      if (current.accountId != null && current.telegramFileId != null && current.telegramFileId != 0) {
        runCatching {
          gateway.releaseFileDownloadLease(
            accountId = current.accountId,
            fileId = current.telegramFileId,
            ownerId = taskOwnerId(taskId),
            deleteCachedIfIdle = false
          )
        }
      }
      clearMetricsSpeed(taskId)
    }
    refreshActiveFlag()
    if (activeIds.isNotEmpty()) {
      logger?.info(LogTag.SCHEDULER, "Paused ${activeIds.size} active download(s) [$holdKey]: $reasonPrefix$reason")
    }
  }

  override suspend fun resumeByPolicy(reasonPrefix: String, reason: String) = withContext(ioDispatcher) {
    val holdKey = holdReasonFromPrefix(reasonPrefix)
    var resumedCount = 0
    var canDispatch = false
    policyHoldMutex.withLock {
      activePolicyHolds.remove(holdKey)
      val persistedRemaining = persistGlobalHoldChange { current -> current - holdKey }
      val remainingGlobal = (activePolicyHolds + persistedRemaining) - DownloadHoldReason.PROXY_FAILOVER

      val allTasks = downloadRepository.tasks.first()
      for (task in allTasks) {
        if (!task.hasTelegramSource || task.status != DownloadStatus.PAUSED) continue
        val taskHolds = task.effectiveHoldReasons
        if (holdKey !in taskHolds) continue

        val remainingTaskHolds = (taskHolds - holdKey) + remainingGlobal
        if (remainingTaskHolds.isEmpty()) {
          downloadRepository.updateStatusAndHolds(task.id, DownloadStatus.QUEUED, null, emptySet())
          resumedCount++
        } else {
          downloadRepository.updateStatusAndHolds(
            id = task.id,
            status = DownloadStatus.PAUSED,
            reason = formatHoldSummary(remainingTaskHolds),
            policyHoldReasons = remainingTaskHolds
          )
        }
      }
      canDispatch = remainingGlobal.isEmpty()
    }
    if (resumedCount > 0) {
      logger?.info(LogTag.SCHEDULER, "Resumed $resumedCount policy-held download(s) ($reason).")
    }
    if (canDispatch && storageReadyProvider()) {
      dispatchPendingTasks()
    }
  }

  override suspend fun shutdown() {
    isShutDown = true
    val running = activeJobs.values.toList()
    activeJobs.clear()
    running.forEach { it.cancel() }
    engineScope.cancel()
    refreshActiveFlag()
  }

  private suspend fun holdSingleTaskForStorage(task: DownloadTaskModel) {
    val holds = task.effectiveHoldReasons + DownloadHoldReason.STORAGE_PERMISSION
    downloadRepository.updateStatusAndHolds(
      id = task.id,
      status = DownloadStatus.PAUSED,
      reason = formatHoldFailureReason(STORAGE_PERMISSION_PREFIX, "All Files Access required for Download/ConduitDM", holds),
      policyHoldReasons = holds
    )
  }

  private suspend fun dispatchPendingTasks() {
    if (isShutDown || !engineScope.isActive) return
    if (!storageReadyProvider()) return
    schedulerMutex.withLock {
      if (isShutDown || !engineScope.isActive) return
      if (!storageReadyProvider()) return
      val settings = currentSettings()
      _isQueuePaused.value = settings.queuePaused
      globalMaxRequests.set(settings.globalMaxChunkRequests.coerceIn(2, 32))
      if (settings.queuePaused) return
      if (failoverGate?.isHolding?.value == true) return
      val blockingGlobalHolds = (activePolicyHolds + settings.activePolicyHoldReasons) - DownloadHoldReason.PROXY_FAILOVER
      if (blockingGlobalHolds.isNotEmpty()) return

      val maxConcurrent = settings.maxConcurrentDownloads.coerceIn(1, 8)
      val slotsAvailable = maxConcurrent - activeJobs.size
      if (slotsAvailable <= 0) return

      val allPendingOrActive = downloadRepository.getPendingOrActiveTasks()
      val activePerAccount = mutableMapOf<Long, Int>()
      allPendingOrActive.forEach { task ->
        if (activeJobs.containsKey(task.id) && task.accountId != null) {
          activePerAccount[task.accountId] = (activePerAccount[task.accountId] ?: 0) + 1
        }
      }
      val maxPerAccount = settings.maxConcurrentDownloadsPerAccount.coerceIn(0, 8)

      val now = nowMillisProvider()
      val queued = allPendingOrActive
        .filter { it.hasTelegramSource && it.status == DownloadStatus.QUEUED && !activeJobs.containsKey(it.id) }
      val sorted = FairQueueScheduler.sortForDispatch(queued, now, settings.priorityAgingMinutes)

      val candidates = mutableListOf<DownloadTaskModel>()
      for (task in sorted) {
        if (candidates.size >= slotsAvailable) break
        val acct = task.accountId
        if (maxPerAccount > 0 && acct != null) {
          val runningForAcct = activePerAccount[acct] ?: 0
          if (runningForAcct >= maxPerAccount) continue
          activePerAccount[acct] = runningForAcct + 1
        }
        candidates.add(task)
      }

      for (task in candidates) {
        val job = engineScope.launch {
          runTaskLifecycle(task.id, settings)
        }
        activeJobs[task.id] = job
        job.invokeOnCompletion {
          activeJobs.remove(task.id, job)
          refreshActiveFlag()
          if (!isShutDown && engineScope.isActive && failoverGate?.isHolding?.value != true && storageReadyProvider()) {
            engineScope.launch {
              runCatching { dispatchPendingTasks() }
                .onFailure { err ->
                  if (err !is CancellationException && !isShutDown) {
                    logger?.warn(LogTag.DOWNLOAD, "Queue re-dispatch skipped: ${err.javaClass.simpleName}")
                  }
                }
            }
          }
        }
      }
      refreshActiveFlag()
    }
  }

  private suspend fun runTaskLifecycle(taskId: Long, settings: AppSettings) {
    val startMillis = System.currentTimeMillis()
    var task = downloadRepository.getById(taskId) ?: return
    val accountId = task.accountId ?: run {
      failTask(taskId, "Missing Telegram account binding.")
      return
    }

    if (!storageReadyProvider()) {
      onStorageAccessDenied?.invoke()
      holdSingleTaskForStorage(task)
      return
    }

    val ownerId = taskOwnerId(taskId)
    var leaseFileId = 0
    var leaseAcquired = false
    var leaseReleased = false

    try {
      hadActiveSinceIdle = true
      downloadRepository.updateStatus(taskId, DownloadStatus.PREPARING, null)
      runCatching { onDownloadStarted?.invoke(taskId, task.fileName) }

      // 1. Resolve fresh ephemeral TDLib fileId from durable remoteFileId when restarting/resuming
      val activeFileId = resolveActiveFileId(task, accountId).getOrElse { err ->
        pauseOrFailForError(task, err.message ?: "Unable to resolve Telegram file handle.")
        return
      }
      leaseFileId = activeFileId
      if (activeFileId != task.telegramFileId) {
        downloadRepository.updateTelegramFileId(taskId, activeFileId)
      }

      // 2. Resolve flat final destination inside public Download/ConduitDM (zero subfolders, zero .part)
      val root = downloadRootProvider().apply { mkdirs() }
      val finalRel = task.destinationRelativePath.ifBlank { ChunkPlanner.sanitizeFileName(task.fileName) }
      val finalFile = PathConfinement.resolveSafeChild(root, finalRel).getOrElse {
        failTask(taskId, "Unsafe final path rejected.")
        return
      }
      downloadRepository.updateFilePreparation(taskId, task.totalBytes, null)

      // 3. Load or initialize persistent chunk manifest
      var chunks = downloadRepository.getChunksForTask(taskId)
      if (chunks.isEmpty() && task.totalBytes > 0L) {
        chunks = ChunkPlanner.planChunks(taskId, task.totalBytes)
        downloadRepository.replaceChunksForTask(taskId, chunks)
      }

      // 4. Probe live TDLib file state for real resume reconciliation (never trust downloadedSize alone)
      var lastSnapshot: TdFileSnapshot? = gateway.getFileSnapshot(accountId, activeFileId).getOrNull()
      if (lastSnapshot != null) {
        logger?.info(
          LogTag.DOWNLOAD,
          "TDLib snapshot for '${task.fileName}': offset=${lastSnapshot.downloadOffset}, prefix=${lastSnapshot.downloadedPrefixSize}, downloaded=${lastSnapshot.downloadedSize}, completed=${lastSnapshot.isDownloadingCompleted}"
        )
      }

      // Crash-recovery: if already finalized in Download/ConduitDM with matching size, skip download.
      val tdlibPathExists = lastSnapshot?.path?.isNotBlank() == true && File(lastSnapshot.path).exists()
      val alreadyFinalizedOnDisk = !tdlibPathExists &&
        finalFile.exists() &&
        finalFile.isFile &&
        task.totalBytes > 0L &&
        finalFile.length() == task.totalBytes

      if (!alreadyFinalizedOnDisk && lastSnapshot != null) {
        if (task.totalBytes <= 0L && lastSnapshot.totalSize > 0L) {
          task = task.copy(totalBytes = lastSnapshot.totalSize)
          downloadRepository.updateFilePreparation(taskId, task.totalBytes, null)
          if (chunks.isEmpty()) {
            chunks = ChunkPlanner.planChunks(taskId, task.totalBytes)
            downloadRepository.replaceChunksForTask(taskId, chunks)
          }
        }
        chunks = reconcileChunksWithSnapshot(taskId, chunks, lastSnapshot)
      }

      // 5. Storage capacity guard: single-copy needs 1x remaining bytes + headroom (not 2x)
      val alreadyCovered = chunks.filter { it.isComplete }.sumOf { it.length }
      val remainingBytes = if (alreadyFinalizedOnDisk || task.totalBytes <= 0L) 0L else (task.totalBytes - alreadyCovered).coerceAtLeast(0L)
      val freeBytes = availableBytesProvider()
      if (remainingBytes > 0L && freeBytes > 0L && remainingBytes + storageSafetyHeadroomBytes > freeBytes) {
        downloadRepository.updateStatus(
          taskId,
          DownloadStatus.PAUSED,
          "Insufficient storage space (need ${remainingBytes + storageSafetyHeadroomBytes} B, free $freeBytes B)."
        )
        logger?.warn(LogTag.STORAGE, "Paused '${task.fileName}': insufficient disk space for single-copy download.")
        return
      }

      val chunkStates = MutableStateFlow(chunks.map { if (it.isComplete) ChunkState.COMPLETED else ChunkState.PENDING })
      val totalCovered = AtomicLong(alreadyCovered)
      val sessionBytes = AtomicLong(0L)
      val tdlibPriority = when (task.priority) {
        DownloadPriority.CRITICAL -> 32
        DownloadPriority.HIGH -> 24
        DownloadPriority.NORMAL -> 16
        DownloadPriority.LOW -> 8
      }
      val agingNow = nowMillisProvider()
      val effectiveScore = FairQueueScheduler.effectiveScore(task, agingNow, settings.priorityAgingMinutes)
      val ageBoosted = FairQueueScheduler.isAgeBoosted(task, agingNow, settings.priorityAgingMinutes)

      downloadRepository.markStartedAt(taskId, startMillis)
      downloadRepository.updateStatus(taskId, DownloadStatus.ACTIVE, null)
      publishMetrics(
        taskId, task.totalBytes, totalCovered.get(), 0L, 0L, 1,
        chunkStates.value, 1, effectiveScore, ageBoosted, isVerifying = false
      )

      // 6. Drive incomplete chunks sequentially via bounded TDLib DownloadFile(offset, limit)
      val incomplete = if (alreadyFinalizedOnDisk) emptyList() else ChunkPlanner.findIncomplete(chunks)
      if (incomplete.isNotEmpty()) {
        val firstIncompleteOffset = incomplete.minOfOrNull { it.startOffset } ?: 0L
        gateway.acquireFileDownloadLease(
          accountId = accountId,
          fileId = activeFileId,
          ownerId = ownerId,
          priority = tdlibPriority,
          initialStreamOffset = firstIncompleteOffset
        ).getOrThrow()
        leaseAcquired = true

        for (chunk in incomplete.sortedBy { it.chunkIndex }) {
          currentCoroutineContext().ensureActive()
          if (!storageReadyProvider()) {
            onStorageAccessDenied?.invoke()
            throw StoragePermissionRevokedException("Storage access became unavailable during transfer.")
          }
          acquireGlobalRequestSlot()
          updateChunkState(chunkStates, chunk.chunkIndex, ChunkState.ACTIVE)
          try {
            val snap = downloadSingleChunkBounded(
              task = task,
              accountId = accountId,
              fileId = activeFileId,
              ownerId = ownerId,
              priority = tdlibPriority,
              chunk = chunk,
              settings = settings
            )
            lastSnapshot = snap
            val coveredNow = totalCovered.addAndGet(chunk.length)
            val sessNow = sessionBytes.addAndGet(chunk.length)
            val now = System.currentTimeMillis()
            val avgElapsed = (now - startMillis).coerceAtLeast(1L)
            val avgBps = (sessNow * 1000L) / avgElapsed

            downloadRepository.updateProgress(taskId, coveredNow, avgBps, avgBps)
            if (avgBps > 0L) {
              val today = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date(nowMillisProvider()))
              runCatching { statsRepository.recordSpeedSample(today, avgBps) }
            }
            failoverGate?.onBytesTransferred(chunk.length)
            updateChunkState(chunkStates, chunk.chunkIndex, ChunkState.COMPLETED)
            publishMetrics(
              taskId, task.totalBytes, coveredNow, avgBps, avgBps,
              1, chunkStates.value, 1, effectiveScore, ageBoosted, isVerifying = false
            )
          } catch (ce: CancellationException) {
            updateChunkState(chunkStates, chunk.chunkIndex, ChunkState.PENDING)
            throw ce
          } catch (e: Exception) {
            updateChunkState(chunkStates, chunk.chunkIndex, ChunkState.FAILED)
            throw e
          } finally {
            releaseGlobalRequestSlot()
          }
        }
      }

      // 7. Single-copy finalization directly from TDLib local.path -> flat Download/ConduitDM/<name>
      currentCoroutineContext().ensureActive()
      if (!storageReadyProvider()) {
        onStorageAccessDenied?.invoke()
        throw StoragePermissionRevokedException("Storage access became unavailable before finalization.")
      }
      downloadRepository.updateStatus(taskId, DownloadStatus.VERIFYING, null)
      publishMetrics(
        taskId, task.totalBytes, totalCovered.get(), 0L, 0L,
        0, chunkStates.value, 1, effectiveScore, ageBoosted, isVerifying = true
      )

      val fileKey = "$accountId:$activeFileId"
      val finalizeMutex = fileFinalizeMutexes.computeIfAbsent(fileKey) { Mutex() }
      var usedSiblingSource = false
      val finalResult = finalizeMutex.withLock {
        val freshSnap = gateway.getFileSnapshot(accountId, activeFileId).getOrNull() ?: lastSnapshot
        val tdlibSourceFile = freshSnap?.path?.takeIf { it.isNotBlank() }?.let { File(it) }
        val finalChunks = if (alreadyFinalizedOnDisk) {
          chunks.map { it.copy(writtenBytes = it.length, isComplete = true, checksumVerified = true, lastError = null) }
        } else {
          downloadRepository.getChunksForTask(taskId)
        }

        val tdlibUsable = tdlibSourceFile != null && tdlibSourceFile.exists() && tdlibSourceFile.isFile &&
          (task.totalBytes <= 0L || tdlibSourceFile.length() == task.totalBytes)
        val siblingSource = if (!tdlibUsable) {
          finalizedFileByKey[fileKey]?.takeIf {
            it.exists() && it.isFile && (task.totalBytes <= 0L || it.length() == task.totalBytes) &&
              runCatching { it.canonicalPath != finalFile.canonicalPath }.getOrDefault(false)
          }
        } else null

        usedSiblingSource = siblingSource != null
        val result = FileFinalizer.finalizeFromTdlibSource(
          sourceFile = siblingSource ?: tdlibSourceFile,
          destinationFile = finalFile,
          expectedTotalBytes = task.totalBytes,
          chunks = finalChunks,
          availableBytesProvider = availableBytesProvider,
          safetyHeadroomBytes = storageSafetyHeadroomBytes,
          copyOnly = usedSiblingSource
        )
        if (result.verification is IntegrityVerificationResult.Verified && !usedSiblingSource) {
          finalizedFileByKey[fileKey] = finalFile
        }
        result
      }

      when (val check = finalResult.verification) {
        is IntegrityVerificationResult.Verified -> {
          val finalDuration = (System.currentTimeMillis() - startMillis).coerceAtLeast(1L)
          val finalAvgBps = (sessionBytes.get() * 1000L) / finalDuration

          // Persist completion metadata and trigger MediaStore scan before deleting TDLib record.
          downloadRepository.markCompleted(
            id = taskId,
            finalBytes = check.finalSizeBytes,
            finalRelativePath = finalRel,
            sha256 = check.localSha256Hex,
            integrityNote = check.note
          )
          downloadRepository.updateProgress(taskId, check.finalSizeBytes, 0L, finalAvgBps)

          // Safety gate: ONLY delete TDLib cache record when destination exists with expected size
          // AND its canonical path differs from TDLib's source path.
          val destConfirmed = finalFile.exists() &&
            (task.totalBytes <= 0L || finalFile.length() == task.totalBytes)
          val allowDeleteRecord = destConfirmed && (finalResult.canSafelyDeleteTdlibRecord || usedSiblingSource)
          if (leaseAcquired && !leaseReleased) {
            withContext(NonCancellable) {
              runCatching {
                gateway.releaseFileDownloadLease(
                  accountId = accountId,
                  fileId = activeFileId,
                  ownerId = ownerId,
                  deleteCachedIfIdle = allowDeleteRecord
                )
              }
            }
            leaseReleased = true
          }

          runCatching { onFileFinalized?.invoke(finalFile, task.mimeType) }

          historyRepository.record(
            DownloadHistoryModel(
              taskId = taskId,
              fileName = finalFile.name,
              totalBytes = check.finalSizeBytes,
              finalStatus = DownloadStatus.COMPLETED,
              destinationRelativePath = finalRel,
              sha256Checksum = check.localSha256Hex,
              durationMillis = finalDuration
            )
          )
          val todayIso = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date(nowMillisProvider()))
          if (finalAvgBps > 0L) {
            runCatching { statsRepository.recordSpeedSample(todayIso, finalAvgBps) }
          }
          recordDailyStat(
            bytesDelta = check.finalSizeBytes,
            completedDelta = 1,
            failedDelta = 0,
            durationMillisDelta = finalDuration
          )
          _liveMetrics.update { it - taskId }
          val sessionDone = completedThisSession.incrementAndGet()
          runCatching { onDownloadCompleted?.invoke(taskId, finalFile.name, check.finalSizeBytes) }
          checkQueueCompletionNotification(sessionDone)
          logger?.infoStructured(
            category = com.example.domain.model.LogCategory.DOWNLOAD_ENGINE,
            component = "ConduitDownloadEngine",
            event = "download_completed",
            message = "Completed '${finalFile.name}' (${check.finalSizeBytes} B, rename=${!finalResult.usedCopyFallback}, recovered=${finalResult.recoveredFromDestination}).",
            diagnosticContext = "taskId=$taskId, durationMs=$finalDuration, avgBps=$finalAvgBps, tdlibDelete=$allowDeleteRecord"
          )
        }
        is IntegrityVerificationResult.Failed -> {
          failTask(taskId, check.reason, task.fileName)
          recordDailyStat(bytesDelta = 0L, completedDelta = 0, failedDelta = 1)
        }
      }
    } catch (_: CancellationException) {
      // Status already set by pauseTask / cancelTask / pauseAll / holdForProxyFailover / holdByPolicy
    } catch (sr: StoragePermissionRevokedException) {
      val current = downloadRepository.getById(taskId)
      val holds = (current?.effectiveHoldReasons ?: emptySet()) + DownloadHoldReason.STORAGE_PERMISSION
      downloadRepository.updateStatusAndHolds(
        id = taskId,
        status = DownloadStatus.PAUSED,
        reason = formatHoldFailureReason(STORAGE_PERMISSION_PREFIX, sr.message.orEmpty(), holds),
        policyHoldReasons = holds
      )
      logger?.warn(LogTag.STORAGE, "Paused task #$taskId due to revoked storage permission; TDLib cache preserved.")
    } catch (fe: FailoverInterruptedException) {
      val current = downloadRepository.getById(taskId)
      val holds = (current?.effectiveHoldReasons ?: emptySet()) + DownloadHoldReason.PROXY_FAILOVER
      downloadRepository.updateStatusAndHolds(
        id = taskId,
        status = DownloadStatus.PAUSED,
        reason = formatHoldFailureReason(FAILOVER_HOLD_PREFIX, fe.message.orEmpty(), holds),
        policyHoldReasons = holds
      )
    } catch (e: StorageExhaustedException) {
      downloadRepository.updateStatusAndHolds(taskId, DownloadStatus.PAUSED, e.message, emptySet())
      logger?.warn(LogTag.STORAGE, "Paused task #$taskId: ${e.message}")
    } catch (e: Exception) {
      val msg = e.message?.takeIf { it.isNotBlank() } ?: e.javaClass.simpleName
      if (isTransientNetworkError(msg)) {
        val isTimeout = msg.contains("TIMEOUT", ignoreCase = true) || msg.contains("TIMED OUT", ignoreCase = true)
        failoverGate?.onTransferError(msg, isTimeout)
        if (failoverGate?.isHolding?.value == true || (settings.autoFailoverProxy && failoverGate != null)) {
          val current = downloadRepository.getById(taskId)
          val holds = (current?.effectiveHoldReasons ?: emptySet()) + DownloadHoldReason.PROXY_FAILOVER
          downloadRepository.updateStatusAndHolds(
            id = taskId,
            status = DownloadStatus.PAUSED,
            reason = formatHoldFailureReason(FAILOVER_HOLD_PREFIX, msg, holds),
            policyHoldReasons = holds
          )
        } else if (task.retryCount < task.maxRetries) {
          downloadRepository.updateStatusAndHolds(taskId, DownloadStatus.PAUSED, "Interrupted: $msg", emptySet())
        } else {
          failTask(taskId, msg)
          recordDailyStat(bytesDelta = 0L, completedDelta = 0, failedDelta = 1)
        }
      } else {
        failTask(taskId, msg)
        recordDailyStat(bytesDelta = 0L, completedDelta = 0, failedDelta = 1)
      }
    } finally {
      if (leaseAcquired && !leaseReleased && leaseFileId != 0) {
        withContext(NonCancellable) {
          runCatching {
            gateway.releaseFileDownloadLease(
              accountId = accountId,
              fileId = leaseFileId,
              ownerId = ownerId,
              deleteCachedIfIdle = false
            )
          }
        }
      }
    }
  }

  private suspend fun reconcileChunksWithSnapshot(
    taskId: Long,
    chunks: List<DownloadChunkModel>,
    snapshot: TdFileSnapshot
  ): List<DownloadChunkModel> {
    if (chunks.isEmpty()) return chunks
    val updated = ArrayList<DownloadChunkModel>(chunks.size)
    for (chunk in chunks) {
      if (chunk.isComplete) {
        updated.add(chunk)
        continue
      }
      val covered = TdlibFileDownloadCoordinator.isRangeSatisfied(
        snapshot = snapshot,
        offset = chunk.startOffset,
        limit = chunk.length
      )
      if (covered) {
        downloadRepository.updateChunkProgress(
          taskId = taskId,
          chunkIndex = chunk.chunkIndex,
          writtenBytes = chunk.length,
          isComplete = true,
          verified = true,
          error = null
        )
        updated.add(chunk.copy(writtenBytes = chunk.length, isComplete = true, checksumVerified = true, lastError = null))
      } else {
        updated.add(chunk)
      }
    }
    return updated
  }

  private suspend fun downloadSingleChunkBounded(
    task: DownloadTaskModel,
    accountId: Long,
    fileId: Int,
    ownerId: String,
    priority: Int,
    chunk: DownloadChunkModel,
    settings: AppSettings
  ): TdFileSnapshot {
    var attempt = 0
    while (true) {
      currentCoroutineContext().ensureActive()
      failoverGate?.awaitReadyIfHolding()
      if (!storageReadyProvider()) {
        onStorageAccessDenied?.invoke()
        throw StoragePermissionRevokedException("Storage access became unavailable during chunk transfer.")
      }
      try {
        val freeBytes = availableBytesProvider()
        if (freeBytes > 0L && chunk.length + storageSafetyHeadroomBytes > freeBytes) {
          throw StorageExhaustedException("Insufficient storage space (${freeBytes} B free).")
        }

        val snap = gateway.downloadChunk(
          accountId = accountId,
          fileId = fileId,
          priority = priority,
          offset = chunk.startOffset,
          limit = chunk.length,
          ownerId = ownerId
        ).getOrThrow()

        if (!TdlibFileDownloadCoordinator.isRangeSatisfied(snap, chunk.startOffset, chunk.length)) {
          throw IllegalStateException(
            "TDLib returned incomplete prefix for chunk #${chunk.chunkIndex} " +
              "(offset=${snap.downloadOffset}, prefix=${snap.downloadedPrefixSize}, downloaded=${snap.downloadedSize})."
          )
        }

        downloadRepository.updateChunkProgress(
          taskId = task.id,
          chunkIndex = chunk.chunkIndex,
          writtenBytes = chunk.length,
          isComplete = true,
          verified = true,
          error = null
        )
        return snap
      } catch (ce: CancellationException) {
        throw ce
      } catch (sr: StoragePermissionRevokedException) {
        throw sr
      } catch (fe: FailoverInterruptedException) {
        throw fe
      } catch (se: StorageExhaustedException) {
        throw se
      } catch (e: Exception) {
        attempt++
        val msg = e.message?.takeIf { it.isNotBlank() } ?: e.javaClass.simpleName
        val isTimeout = msg.contains("TIMEOUT", ignoreCase = true) || msg.contains("TIMED OUT", ignoreCase = true)
        if (isTransientNetworkError(msg)) {
          failoverGate?.onTransferError(msg, isTimeout)
          if (failoverGate?.isHolding?.value == true) {
            throw FailoverInterruptedException(msg)
          }
        }
        downloadRepository.incrementChunkRetry(task.id, chunk.chunkIndex, msg.take(180))
        if (attempt > maxChunkRetries) {
          throw IllegalStateException("Chunk #${chunk.chunkIndex} failed after $attempt attempts: $msg", e)
        }
        val waitMs = ChunkPlanner.computeBackoffDelayMs(settings.retryBackoffMode, attempt, baseMs = 500L, capMs = 8000L)
        delay(waitMs)
      }
    }
  }

  private fun taskOwnerId(taskId: Long): String = "task:$taskId"

  private suspend fun resolveActiveFileId(task: DownloadTaskModel, accountId: Long): Result<Int> {
    val remote = task.remoteFileId
    if (!remote.isNullOrBlank()) {
      var lastResult = gateway.resolveRemoteFile(accountId, remote)
      var waitAttempts = 0
      while (lastResult.isFailure && waitAttempts < 6 && isSessionStartingError(lastResult.exceptionOrNull()?.message)) {
        currentCoroutineContext().ensureActive()
        delay(350L)
        waitAttempts++
        lastResult = gateway.resolveRemoteFile(accountId, remote)
      }
      if (lastResult.isSuccess) return lastResult
      val existing = task.telegramFileId
      if (existing != null && existing != 0) return Result.success(existing)
      return lastResult
    }
    val existing = task.telegramFileId
    return if (existing != null && existing != 0) {
      Result.success(existing)
    } else {
      Result.failure(IllegalStateException("Missing Telegram file reference."))
    }
  }

  private fun isSessionStartingError(msg: String?): Boolean {
    if (msg.isNullOrBlank()) return false
    val lower = msg.lowercase(Locale.US)
    return lower.contains("not connected") ||
      lower.contains("not initialized") ||
      lower.contains("initializing") ||
      lower.contains("disconnected")
  }

  private fun holdReasonFromPrefix(reasonPrefix: String): DownloadHoldReason = when {
    reasonPrefix.startsWith("Held for Battery Saver") -> DownloadHoldReason.BATTERY_SAVER
    reasonPrefix.startsWith("Held for daily transfer limit") -> DownloadHoldReason.DAILY_LIMIT
    reasonPrefix.startsWith("Held by schedule policy") -> DownloadHoldReason.SCHEDULE_WINDOW
    reasonPrefix.startsWith("Held for download condition") -> DownloadHoldReason.CONDITION
    reasonPrefix.startsWith(STORAGE_PERMISSION_PREFIX) -> DownloadHoldReason.STORAGE_PERMISSION
    else -> DownloadHoldReason.PROXY_FAILOVER
  }

  private fun prefixForHoldReason(reason: DownloadHoldReason): String = when (reason) {
    DownloadHoldReason.BATTERY_SAVER -> "Held for Battery Saver: "
    DownloadHoldReason.DAILY_LIMIT -> "Held for daily transfer limit: "
    DownloadHoldReason.SCHEDULE_WINDOW -> "Held by schedule policy: "
    DownloadHoldReason.CONDITION -> "Held for download condition: "
    DownloadHoldReason.PROXY_FAILOVER -> FAILOVER_HOLD_PREFIX
    DownloadHoldReason.STORAGE_PERMISSION -> STORAGE_PERMISSION_PREFIX
  }

  private fun formatHoldFailureReason(
    primaryPrefix: String,
    reason: String,
    holds: Set<DownloadHoldReason>
  ): String {
    val cleanReason = reason.trim().ifBlank { "Active policy" }
    return if (holds.size <= 1) {
      "${primaryPrefix}$cleanReason".take(240)
    } else {
      val ordered = holds.sortedBy { it.ordinal }.joinToString(", ") { it.label }
      "${primaryPrefix}$cleanReason · Active holds: $ordered".take(240)
    }
  }

  private fun formatHoldSummary(holds: Set<DownloadHoldReason>): String? {
    if (holds.isEmpty()) return null
    val ordered = holds.sortedBy { it.ordinal }
    val primary = ordered.first()
    return formatHoldFailureReason(prefixForHoldReason(primary), primary.label, holds)
  }

  private suspend fun persistGlobalHoldChange(
    transform: (Set<DownloadHoldReason>) -> Set<DownloadHoldReason>
  ): Set<DownloadHoldReason> {
    val current = currentSettings()
    val updatedHolds = transform(current.activePolicyHoldReasons)
    if (updatedHolds != current.activePolicyHoldReasons) {
      settingsRepository.update(current.copy(activePolicyHoldReasons = updatedHolds))
    }
    return updatedHolds
  }

  private val DownloadTaskModel.effectiveHoldReasons: Set<DownloadHoldReason>
    get() {
      if (policyHoldReasons.isNotEmpty()) return policyHoldReasons
      val msg = failureReason ?: return emptySet()
      return when {
        msg.startsWith("Held for Battery Saver:") -> setOf(DownloadHoldReason.BATTERY_SAVER)
        msg.startsWith("Held for daily transfer limit:") -> setOf(DownloadHoldReason.DAILY_LIMIT)
        msg.startsWith("Held by schedule policy:") -> setOf(DownloadHoldReason.SCHEDULE_WINDOW)
        msg.startsWith("Held for download condition:") -> setOf(DownloadHoldReason.CONDITION)
        msg.startsWith(STORAGE_PERMISSION_PREFIX) -> setOf(DownloadHoldReason.STORAGE_PERMISSION)
        msg.startsWith(FAILOVER_HOLD_PREFIX) || msg.startsWith("Proxy failover exhausted:") ->
          setOf(DownloadHoldReason.PROXY_FAILOVER)
        else -> emptySet()
      }
    }

  private suspend fun failTask(taskId: Long, reason: String, fileName: String? = null) {
    downloadRepository.updateStatus(taskId, DownloadStatus.FAILED, reason.take(240))
    _liveMetrics.update { it - taskId }
    val resolvedName = fileName ?: runCatching { downloadRepository.getById(taskId)?.fileName }.getOrNull() ?: "Task #$taskId"
    runCatching { onDownloadFailed?.invoke(taskId, resolvedName, reason) }
    logger?.errorStructured(
      category = com.example.domain.model.LogCategory.DOWNLOAD_ENGINE,
      component = "ConduitDownloadEngine",
      event = "download_failed",
      message = "Task #$taskId ($resolvedName) failed: $reason",
      errorCode = "DOWNLOAD_FAILED",
      diagnosticContext = "taskId=$taskId"
    )
  }

  private suspend fun checkQueueCompletionNotification(sessionCompletedCount: Int) {
    if (!hadActiveSinceIdle) return
    val pending = runCatching {
      downloadRepository.getPendingOrActiveTasks()
        .filter { it.hasTelegramSource && (it.status == DownloadStatus.QUEUED || it.status == DownloadStatus.ACTIVE || it.status == DownloadStatus.PREPARING) }
    }.getOrDefault(emptyList())
    if (pending.isEmpty()) {
      hadActiveSinceIdle = false
      completedThisSession.set(0)
      runCatching { onQueueCompleted?.invoke(sessionCompletedCount) }
    }
  }

  private suspend fun pauseOrFailForError(task: DownloadTaskModel, reason: String) {
    if (isTransientNetworkError(reason) || reason.contains("not connected", ignoreCase = true) || reason.contains("disconnected", ignoreCase = true)) {
      downloadRepository.updateStatus(task.id, DownloadStatus.PAUSED, reason.take(240))
      logger?.warn(LogTag.DOWNLOAD, "Task #${task.id} paused awaiting connection: $reason")
    } else {
      failTask(task.id, reason, task.fileName)
    }
  }

  private suspend fun recordDailyStat(
    bytesDelta: Long,
    completedDelta: Int,
    failedDelta: Int,
    durationMillisDelta: Long = 0L
  ) {
    val today = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date(nowMillisProvider()))
    val existing = statsRepository.getByDateIso(today)
      ?: statsRepository.recentDays.first().firstOrNull { it.dateIso == today }
    statsRepository.upsert(
      DailyStatModel(
        dateIso = today,
        bytesDownloaded = (existing?.bytesDownloaded ?: 0L) + bytesDelta,
        filesCompleted = (existing?.filesCompleted ?: 0) + completedDelta,
        filesFailed = (existing?.filesFailed ?: 0) + failedDelta,
        peakSpeedBps = existing?.peakSpeedBps ?: 0L,
        avgSpeedSumBps = existing?.avgSpeedSumBps ?: 0L,
        avgSpeedSamples = existing?.avgSpeedSamples ?: 0,
        totalTransferDurationMillis = (existing?.totalTransferDurationMillis ?: 0L) + durationMillisDelta
      )
    )
    if (bytesDelta > 0L) {
      runCatching { onDailyBytesRecorded?.invoke() }
    }
  }

  private suspend fun currentSettings(): AppSettings =
    runCatching { settingsRepository.settings.first() }.getOrDefault(AppSettings())

  private fun updateChunkState(flow: MutableStateFlow<List<ChunkState>>, index: Int, state: ChunkState) {
    flow.update { list ->
      if (index !in list.indices) list
      else list.toMutableList().also { it[index] = state }
    }
  }

  private suspend fun acquireGlobalRequestSlot() {
    while (true) {
      currentCoroutineContext().ensureActive()
      val granted = globalRequestMutex.withLock {
        if (globalActiveRequests.get() < globalMaxRequests.get().coerceAtLeast(1)) {
          globalActiveRequests.incrementAndGet()
          true
        } else {
          false
        }
      }
      if (granted) return
      delay(15L)
    }
  }

  private fun releaseGlobalRequestSlot() {
    globalActiveRequests.updateAndGet { (it - 1).coerceAtLeast(0) }
  }

  private fun publishMetrics(
    taskId: Long,
    totalBytes: Long,
    writtenBytes: Long,
    bytesPerSecond: Long,
    averageBytesPerSecond: Long,
    activeWorkers: Int,
    states: List<ChunkState>,
    effectiveConcurrency: Int,
    effectivePriorityScore: Int,
    isAgeBoosted: Boolean,
    isVerifying: Boolean = false
  ) {
    val safeTotal = totalBytes.coerceAtLeast(0L)
    val safeWritten = writtenBytes.coerceAtLeast(0L).let { w ->
      if (safeTotal > 0L) w.coerceAtMost(safeTotal) else w
    }
    val speedForEta = if (bytesPerSecond > 0L) bytesPerSecond else averageBytesPerSecond
    val eta = if (safeTotal > 0L && speedForEta > 0L) {
      (safeTotal - safeWritten).coerceAtLeast(0L) / speedForEta
    } else null
    _liveMetrics.update { map ->
      map + (taskId to TransferMetrics(
        taskId = taskId,
        downloadedBytes = safeWritten,
        totalBytes = safeTotal,
        bytesPerSecond = bytesPerSecond,
        averageBytesPerSecond = averageBytesPerSecond,
        etaSeconds = eta,
        activeChunkWorkers = activeWorkers,
        chunksCompleted = states.count { it == ChunkState.COMPLETED },
        chunksTotal = states.size,
        effectiveConcurrency = effectiveConcurrency,
        effectivePriorityScore = effectivePriorityScore,
        isAgeBoosted = isAgeBoosted,
        isVerifying = isVerifying,
        chunkStates = states
      ))
    }
  }

  private fun clearMetricsSpeed(taskId: Long) {
    _liveMetrics.update { map ->
      val existing = map[taskId] ?: return@update map
      map + (taskId to existing.copy(bytesPerSecond = 0L, etaSeconds = null, activeChunkWorkers = 0, isVerifying = false))
    }
  }

  private fun refreshActiveFlag() {
    val active = activeJobs.isNotEmpty()
    if (_hasActiveDownloads.value != active) {
      _hasActiveDownloads.value = active
      onActiveStateChanged?.invoke(active)
    }
  }

  private fun isTransientNetworkError(message: String): Boolean {
    val upper = message.uppercase(Locale.US)
    return upper.contains("NETWORK") ||
      upper.contains("TIMEOUT") ||
      upper.contains("TIMED OUT") ||
      upper.contains("CONNECTION") ||
      upper.contains("SOCKET") ||
      upper.contains("DNS") ||
      upper.contains("UNREACHABLE") ||
      upper.contains("FLOOD_WAIT") ||
      upper.contains("DISCONNECTED")
  }

  private class StorageExhaustedException(message: String) : Exception(message)
  private class StoragePermissionRevokedException(message: String) : Exception(message)
  private class FailoverInterruptedException(message: String) : Exception(message)
}
