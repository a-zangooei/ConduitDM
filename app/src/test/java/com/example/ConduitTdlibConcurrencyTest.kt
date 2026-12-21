package com.example

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.ConduitDatabase
import com.example.data.repository.DownloadHistoryRepository
import com.example.data.repository.DownloadRepository
import com.example.data.repository.SettingsRepository
import com.example.data.repository.StatsRepository
import com.example.domain.model.AppSettings
import com.example.domain.model.DownloadPriority
import com.example.domain.model.DownloadStatus
import com.example.domain.model.DownloadTaskModel
import com.example.domain.model.ResolvedTelegramFile
import com.example.domain.model.SavedMediaItem
import com.example.domain.util.ChunkPlanner
import com.example.engine.TdFileSnapshot
import com.example.engine.TdlibFileClient
import com.example.engine.TdlibFileDownloadCoordinator
import com.example.engine.download.ConduitDownloadEngine
import com.example.engine.download.TelegramFileGateway
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.nio.file.Files
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

/**
 * Strict TDLib file-state simulator enforcing TDLib's single-DownloadFile-per-file rule:
 * - Issuing a second `downloadFile` while another operation is still active for the same `fileId`
 *   cancels the earlier operation with `"Canceled by another downloadFile request"`.
 * - Tracks per-file and global concurrency, cancellation/deletion calls, and enforces that
 *   `readFilePart` succeeds only for already-downloaded byte ranges before deletion.
 */
