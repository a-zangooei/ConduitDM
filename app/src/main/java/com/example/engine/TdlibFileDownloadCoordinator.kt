package com.example.engine

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong

/**
 * Snapshot of TDLib local file download state extracted from [org.drinkless.tdlib.TdApi.File]
 * or simulated in deterministic concurrency tests.
 */
data class TdFileSnapshot(
  val fileId: Int,
  val totalSize: Long,
  val path: String = "",
  val canBeDownloaded: Boolean = true,
  val canBeDeleted: Boolean = true,
  val isDownloadingActive: Boolean = false,
  val isDownloadingCompleted: Boolean = false,
  val downloadOffset: Long = 0L,
  val downloadedPrefixSize: Long = 0L,
  val downloadedSize: Long = 0L
)

/**
 * Minimal abstraction over TDLib file RPCs so [TdlibFileDownloadCoordinator] can be driven
 * both by live JNI [org.drinkless.tdlib.Client] and by strict rule-enforcing fake clients in tests.
 */
interface TdlibFileClient {
  suspend fun downloadFile(
    fileId: Int,
    priority: Int,
    offset: Long,
    limit: Long,
    synchronous: Boolean
  ): Result<TdFileSnapshot>

  suspend fun cancelDownloadFile(fileId: Int, onlyIfPending: Boolean): Result<Unit>
  suspend fun getFile(fileId: Int): Result<TdFileSnapshot>
  suspend fun readFilePart(fileId: Int, offset: Long, count: Int): Result<ByteArray>
  suspend fun deleteFile(fileId: Int): Result<Unit>
}

/**
 * Coordinates all TDLib file transfer operations per `fileId` inside an account session:
 *
 * 1. **Single Active DownloadFile Per File**: Never issues overlapping `DownloadFile` RPCs
 *    for the same `fileId`. Supports sequential bounded chunk requests (`offset`, `limit`)
 *    for single-copy downloads while keeping distinct files completely concurrent.
 * 2. **Strict Range Readiness**: A chunk `[offset, offset + limit)` is satisfied only when
 *    covered by `[downloadOffset, downloadOffset + downloadedPrefixSize)` or when
 *    `isDownloadingCompleted == true` — never from `downloadedSize` alone.
 * 3. **Lease-Counted Ownership**: Each task acquires a task-scoped lease (`ownerId`). Pausing or
 *    canceling one task revokes only its own lease and waiters; `CancelDownloadFile` (and optional
 *    `DeleteFile`) is issued only when the last lease on that `fileId` drops.
 */
