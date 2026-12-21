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
import com.example.domain.model.DownloadChunkModel
import com.example.domain.model.DownloadPriority
import com.example.domain.model.DownloadStatus
import com.example.domain.model.IntegrityVerificationResult
import com.example.domain.model.ResolvedTelegramFile
import com.example.domain.model.RetryBackoffMode
import com.example.domain.model.SavedMediaItem
import com.example.domain.util.ChunkPlanner
import com.example.engine.TdFileSnapshot
import com.example.engine.download.ConduitDownloadEngine
import com.example.engine.download.DynamicConcurrencyController
import com.example.engine.download.FileFinalizer
import com.example.engine.download.TelegramFileGateway
import com.example.engine.download.TokenBucketRateLimiter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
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

private class FakeTelegramFileGateway(
  private val tdlibCacheRoot: File
) : TelegramFileGateway {
  val payloads = ConcurrentHashMap<String, ByteArray>()
  val fileIdToRemote = ConcurrentHashMap<Int, String>()
  val remoteToFileId = ConcurrentHashMap<String, Int>()
  val cacheFiles = ConcurrentHashMap<String, File>()
  val downloadedPrefixByRemote = ConcurrentHashMap<String, Long>()
  val completedByRemote = ConcurrentHashMap<String, Boolean>()
  val downloadOffsets = CopyOnWriteArrayList<Long>()
  val failOffsetOnce = ConcurrentHashMap<Long, AtomicInteger>()
  val failAllWith: AtomicInteger = AtomicInteger(0) // 0 = ok, 1 = network error
  val perChunkDelayMs = AtomicLong(0L)
  val activeDownloadsNow = AtomicInteger(0)
  val peakConcurrentChunks = AtomicInteger(0)
  private val nextFileId = AtomicInteger(100)

  var onBeforeDownloadRange: ((offset: Long) -> Unit)? = null

  fun registerFile(remoteId: String, bytes: ByteArray): ResolvedTelegramFile {
    val fid = nextFileId.incrementAndGet()
    payloads[remoteId] = bytes
    fileIdToRemote[fid] = remoteId
    remoteToFileId[remoteId] = fid
    return ResolvedTelegramFile(
      accountId = 1L,
      chatId = -1001L,
      messageId = 42L,
      telegramFileId = fid,
      remoteFileId = remoteId,
      uniqueFileId = "uniq_$remoteId",
      fileName = "$remoteId.bin",
      mimeType = "application/octet-stream",
      totalBytes = bytes.size.toLong(),
      sourceReference = "https://t.me/test/$fid"
    )
  }

  fun preseedCachePrefix(remoteId: String, prefixLength: Long) {
    val data = payloads[remoteId] ?: error("Missing payload for $remoteId")
    val safeLen = prefixLength.coerceIn(0L, data.size.toLong()).toInt()
    tdlibCacheRoot.mkdirs()
    val file = cacheFiles.getOrPut(remoteId) { File(tdlibCacheRoot, "$remoteId.bin") }
    java.io.RandomAccessFile(file, "rw").use { raf ->
      raf.seek(0L)
      raf.write(data, 0, safeLen)
    }
    downloadedPrefixByRemote[remoteId] = safeLen.toLong()
    completedByRemote[remoteId] = safeLen.toLong() >= data.size.toLong()
  }

  fun rotateEphemeralFileId(remoteId: String): Int {
    val newId = nextFileId.incrementAndGet()
    remoteToFileId[remoteId] = newId
    fileIdToRemote[newId] = remoteId
    return newId
  }

  private fun writeRangeToCache(remote: String, fileId: Int, offset: Long, limit: Long): TdFileSnapshot {
    val data = payloads[remote] ?: error("Missing payload for $remote")
    tdlibCacheRoot.mkdirs()
    val file = cacheFiles.getOrPut(remote) { File(tdlibCacheRoot, "$remote.bin") }
    val start = offset.coerceIn(0L, data.size.toLong()).toInt()
    val end = if (limit <= 0L) data.size else (offset + limit).coerceIn(start.toLong(), data.size.toLong()).toInt()
    java.io.RandomAccessFile(file, "rw").use { raf ->
      raf.seek(start.toLong())
      raf.write(data, start, end - start)
    }
    val newPrefix = maxOf(downloadedPrefixByRemote[remote] ?: 0L, end.toLong())
    downloadedPrefixByRemote[remote] = newPrefix
    val completed = newPrefix >= data.size.toLong()
    completedByRemote[remote] = completed
    return TdFileSnapshot(
      fileId = fileId,
      totalSize = data.size.toLong(),
      path = file.absolutePath,
      canBeDownloaded = true,
      canBeDeleted = true,
      isDownloadingActive = false,
      isDownloadingCompleted = completed,
      downloadOffset = 0L,
      downloadedPrefixSize = newPrefix,
      downloadedSize = newPrefix
    )
  }

  override suspend fun resolveMessageLink(accountId: Long, link: String): Result<ResolvedTelegramFile> {
    val remote = payloads.keys.firstOrNull() ?: return Result.failure(IllegalStateException("No registered file"))
    val data = payloads[remote]!!
    return Result.success(
      ResolvedTelegramFile(
        accountId = accountId,
        chatId = -1001L,
        messageId = 99L,
        telegramFileId = remoteToFileId[remote] ?: 1,
        remoteFileId = remote,
        uniqueFileId = "uniq_$remote",
        fileName = "$remote.bin",
        mimeType = "application/octet-stream",
        totalBytes = data.size.toLong(),
        sourceReference = link
      )
    )
  }

  override suspend fun listSavedMedia(
    accountId: Long,
    fromMessageId: Long,
    limit: Int
  ): Result<List<SavedMediaItem>> = Result.success(emptyList())

  override suspend fun resolveRemoteFile(accountId: Long, remoteFileId: String): Result<Int> {
    val id = remoteToFileId[remoteFileId]
      ?: return Result.failure(IllegalStateException("Remote file not found: $remoteFileId"))
    return Result.success(id)
  }

  override suspend fun getFileSnapshot(accountId: Long, fileId: Int): Result<TdFileSnapshot> {
    val remote = fileIdToRemote[fileId]
      ?: return Result.failure(IllegalStateException("Unknown fileId=$fileId"))
    val data = payloads[remote]
      ?: return Result.failure(IllegalStateException("Missing payload for $remote"))
    val file = cacheFiles[remote]
    val dl = downloadedPrefixByRemote[remote] ?: 0L
    val completed = completedByRemote[remote] ?: false
    return Result.success(
      TdFileSnapshot(
        fileId = fileId,
        totalSize = data.size.toLong(),
        path = if (file != null && file.exists()) file.absolutePath else "",
        canBeDownloaded = true,
        canBeDeleted = true,
        isDownloadingActive = false,
        isDownloadingCompleted = completed,
        downloadOffset = 0L,
        downloadedPrefixSize = dl,
        downloadedSize = dl
      )
    )
  }

  override suspend fun downloadChunk(
    accountId: Long,
    fileId: Int,
    priority: Int,
    offset: Long,
    limit: Long,
    ownerId: String
  ): Result<TdFileSnapshot> {
    onBeforeDownloadRange?.invoke(offset)
    val now = activeDownloadsNow.incrementAndGet()
    peakConcurrentChunks.updateAndGet { maxOf(it, now) }
    try {
      downloadOffsets.add(offset)
      val pauseMs = perChunkDelayMs.get()
      if (pauseMs > 0L) delay(pauseMs)
      if (failAllWith.get() == 1) {
        return Result.failure(IllegalStateException("Simulated network drop"))
      }
      val counter = failOffsetOnce[offset]
      if (counter != null && counter.getAndDecrement() > 0) {
        return Result.failure(IllegalStateException("Transient timeout at offset $offset"))
      }
      val remote = fileIdToRemote[fileId]
        ?: return Result.failure(IllegalStateException("Unknown fileId=$fileId"))
      return Result.success(writeRangeToCache(remote, fileId, offset, limit))
    } finally {
      activeDownloadsNow.decrementAndGet()
    }
  }

  override suspend fun downloadRange(
    accountId: Long,
    fileId: Int,
    priority: Int,
    offset: Long,
    limit: Long
  ): Result<Unit> = downloadChunk(accountId, fileId, priority, offset, limit, "legacy").map { }

  override suspend fun readRangePart(
    accountId: Long,
    fileId: Int,
    offset: Long,
    count: Int
  ): Result<ByteArray> = Result.failure(AssertionError("readRangePart must not be called in single-copy engine"))

  override suspend fun cancelFileDownload(accountId: Long, fileId: Int): Result<Unit> = Result.success(Unit)
  override suspend fun deleteCachedFile(accountId: Long, fileId: Int): Result<Unit> {
    fileIdToRemote[fileId]?.let { remote ->
      cacheFiles.remove(remote)?.delete()
      downloadedPrefixByRemote.remove(remote)
      completedByRemote.remove(remote)
    }
    return Result.success(Unit)
  }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ConduitDownloadEngineTest {

  private lateinit var db: ConduitDatabase
  private lateinit var downloadRoot: File
  private lateinit var downloadRepo: DownloadRepository
  private lateinit var historyRepo: DownloadHistoryRepository
  private lateinit var statsRepo: StatsRepository
  private lateinit var settingsRepo: SettingsRepository
  private lateinit var gateway: FakeTelegramFileGateway
  private val availableBytes = AtomicLong(2L * 1024L * 1024L * 1024L)

  @Before
  fun setUp() {
    val context = ApplicationProvider.getApplicationContext<Context>()
    db = Room.inMemoryDatabaseBuilder(context, ConduitDatabase::class.java)
      .allowMainThreadQueries()
      .build()
    downloadRoot = Files.createTempDirectory("conduit_dl_test").toFile()
    downloadRepo = DownloadRepository(db.downloadDao())
    historyRepo = DownloadHistoryRepository(db.downloadHistoryDao())
    statsRepo = StatsRepository(db.statsDao())
    settingsRepo = SettingsRepository(db.settingsDao())
    gateway = FakeTelegramFileGateway(File(downloadRoot, ".tdlib/test_acct"))
    availableBytes.set(2L * 1024L * 1024L * 1024L)
  }

  @After
  fun tearDown() {
    db.close()
    downloadRoot.deleteRecursively()
  }

  private fun createEngine(storageHeadroom: Long = 1024L): ConduitDownloadEngine {
    return ConduitDownloadEngine(
      downloadRootProvider = { downloadRoot },
      availableBytesProvider = { availableBytes.get() },
      gateway = gateway,
      downloadRepository = downloadRepo,
      historyRepository = historyRepo,
      statsRepository = statsRepo,
      settingsRepository = settingsRepo,
      ioDispatcher = Dispatchers.IO,
      storageSafetyHeadroomBytes = storageHeadroom
    )
  }

  private fun deterministicBytes(size: Int, seed: Int = 7): ByteArray {
    val arr = ByteArray(size)
    var x = seed
    for (i in 0 until size) {
      x = (x * 1103515245 + 12345) and 0x7fffffff
      arr[i] = (x ushr 16).toByte()
    }
    return arr
  }

  private fun sha256(bytes: ByteArray): String {
    val md = MessageDigest.getInstance("SHA-256")
    return md.digest(bytes).joinToString("") { "%02x".format(it) }
  }

  private suspend fun waitForStatus(taskId: Long, expected: Set<DownloadStatus>, timeoutMs: Long = 15_000L) {
    withTimeout(timeoutMs) {
      while (true) {
        val status = downloadRepo.getById(taskId)?.status
        if (status in expected) return@withTimeout
        delay(25L)
      }
    }
  }

  @Test
  fun chunkPlanner_alignmentSizingCoverageAndSanitization() {
    assertEquals(4096L, ChunkPlanner.alignTo4KiB(1L))
    assertEquals(8192L, ChunkPlanner.alignTo4KiB(8192L))
    assertEquals(ChunkPlanner.CHUNK_256_KIB, ChunkPlanner.chooseChunkSize(1L * 1024 * 1024))
    assertEquals(ChunkPlanner.CHUNK_512_KIB, ChunkPlanner.chooseChunkSize(10L * 1024 * 1024))
    assertEquals(ChunkPlanner.CHUNK_1_MIB, ChunkPlanner.chooseChunkSize(100L * 1024 * 1024))

    // Multi-GB file must stay <= 1024 SQLite rows.
    val fourGb = 4L * 1024L * 1024L * 1024L
    val multiGbChunk = ChunkPlanner.chooseChunkSize(fourGb)
    assertEquals(0L, multiGbChunk % ChunkPlanner.MTPROTO_MIN_ALIGN_BYTES)
    assertTrue((fourGb + multiGbChunk - 1) / multiGbChunk <= 1024L)

    // Valid contiguous coverage
    val planned = ChunkPlanner.planChunks(1L, 700_000L)
    val completed = planned.map { it.copy(writtenBytes = it.length, isComplete = true) }
    assertTrue(ChunkPlanner.verifyContiguousCoverage(completed, 700_000L).isSuccess)

    // Gap rejection
    val gapped = completed.drop(1)
    assertTrue(ChunkPlanner.verifyContiguousCoverage(gapped, 700_000L).isFailure)

    // Overlap rejection
    val overlapped = listOf(
      completed[0],
      completed[1].copy(startOffset = completed[0].endOffset)
    )
    assertTrue(ChunkPlanner.verifyContiguousCoverage(overlapped, 700_000L).isFailure)

    // Sanitization & collision handling
    assertEquals("dir_sub_file_.bin", ChunkPlanner.sanitizeFileName("dir/sub/file?.bin"))
    File(downloadRoot, "dup.bin").writeText("a")
    assertEquals("dup (1).bin", ChunkPlanner.resolveUniqueFile(downloadRoot, "dup.bin").name)

    // Backoff math
    assertEquals(1000L, ChunkPlanner.computeBackoffDelayMs(RetryBackoffMode.FIXED, 4))
    assertEquals(3000L, ChunkPlanner.computeBackoffDelayMs(RetryBackoffMode.LINEAR, 3))
    assertEquals(4000L, ChunkPlanner.computeBackoffDelayMs(RetryBackoffMode.EXPONENTIAL, 3))
  }

  @Test
  fun rateLimiterAndDynamicConcurrency_adjustCorrectly() = runBlocking {
    val limiter = TokenBucketRateLimiter(0L)
    limiter.acquire(64 * 1024) // unlimited fast return
    assertEquals(0L, limiter.currentLimitBytesPerSecond())

    val ctrl = DynamicConcurrencyController(maxCeiling = 4, minFloor = 1)
    assertEquals(4, ctrl.effectiveLimit)
    ctrl.onRateLimited()
    assertEquals(2, ctrl.effectiveLimit)
    ctrl.onTransientFailure()
    assertEquals(1, ctrl.effectiveLimit)
    repeat(4) { ctrl.onChunkSuccess() }
    assertEquals(2, ctrl.effectiveLimit)
  }

  @Test
  fun singleAndParallelTransfers_matchSha256ByteForByte() = runBlocking {
    val engine = createEngine()
    try {
      val payload = deterministicBytes(1_200_000, seed = 17)
      val expectedHash = sha256(payload)

      val fileSingle = gateway.registerFile("single_file", payload)
      val taskSingle = engine.enqueueResolvedFile(fileSingle, DownloadPriority.NORMAL, chunkLimit = 1, speedLimitKbps = 0).getOrThrow()
      waitForStatus(taskSingle, setOf(DownloadStatus.COMPLETED, DownloadStatus.FAILED))

      val doneSingle = downloadRepo.getById(taskSingle)!!
      assertEquals(DownloadStatus.COMPLETED, doneSingle.status)
      assertEquals(expectedHash, doneSingle.sha256Checksum)
      assertTrue(doneSingle.integrityNote!!.contains("no source hash", ignoreCase = true))
      assertEquals(expectedHash, sha256(File(downloadRoot, doneSingle.destinationRelativePath).readBytes()))

      val fileParallel = gateway.registerFile("parallel_file", payload)
      val taskParallel = engine.enqueueResolvedFile(fileParallel, DownloadPriority.HIGH, chunkLimit = 4, speedLimitKbps = 0).getOrThrow()
      waitForStatus(taskParallel, setOf(DownloadStatus.COMPLETED, DownloadStatus.FAILED))

      val doneParallel = downloadRepo.getById(taskParallel)!!
      assertEquals(DownloadStatus.COMPLETED, doneParallel.status)
      assertEquals(expectedHash, doneParallel.sha256Checksum)
      assertEquals(expectedHash, sha256(File(downloadRoot, doneParallel.destinationRelativePath).readBytes()))

      assertEquals(2, historyRepo.history.first().size)
    } finally {
      engine.shutdown()
    }
  }

  @Test
  fun multipleSimultaneousDownloads_allCompleteCleanly() = runBlocking {
    settingsRepo.update(AppSettings(maxConcurrentDownloads = 2, defaultChunkCeiling = 2))
    val engine = createEngine()
    try {
      val files = (1..3).map { idx ->
        val bytes = deterministicBytes(600_000 + idx * 1024, seed = 30 + idx)
        gateway.registerFile("multi_$idx", bytes) to sha256(bytes)
      }
      val ids = files.map { (file, _) ->
        engine.enqueueResolvedFile(file, DownloadPriority.NORMAL, chunkLimit = 2, speedLimitKbps = 0).getOrThrow()
      }
      ids.forEach { waitForStatus(it, setOf(DownloadStatus.COMPLETED, DownloadStatus.FAILED)) }
      ids.zip(files).forEach { (id, pair) ->
        val task = downloadRepo.getById(id)!!
        assertEquals(DownloadStatus.COMPLETED, task.status)
        assertEquals(pair.second, task.sha256Checksum)
      }
    } finally {
      engine.shutdown()
    }
  }

  @Test
  fun pauseAndResume_neverRedownloadsCompletedChunks() = runBlocking {
    val engine = createEngine()
    try {
      val payload = deterministicBytes(4 * 256 * 1024, seed = 91) // 4 chunks of 256 KiB
      val file = gateway.registerFile("resumable", payload)
      gateway.perChunkDelayMs.set(45L)

      val taskId = engine.enqueueResolvedFile(file, DownloadPriority.HIGH, chunkLimit = 1, speedLimitKbps = 0).getOrThrow()
      withTimeout(5_000L) {
        while (downloadRepo.getChunksForTask(taskId).count { it.isComplete } < 1) {
          delay(20L)
        }
      }

      engine.pauseTask(taskId)
      waitForStatus(taskId, setOf(DownloadStatus.PAUSED))

      val completedBeforeResume = downloadRepo.getChunksForTask(taskId)
        .filter { it.isComplete }
        .map { it.startOffset }
        .toSet()
      assertTrue("Expected at least 1 chunk completed before pause", completedBeforeResume.isNotEmpty())

      gateway.downloadOffsets.clear()
      gateway.perChunkDelayMs.set(0L)
      engine.resumeTask(taskId)
      waitForStatus(taskId, setOf(DownloadStatus.COMPLETED, DownloadStatus.FAILED))

      val done = downloadRepo.getById(taskId)!!
      assertEquals(DownloadStatus.COMPLETED, done.status)
      assertEquals(sha256(payload), done.sha256Checksum)

      val redownloaded = gateway.downloadOffsets.toSet().intersect(completedBeforeResume)
      assertTrue("Completed chunks must not be re-downloaded on resume, got $redownloaded", redownloaded.isEmpty())
    } finally {
      engine.shutdown()
    }
  }

  @Test
  fun partialChunkFailure_retriesAndCompletes() = runBlocking {
    val engine = createEngine()
    try {
      val payload = deterministicBytes(700_000, seed = 55)
      val file = gateway.registerFile("flaky", payload)
      gateway.failOffsetOnce[262_144L] = AtomicInteger(1)

      val taskId = engine.enqueueResolvedFile(file, DownloadPriority.HIGH, chunkLimit = 2, speedLimitKbps = 0).getOrThrow()
      waitForStatus(taskId, setOf(DownloadStatus.COMPLETED, DownloadStatus.FAILED))

      val done = downloadRepo.getById(taskId)!!
      assertEquals(DownloadStatus.COMPLETED, done.status)
      assertEquals(sha256(payload), done.sha256Checksum)
    } finally {
      engine.shutdown()
    }
  }

  @Test
  fun restartRecovery_refreshesEphemeralFileIdAndFinishesMissingChunks() = runBlocking {
    val payload = deterministicBytes(3 * 256 * 1024, seed = 77)
    val file = gateway.registerFile("restart_file", payload)
    val chunks = ChunkPlanner.planChunks(0L, payload.size.toLong())
    // Pre-seed chunk 0 inside TDLib's hidden cache directory as if downloaded before process death
    gateway.preseedCachePrefix(file.remoteFileId, chunks[0].length)

    val taskId = downloadRepo.saveTask(
      com.example.domain.model.DownloadTaskModel(
        accountId = 1L,
        fileName = file.fileName,
        totalBytes = payload.size.toLong(),
        downloadedBytes = chunks[0].length,
        status = DownloadStatus.ACTIVE, // interrupted abruptly
        priority = DownloadPriority.HIGH,
        chunkLimit = 2,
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
      chunks.mapIndexed { idx, chunk ->
        chunk.copy(
          taskId = taskId,
          writtenBytes = if (idx == 0) chunk.length else 0L,
          isComplete = idx == 0,
          checksumVerified = idx == 0
        )
      }
    )

    // Rotate TDLib ephemeral fileId as happens across restarts
    gateway.rotateEphemeralFileId(file.remoteFileId)
    gateway.downloadOffsets.clear()

    val engine = createEngine()
    try {
      engine.reconcileAfterRestart()
      val reconciled = downloadRepo.getById(taskId)!!
      assertTrue(
        "Interrupted ACTIVE task should be re-queued/resumed automatically after restart, was ${reconciled.status}",
        reconciled.status in setOf(
          DownloadStatus.QUEUED,
          DownloadStatus.PREPARING,
          DownloadStatus.ACTIVE,
          DownloadStatus.VERIFYING,
          DownloadStatus.COMPLETED
        )
      )

      waitForStatus(taskId, setOf(DownloadStatus.COMPLETED, DownloadStatus.FAILED))

      val done = downloadRepo.getById(taskId)!!
      assertEquals(DownloadStatus.COMPLETED, done.status)
      assertEquals(sha256(payload), done.sha256Checksum)
      assertFalse("Chunk 0 offset should not be re-downloaded after restart", 0L in gateway.downloadOffsets)
    } finally {
      engine.shutdown()
    }
  }

  @Test
  fun storageExhaustion_pausesTaskGracefully() = runBlocking {
    availableBytes.set(1024L) // smaller than file + headroom
    val engine = createEngine(storageHeadroom = 1024L * 1024L)
    try {
      val payload = deterministicBytes(512 * 1024, seed = 13)
      val file = gateway.registerFile("low_space", payload)
      val taskId = engine.enqueueResolvedFile(file, DownloadPriority.NORMAL, chunkLimit = 2, speedLimitKbps = 0).getOrThrow()
      waitForStatus(taskId, setOf(DownloadStatus.PAUSED, DownloadStatus.FAILED))

      val paused = downloadRepo.getById(taskId)!!
      assertEquals(DownloadStatus.PAUSED, paused.status)
      assertTrue(paused.failureReason?.contains("storage", ignoreCase = true) == true)
    } finally {
      engine.shutdown()
    }
  }

  @Test
  fun fileFinalizer_rejectsSizeMismatchAndDoesNotPromotePartFile() = runBlocking {
    val part = File(downloadRoot, "corrupt.bin.part")
    val dest = File(downloadRoot, "corrupt.bin")
    part.writeBytes(ByteArray(100))

    val chunks = listOf(
      DownloadChunkModel(
        taskId = 1L,
        chunkIndex = 0,
        startOffset = 0L,
        endOffset = 199L,
        writtenBytes = 200L,
        isComplete = true,
        checksumVerified = true
      )
    )
    val result = FileFinalizer.verifyAndFinalize(part, dest, 200L, chunks)
    assertTrue(result is IntegrityVerificationResult.Failed)
    assertFalse("Corrupted .part must never be moved to destination", dest.exists())
    assertNotNull(part)
  }

  @Test
  fun throughputBenchmark_8MiB_recordsElapsedAndHeapDelta() = runBlocking {
    val engine = createEngine()
    try {
      val payload = deterministicBytes(8 * 1024 * 1024, seed = 101)
      val expectedHash = sha256(payload)
      val file = gateway.registerFile("bench_8mib", payload)

      val rt = Runtime.getRuntime()
      val heapBefore = rt.totalMemory() - rt.freeMemory()
      val startNs = System.nanoTime()

      val taskId = engine.enqueueResolvedFile(file, DownloadPriority.CRITICAL, chunkLimit = 4, speedLimitKbps = 0).getOrThrow()
      waitForStatus(taskId, setOf(DownloadStatus.COMPLETED, DownloadStatus.FAILED), timeoutMs = 30_000L)

      val elapsedMs = ((System.nanoTime() - startNs) / 1_000_000L).coerceAtLeast(1L)
      val heapAfter = rt.totalMemory() - rt.freeMemory()
      val mbPerSec = (payload.size / (1024.0 * 1024.0)) / (elapsedMs / 1000.0)
      println("OFFLINE_BENCHMARK 8MiB elapsed=${elapsedMs}ms throughput=${"%.1f".format(mbPerSec)}MB/s heapDelta=${(heapAfter - heapBefore) / 1024}KiB")

      val done = downloadRepo.getById(taskId)!!
      assertEquals(DownloadStatus.COMPLETED, done.status)
      assertEquals(expectedHash, done.sha256Checksum)
    } finally {
      engine.shutdown()
    }
  }

  @Test
  fun restartRecovery_preservesUserPausedTasksAndAutoResumesPreparingAndVerifyingTasks() = runBlocking {
    val payload1 = deterministicBytes(300_000, seed = 21)
    val payload2 = deterministicBytes(300_000, seed = 22)
    val payload3 = deterministicBytes(300_000, seed = 23)
    val file1 = gateway.registerFile("prep_task", payload1)
    val file2 = gateway.registerFile("verify_task", payload2)
    val file3 = gateway.registerFile("user_paused_task", payload3)

    val prepId = downloadRepo.saveTask(
      com.example.domain.model.DownloadTaskModel(
        accountId = 1L,
        fileName = file1.fileName,
        totalBytes = payload1.size.toLong(),
        status = DownloadStatus.PREPARING,
        priority = DownloadPriority.NORMAL,
        chunkLimit = 2,
        chatId = file1.chatId,
        messageId = file1.messageId,
        telegramFileId = file1.telegramFileId,
        remoteFileId = file1.remoteFileId,
        uniqueFileId = file1.uniqueFileId,
        destinationRelativePath = file1.fileName
      )
    )
    val verifyId = downloadRepo.saveTask(
      com.example.domain.model.DownloadTaskModel(
        accountId = 1L,
        fileName = file2.fileName,
        totalBytes = payload2.size.toLong(),
        status = DownloadStatus.VERIFYING,
        priority = DownloadPriority.NORMAL,
        chunkLimit = 2,
        chatId = file2.chatId,
        messageId = file2.messageId,
        telegramFileId = file2.telegramFileId,
        remoteFileId = file2.remoteFileId,
        uniqueFileId = file2.uniqueFileId,
        destinationRelativePath = file2.fileName
      )
    )
    val userPausedId = downloadRepo.saveTask(
      com.example.domain.model.DownloadTaskModel(
        accountId = 1L,
        fileName = file3.fileName,
        totalBytes = payload3.size.toLong(),
        status = DownloadStatus.PAUSED,
        failureReason = "Paused by user",
        policyHoldReasons = emptySet(),
        priority = DownloadPriority.HIGH,
        chunkLimit = 2,
        chatId = file3.chatId,
        messageId = file3.messageId,
        telegramFileId = file3.telegramFileId,
        remoteFileId = file3.remoteFileId,
        uniqueFileId = file3.uniqueFileId,
        destinationRelativePath = file3.fileName
      )
    )

    val engine = createEngine()
    try {
      engine.reconcileAfterRestart()
      // Idempotent second call must not corrupt state
      engine.reconcileAfterRestart()

      waitForStatus(prepId, setOf(DownloadStatus.COMPLETED, DownloadStatus.FAILED))
      waitForStatus(verifyId, setOf(DownloadStatus.COMPLETED, DownloadStatus.FAILED))

      assertEquals(DownloadStatus.COMPLETED, downloadRepo.getById(prepId)!!.status)
      assertEquals(DownloadStatus.COMPLETED, downloadRepo.getById(verifyId)!!.status)
      val pausedAfter = downloadRepo.getById(userPausedId)!!
      assertEquals(DownloadStatus.PAUSED, pausedAfter.status)
      assertEquals("Paused by user", pausedAfter.failureReason)
      assertTrue(pausedAfter.policyHoldReasons.isEmpty())
    } finally {
      engine.shutdown()
    }
  }

  @Test
  fun perAccountConcurrencyLimit_preventsHeadOfLineBlockingAcrossAccounts() = runBlocking {
    settingsRepo.update(
      AppSettings(
        maxConcurrentDownloads = 2,
        maxConcurrentDownloadsPerAccount = 1,
        defaultChunkCeiling = 1
      )
    )

    val acct1File1 = gateway.registerFile("acct1_a", deterministicBytes(600_000, seed = 61)).copy(accountId = 1L)
    val acct1File2 = gateway.registerFile("acct1_b", deterministicBytes(600_000, seed = 62)).copy(accountId = 1L)
    val acct2File1 = gateway.registerFile("acct2_a", deterministicBytes(600_000, seed = 63)).copy(accountId = 2L)

    val concurrentPerAccount = ConcurrentHashMap<Long, AtomicInteger>()
    val peakPerAccount = ConcurrentHashMap<Long, AtomicInteger>()
    val activeTotal = AtomicInteger(0)
    val peakTotal = AtomicInteger(0)

    val slowGateway = object : TelegramFileGateway by gateway {
      override suspend fun downloadChunk(
        accountId: Long,
        fileId: Int,
        priority: Int,
        offset: Long,
        limit: Long,
        ownerId: String
      ): Result<TdFileSnapshot> {
        val acctNow = concurrentPerAccount.getOrPut(accountId) { AtomicInteger(0) }.incrementAndGet()
        peakPerAccount.getOrPut(accountId) { AtomicInteger(0) }.updateAndGet { maxOf(it, acctNow) }
        val totalNow = activeTotal.incrementAndGet()
        peakTotal.updateAndGet { maxOf(it, totalNow) }
        try {
          delay(45L)
          return gateway.downloadChunk(accountId, fileId, priority, offset, limit, ownerId)
        } finally {
          activeTotal.decrementAndGet()
          concurrentPerAccount[accountId]?.decrementAndGet()
        }
      }

      override suspend fun downloadRange(
        accountId: Long,
        fileId: Int,
        priority: Int,
        offset: Long,
        limit: Long
      ): Result<Unit> = downloadChunk(accountId, fileId, priority, offset, limit, "legacy").map { }

      override suspend fun downloadRange(
        accountId: Long,
        fileId: Int,
        priority: Int,
        offset: Long,
        limit: Long,
        ownerId: String
      ): Result<Unit> = downloadChunk(accountId, fileId, priority, offset, limit, ownerId).map { }
    }

    val engine = ConduitDownloadEngine(
      downloadRootProvider = { downloadRoot },
      availableBytesProvider = { availableBytes.get() },
      gateway = slowGateway,
      downloadRepository = downloadRepo,
      historyRepository = historyRepo,
      statsRepository = statsRepo,
      settingsRepository = settingsRepo,
      ioDispatcher = Dispatchers.IO,
      storageSafetyHeadroomBytes = 1024L
    )
    try {
      val id1a = engine.enqueueResolvedFile(acct1File1, DownloadPriority.HIGH, chunkLimit = 1, speedLimitKbps = 0).getOrThrow()
      val id1b = engine.enqueueResolvedFile(acct1File2, DownloadPriority.HIGH, chunkLimit = 1, speedLimitKbps = 0).getOrThrow()
      val id2a = engine.enqueueResolvedFile(acct2File1, DownloadPriority.NORMAL, chunkLimit = 1, speedLimitKbps = 0).getOrThrow()

      listOf(id1a, id1b, id2a).forEach {
        waitForStatus(it, setOf(DownloadStatus.COMPLETED, DownloadStatus.FAILED), timeoutMs = 15_000L)
        assertEquals(DownloadStatus.COMPLETED, downloadRepo.getById(it)!!.status)
      }

      assertEquals(1, peakPerAccount[1L]?.get() ?: 0)
      assertEquals(1, peakPerAccount[2L]?.get() ?: 0)
      assertEquals(2, peakTotal.get())
    } finally {
      engine.shutdown()
    }
  }
}