private class StrictRuleTdlibFileClient(
  private val stepDelayMs: Long = 8L,
  private val stepBytes: Int = 131_072, // 128 KiB
  private val tdlibCacheRoot: File? = null
) : TdlibFileClient {

  private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
  private val mutex = Mutex()

  lateinit var coordinator: TdlibFileDownloadCoordinator

  private data class FileState(
    val fileId: Int,
    val remoteId: String,
    val payload: ByteArray,
    val cacheFile: File? = null,
    val downloadedMask: BooleanArray = BooleanArray(payload.size),
    var downloadOffset: Long = 0L,
    var downloadedPrefixSize: Long = 0L,
    var downloadedSize: Long = 0L,
    var isDownloadingActive: Boolean = false,
    var isDownloadingCompleted: Boolean = false,
    var deleted: Boolean = false,
    var activeJob: Job? = null,
    var activeCompletion: CompletableDeferred<TdFileSnapshot>? = null
  )

  private val filesById = ConcurrentHashMap<Int, FileState>()
  private val remoteToFileId = ConcurrentHashMap<String, Int>()
  private val nextFileId = AtomicInteger(100)

  val collisionCount = ConcurrentHashMap<Int, AtomicInteger>()
  val downloadFileCalls = ConcurrentHashMap<Int, AtomicInteger>()
  val requestedOffsets = ConcurrentHashMap<Int, CopyOnWriteArrayList<Long>>()
  val cancelCalls = ConcurrentHashMap<Int, AtomicInteger>()
  val deleteCalls = ConcurrentHashMap<Int, AtomicInteger>()
  val activeGlobalStreams = AtomicInteger(0)
  val maxConcurrentGlobalStreams = AtomicInteger(0)
  val activeStreamsPerFile = ConcurrentHashMap<Int, AtomicInteger>()
  val maxConcurrentStreamsPerFile = ConcurrentHashMap<Int, AtomicInteger>()

  // Fault injection hooks for testing retries after cancellation or mid-stream TDLib interruption
  val failNextDownloadFileWith = ConcurrentHashMap<Int, CopyOnWriteArrayList<Throwable>>()
  val abortStreamPrematurelyOnce = ConcurrentHashMap<Int, AtomicInteger>()

  fun registerFile(remoteId: String, payload: ByteArray): ResolvedTelegramFile {
    val fid = nextFileId.incrementAndGet()
    val cacheFile = tdlibCacheRoot?.let {
      it.mkdirs()
      File(it, "$remoteId.bin")
    }
    filesById[fid] = FileState(fileId = fid, remoteId = remoteId, payload = payload, cacheFile = cacheFile)
    remoteToFileId[remoteId] = fid
    return ResolvedTelegramFile(
      accountId = 1L,
      chatId = -1001L,
      messageId = fid.toLong(),
      telegramFileId = fid,
      remoteFileId = remoteId,
      uniqueFileId = "uniq_$remoteId",
      fileName = "$remoteId.bin",
      mimeType = "application/octet-stream",
      totalBytes = payload.size.toLong(),
      sourceReference = "https://t.me/test/$fid"
    )
  }

  fun preseedPrefix(fileId: Int, prefixBytes: Long) {
    val state = filesById[fileId] ?: error("Unknown fileId=$fileId")
    val safeLen = prefixBytes.coerceIn(0L, state.payload.size.toLong()).toInt()
    state.cacheFile?.let { file ->
      file.parentFile?.mkdirs()
      java.io.RandomAccessFile(file, "rw").use { raf ->
        raf.seek(0L)
        raf.write(state.payload, 0, safeLen)
      }
    }
    for (i in 0 until safeLen) {
      state.downloadedMask[i] = true
    }
    state.downloadOffset = 0L
    state.downloadedPrefixSize = safeLen.toLong()
    state.downloadedSize = safeLen.toLong()
    state.isDownloadingCompleted = safeLen.toLong() >= state.payload.size.toLong()
  }

  fun resolveRemote(remoteId: String): Result<Int> {
    val fid = remoteToFileId[remoteId]
      ?: return Result.failure(IllegalStateException("Missing remote file $remoteId"))
    return Result.success(fid)
  }

  override suspend fun downloadFile(
    fileId: Int,
    priority: Int,
    offset: Long,
    limit: Long,
    synchronous: Boolean
  ): Result<TdFileSnapshot> {
    val state = filesById[fileId]
      ?: return Result.failure(IllegalStateException("Unknown fileId=$fileId"))
    downloadFileCalls.computeIfAbsent(fileId) { AtomicInteger(0) }.incrementAndGet()
    requestedOffsets.computeIfAbsent(fileId) { CopyOnWriteArrayList() }.add(offset)

    val injected = failNextDownloadFileWith[fileId]?.let { queue ->
      if (queue.isNotEmpty()) queue.removeAt(0) else null
    }
    if (injected != null) {
      return Result.failure(injected)
    }

    var preemptedPrev: CompletableDeferred<TdFileSnapshot>? = null
    var preemptedJob: Job? = null
    lateinit var completion: CompletableDeferred<TdFileSnapshot>
    lateinit var initialSnap: TdFileSnapshot

    mutex.withLock {
      if (state.isDownloadingActive) {
        collisionCount.computeIfAbsent(fileId) { AtomicInteger(0) }.incrementAndGet()
        preemptedPrev = state.activeCompletion
        preemptedJob = state.activeJob
        state.activeJob = null
        state.activeCompletion = null
        state.isDownloadingActive = false
      }

      state.deleted = false
      val safeOffset = offset.coerceIn(0L, state.payload.size.toLong())
      val targetEnd = if (limit <= 0L) {
        state.payload.size.toLong()
      } else {
        minOf(state.payload.size.toLong(), safeOffset + limit)
      }

      if (state.isDownloadingCompleted || targetEnd <= safeOffset) {
        state.isDownloadingCompleted = state.isDownloadingCompleted || (safeOffset == 0L && targetEnd == state.payload.size.toLong())
        state.isDownloadingActive = false
        val doneSnap = snapshotOf(state)
        return Result.success(doneSnap)
      }

      state.downloadOffset = safeOffset
      state.downloadedPrefixSize = countContiguousFrom(state.downloadedMask, safeOffset.toInt())
      state.isDownloadingActive = true

      completion = CompletableDeferred()
      state.activeCompletion = completion
      initialSnap = snapshotOf(state)

      val fileActive = activeStreamsPerFile.computeIfAbsent(fileId) { AtomicInteger(0) }.incrementAndGet()
      maxConcurrentStreamsPerFile.computeIfAbsent(fileId) { AtomicInteger(0) }
        .updateAndGet { maxOf(it, fileActive) }
      val globalActive = activeGlobalStreams.incrementAndGet()
      maxConcurrentGlobalStreams.updateAndGet { maxOf(it, globalActive) }

      val streamJob = scope.launch {
        try {
          var cursor = safeOffset + state.downloadedPrefixSize
          val abortCount = abortStreamPrematurelyOnce[fileId]
          val abortThreshold = if (abortCount != null && abortCount.getAndDecrement() > 0) {
            minOf(targetEnd, cursor + stepBytes)
          } else {
            Long.MAX_VALUE
          }

          while (isActive && cursor < targetEnd) {
            delay(stepDelayMs)
            val nextEnd = minOf(targetEnd, cursor + stepBytes)
            val emitSnapshot: TdFileSnapshot
            val hitAbort: Boolean
            mutex.withLock {
              state.cacheFile?.let { file ->
                file.parentFile?.mkdirs()
                java.io.RandomAccessFile(file, "rw").use { raf ->
                  raf.seek(cursor)
                  raf.write(state.payload, cursor.toInt(), (nextEnd - cursor).toInt())
                }
              }
              for (idx in cursor.toInt() until nextEnd.toInt()) {
                if (!state.downloadedMask[idx]) {
                  state.downloadedMask[idx] = true
                  state.downloadedSize++
                }
              }
              cursor = nextEnd
              state.downloadedPrefixSize = countContiguousFrom(state.downloadedMask, state.downloadOffset.toInt())
              hitAbort = cursor >= abortThreshold
              if (hitAbort) {
                state.isDownloadingActive = false
                emitSnapshot = snapshotOf(state)
              } else {
                val allDone = state.downloadedSize >= state.payload.size.toLong()
                if (cursor >= targetEnd) {
                  state.isDownloadingActive = false
                  if (allDone || (safeOffset == 0L && limit == 0L)) {
                    state.isDownloadingCompleted = true
                  }
                }
                emitSnapshot = snapshotOf(state)
              }
            }
            if (::coordinator.isInitialized) {
              coordinator.onFileUpdateSuspending(emitSnapshot)
            }
            if (hitAbort) {
              completion.completeExceptionally(IllegalStateException("Simulated TDLib mid-stream drop"))
              return@launch
            }
          }

          val finalSnap = mutex.withLock {
            state.isDownloadingActive = false
            if (state.downloadedSize >= state.payload.size.toLong() || (safeOffset == 0L && limit == 0L)) {
              state.isDownloadingCompleted = true
            }
            snapshotOf(state)
          }
          if (::coordinator.isInitialized) {
            coordinator.onFileUpdateSuspending(finalSnap)
          }
          completion.complete(finalSnap)
        } catch (ce: CancellationException) {
          val canceledSnap = mutex.withLock {
            state.isDownloadingActive = false
            snapshotOf(state)
          }
          if (::coordinator.isInitialized) {
            coordinator.onFileUpdate(canceledSnap)
          }
          completion.completeExceptionally(ce)
        } finally {
          activeStreamsPerFile[fileId]?.decrementAndGet()
          activeGlobalStreams.decrementAndGet()
        }
      }
      state.activeJob = streamJob
    }

    // Cancel any conflicting earlier active operation outside mutex using TDLib's exact error string.
    preemptedPrev?.completeExceptionally(IllegalStateException("Canceled by another downloadFile request"))
    preemptedJob?.cancel()

    return if (synchronous) {
      runCatching { completion.await() }
    } else {
      Result.success(initialSnap)
    }
  }

  override suspend fun cancelDownloadFile(fileId: Int, onlyIfPending: Boolean): Result<Unit> {
    val state = filesById[fileId] ?: return Result.success(Unit)
    cancelCalls.computeIfAbsent(fileId) { AtomicInteger(0) }.incrementAndGet()
    val jobToCancel: Job?
    val completionToCancel: CompletableDeferred<TdFileSnapshot>?
    val updatedSnap: TdFileSnapshot
    mutex.withLock {
      if (onlyIfPending && state.isDownloadingActive) {
        return Result.success(Unit)
      }
      jobToCancel = state.activeJob
      completionToCancel = state.activeCompletion
      state.activeJob = null
      state.activeCompletion = null
      state.isDownloadingActive = false
      updatedSnap = snapshotOf(state)
    }
    completionToCancel?.completeExceptionally(CancellationException("Canceled by cancelDownloadFile"))
    jobToCancel?.cancel()
    jobToCancel?.join()
    if (::coordinator.isInitialized) {
      coordinator.onFileUpdateSuspending(updatedSnap)
    }
    return Result.success(Unit)
  }

  override suspend fun getFile(fileId: Int): Result<TdFileSnapshot> {
    val state = filesById[fileId]
      ?: return Result.failure(IllegalStateException("Unknown fileId=$fileId"))
    return Result.success(mutex.withLock { snapshotOf(state) })
  }

  override suspend fun readFilePart(fileId: Int, offset: Long, count: Int): Result<ByteArray> {
    val state = filesById[fileId]
      ?: return Result.failure(IllegalStateException("Unknown fileId=$fileId"))
    return mutex.withLock {
      if (state.deleted) {
        return@withLock Result.failure(IllegalStateException("TDLib cached file #$fileId was deleted"))
      }
      val start = offset.toInt().coerceIn(0, state.payload.size)
      val end = (offset + count).toInt().coerceIn(start, state.payload.size)
      if (!state.isDownloadingCompleted) {
        for (idx in start until end) {
          if (!state.downloadedMask[idx]) {
            return@withLock Result.failure(
              IllegalStateException("ReadFilePart requested undownloaded byte at $idx for file #$fileId")
            )
          }
        }
      }
      Result.success(state.payload.copyOfRange(start, end))
    }
  }

  override suspend fun deleteFile(fileId: Int): Result<Unit> {
    val state = filesById[fileId] ?: return Result.success(Unit)
    deleteCalls.computeIfAbsent(fileId) { AtomicInteger(0) }.incrementAndGet()
    val jobToCancel: Job?
    mutex.withLock {
      jobToCancel = state.activeJob
      state.activeJob = null
      state.activeCompletion = null
      state.isDownloadingActive = false
      state.isDownloadingCompleted = false
      state.downloadedMask.fill(false)
      state.downloadOffset = 0L
      state.downloadedPrefixSize = 0L
      state.downloadedSize = 0L
      state.deleted = true
      state.cacheFile?.delete()
    }
    jobToCancel?.cancel()
    return Result.success(Unit)
  }

  fun shutdown() {
    scope.cancel()
  }

  private fun countContiguousFrom(mask: BooleanArray, start: Int): Long {
    var i = start.coerceIn(0, mask.size)
    while (i < mask.size && mask[i]) i++
    return (i - start).coerceAtLeast(0).toLong()
  }

  private fun snapshotOf(state: FileState): TdFileSnapshot =
    TdFileSnapshot(
      fileId = state.fileId,
      totalSize = state.payload.size.toLong(),
      path = if (state.deleted) "" else (state.cacheFile?.takeIf { it.exists() }?.absolutePath ?: ""),
      canBeDownloaded = true,
      canBeDeleted = true,
      isDownloadingActive = state.isDownloadingActive,
      isDownloadingCompleted = state.isDownloadingCompleted,
      downloadOffset = state.downloadOffset,
      downloadedPrefixSize = state.downloadedPrefixSize,
      downloadedSize = state.downloadedSize
    )
}

