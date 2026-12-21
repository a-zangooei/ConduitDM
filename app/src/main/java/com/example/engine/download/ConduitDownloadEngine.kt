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
import com.example.monitoring.ConduitLogger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancel
import kotlinx.coroutines.coroutineScope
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
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

/**
 * Standalone, UI-independent high-performance Telegram download engine.
 * Coordinates aligned TDLib range chunks, bounded positional FileChannel writes,
 * Room chunk durability, global/per-file concurrency, rate limiting, and integrity checks.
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
  private val onPostFinalizeCategoryCopy: (suspend (DownloadTaskModel, File, String?) -> String?)? = null,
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
  }

  private val engineScope = CoroutineScope(SupervisorJob() + ioDispatcher)
  private val schedulerMutex = Mutex()
  private val policyHoldMutex = Mutex()
  private val reconcileMutex = Mutex()
  private val globalRequestMutex = Mutex()
  private val globalActiveRequests = AtomicInteger(0)
  private val globalMaxRequests = AtomicInteger(8)
  private val activeJobs = ConcurrentHashMap<Long, Job>()
  private val taskRateLimiters = ConcurrentHashMap<Long, TokenBucketRateLimiter>()
  private val taskConcurrencyControllers = ConcurrentHashMap<Long, DynamicConcurrencyController>()
  private val activePolicyHolds = ConcurrentHashMap.newKeySet<DownloadHoldReason>()
  private val globalRateLimiter = TokenBucketRateLimiter(0L)
  private val maxChunkRetries = 3
  private val completedThisSession = AtomicInteger(0)
  @Volatile private var hadActiveSinceIdle = false
  @Volatile private var isShutDown = false

  private val _readiness = MutableStateFlow(
    EngineReadiness(
      name = "Download Orchestrator (TDLib Chunks)",
      phaseLabel = "Operational",
      isOperational = true,
      summary = "Aligned offset/limit TDLib chunk engine with fair age-boosted queue, global request & speed limits, category folders, and local SHA-256 verification.",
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
    runCatching {
      val settings = currentSettings()
      val root = downloadRootProvider().apply { mkdirs() }
      val category = DownloadCategoryResolver.resolve(file.mimeType, file.fileName)
      val categoryDir = File(root, category.folderName).apply { mkdirs() }
      val safeFinalName = ChunkPlanner.sanitizeFileName(file.fileName)
      val uniqueTarget = ChunkPlanner.resolveUniqueFile(categoryDir, safeFinalName)
      val finalRelativePath = "${category.folderName}/${uniqueTarget.name}"
      val tempRelativePath = "$finalRelativePath.part"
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
          speedLimitKbps = speedLimitKbps.coerceAtLeast(0),
          maxRetries = settings.retryMaxAttempts,
          destinationRelativePath = finalRelativePath,
          failureReason = initialReason,
          policyHoldReasons = blockingHolds,
          chatId = file.chatId,
          messageId = file.messageId,
          telegramFileId = file.telegramFileId,
          remoteFileId = file.remoteFileId,
          uniqueFileId = file.uniqueFileId,
          tempRelativePath = tempRelativePath,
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
        "Enqueued '${uniqueTarget.name}' [${category.label}] (${file.totalBytes} B, ch=${chunkLimit}, priority=${priority.label})."
      )
      dispatchPendingTasks()
      taskId
    }
  }

  override suspend fun enqueueTask(taskId: Long): Result<Unit> = withContext(ioDispatcher) {
    val task = downloadRepository.getById(taskId)
      ?: return@withContext Result.failure(IllegalArgumentException("Download task #$taskId not found."))
    if (!task.hasTelegramSource) {
      // Queue-only manual metadata tasks stay persisted cleanly without fabricating transfers.
      return@withContext Result.success(Unit)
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
    logger?.info(LogTag.DOWNLOAD, "Paused task #$taskId (partial data & completed chunks preserved).")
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
      task.tempRelativePath?.let { tempRel ->
        PathConfinement.resolveSafeChild(downloadRootProvider(), tempRel).getOrNull()?.let { f ->
          if (f.exists()) f.delete()
        }
      }
    }
    _liveMetrics.update { it - taskId }
    refreshActiveFlag()
    logger?.info(LogTag.DOWNLOAD, "Cancelled task #$taskId and removed temporary .part file.")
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
    val tasks = downloadRepository.tasks.first()
    tasks
      .filter { it.hasTelegramSource && it.status == DownloadStatus.PAUSED }
      .forEach { downloadRepository.updateStatusAndHolds(it.id, DownloadStatus.QUEUED, null, emptySet()) }
    dispatchPendingTasks()
  }

  override suspend fun retryAllFailed() = withContext(ioDispatcher) {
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

      // Ensure distinct contiguous queue orders before swapping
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
    withContext(ioDispatcher) {
      val safeKbps = speedLimitKbps.coerceAtLeast(0)
      downloadRepository.updateSpeedLimit(taskId, safeKbps)
      taskRateLimiters[taskId]?.updateLimitBytesPerSecond(safeKbps * 1024L)
    }
  }

  override suspend fun updateTaskChunkLimit(taskId: Long, chunkLimit: Int) {
    withContext(ioDispatcher) {
      val settings = currentSettings()
      val ceiling = settings.globalMaxChunkRequests.coerceIn(1, 16)
      val safeLimit = chunkLimit.coerceIn(1, ceiling)
      downloadRepository.updateChunkLimit(taskId, safeLimit)
      taskConcurrencyControllers[taskId]?.updateCeiling(safeLimit)
    }
  }

  override suspend fun applySettingsNow() = withContext(ioDispatcher) {
    val settings = currentSettings()
    _isQueuePaused.value = settings.queuePaused
    globalRateLimiter.updateLimitBytesPerSecond(settings.globalSpeedLimitKbps * 1024L)
    globalMaxRequests.set(settings.globalMaxChunkRequests.coerceIn(2, 32))
    dispatchPendingTasks()
  }

  override suspend fun reconcileAfterRestart() = withContext(ioDispatcher) {
    var shouldDispatch = false
    reconcileMutex.withLock {
      val settings = currentSettings()
      _isQueuePaused.value = settings.queuePaused
      globalRateLimiter.updateLimitBytesPerSecond(settings.globalSpeedLimitKbps * 1024L)
      globalMaxRequests.set(settings.globalMaxChunkRequests.coerceIn(2, 32))

      val persistedGlobalHolds = settings.activePolicyHoldReasons - DownloadHoldReason.PROXY_FAILOVER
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
            val activeHolds = persistedGlobalHolds + (task.effectiveHoldReasons - DownloadHoldReason.PROXY_FAILOVER)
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
          // Backfill legacy failureReason-only hold metadata if present without breaking user pauses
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
        "Held $heldCount active transfer(s) during proxy failover ($reason); completed chunks preserved."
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
        // Never touch user-paused tasks (empty effectiveHoldReasons) or tasks held solely for another reason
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
    if (canDispatch) {
      dispatchPendingTasks()
    }
  }

  override suspend fun shutdown() {
    isShutDown = true
    val running = activeJobs.values.toList()
    activeJobs.clear()
    taskRateLimiters.clear()
    taskConcurrencyControllers.clear()
    running.forEach { it.cancel() }
    engineScope.cancel()
    refreshActiveFlag()
  }

  private suspend fun dispatchPendingTasks() {
    if (isShutDown || !engineScope.isActive) return
    schedulerMutex.withLock {
      if (isShutDown || !engineScope.isActive) return
      val settings = currentSettings()
      _isQueuePaused.value = settings.queuePaused
      globalRateLimiter.updateLimitBytesPerSecond(settings.globalSpeedLimitKbps * 1024L)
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
          taskRateLimiters.remove(task.id)
          taskConcurrencyControllers.remove(task.id)
          refreshActiveFlag()
          if (!isShutDown && engineScope.isActive && failoverGate?.isHolding?.value != true) {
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
    val task = downloadRepository.getById(taskId) ?: return
    val accountId = task.accountId ?: run {
      failTask(taskId, "Missing Telegram account binding.")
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

      // 2. Ensure temp .part file path exists safely inside download root
      val root = downloadRootProvider().apply { mkdirs() }
      val finalRel = task.destinationRelativePath.ifBlank { ChunkPlanner.sanitizeFileName(task.fileName) }
      val tempRel = task.tempRelativePath?.takeIf { it.isNotBlank() } ?: "$finalRel.part"
      val partFile = PathConfinement.resolveSafeChild(root, tempRel).getOrElse {
        failTask(taskId, "Unsafe destination path rejected.")
        return
      }
      val finalFile = PathConfinement.resolveSafeChild(root, finalRel).getOrElse {
        failTask(taskId, "Unsafe final path rejected.")
        return
      }
      downloadRepository.updateFilePreparation(taskId, task.totalBytes, tempRel)

      // 3. Load or initialize persistent chunk manifest
      var chunks = downloadRepository.getChunksForTask(taskId)
      if (chunks.isEmpty() && task.totalBytes > 0L) {
        chunks = ChunkPlanner.planChunks(taskId, task.totalBytes)
        downloadRepository.replaceChunksForTask(taskId, chunks)
      }

      // 4. Storage capacity guard before writing remaining bytes
      val alreadyWritten = chunks.filter { it.isComplete }.sumOf { it.length }
      val remainingBytes = (task.totalBytes - alreadyWritten).coerceAtLeast(0L)
      val freeBytes = availableBytesProvider()
      if (freeBytes > 0L && remainingBytes + storageSafetyHeadroomBytes > freeBytes) {
        downloadRepository.updateStatus(
          taskId,
          DownloadStatus.PAUSED,
          "Insufficient storage space (need ${remainingBytes + storageSafetyHeadroomBytes} B, free $freeBytes B)."
        )
        logger?.warn(LogTag.STORAGE, "Paused '${task.fileName}': insufficient disk space.")
        return
      }

      // 5. Ensure pre-sized sparse/random-access .part file exists
      partFile.parentFile?.mkdirs()
      val raf = RandomAccessFile(partFile, "rw")
      val chunkStates = MutableStateFlow(chunks.map { if (it.isComplete) ChunkState.COMPLETED else ChunkState.PENDING })
      val totalWritten = AtomicLong(alreadyWritten)
      val sessionWritten = AtomicLong(0L)
      val lastFlushMillis = AtomicLong(System.currentTimeMillis())
      val speedWindowStartMillis = AtomicLong(System.currentTimeMillis())
      val speedWindowBytes = AtomicLong(0L)
      val taskRateLimiter = TokenBucketRateLimiter(task.speedLimitKbps * 1024L).also {
        taskRateLimiters[taskId] = it
      }
      val concurrencyCtrl = DynamicConcurrencyController(
        maxCeiling = task.chunkLimit.coerceIn(1, settings.globalMaxChunkRequests.coerceIn(1, 16))
      ).also {
        taskConcurrencyControllers[taskId] = it
      }
      val activeWorkers = AtomicLong(0L)
      val dbChunkMutex = Mutex()
      val tdlibPriority = when (task.priority) {
        DownloadPriority.CRITICAL -> 32
        DownloadPriority.HIGH -> 24
        DownloadPriority.NORMAL -> 16
        DownloadPriority.LOW -> 8
      }
      val agingNow = nowMillisProvider()
      val effectiveScore = FairQueueScheduler.effectiveScore(task, agingNow, settings.priorityAgingMinutes)
      val ageBoosted = FairQueueScheduler.isAgeBoosted(task, agingNow, settings.priorityAgingMinutes)

      try {
        downloadRepository.markStartedAt(taskId, startMillis)
        downloadRepository.updateStatus(taskId, DownloadStatus.ACTIVE, null)
        publishMetrics(
          taskId, task.totalBytes, totalWritten.get(), 0L, 0L, 0,
          chunkStates.value, concurrencyCtrl.effectiveLimit, effectiveScore, ageBoosted
        )

        val incomplete = ChunkPlanner.findIncomplete(chunks)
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

          val workerSemaphore = Semaphore(concurrencyCtrl.effectiveLimit)
          coroutineScope {
            val jobs = incomplete.map { chunk ->
              async(ioDispatcher) {
                workerSemaphore.withPermit {
                  ensureActive()
                  // Respect dynamic backoff if concurrency dropped below configured ceiling
                  while (activeWorkers.get() >= concurrencyCtrl.effectiveLimit) {
                    ensureActive()
                    delay(40L)
                  }
                  acquireGlobalRequestSlot()
                  activeWorkers.incrementAndGet()
                  updateChunkState(chunkStates, chunk.chunkIndex, ChunkState.ACTIVE)
                  try {
                    downloadSingleChunk(
                      task = task,
                      accountId = accountId,
                      fileId = activeFileId,
                      ownerId = ownerId,
                      priority = tdlibPriority,
                      chunk = chunk,
                      raf = raf,
                      taskRateLimiter = taskRateLimiter,
                      settings = settings,
                      concurrencyCtrl = concurrencyCtrl,
                      dbChunkMutex = dbChunkMutex,
                      onBytesWritten = { delta ->
                        val writtenNow = totalWritten.addAndGet(delta)
                        val sessionBytes = sessionWritten.addAndGet(delta)
                        val windowed = speedWindowBytes.addAndGet(delta)
                        val now = System.currentTimeMillis()
                        val elapsedFlush = now - lastFlushMillis.get()
                        if (elapsedFlush >= 350L && lastFlushMillis.compareAndSet(lastFlushMillis.get(), now)) {
                          val windowElapsed = (now - speedWindowStartMillis.get()).coerceAtLeast(1L)
                          val currentBps = (windowed * 1000L) / windowElapsed
                          val avgElapsed = (now - startMillis).coerceAtLeast(1L)
                          val avgBps = (sessionBytes * 1000L) / avgElapsed
                          if (windowElapsed >= 2000L) {
                            speedWindowStartMillis.set(now)
                            speedWindowBytes.set(0L)
                          }
                          downloadRepository.updateProgress(taskId, writtenNow, currentBps, avgBps)
                          if (windowElapsed >= 2000L && currentBps > 0L) {
                            val today = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date(nowMillisProvider()))
                            runCatching { statsRepository.recordSpeedSample(today, currentBps) }
                          }
                          publishMetrics(
                            taskId, task.totalBytes, writtenNow, currentBps, avgBps,
                            activeWorkers.get().toInt(), chunkStates.value,
                            concurrencyCtrl.effectiveLimit, effectiveScore, ageBoosted
                          )
                        }
                      },
                      onStorageLow = {
                        downloadRepository.updateStatus(
                          taskId, DownloadStatus.PAUSED, "Insufficient storage space during transfer."
                        )
                      }
                    )
                    updateChunkState(chunkStates, chunk.chunkIndex, ChunkState.COMPLETED)
                    concurrencyCtrl.onChunkSuccess()
                    val avgElapsed = (System.currentTimeMillis() - startMillis).coerceAtLeast(1L)
                    val avgBps = (sessionWritten.get() * 1000L) / avgElapsed
                    publishMetrics(
                      taskId, task.totalBytes, totalWritten.get(),
                      _liveMetrics.value[taskId]?.bytesPerSecond ?: avgBps, avgBps,
                      activeWorkers.get().toInt(), chunkStates.value,
                      concurrencyCtrl.effectiveLimit, effectiveScore, ageBoosted
                    )
                  } catch (ce: CancellationException) {
                    updateChunkState(chunkStates, chunk.chunkIndex, ChunkState.PENDING)
                    throw ce
                  } catch (e: Exception) {
                    updateChunkState(chunkStates, chunk.chunkIndex, ChunkState.FAILED)
                    throw e
                  } finally {
                    activeWorkers.decrementAndGet()
                    releaseGlobalRequestSlot()
                  }
                }
              }
            }
            jobs.awaitAll()
          }
        }
        raf.fd.sync()
      } finally {
        runCatching { raf.close() }
      }

      // 6. Verify chunk range continuity, exact size, compute local SHA-256, atomic rename
      currentCoroutineContext().ensureActive()
      downloadRepository.updateStatus(taskId, DownloadStatus.VERIFYING, null)
      val finalChunks = downloadRepository.getChunksForTask(taskId)
      val sourceForVerify = if ((!partFile.exists() || partFile.length() == 0L) && finalFile.exists() && finalFile.length() == task.totalBytes) {
        finalFile
      } else {
        partFile
      }
      when (val check = FileFinalizer.verifyAndFinalize(sourceForVerify, finalFile, task.totalBytes, finalChunks)) {
        is IntegrityVerificationResult.Verified -> {
          val finalDuration = (System.currentTimeMillis() - startMillis).coerceAtLeast(1L)
          val finalAvgBps = (sessionWritten.get() * 1000L) / finalDuration
          // Reclaim redundant TDLib cache copy only when no sibling lease depends on activeFileId
          if (leaseAcquired && !leaseReleased) {
            withContext(NonCancellable) {
              runCatching {
                gateway.releaseFileDownloadLease(
                  accountId = accountId,
                  fileId = activeFileId,
                  ownerId = ownerId,
                  deleteCachedIfIdle = true
                )
              }
            }
            leaseReleased = true
          }
          downloadRepository.markCompleted(
            id = taskId,
            finalBytes = check.finalSizeBytes,
            finalRelativePath = finalRel,
            sha256 = check.localSha256Hex,
            integrityNote = check.note
          )
          downloadRepository.updateProgress(taskId, check.finalSizeBytes, 0L, finalAvgBps)

          val configuredTreeUri = currentSettings().categorySafTreeUris[task.category]
          val copyHook = onPostFinalizeCategoryCopy
          if (!configuredTreeUri.isNullOrBlank() && copyHook != null) {
            runCatching {
              val copiedUri = copyHook(task, finalFile, configuredTreeUri)
              if (!copiedUri.isNullOrBlank()) {
                downloadRepository.updateExportedSafUri(taskId, copiedUri)
              }
            }.onFailure { err ->
              logger?.warn(LogTag.STORAGE, "Optional SAF category copy skipped for '${finalFile.name}': ${err.message}")
            }
          }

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
            message = "Completed '${finalFile.name}' (${check.finalSizeBytes} B, local SHA-256=${check.localSha256Hex.take(12)}…).",
            diagnosticContext = "taskId=$taskId, durationMs=$finalDuration, avgBps=$finalAvgBps"
          )
        }
        is IntegrityVerificationResult.Failed -> {
          failTask(taskId, check.reason, task.fileName)
          recordDailyStat(bytesDelta = 0L, completedDelta = 0, failedDelta = 1)
        }
      }
    } catch (_: CancellationException) {
      // Status already set by pauseTask / cancelTask / pauseAll / holdForProxyFailover / holdByPolicy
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

  private fun taskOwnerId(taskId: Long): String = "task:$taskId"

  private suspend fun downloadSingleChunk(
    task: DownloadTaskModel,
    accountId: Long,
    fileId: Int,
    ownerId: String,
    priority: Int,
    chunk: DownloadChunkModel,
    raf: RandomAccessFile,
    taskRateLimiter: TokenBucketRateLimiter,
    settings: AppSettings,
    concurrencyCtrl: DynamicConcurrencyController,
    dbChunkMutex: Mutex,
    onBytesWritten: suspend (Long) -> Unit,
    onStorageLow: suspend () -> Unit
  ) {
    val channel = raf.channel
    var attempt = 0
    while (true) {
      currentCoroutineContext().ensureActive()
      failoverGate?.awaitReadyIfHolding()
      try {
        // Re-check disk headroom before writing chunk
        val freeBytes = availableBytesProvider()
        if (freeBytes > 0L && chunk.length + storageSafetyHeadroomBytes > freeBytes) {
          onStorageLow()
          throw StorageExhaustedException("Insufficient storage space (${freeBytes} B free).")
        }

        // Coordinate with per-file TDLib driver so concurrent chunks coalesce without canceling each other
        gateway.downloadRange(
          accountId = accountId,
          fileId = fileId,
          priority = priority,
          offset = chunk.startOffset,
          limit = chunk.length,
          ownerId = ownerId
        ).getOrThrow()

        // Copy range into our .part file using bounded 128 KiB reads and positional FileChannel writes
        var cursor = 0L
        while (cursor < chunk.length) {
          currentCoroutineContext().ensureActive()
          failoverGate?.awaitReadyIfHolding()
          val want = minOf(ChunkPlanner.READ_BUFFER_BYTES.toLong(), chunk.length - cursor).toInt()
          val bytes = gateway.readRangePart(
            accountId = accountId,
            fileId = fileId,
            offset = chunk.startOffset + cursor,
            count = want
          ).getOrThrow()

          if (bytes.isEmpty()) {
            throw IllegalStateException("Empty read returned for chunk #${chunk.chunkIndex} at offset ${chunk.startOffset + cursor}.")
          }

          globalRateLimiter.acquire(bytes.size)
          taskRateLimiter.acquire(bytes.size)

          val buf = ByteBuffer.wrap(bytes)
          var localPos = chunk.startOffset + cursor
          while (buf.hasRemaining()) {
            val wrote = channel.write(buf, localPos)
            localPos += wrote
          }

          cursor += bytes.size
          failoverGate?.onBytesTransferred(bytes.size.toLong())
          onBytesWritten(bytes.size.toLong())
        }

        // Persist completed chunk immediately so it is never re-downloaded on crash/pause
        dbChunkMutex.withLock {
          downloadRepository.updateChunkProgress(
            taskId = task.id,
            chunkIndex = chunk.chunkIndex,
            writtenBytes = chunk.length,
            isComplete = true,
            verified = true,
            error = null
          )
        }
        return
      } catch (ce: CancellationException) {
        throw ce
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
        if (msg.contains("FLOOD_WAIT", ignoreCase = true)) {
          concurrencyCtrl.onRateLimited()
        } else {
          concurrencyCtrl.onTransientFailure()
        }
        dbChunkMutex.withLock {
          downloadRepository.incrementChunkRetry(task.id, chunk.chunkIndex, msg.take(180))
        }
        if (attempt > maxChunkRetries) {
          throw IllegalStateException("Chunk #${chunk.chunkIndex} failed after $attempt attempts: $msg", e)
        }
        val waitMs = ChunkPlanner.computeBackoffDelayMs(settings.retryBackoffMode, attempt, baseMs = 500L, capMs = 8000L)
        delay(waitMs)
      }
    }
  }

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
    else -> DownloadHoldReason.PROXY_FAILOVER
  }

  private fun prefixForHoldReason(reason: DownloadHoldReason): String = when (reason) {
    DownloadHoldReason.BATTERY_SAVER -> "Held for Battery Saver: "
    DownloadHoldReason.DAILY_LIMIT -> "Held for daily transfer limit: "
    DownloadHoldReason.SCHEDULE_WINDOW -> "Held by schedule policy: "
    DownloadHoldReason.CONDITION -> "Held for download condition: "
    DownloadHoldReason.PROXY_FAILOVER -> FAILOVER_HOLD_PREFIX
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
    isAgeBoosted: Boolean
  ) {
    val remaining = (totalBytes - writtenBytes).coerceAtLeast(0L)
    val speedForEta = if (bytesPerSecond > 0L) bytesPerSecond else averageBytesPerSecond
    val eta = if (speedForEta > 0L) remaining / speedForEta else null
    _liveMetrics.update { map ->
      map + (taskId to TransferMetrics(
        taskId = taskId,
        bytesPerSecond = bytesPerSecond,
        averageBytesPerSecond = averageBytesPerSecond,
        etaSeconds = eta,
        activeChunkWorkers = activeWorkers,
        chunksCompleted = states.count { it == ChunkState.COMPLETED },
        chunksTotal = states.size,
        effectiveConcurrency = effectiveConcurrency,
        effectivePriorityScore = effectivePriorityScore,
        isAgeBoosted = isAgeBoosted,
        chunkStates = states
      ))
    }
  }

  private fun clearMetricsSpeed(taskId: Long) {
    _liveMetrics.update { map ->
      val existing = map[taskId] ?: return@update map
      map + (taskId to existing.copy(bytesPerSecond = 0L, etaSeconds = null, activeChunkWorkers = 0))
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
  private class FailoverInterruptedException(message: String) : Exception(message)
}