class TdlibFileDownloadCoordinator(
  private val client: TdlibFileClient,
  private val dispatcher: CoroutineDispatcher = Dispatchers.IO,
  private val pollIntervalMs: Long = 250L,
  private val graceWaitMs: Long = 80L,
  private val stopTimeoutMs: Long = 2_000L
) {
  private val coordinatorScope = CoroutineScope(SupervisorJob() + dispatcher)
  // Lock ordering invariant: ALWAYS acquire entriesMutex before entry.stateMutex (never reverse).
  private val entriesMutex = Mutex()
  private val entries = ConcurrentHashMap<Int, FileEntry>()
  private val waiterSeq = AtomicLong(0L)
  @Volatile
  private var isShutDown = false

  private data class LeaseInfo(
    val ownerId: String,
    val priority: Int,
    val primeOffset: Long? = null
  )

  private data class RangeWaiter(
    val id: Long,
    val ownerId: String,
    val offset: Long,
    val limit: Long,
    val bounded: Boolean,
    val deferred: CompletableDeferred<TdFileSnapshot>
  )

  private data class StartArgs(
    val priority: Int,
    val offset: Long,
    val limit: Long
  )

  private class FileEntry(val fileId: Int) {
    val stateMutex = Mutex()
    val leases = mutableMapOf<String, LeaseInfo>()
    val waiters = mutableListOf<RangeWaiter>()
    val releaseFences = mutableListOf<CompletableDeferred<Unit>>()
    var deleteRequestedWhenIdle: Boolean = false
    var pendingCancelWhenIdle: Boolean = false
    var snapshot: TdFileSnapshot? = null
    var updateSeq: Long = 0L
    var activeAttemptStartedDownload: Boolean = false
    var sawDownloadingActiveInAttempt: Boolean = false
    var activeAttemptOffset: Long = 0L
    var activeAttemptLimit: Long = 0L
    var probedInitialFileState: Boolean = false
    var driverJob: Job? = null
    val wakeChannel = Channel<Unit>(Channel.CONFLATED)
  }

  fun onFileUpdate(snapshot: TdFileSnapshot) {
    if (isShutDown) return
    coordinatorScope.launch {
      onFileUpdateSuspending(snapshot)
    }
  }

  /**
   * Synchronous-friendly update ingestion hook useful in deterministic tests or ordered callbacks.
   */
  suspend fun onFileUpdateSuspending(snapshot: TdFileSnapshot) {
    if (isShutDown) return
    val entry = entries[snapshot.fileId] ?: return
    applyFileUpdate(entry, snapshot)
  }

  private suspend fun applyFileUpdate(entry: FileEntry, incoming: TdFileSnapshot) {
    entry.stateMutex.withLock {
      entry.updateSeq++
      entry.snapshot = incoming
      if (incoming.isDownloadingActive) {
        entry.sawDownloadingActiveInAttempt = true
      }
      completeSatisfiedWaitersLocked(entry, incoming)
      entry.wakeChannel.trySend(Unit)
    }
  }

  suspend fun getFileSnapshot(fileId: Int): Result<TdFileSnapshot> {
    if (isShutDown) {
      return Result.failure(IllegalStateException("Telegram session is closed."))
    }
    val res = client.getFile(fileId)
    res.onSuccess { snap ->
      val entry = entries[fileId]
      if (entry != null) {
        applyFileUpdate(entry, snap)
      }
    }
    return res
  }

  suspend fun acquireLease(
    fileId: Int,
    ownerId: String,
    priority: Int,
    initialStreamOffset: Long = 0L
  ): Result<Unit> {
    if (isShutDown) {
      return Result.failure(IllegalStateException("Telegram file coordinator is shut down."))
    }
    val safePriority = priority.coerceIn(1, 32)
    val safeInitial = initialStreamOffset.coerceAtLeast(0L)
    entriesMutex.withLock {
      val entry = entries.getOrPut(fileId) { FileEntry(fileId) }
      entry.stateMutex.withLock {
        entry.pendingCancelWhenIdle = false
        entry.deleteRequestedWhenIdle = false
        val existing = entry.leases[ownerId]
        val nextPrime = if (existing == null) safeInitial else existing.primeOffset
        entry.leases[ownerId] = LeaseInfo(
          ownerId = ownerId,
          priority = maxOf(existing?.priority ?: 0, safePriority),
          primeOffset = nextPrime
        )
        ensureDriverLocked(entry)
        entry.wakeChannel.trySend(Unit)
      }
    }
    return Result.success(Unit)
  }

  /**
   * Drives a single sequential bounded `DownloadFile(offset, limit, synchronous = false)` request
   * for the specified chunk and returns the live [TdFileSnapshot] once the range is covered by
   * `[downloadOffset, downloadOffset + downloadedPrefixSize)` or `isDownloadingCompleted`.
   */
  suspend fun downloadChunk(
    fileId: Int,
    priority: Int,
    offset: Long,
    limit: Long,
    ownerId: String = DEFAULT_LEGACY_OWNER
  ): Result<TdFileSnapshot> =
    waitForRangeInternal(
      fileId = fileId,
      priority = priority,
      offset = offset,
      limit = limit,
      ownerId = ownerId,
      bounded = limit > 0L
    )

  suspend fun awaitRange(
    fileId: Int,
    priority: Int,
    offset: Long,
    limit: Long,
    ownerId: String = DEFAULT_LEGACY_OWNER
  ): Result<Unit> =
    waitForRangeInternal(
      fileId = fileId,
      priority = priority,
      offset = offset,
      limit = limit,
      ownerId = ownerId,
      bounded = false
    ).map { }

  private suspend fun waitForRangeInternal(
    fileId: Int,
    priority: Int,
    offset: Long,
    limit: Long,
    ownerId: String,
    bounded: Boolean
  ): Result<TdFileSnapshot> {
    if (isShutDown) {
      return Result.failure(IllegalStateException("Telegram session is closed."))
    }
    val safeOffset = offset.coerceAtLeast(0L)
    val safeLimit = limit.coerceAtLeast(0L)
    val safePriority = priority.coerceIn(1, 32)

    val waiterId = waiterSeq.incrementAndGet()
    val deferred = CompletableDeferred<TdFileSnapshot>()
    var boundEntry: FileEntry? = null

    val immediateSnapshot: TdFileSnapshot? = entriesMutex.withLock {
      val entry = entries.getOrPut(fileId) { FileEntry(fileId) }
      boundEntry = entry
      entry.stateMutex.withLock {
        entry.pendingCancelWhenIdle = false
        entry.deleteRequestedWhenIdle = false
        val existingLease = entry.leases[ownerId]
        val updatedPrime = existingLease?.primeOffset?.let { prime ->
          if (safeOffset <= prime) null else prime
        }
        entry.leases[ownerId] = LeaseInfo(
          ownerId = ownerId,
          priority = maxOf(existingLease?.priority ?: 0, safePriority),
          primeOffset = updatedPrime
        )

        val snap = entry.snapshot
        if (snap != null && isRangeSatisfied(snap, safeOffset, safeLimit)) {
          snap
        } else {
          entry.waiters.add(
            RangeWaiter(
              id = waiterId,
              ownerId = ownerId,
              offset = safeOffset,
              limit = safeLimit,
              bounded = bounded,
              deferred = deferred
            )
          )
          ensureDriverLocked(entry)
          entry.wakeChannel.trySend(Unit)
          null
        }
      }
    }

    if (immediateSnapshot != null) {
      return Result.success(immediateSnapshot)
    }

    return try {
      Result.success(deferred.await())
    } catch (ce: CancellationException) {
      boundEntry?.let { removeWaiter(it, waiterId) }
      throw ce
    } catch (t: Throwable) {
      Result.failure(t)
    }
  }

  suspend fun readRangePart(fileId: Int, offset: Long, count: Int): Result<ByteArray> {
    if (isShutDown) {
      return Result.failure(IllegalStateException("Telegram session is closed."))
    }
    return client.readFilePart(fileId, offset.coerceAtLeast(0L), count.coerceAtLeast(1))
  }

  suspend fun releaseLease(
    fileId: Int,
    ownerId: String,
    deleteCachedIfIdle: Boolean = false
  ): Result<Unit> {
    val fence = CompletableDeferred<Unit>()
    var needWait = false

    entriesMutex.withLock {
      val entry = entries[fileId] ?: run {
        if (deleteCachedIfIdle && !isShutDown) {
          return client.deleteFile(fileId)
        }
        return Result.success(Unit)
      }

      entry.stateMutex.withLock {
        entry.leases.remove(ownerId)
        val toCancel = entry.waiters.filter { it.ownerId == ownerId }
        if (toCancel.isNotEmpty()) {
          entry.waiters.removeAll { it.ownerId == ownerId }
          toCancel.forEach {
            it.deferred.cancel(CancellationException("Download lease released for $ownerId"))
          }
        }

        if (entry.leases.isEmpty() && entry.waiters.isEmpty()) {
          if (deleteCachedIfIdle) {
            entry.deleteRequestedWhenIdle = true
          }
          entry.pendingCancelWhenIdle = true
          if (entry.driverJob?.isActive == true || entry.snapshot?.isDownloadingActive == true || deleteCachedIfIdle) {
            entry.releaseFences.add(fence)
            ensureDriverLocked(entry)
            entry.wakeChannel.trySend(Unit)
            needWait = true
          }
        }
      }
    }

    if (needWait) {
      withTimeoutOrNull(stopTimeoutMs) {
        fence.await()
      }
    }
    return Result.success(Unit)
  }

  suspend fun cancelLegacyDownload(fileId: Int): Result<Unit> {
    val hasEntry = entriesMutex.withLock { entries.containsKey(fileId) }
    if (!hasEntry) {
      return client.cancelDownloadFile(fileId, false)
    }
    return releaseLease(fileId, DEFAULT_LEGACY_OWNER, deleteCachedIfIdle = false)
  }

  suspend fun deleteCachedFileIfIdle(fileId: Int): Result<Unit> {
    val fence = CompletableDeferred<Unit>()
    var blockedByActiveLease = false
    var needDriverDelete = false
    var missingEntry = false

    entriesMutex.withLock {
      val entry = entries[fileId]
      if (entry == null) {
        missingEntry = true
      } else {
        entry.stateMutex.withLock {
          if (entry.leases.isNotEmpty() || entry.waiters.isNotEmpty()) {
            blockedByActiveLease = true
          } else {
            entry.deleteRequestedWhenIdle = true
            entry.releaseFences.add(fence)
            ensureDriverLocked(entry)
            entry.wakeChannel.trySend(Unit)
            needDriverDelete = true
          }
        }
      }
    }

    if (missingEntry) {
      return client.deleteFile(fileId)
    }
    if (blockedByActiveLease) {
      return Result.success(Unit)
    }
    if (needDriverDelete) {
      withTimeoutOrNull(stopTimeoutMs) {
        fence.await()
      }
    }
    return Result.success(Unit)
  }

  fun activeLeaseCount(fileId: Int): Int =
    entries[fileId]?.leases?.size ?: 0

  suspend fun shutdown() {
    isShutDown = true
    val snapshotEntries = entriesMutex.withLock {
      val list = entries.values.toList()
      entries.clear()
      list
    }
    for (entry in snapshotEntries) {
      entry.stateMutex.withLock {
        val err = IllegalStateException("Telegram session closed.")
        failAllWaitersLocked(entry, err)
        entry.leases.clear()
        completeAllFencesLocked(entry)
        entry.driverJob?.cancel()
        entry.driverJob = null
      }
    }
    coordinatorScope.cancel()
  }

  private suspend fun removeWaiter(entry: FileEntry, waiterId: Long) {
    entry.stateMutex.withLock {
      val removed = entry.waiters.removeAll { it.id == waiterId }
      if (removed) {
        entry.wakeChannel.trySend(Unit)
      }
    }
  }

  private fun ensureDriverLocked(entry: FileEntry) {
    if (isShutDown || !coordinatorScope.isActive) return
    val current = entry.driverJob
    if (current != null && current.isActive) return
    entry.driverJob = coordinatorScope.launch {
      runDriver(entry)
    }
  }

  private suspend fun runDriver(entry: FileEntry) {
    val myJob = currentCoroutineContext()[Job]
    try {
      while (coordinatorScope.isActive && !isShutDown) {
        var needInitialProbe = false
        var needCancelAndDelete = false
        var needCancelOnly = false
        var startDownloadArgs: StartArgs? = null
        var needRepositionCancel = false
        var waitForActiveProgress = false
        var waitForNextSignal = false
        var shouldExit = false

        entry.stateMutex.withLock {
          val snap = entry.snapshot
          if (snap != null) {
            completeSatisfiedWaitersLocked(entry, snap)
          }

          val hasWaiters = entry.waiters.isNotEmpty()
          val hasLeases = entry.leases.isNotEmpty()

          if (!hasLeases && !hasWaiters) {
            when {
              entry.deleteRequestedWhenIdle -> needCancelAndDelete = true
              entry.pendingCancelWhenIdle && (snap?.isDownloadingActive == true) -> needCancelOnly = true
              else -> {
                entry.pendingCancelWhenIdle = false
                completeAllFencesLocked(entry)
                if (snap?.isDownloadingActive != true) {
                  entry.driverJob = null
                  shouldExit = true
                }
              }
            }
          } else {
            if (hasLeases) {
              entry.pendingCancelWhenIdle = false
              entry.deleteRequestedWhenIdle = false
              completeAllFencesLocked(entry)
            }

            if (!hasWaiters) {
              waitForNextSignal = true
            } else if (!entry.probedInitialFileState && snap == null) {
              needInitialProbe = true
            } else if (snap != null && !snap.canBeDownloaded && !snap.isDownloadingCompleted) {
              failAllWaitersLocked(
                entry,
                IllegalStateException("Telegram file #${entry.fileId} cannot be downloaded.")
              )
            } else if (snap != null && snap.isDownloadingActive) {
              val targetStart = computeTargetStartOffsetLocked(entry)
              val primaryWaiter = entry.waiters.minByOrNull { it.offset }
              val boundedMismatch = entry.activeAttemptLimit > 0L && primaryWaiter != null && (
                (primaryWaiter.offset + primaryWaiter.limit) > (entry.activeAttemptOffset + entry.activeAttemptLimit) ||
                  primaryWaiter.offset < entry.activeAttemptOffset
                )
              if (snap.downloadOffset > targetStart || boundedMismatch) {
                needRepositionCancel = true
              } else {
                waitForActiveProgress = true
              }
            } else if (entry.activeAttemptStartedDownload && entry.sawDownloadingActiveInAttempt) {
              val nextArgs = computeNextStartArgsLocked(entry)
              val targetStart = nextArgs.offset
              val reachedTail = snap != null && snap.totalSize > 0L &&
                (snap.isDownloadingCompleted || (snap.downloadOffset + snap.downloadedPrefixSize) >= snap.totalSize)
              val previousBoundedEnded = entry.activeAttemptLimit > 0L && snap != null &&
                (snap.downloadOffset + snap.downloadedPrefixSize) >= (entry.activeAttemptOffset + entry.activeAttemptLimit)
              val waiterMovedBeyondPrevious = entry.activeAttemptLimit > 0L && (
                targetStart != entry.activeAttemptOffset || nextArgs.limit != entry.activeAttemptLimit
                )
              if ((reachedTail && targetStart < snap.downloadOffset) || (previousBoundedEnded && waiterMovedBeyondPrevious)) {
                entry.activeAttemptStartedDownload = false
                entry.sawDownloadingActiveInAttempt = false
                startDownloadArgs = nextArgs
              } else {
                entry.activeAttemptStartedDownload = false
                entry.sawDownloadingActiveInAttempt = false
                failAllWaitersLocked(
                  entry,
                  IllegalStateException("Telegram download stopped before completing requested byte range.")
                )
              }
            } else {
              startDownloadArgs = computeNextStartArgsLocked(entry)
            }
          }
        }

        if (shouldExit) {
          var exitedCleanly = false
          entriesMutex.withLock {
            entry.stateMutex.withLock {
              val stillIdle = entry.leases.isEmpty() &&
                entry.waiters.isEmpty() &&
                !entry.deleteRequestedWhenIdle &&
                !entry.pendingCancelWhenIdle
              if (stillIdle) {
                if (entry.snapshot?.isDownloadingCompleted != true) {
                  entries.remove(entry.fileId, entry)
                }
                exitedCleanly = true
              } else {
                ensureDriverLocked(entry)
              }
            }
          }
          if (exitedCleanly) return
          continue
        }

        when {
          needCancelAndDelete -> {
            if (entry.snapshot?.isDownloadingActive == true) {
              runCatching { client.cancelDownloadFile(entry.fileId, false) }
              awaitStopped(entry)
            }
            runCatching { client.deleteFile(entry.fileId) }
            entry.stateMutex.withLock {
              entry.deleteRequestedWhenIdle = false
              entry.pendingCancelWhenIdle = false
              entry.activeAttemptStartedDownload = false
              entry.sawDownloadingActiveInAttempt = false
              entry.activeAttemptOffset = 0L
              entry.activeAttemptLimit = 0L
              entry.snapshot = null
              entry.probedInitialFileState = false
              completeAllFencesLocked(entry)
            }
          }

          needCancelOnly -> {
            runCatching { client.cancelDownloadFile(entry.fileId, false) }
            awaitStopped(entry)
            entry.stateMutex.withLock {
              entry.pendingCancelWhenIdle = false
              entry.activeAttemptStartedDownload = false
              entry.sawDownloadingActiveInAttempt = false
              entry.activeAttemptOffset = 0L
              entry.activeAttemptLimit = 0L
              completeAllFencesLocked(entry)
            }
          }

          needRepositionCancel -> {
            runCatching { client.cancelDownloadFile(entry.fileId, false) }
            awaitStopped(entry)
            entry.stateMutex.withLock {
              entry.activeAttemptStartedDownload = false
              entry.sawDownloadingActiveInAttempt = false
              entry.activeAttemptOffset = 0L
              entry.activeAttemptLimit = 0L
            }
          }

          needInitialProbe -> {
            val probe = client.getFile(entry.fileId)
            entry.stateMutex.withLock {
              entry.probedInitialFileState = true
              probe.onSuccess { snap ->
                entry.snapshot = snap
                if (snap.isDownloadingActive) {
                  entry.activeAttemptStartedDownload = true
                  entry.sawDownloadingActiveInAttempt = true
                }
                completeSatisfiedWaitersLocked(entry, snap)
              }
            }
          }

          startDownloadArgs != null -> {
            val args = startDownloadArgs
            val seqBeforeRpc = entry.stateMutex.withLock {
              entry.activeAttemptStartedDownload = true
              entry.sawDownloadingActiveInAttempt = false
              entry.activeAttemptOffset = args.offset
              entry.activeAttemptLimit = args.limit
              entry.updateSeq
            }
            val res = client.downloadFile(
              fileId = entry.fileId,
              priority = args.priority,
              offset = args.offset,
              limit = args.limit,
              synchronous = false
            )
            res.fold(
              onSuccess = { returnedSnap ->
                var needGraceWait = false
                entry.stateMutex.withLock {
                  val currentSnap = entry.snapshot
                  val merged = if (entry.updateSeq != seqBeforeRpc && currentSnap != null) {
                    if (returnedSnap.isDownloadingCompleted && !currentSnap.isDownloadingCompleted) returnedSnap else currentSnap
                  } else {
                    returnedSnap
                  }
                  entry.snapshot = merged
                  completeSatisfiedWaitersLocked(entry, merged)
                  if (merged.isDownloadingActive) {
                    entry.sawDownloadingActiveInAttempt = true
                  } else if (entry.waiters.isNotEmpty()) {
                    if (!merged.canBeDownloaded && !merged.isDownloadingCompleted) {
                      entry.activeAttemptStartedDownload = false
                      failAllWaitersLocked(
                        entry,
                        IllegalStateException("Telegram file #${entry.fileId} cannot be downloaded.")
                      )
                    } else {
                      needGraceWait = true
                    }
                  } else {
                    entry.activeAttemptStartedDownload = false
                  }
                }
                if (needGraceWait) {
                  withTimeoutOrNull(graceWaitMs) { entry.wakeChannel.receive() }
                  val alreadyActiveOrDone = entry.stateMutex.withLock {
                    val cur = entry.snapshot
                    entry.waiters.isEmpty() || (cur?.isDownloadingActive == true)
                  }
                  if (!alreadyActiveOrDone) {
                    val probe = client.getFile(entry.fileId).getOrNull()
                    entry.stateMutex.withLock {
                      if (probe != null) {
                        entry.snapshot = probe
                        completeSatisfiedWaitersLocked(entry, probe)
                      }
                      val cur = entry.snapshot
                      if (entry.waiters.isNotEmpty() && cur != null && !cur.isDownloadingActive) {
                        val reachedTail = cur.totalSize > 0L &&
                          (cur.isDownloadingCompleted || (cur.downloadOffset + cur.downloadedPrefixSize) >= cur.totalSize)
                        val targetStart = computeTargetStartOffsetLocked(entry)
                        if (reachedTail && targetStart < cur.downloadOffset) {
                          entry.activeAttemptStartedDownload = false
                          entry.sawDownloadingActiveInAttempt = false
                        } else {
                          entry.activeAttemptStartedDownload = false
                          entry.sawDownloadingActiveInAttempt = false
                          failAllWaitersLocked(
                            entry,
                            IllegalStateException("Telegram download did not start for requested range.")
                          )
                        }
                      } else if (cur?.isDownloadingActive == true) {
                        entry.sawDownloadingActiveInAttempt = true
                      }
                    }
                  }
                }
              },
              onFailure = { err ->
                entry.stateMutex.withLock {
                  entry.activeAttemptStartedDownload = false
                  entry.sawDownloadingActiveInAttempt = false
                  entry.activeAttemptOffset = 0L
                  entry.activeAttemptLimit = 0L
                  failAllWaitersLocked(entry, err)
                }
              }
            )
          }

          waitForActiveProgress -> {
            val signaled = withTimeoutOrNull(pollIntervalMs) { entry.wakeChannel.receive() }
            if (signaled == null) {
              val probe = client.getFile(entry.fileId).getOrNull()
              if (probe != null) {
                entry.stateMutex.withLock {
                  entry.snapshot = probe
                  completeSatisfiedWaitersLocked(entry, probe)
                }
              }
            }
          }

          waitForNextSignal -> {
            entry.wakeChannel.receive()
          }
        }
      }
    } finally {
      entry.stateMutex.withLock {
        if (entry.driverJob === myJob) {
          entry.driverJob = null
        }
        completeAllFencesLocked(entry)
      }
    }
  }

  private suspend fun awaitStopped(entry: FileEntry) {
    val deadline = System.currentTimeMillis() + stopTimeoutMs
    while (System.currentTimeMillis() < deadline) {
      val stillActive = entry.stateMutex.withLock {
        entry.snapshot?.isDownloadingActive == true
      }
      if (!stillActive) return
      val signaled = withTimeoutOrNull(45L) { entry.wakeChannel.receive() }
      if (signaled == null) {
        val probe = client.getFile(entry.fileId).getOrNull()
        if (probe != null) {
          entry.stateMutex.withLock {
            entry.snapshot = probe
          }
          if (!probe.isDownloadingActive) return
        } else {
          delay(25L)
        }
      }
    }
    entry.stateMutex.withLock {
      val cur = entry.snapshot
      if (cur != null && cur.isDownloadingActive) {
        entry.snapshot = cur.copy(isDownloadingActive = false)
      }
    }
  }

  private fun completeSatisfiedWaitersLocked(entry: FileEntry, snap: TdFileSnapshot) {
    if (entry.waiters.isEmpty()) return
    val iter = entry.waiters.iterator()
    while (iter.hasNext()) {
      val waiter = iter.next()
      if (isRangeSatisfied(snap, waiter.offset, waiter.limit)) {
        iter.remove()
        waiter.deferred.complete(snap)
      }
    }
  }

  private fun failAllWaitersLocked(entry: FileEntry, err: Throwable) {
    if (entry.waiters.isEmpty()) return
    val copy = entry.waiters.toList()
    entry.waiters.clear()
    copy.forEach { it.deferred.completeExceptionally(err) }
  }

  private fun completeAllFencesLocked(entry: FileEntry) {
    if (entry.releaseFences.isEmpty()) return
    val copy = entry.releaseFences.toList()
    entry.releaseFences.clear()
    copy.forEach { it.complete(Unit) }
  }

  private fun computeTargetStartOffsetLocked(entry: FileEntry): Long {
    val waiterMin = entry.waiters.minOfOrNull { it.offset } ?: 0L
    val primeMin = entry.leases.values.mapNotNull { it.primeOffset }.minOrNull()
    return if (primeMin != null && primeMin < waiterMin) primeMin else waiterMin
  }

  private fun computeNextStartArgsLocked(entry: FileEntry): StartArgs {
    val priority = computePriorityLocked(entry)
    val primary = entry.waiters.minByOrNull { it.offset }
    if (primary != null && primary.bounded && primary.limit > 0L) {
      return StartArgs(
        priority = priority,
        offset = primary.offset,
        limit = primary.limit
      )
    }
    return StartArgs(
      priority = priority,
      offset = computeTargetStartOffsetLocked(entry),
      limit = 0L
    )
  }

  private fun computePriorityLocked(entry: FileEntry): Int =
    entry.leases.values.maxOfOrNull { it.priority }?.coerceIn(1, 32) ?: 16

  companion object {
    const val DEFAULT_LEGACY_OWNER = "legacy"

    /**
     * Checks whether `[offset, offset + limit)` is truly downloaded contiguously.
     * Distinguishes `downloadOffset + downloadedPrefixSize` from total non-contiguous `downloadedSize`.
     */
    fun isRangeSatisfied(snapshot: TdFileSnapshot, offset: Long, limit: Long): Boolean {
      val reqStart = offset.coerceAtLeast(0L)
      val total = snapshot.totalSize.coerceAtLeast(0L)
      val effectiveEnd = when {
        limit <= 0L && total > 0L -> total
        limit <= 0L -> Long.MAX_VALUE
        total > 0L -> minOf(reqStart + limit, total)
        else -> reqStart + limit
      }
      if (effectiveEnd <= reqStart) return true
      if (snapshot.isDownloadingCompleted) return true
      val prefixStart = snapshot.downloadOffset.coerceAtLeast(0L)
      val prefixEnd = prefixStart + snapshot.downloadedPrefixSize.coerceAtLeast(0L)
      return prefixStart <= reqStart && prefixEnd >= effectiveEnd
    }
  }
}