private class CoordinatedFakeTelegramFileGateway(
  val tdClient: StrictRuleTdlibFileClient
) : TelegramFileGateway {
  val coordinator = TdlibFileDownloadCoordinator(
    client = tdClient,
    dispatcher = Dispatchers.IO,
    pollIntervalMs = 60L,
    graceWaitMs = 40L,
    stopTimeoutMs = 1_500L
  ).also { tdClient.coordinator = it }

  private val resolvedRegistry = ConcurrentHashMap<String, ResolvedTelegramFile>()

  fun register(remoteId: String, payload: ByteArray): ResolvedTelegramFile {
    val resolved = tdClient.registerFile(remoteId, payload)
    resolvedRegistry[remoteId] = resolved
    return resolved
  }

  override suspend fun resolveMessageLink(accountId: Long, link: String): Result<ResolvedTelegramFile> {
    val first = resolvedRegistry.values.firstOrNull()
      ?: return Result.failure(IllegalStateException("No registered files"))
    return Result.success(first.copy(accountId = accountId, sourceReference = link))
  }

  override suspend fun listSavedMedia(accountId: Long, fromMessageId: Long, limit: Int): Result<List<SavedMediaItem>> =
    Result.success(emptyList())

  override suspend fun resolveRemoteFile(accountId: Long, remoteFileId: String): Result<Int> =
    tdClient.resolveRemote(remoteFileId)

  override suspend fun acquireFileDownloadLease(
    accountId: Long,
    fileId: Int,
    ownerId: String,
    priority: Int,
    initialStreamOffset: Long
  ): Result<Unit> = coordinator.acquireLease(fileId, ownerId, priority, initialStreamOffset)

  override suspend fun getFileSnapshot(accountId: Long, fileId: Int): Result<TdFileSnapshot> =
    coordinator.getFileSnapshot(fileId)

  override suspend fun downloadChunk(
    accountId: Long,
    fileId: Int,
    priority: Int,
    offset: Long,
    limit: Long,
    ownerId: String
  ): Result<TdFileSnapshot> = coordinator.downloadChunk(fileId, priority, offset, limit, ownerId)

  override suspend fun downloadRange(accountId: Long, fileId: Int, priority: Int, offset: Long, limit: Long): Result<Unit> =
    coordinator.awaitRange(fileId, priority, offset, limit)

  override suspend fun downloadRange(
    accountId: Long,
    fileId: Int,
    priority: Int,
    offset: Long,
    limit: Long,
    ownerId: String
  ): Result<Unit> = coordinator.awaitRange(fileId, priority, offset, limit, ownerId)

  override suspend fun readRangePart(accountId: Long, fileId: Int, offset: Long, count: Int): Result<ByteArray> =
    Result.failure(AssertionError("readRangePart must not be called in single-copy engine"))

  override suspend fun cancelFileDownload(accountId: Long, fileId: Int): Result<Unit> =
    coordinator.cancelLegacyDownload(fileId)

  override suspend fun deleteCachedFile(accountId: Long, fileId: Int): Result<Unit> =
    coordinator.deleteCachedFileIfIdle(fileId)

  override suspend fun releaseFileDownloadLease(
    accountId: Long,
    fileId: Int,
    ownerId: String,
    deleteCachedIfIdle: Boolean
  ): Result<Unit> = coordinator.releaseLease(fileId, ownerId, deleteCachedIfIdle)

  suspend fun shutdown() {
    coordinator.shutdown()
    tdClient.shutdown()
  }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ConduitTdlibConcurrencyTest {

  private lateinit var db: ConduitDatabase
  private lateinit var downloadRoot: File
  private lateinit var downloadRepo: DownloadRepository
  private lateinit var historyRepo: DownloadHistoryRepository
  private lateinit var statsRepo: StatsRepository
  private lateinit var settingsRepo: SettingsRepository
  private lateinit var tdClient: StrictRuleTdlibFileClient
  private lateinit var gateway: CoordinatedFakeTelegramFileGateway
  private val availableBytes = AtomicLong(4L * 1024L * 1024L * 1024L)

  @Before
  fun setUp() {
    val context = ApplicationProvider.getApplicationContext<Context>()
    db = Room.inMemoryDatabaseBuilder(context, ConduitDatabase::class.java)
      .allowMainThreadQueries()
      .build()
    downloadRoot = Files.createTempDirectory("conduit_tdlib_conc_test").toFile()
    downloadRepo = DownloadRepository(db.downloadDao())
    historyRepo = DownloadHistoryRepository(db.downloadHistoryDao())
    statsRepo = StatsRepository(db.statsDao())
    settingsRepo = SettingsRepository(db.settingsDao())
    tdClient = StrictRuleTdlibFileClient(
      stepDelayMs = 6L,
      stepBytes = 131_072,
      tdlibCacheRoot = File(downloadRoot, ".tdlib/test_acct")
    )
    gateway = CoordinatedFakeTelegramFileGateway(tdClient)
    availableBytes.set(4L * 1024L * 1024L * 1024L)
  }

  @After
  fun tearDown() {
    runBlocking { gateway.shutdown() }
    db.close()
    downloadRoot.deleteRecursively()
  }

  private fun createEngine(): ConduitDownloadEngine =
    ConduitDownloadEngine(
      downloadRootProvider = { downloadRoot },
      availableBytesProvider = { availableBytes.get() },
      gateway = gateway,
      downloadRepository = downloadRepo,
      historyRepository = historyRepo,
      statsRepository = statsRepo,
      settingsRepository = settingsRepo,
      ioDispatcher = Dispatchers.IO,
      storageSafetyHeadroomBytes = 1024L
    )

  private fun deterministicBytes(size: Int, seed: Int = 19): ByteArray {
    val arr = ByteArray(size)
    var x = seed
    for (i in 0 until size) {
      x = (x * 1103515245 + 12345) and 0x7fffffff
      arr[i] = (x ushr 16).toByte()
    }
    return arr
  }

  private fun sha256(bytes: ByteArray): String =
    MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

  private suspend fun waitForStatus(taskId: Long, expected: Set<DownloadStatus>, timeoutMs: Long = 20_000L) {
    withTimeout(timeoutMs) {
      while (true) {
        val status = downloadRepo.getById(taskId)?.status
        if (status in expected) return@withTimeout
        delay(20L)
      }
    }
  }

  @Test
  fun directUncoordinatedSyncRequests_reproduceExactConflictError_whileCoordinatorSucceedsFor90KbImage() = runBlocking {
    // 1. Verify direct uncoordinated concurrent DownloadFile calls on the 7.4 MB file reproduce the exact TDLib bug.
    val audioPayload = deterministicBytes(7_400_000, seed = 41)
    val uncoordinatedClient = StrictRuleTdlibFileClient(stepDelayMs = 15L, stepBytes = 131_072)
    try {
      val resolved = uncoordinatedClient.registerFile("repro_audio", audioPayload)
      val chunks = ChunkPlanner.planChunks(1L, audioPayload.size.toLong()).take(4)
      val results = coroutineScope {
        chunks.map { chunk ->
          async(Dispatchers.IO) {
            uncoordinatedClient.downloadFile(resolved.telegramFileId, 16, chunk.startOffset, chunk.length, synchronous = true)
          }
        }.awaitAll()
      }
      val canceledErrors = results.mapNotNull { it.exceptionOrNull()?.message }
      assertTrue(
        "Expected TDLib simulator to reproduce 'Canceled by another downloadFile request', got $canceledErrors",
        canceledErrors.any { it.contains("Canceled by another downloadFile request", ignoreCase = true) }
      )
      assertTrue(
        "Expected collision count >= 1 on uncoordinated client",
        (uncoordinatedClient.collisionCount[resolved.telegramFileId]?.get() ?: 0) >= 1
      )
    } finally {
      uncoordinatedClient.shutdown()
    }

    // 2. Small single-chunk image (~90 KB) downloads cleanly through coordinated engine
    val engine = createEngine()
    try {
      val imageBytes = deterministicBytes(92_160, seed = 7) // ~90 KB
      val imageFile = gateway.register("small_image_90kb", imageBytes)
      val taskId = engine.enqueueResolvedFile(imageFile, DownloadPriority.HIGH, chunkLimit = 4, speedLimitKbps = 0).getOrThrow()
      waitForStatus(taskId, setOf(DownloadStatus.COMPLETED, DownloadStatus.FAILED))

      val done = downloadRepo.getById(taskId)!!
      assertEquals(DownloadStatus.COMPLETED, done.status)
      assertEquals(sha256(imageBytes), done.sha256Checksum)
      assertEquals(0, tdClient.collisionCount[imageFile.telegramFileId]?.get() ?: 0)
      assertEquals(1, tdClient.deleteCalls[imageFile.telegramFileId]?.get() ?: 0)
    } finally {
      engine.shutdown()
    }
  }

  @Test
  fun large7_4MbAudioFile_completesAcrossMultipleWorkersWithZeroTdlibConflicts() = runBlocking {
    val engine = createEngine()
    try {
      val payload = deterministicBytes(7_400_000, seed = 103) // exact 7.4 MB audio size
      val expectedHash = sha256(payload)
      val audioFile = gateway.register("audio_7_4mb", payload).copy(
        fileName = "podcast_7_4mb.mp3",
        mimeType = "audio/mpeg"
      )

      val plannedChunks = ChunkPlanner.planChunks(0L, payload.size.toLong())
      assertEquals(15, plannedChunks.size)

      val taskId = engine.enqueueResolvedFile(
        audioFile,
        DownloadPriority.HIGH,
        chunkLimit = 4,
        speedLimitKbps = 0
      ).getOrThrow()

      waitForStatus(taskId, setOf(DownloadStatus.COMPLETED, DownloadStatus.FAILED), timeoutMs = 25_000L)

      val done = downloadRepo.getById(taskId)!!
      assertEquals("Failure reason: ${done.failureReason}", DownloadStatus.COMPLETED, done.status)
      assertEquals(expectedHash, done.sha256Checksum)
      assertEquals(expectedHash, sha256(File(downloadRoot, done.destinationRelativePath).readBytes()))
      assertEquals(0, tdClient.collisionCount[audioFile.telegramFileId]?.get() ?: 0)
      assertEquals(1, tdClient.maxConcurrentStreamsPerFile[audioFile.telegramFileId]?.get() ?: 0)
      assertEquals(plannedChunks.size, tdClient.downloadFileCalls[audioFile.telegramFileId]?.get() ?: 0)
      assertEquals(0, done.retryCount)
    } finally {
      engine.shutdown()
    }
  }

  @Test
  fun twoDifferentFilesDownloadConcurrentlyWithoutGlobalSerialization() = runBlocking {
    settingsRepo.update(AppSettings(maxConcurrentDownloads = 2, defaultChunkCeiling = 4))
    val engine = createEngine()
    try {
      val payloadA = deterministicBytes(2_500_000, seed = 21)
      val payloadB = deterministicBytes(2_500_000, seed = 22)
      val fileA = gateway.register("concurrent_a", payloadA)
      val fileB = gateway.register("concurrent_b", payloadB)

      val taskA = engine.enqueueResolvedFile(fileA, DownloadPriority.HIGH, chunkLimit = 4, speedLimitKbps = 0).getOrThrow()
      val taskB = engine.enqueueResolvedFile(fileB, DownloadPriority.HIGH, chunkLimit = 4, speedLimitKbps = 0).getOrThrow()

      waitForStatus(taskA, setOf(DownloadStatus.COMPLETED, DownloadStatus.FAILED))
      waitForStatus(taskB, setOf(DownloadStatus.COMPLETED, DownloadStatus.FAILED))

      val doneA = downloadRepo.getById(taskA)!!
      val doneB = downloadRepo.getById(taskB)!!
      assertEquals(DownloadStatus.COMPLETED, doneA.status)
      assertEquals(DownloadStatus.COMPLETED, doneB.status)
      assertEquals(sha256(payloadA), doneA.sha256Checksum)
      assertEquals(sha256(payloadB), doneB.sha256Checksum)
      assertEquals(0, tdClient.collisionCount[fileA.telegramFileId]?.get() ?: 0)
      assertEquals(0, tdClient.collisionCount[fileB.telegramFileId]?.get() ?: 0)
      assertTrue(
        "Different Telegram files must stream concurrently (peak=${tdClient.maxConcurrentGlobalStreams.get()})",
        tdClient.maxConcurrentGlobalStreams.get() >= 2
      )
    } finally {
      engine.shutdown()
    }
  }

  @Test
  fun multipleTasksSharingSameFileId_coalesceAndCompleteWithoutDeletingEachOthersCache() = runBlocking {
    settingsRepo.update(AppSettings(maxConcurrentDownloads = 2, defaultChunkCeiling = 4))
    val engine = createEngine()
    try {
      val payload = deterministicBytes(2_200_000, seed = 55)
      val expectedHash = sha256(payload)
      val shared = gateway.register("shared_file", payload)

      val task1 = engine.enqueueResolvedFile(shared, DownloadPriority.HIGH, chunkLimit = 4, speedLimitKbps = 0).getOrThrow()
      val task2 = engine.enqueueResolvedFile(
        shared.copy(fileName = "shared_copy.bin"),
        DownloadPriority.NORMAL,
        chunkLimit = 4,
        speedLimitKbps = 0
      ).getOrThrow()

      waitForStatus(task1, setOf(DownloadStatus.COMPLETED, DownloadStatus.FAILED))
      waitForStatus(task2, setOf(DownloadStatus.COMPLETED, DownloadStatus.FAILED))

      val done1 = downloadRepo.getById(task1)!!
      val done2 = downloadRepo.getById(task2)!!
      assertEquals(DownloadStatus.COMPLETED, done1.status)
      assertEquals(DownloadStatus.COMPLETED, done2.status)
      assertEquals(expectedHash, done1.sha256Checksum)
      assertEquals(expectedHash, done2.sha256Checksum)
      assertEquals(0, tdClient.collisionCount[shared.telegramFileId]?.get() ?: 0)
      assertTrue(
        "Shared file streams must never overlap (maxConcurrent=${tdClient.maxConcurrentStreamsPerFile[shared.telegramFileId]?.get() ?: 0})",
        (tdClient.maxConcurrentStreamsPerFile[shared.telegramFileId]?.get() ?: 0) <= 1
      )
      assertEquals(expectedHash, sha256(File(downloadRoot, done1.destinationRelativePath).readBytes()))
      assertEquals(expectedHash, sha256(File(downloadRoot, done2.destinationRelativePath).readBytes()))
      assertEquals(0, gateway.coordinator.activeLeaseCount(shared.telegramFileId))
    } finally {
      engine.shutdown()
    }
  }

  @Test
  fun pauseAndCancelIsolation_cancelingOneTaskDoesNotCancelSiblingAndLastLeaseCancelsTdlib() = runBlocking {
    settingsRepo.update(AppSettings(maxConcurrentDownloads = 2, defaultChunkCeiling = 4))
    val slowTdClient = StrictRuleTdlibFileClient(
      stepDelayMs = 25L,
      stepBytes = 131_072,
      tdlibCacheRoot = File(downloadRoot, ".tdlib/slow_acct")
    )
    val slowGateway = CoordinatedFakeTelegramFileGateway(slowTdClient)
    val engine = ConduitDownloadEngine(
      downloadRootProvider = { downloadRoot },
      availableBytesProvider = { availableBytes.get() },
      gateway = slowGateway,
      downloadRepository = downloadRepo,
      historyRepository = historyRepo,
      statsRepository = statsRepo,
      settingsRepository = settingsRepo,
      ioDispatcher = Dispatchers.IO
    )
    try {
      // Part A: Shared fileId — canceling Task A while active leaves Task B intact!
      val sharedBytes = deterministicBytes(3_200_000, seed = 66)
      val shared = slowGateway.register("shared_cancel_isolation", sharedBytes)
      val taskA = engine.enqueueResolvedFile(shared, DownloadPriority.HIGH, chunkLimit = 2, speedLimitKbps = 0).getOrThrow()
      val taskB = engine.enqueueResolvedFile(
        shared.copy(fileName = "sibling_stays_alive.bin"),
        DownloadPriority.NORMAL,
        chunkLimit = 2,
        speedLimitKbps = 0
      ).getOrThrow()

      withTimeout(10_000L) {
        while (slowGateway.coordinator.activeLeaseCount(shared.telegramFileId) < 2) {
          delay(15L)
        }
      }

      engine.cancelTask(taskA)
      waitForStatus(taskA, setOf(DownloadStatus.CANCELLED))

      // Sibling lease keeps TDLib alive (no CancelDownloadFile or DeleteFile triggered by Task A!)
      assertEquals(0, slowTdClient.cancelCalls[shared.telegramFileId]?.get() ?: 0)
      assertEquals(0, slowTdClient.deleteCalls[shared.telegramFileId]?.get() ?: 0)

      waitForStatus(taskB, setOf(DownloadStatus.COMPLETED, DownloadStatus.FAILED), timeoutMs = 20_000L)
      val doneB = downloadRepo.getById(taskB)!!
      assertEquals(DownloadStatus.COMPLETED, doneB.status)
      assertEquals(sha256(sharedBytes), doneB.sha256Checksum)
      assertEquals(0, slowTdClient.collisionCount[shared.telegramFileId]?.get() ?: 0)
      assertEquals(1, slowTdClient.deleteCalls[shared.telegramFileId]?.get() ?: 0)

      // Part B: Single owner pause during active transfer sends CancelDownloadFile and resumes cleanly
      val singleBytes = deterministicBytes(2_600_000, seed = 77)
      val single = slowGateway.register("single_pause_resume", singleBytes)
      val singleTask = engine.enqueueResolvedFile(single, DownloadPriority.HIGH, chunkLimit = 2, speedLimitKbps = 0).getOrThrow()

      withTimeout(10_000L) {
        while ((slowTdClient.downloadFileCalls[single.telegramFileId]?.get() ?: 0) == 0 ||
          downloadRepo.getChunksForTask(singleTask).none { it.isComplete }
        ) {
          delay(15L)
        }
      }

      engine.pauseTask(singleTask)
      waitForStatus(singleTask, setOf(DownloadStatus.PAUSED))
      assertTrue((slowTdClient.cancelCalls[single.telegramFileId]?.get() ?: 0) >= 1)
      assertEquals(0, slowTdClient.deleteCalls[single.telegramFileId]?.get() ?: 0)

      engine.resumeTask(singleTask)
      waitForStatus(singleTask, setOf(DownloadStatus.COMPLETED, DownloadStatus.FAILED), timeoutMs = 20_000L)
      val resumedDone = downloadRepo.getById(singleTask)!!
      assertEquals(DownloadStatus.COMPLETED, resumedDone.status)
      assertEquals(sha256(singleBytes), resumedDone.sha256Checksum)
      assertEquals(0, slowTdClient.collisionCount[single.telegramFileId]?.get() ?: 0)
    } finally {
      engine.shutdown()
      slowGateway.shutdown()
    }
  }

  @Test
  fun retryAfterCanceledOrDroppedTdlibRequest_recoversCleanlyWithoutSuppressingError() = runBlocking {
    val engine = createEngine()
    try {
      val payload = deterministicBytes(1_400_000, seed = 88)
      val flaky = gateway.register("retry_after_tdlib_cancel", payload)
      // Inject an immediate TDLib cancellation failure on attempt 1, and a mid-stream drop on attempt 2!
      tdClient.failNextDownloadFileWith[flaky.telegramFileId] = CopyOnWriteArrayList(
        listOf(IllegalStateException("Canceled by another downloadFile request"))
      )
      tdClient.abortStreamPrematurelyOnce[flaky.telegramFileId] = AtomicInteger(1)

      val taskId = engine.enqueueResolvedFile(flaky, DownloadPriority.HIGH, chunkLimit = 3, speedLimitKbps = 0).getOrThrow()
      waitForStatus(taskId, setOf(DownloadStatus.COMPLETED, DownloadStatus.FAILED), timeoutMs = 20_000L)

      val done = downloadRepo.getById(taskId)!!
      assertEquals(DownloadStatus.COMPLETED, done.status)
      assertEquals(sha256(payload), done.sha256Checksum)
      assertTrue(
        "Expected chunks to record genuine retry before recovery",
        downloadRepo.getChunksForTask(taskId).any { it.retryCount >= 1 }
      )
      assertEquals(0, tdClient.collisionCount[flaky.telegramFileId]?.get() ?: 0)
    } finally {
      engine.shutdown()
    }
  }

  @Test
  fun resumeAfterProcessInterruption_reconcilesAndStartsTdlibFromRemainingOffset() = runBlocking {
    val payload = deterministicBytes(7_400_000, seed = 99)
    val expectedHash = sha256(payload)
    val file = gateway.register("interrupted_7_4mb", payload)
    val chunks = ChunkPlanner.planChunks(0L, payload.size.toLong())
    // Pre-seed chunks 0..5 inside TDLib's hidden cache directory as if completed prior to abrupt process death
    val completedPrefixCount = 6
    val writtenPrior = chunks.take(completedPrefixCount).sumOf { it.length }
    tdClient.preseedPrefix(file.telegramFileId, writtenPrior)

    val taskId = downloadRepo.saveTask(
      DownloadTaskModel(
        accountId = 1L,
        fileName = file.fileName,
        totalBytes = payload.size.toLong(),
        downloadedBytes = writtenPrior,
        status = DownloadStatus.ACTIVE,
        priority = DownloadPriority.HIGH,
        chunkLimit = 4,
        chatId = file.chatId,
        messageId = file.messageId,
        telegramFileId = file.telegramFileId,
        remoteFileId = file.remoteFileId,
        uniqueFileId = file.uniqueFileId,
        destinationRelativePath = file.fileName,
        tempRelativePath = ""
      )
    )
    downloadRepo.replaceChunksForTask(
      taskId,
      chunks.mapIndexed { idx, c ->
        c.copy(
          taskId = taskId,
          writtenBytes = if (idx < completedPrefixCount) c.length else 0L,
          isComplete = idx < completedPrefixCount,
          checksumVerified = idx < completedPrefixCount
        )
      }
    )

    val engine = createEngine()
    try {
      engine.reconcileAfterRestart()
      val reconciled = downloadRepo.getById(taskId)!!
      assertTrue(
        "Expected interrupted ACTIVE task to be re-queued/resumed automatically after restart, was ${reconciled.status}",
        reconciled.status != DownloadStatus.PAUSED
      )

      waitForStatus(taskId, setOf(DownloadStatus.COMPLETED, DownloadStatus.FAILED), timeoutMs = 25_000L)

      val done = downloadRepo.getById(taskId)!!
      assertEquals(DownloadStatus.COMPLETED, done.status)
      assertEquals(expectedHash, done.sha256Checksum)
      assertEquals(expectedHash, sha256(File(downloadRoot, done.destinationRelativePath).readBytes()))

      val minRequested = tdClient.requestedOffsets[file.telegramFileId]?.minOrNull() ?: 0L
      val expectedMinOffset = chunks[completedPrefixCount].startOffset
      assertEquals(
        "Resumed TDLib DownloadFile should start at chunk #$completedPrefixCount ($expectedMinOffset), not 0",
        expectedMinOffset,
        minRequested
      )
      assertEquals(0, tdClient.collisionCount[file.telegramFileId]?.get() ?: 0)
    } finally {
      engine.shutdown()
    }
  }
}
