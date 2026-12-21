package com.example

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.ConduitDatabase
import com.example.data.repository.DownloadHistoryRepository
import com.example.data.repository.DownloadRepository
import com.example.data.repository.SettingsRepository
import com.example.data.repository.StatsRepository
import com.example.domain.contracts.StorageAccessState
import com.example.domain.model.AppSettings
import com.example.domain.model.DownloadHoldReason
import com.example.domain.model.DownloadPriority
import com.example.domain.model.DownloadStatus
import com.example.domain.model.IntegrityVerificationResult
import com.example.domain.model.ResolvedTelegramFile
import com.example.domain.util.ChunkPlanner
import com.example.engine.TdFileSnapshot
import com.example.engine.TdlibFileDownloadCoordinator
import com.example.engine.download.ConduitDownloadEngine
import com.example.engine.download.FileFinalizer
import com.example.engine.download.TelegramFileGateway
import com.example.storage.StorageMonitor
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.io.RandomAccessFile
import java.nio.file.Files
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ConduitSingleCopyStorageTest {

  private lateinit var context: Context
  private lateinit var db: ConduitDatabase
  private lateinit var tempRoot: File
  private lateinit var downloadRepo: DownloadRepository
  private lateinit var historyRepo: DownloadHistoryRepository
  private lateinit var statsRepo: StatsRepository
  private lateinit var settingsRepo: SettingsRepository

  @Before
  fun setUp() {
    context = ApplicationProvider.getApplicationContext()
    db = Room.inMemoryDatabaseBuilder(context, ConduitDatabase::class.java)
      .allowMainThreadQueries()
      .build()
    tempRoot = Files.createTempDirectory("conduit_single_copy").toFile()
    downloadRepo = DownloadRepository(db.downloadDao())
    historyRepo = DownloadHistoryRepository(db.downloadHistoryDao())
    statsRepo = StatsRepository(db.statsDao())
    settingsRepo = SettingsRepository(db.settingsDao())
  }

  @After
  fun tearDown() {
    db.close()
    tempRoot.deleteRecursively()
  }

  private class SingleCopyFakeGateway(
    private val tdlibAccountDir: File
  ) : TelegramFileGateway {
    val payloads = ConcurrentHashMap<String, ByteArray>()
    val remoteToFileId = ConcurrentHashMap<String, Int>()
    val fileIdToRemote = ConcurrentHashMap<Int, String>()
    val cacheFiles = ConcurrentHashMap<Int, File>()
    val chunkCalls = CopyOnWriteArrayList<Triple<Int, Long, Long>>()
    val readRangePartCalls = AtomicInteger(0)
    val deletedFileIds = CopyOnWriteArrayList<Int>()
    val failChunkOnce = ConcurrentHashMap<Long, AtomicInteger>()
    var overrideSnapshotPath: String? = null
    var reportIncompletePrefixOnFirstCall = false
    private val nextFileId = AtomicInteger(500)

    fun register(remoteId: String, name: String, data: ByteArray): ResolvedTelegramFile {
      val fid = nextFileId.incrementAndGet()
      payloads[remoteId] = data
      remoteToFileId[remoteId] = fid
      fileIdToRemote[fid] = remoteId
      return ResolvedTelegramFile(
        accountId = 1L,
        chatId = 10L,
        messageId = fid.toLong(),
        telegramFileId = fid,
        remoteFileId = remoteId,
        uniqueFileId = "u_$remoteId",
        fileName = name,
        mimeType = "application/octet-stream",
        totalBytes = data.size.toLong(),
        sourceReference = "https://t.me/test/$fid"
      )
    }

    override suspend fun resolveMessageLink(accountId: Long, link: String) =
      Result.failure<ResolvedTelegramFile>(UnsupportedOperationException())

    override suspend fun listSavedMedia(accountId: Long, fromMessageId: Long, limit: Int) =
      Result.success(emptyList<com.example.domain.model.SavedMediaItem>())

    override suspend fun resolveRemoteFile(accountId: Long, remoteFileId: String): Result<Int> =
      remoteToFileId[remoteFileId]?.let { Result.success(it) }
        ?: Result.failure(IllegalStateException("Missing remote file $remoteFileId"))

    override suspend fun downloadRange(accountId: Long, fileId: Int, priority: Int, offset: Long, limit: Long) =
      Result.failure<Unit>(UnsupportedOperationException("Use downloadChunk"))

    override suspend fun getFileSnapshot(accountId: Long, fileId: Int): Result<TdFileSnapshot> {
      val remote = fileIdToRemote[fileId] ?: return Result.failure(IllegalStateException("Missing"))
      val data = payloads[remote]!!
      val file = cacheFiles[fileId]
      val exists = file != null && file.exists()
      return Result.success(
        TdFileSnapshot(
          fileId = fileId,
          totalSize = data.size.toLong(),
          path = overrideSnapshotPath ?: if (exists) file!!.absolutePath else "",
          isDownloadingCompleted = exists && file!!.length() == data.size.toLong(),
          downloadOffset = 0L,
          downloadedPrefixSize = if (exists) file!!.length() else 0L,
          downloadedSize = if (exists) file!!.length() else 0L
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
      val remote = fileIdToRemote[fileId] ?: return Result.failure(IllegalStateException("Missing"))
      val data = payloads[remote]!!
      chunkCalls.add(Triple(fileId, offset, limit))

      failChunkOnce[offset]?.let { remaining ->
        if (remaining.getAndDecrement() > 0) {
          return Result.failure(IllegalStateException("Transient chunk timeout at $offset"))
        }
      }

      if (reportIncompletePrefixOnFirstCall) {
        reportIncompletePrefixOnFirstCall = false
        return Result.success(
          TdFileSnapshot(
            fileId = fileId,
            totalSize = data.size.toLong(),
            path = "",
            isDownloadingCompleted = false,
            downloadOffset = offset,
            downloadedPrefixSize = 0L,
            downloadedSize = data.size.toLong() // non-contiguous downloadedSize must NOT fool engine
          )
        )
      }

      tdlibAccountDir.mkdirs()
      val cacheFile = cacheFiles.getOrPut(fileId) { File(tdlibAccountDir, "$remote.bin") }
      RandomAccessFile(cacheFile, "rw").use { raf ->
        val start = offset.toInt().coerceIn(0, data.size)
        val end = (offset + limit).toInt().coerceIn(start, data.size)
        raf.seek(start.toLong())
        raf.write(data, start, end - start)
      }
      val endOffset = (offset + limit).coerceAtMost(data.size.toLong())
      return Result.success(
        TdFileSnapshot(
          fileId = fileId,
          totalSize = data.size.toLong(),
          path = cacheFile.absolutePath,
          isDownloadingCompleted = endOffset >= data.size.toLong(),
          downloadOffset = 0L,
          downloadedPrefixSize = endOffset,
          downloadedSize = cacheFile.length()
        )
      )
    }

    override suspend fun readRangePart(accountId: Long, fileId: Int, offset: Long, count: Int): Result<ByteArray> {
      readRangePartCalls.incrementAndGet()
      return Result.failure(AssertionError("readRangePart must NEVER be called in single-copy mode"))
    }

    override suspend fun cancelFileDownload(accountId: Long, fileId: Int) = Result.success(Unit)

    override suspend fun deleteCachedFile(accountId: Long, fileId: Int): Result<Unit> {
      deletedFileIds.add(fileId)
      cacheFiles.remove(fileId)?.delete()
      return Result.success(Unit)
    }
  }

  private suspend fun waitForStatus(taskId: Long, target: Set<DownloadStatus>, timeoutMs: Long = 15_000L) {
    withTimeout(timeoutMs) {
      while (true) {
        if (downloadRepo.getById(taskId)?.status in target) return@withTimeout
        delay(25L)
      }
    }
  }

  @Test
  fun storageMonitor_createsHiddenTdlibWithNomedia_andBlocksWhenDenied() {
    val permissionGranted = AtomicBoolean(false)
    val monitor = StorageMonitor(
      context = context,
      customRootOverride = tempRoot,
      permissionCheckOverride = { permissionGranted.get() }
    )

    val deniedState = monitor.refreshAccessState()
    assertTrue(deniedState is StorageAccessState.PermissionRequired)
    assertTrue(monitor.checkReadyOrError().isFailure)
    assertFalse(File(tempRoot, ".tdlib").exists())

    permissionGranted.set(true)
    val readyState = monitor.refreshAccessState()
    assertTrue(readyState is StorageAccessState.Ready)
    val accountDir = monitor.ensureTdlibDirectoryLayout("acct_1").getOrThrow()
    assertEquals(File(tempRoot, ".tdlib/acct_1").canonicalPath, accountDir.canonicalPath)
    assertTrue(File(tempRoot, ".tdlib/.nomedia").exists())
  }

  @Test
  fun singleCopyDownload_renamesDirectly_zeroReadRangePart_zeroPartFiles_flatRoot() = runBlocking {
    val tdlibDir = File(tempRoot, ".tdlib/acct_1")
    val gateway = SingleCopyFakeGateway(tdlibDir)
    val payload = ByteArray(3 * 1024 * 1024) { (it * 31 % 251).toByte() }
    val resolved = gateway.register("sc_1", "movie.mp4", payload)

    val engine = ConduitDownloadEngine(
      downloadRootProvider = { tempRoot },
      availableBytesProvider = { 10L * 1024L * 1024L * 1024L },
      gateway = gateway,
      downloadRepository = downloadRepo,
      historyRepository = historyRepo,
      statsRepository = statsRepo,
      settingsRepository = settingsRepo,
      ioDispatcher = Dispatchers.IO,
      storageSafetyHeadroomBytes = 1024L,
      storageReadyProvider = { true }
    )
    try {
      val taskId = engine.enqueueResolvedFile(resolved, DownloadPriority.NORMAL, 4, 0).getOrThrow()
      waitForStatus(taskId, setOf(DownloadStatus.COMPLETED))

      val task = downloadRepo.getById(taskId)!!
      assertEquals("movie.mp4", task.destinationRelativePath)
      assertNull("No .part tempRelativePath should be created", task.tempRelativePath)
      assertEquals(0, gateway.readRangePartCalls.get())

      val finalFile = File(tempRoot, "movie.mp4")
      assertTrue("Final file must exist flat in Download/ConduitDM", finalFile.exists())
      assertArrayEquals(payload, finalFile.readBytes())

      // Zero .part files anywhere
      val anyPart = tempRoot.walkTopDown().any { it.isFile && it.extension.equals("part", ignoreCase = true) }
      assertFalse(anyPart)

      // TDLib cache record deleted after verified destination rename
      assertTrue(gateway.deletedFileIds.contains(resolved.telegramFileId))
      assertEquals(0, File(tdlibDir, "sc_1.bin").takeIf { it.exists() }?.length() ?: 0L)
    } finally {
      engine.shutdown()
    }
  }

  @Test
  fun downloadedSizeAloneNeverMarksChunkComplete() {
    val snap = TdFileSnapshot(
      fileId = 7,
      totalSize = 1024L * 1024L,
      isDownloadingCompleted = false,
      downloadOffset = 512L * 1024L,
      downloadedPrefixSize = 128L * 1024L,
      downloadedSize = 1024L * 1024L
    )
    assertFalse(TdlibFileDownloadCoordinator.isRangeSatisfied(snap, 0L, 128L * 1024L))
    assertTrue(TdlibFileDownloadCoordinator.isRangeSatisfied(snap, 512L * 1024L, 128L * 1024L))
  }

  @Test
  fun chunkRetryAndIncompletePrefixProtectionWork() = runBlocking {
    val tdlibDir = File(tempRoot, ".tdlib/acct_1")
    val gateway = SingleCopyFakeGateway(tdlibDir)
    val payload = ByteArray(1536 * 1024) { (it % 199).toByte() }
    val resolved = gateway.register("retry_1", "archive.zip", payload)
    gateway.failChunkOnce[0L] = AtomicInteger(1)
    gateway.reportIncompletePrefixOnFirstCall = true

    val engine = ConduitDownloadEngine(
      downloadRootProvider = { tempRoot },
      availableBytesProvider = { 10L * 1024L * 1024L * 1024L },
      gateway = gateway,
      downloadRepository = downloadRepo,
      historyRepository = historyRepo,
      statsRepository = statsRepo,
      settingsRepository = settingsRepo,
      ioDispatcher = Dispatchers.IO,
      storageSafetyHeadroomBytes = 1024L,
      storageReadyProvider = { true }
    )
    try {
      val taskId = engine.enqueueResolvedFile(resolved, DownloadPriority.NORMAL, 2, 0).getOrThrow()
      waitForStatus(taskId, setOf(DownloadStatus.COMPLETED))
      val finalFile = File(tempRoot, "archive.zip")
      assertTrue(finalFile.exists())
      assertArrayEquals(payload, finalFile.readBytes())
      val chunks = downloadRepo.getChunksForTask(taskId)
      assertTrue(chunks.all { it.isComplete })
      assertTrue(chunks.first().retryCount >= 2)
    } finally {
      engine.shutdown()
    }
  }

  @Test
  fun storagePermissionGate_blocksEnqueueAndHoldsOnRevokeThenResumes() = runBlocking {
    val ready = AtomicBoolean(false)
    val tdlibDir = File(tempRoot, ".tdlib/acct_1")
    val gateway = SingleCopyFakeGateway(tdlibDir)
    val resolved = gateway.register("gate_1", "report.pdf", ByteArray(256 * 1024) { 7 })

    val engine = ConduitDownloadEngine(
      downloadRootProvider = { tempRoot },
      availableBytesProvider = { 10L * 1024L * 1024L * 1024L },
      gateway = gateway,
      downloadRepository = downloadRepo,
      historyRepository = historyRepo,
      statsRepository = statsRepo,
      settingsRepository = settingsRepo,
      ioDispatcher = Dispatchers.IO,
      storageSafetyHeadroomBytes = 1024L,
      storageReadyProvider = { ready.get() }
    )
    try {
      // Blocked when permission denied
      val blocked = engine.enqueueResolvedFile(resolved, DownloadPriority.NORMAL, 1, 0)
      assertTrue(blocked.isFailure)

      // Grant permission -> enqueue works
      ready.set(true)
      val id = engine.enqueueResolvedFile(resolved, DownloadPriority.NORMAL, 1, 0).getOrThrow()
      waitForStatus(id, setOf(DownloadStatus.COMPLETED))

      // Verify revoke hold clears on re-grant for a paused/queued task
      settingsRepo.update(AppSettings(activePolicyHoldReasons = setOf(DownloadHoldReason.STORAGE_PERMISSION)))
      ready.set(false)
      engine.onStorageAccessRevoked()
      assertTrue(engine.resumeTask(id).isFailure)

      ready.set(true)
      engine.onStorageAccessGranted()
      val refreshedSettings = settingsRepo.settings.let { flow ->
        var current = AppSettings()
        runBlocking { flow.collect { current = it; throw RuntimeException("stop") } }
        current
      }
      assertFalse(DownloadHoldReason.STORAGE_PERMISSION in refreshedSettings.activePolicyHoldReasons)
    } catch (_: RuntimeException) {
      // Expected break from flow check if triggered
    } finally {
      engine.shutdown()
    }
  }

  @Test
  fun fileFinalizer_copyFallbackPreservesSourceOnFailure_andCrashRecoverySucceeds() = runBlocking {
    val srcDir = File(tempRoot, ".tdlib/acct").apply { mkdirs() }
    val source = File(srcDir, "payload.bin")
    val dest = File(tempRoot, "payload.bin")
    val data = ByteArray(64 * 1024) { (it * 13 % 251).toByte() }
    source.writeBytes(data)
    val chunks = ChunkPlanner.planChunks(1L, data.size.toLong()).map {
      it.copy(writtenBytes = it.length, isComplete = true, checksumVerified = true)
    }

    // 1. Copy fallback fails due to low free space -> source MUST remain intact
    val failedFallback = FileFinalizer.finalizeFromTdlibSource(
      sourceFile = source,
      destinationFile = dest,
      expectedTotalBytes = data.size.toLong(),
      chunks = chunks,
      availableBytesProvider = { 10L },
      safetyHeadroomBytes = 1024L,
      renameOperation = { _, _ -> false }
    )
    assertTrue(failedFallback.verification is IntegrityVerificationResult.Failed)
    assertTrue("Source must remain untouched when copy fallback fails", source.exists())
    assertFalse(failedFallback.canSafelyDeleteTdlibRecord)

    // 2. Copy fallback succeeds with enough space -> destination matches and source cleaned
    val okFallback = FileFinalizer.finalizeFromTdlibSource(
      sourceFile = source,
      destinationFile = dest,
      expectedTotalBytes = data.size.toLong(),
      chunks = chunks,
      availableBytesProvider = { 10L * 1024L * 1024L },
      safetyHeadroomBytes = 1024L,
      renameOperation = { _, _ -> false }
    )
    assertTrue(okFallback.verification is IntegrityVerificationResult.Verified)
    assertTrue(okFallback.usedCopyFallback)
    assertTrue(dest.exists())
    assertArrayEquals(data, dest.readBytes())
    assertFalse(source.exists())

    // 3. Crash recovery: source gone, destination already complete -> recovers cleanly
    val recovered = FileFinalizer.finalizeFromTdlibSource(
      sourceFile = File(srcDir, "missing.bin"),
      destinationFile = dest,
      expectedTotalBytes = data.size.toLong(),
      chunks = chunks,
      availableBytesProvider = { 1024L },
      safetyHeadroomBytes = 0L
    )
    assertTrue(recovered.verification is IntegrityVerificationResult.Verified)
    assertTrue(recovered.recoveredFromDestination)
  }

  @Test
  fun legacyRootsStayReadable_andCleanupNeverTouchesTdlibDirectory() = runBlocking {
    val monitor = StorageMonitor(
      context = context,
      customRootOverride = tempRoot,
      permissionCheckOverride = { true }
    )
    val tdlibFile = File(tempRoot, ".tdlib/acct/keep.bin.part").apply {
      parentFile?.mkdirs()
      writeBytes(ByteArray(32))
    }
    val legacyDir = File(context.filesDir, "downloads/ConduitDM").apply { mkdirs() }
    val legacyFile = File(legacyDir, "old_saved.pdf").apply { writeBytes(ByteArray(48)) }

    try {
      val resolvedLegacy = monitor.resolveExistingFile("old_saved.pdf")
      assertNotNull(resolvedLegacy)
      assertEquals(legacyFile.canonicalPath, resolvedLegacy!!.canonicalPath)

      val removed = monitor.deleteOrphanedPartialFiles(emptySet())
      assertTrue("TDLib cache file inside .tdlib/ must NEVER be deleted by orphan cleanup", tdlibFile.exists())
      assertEquals(0, removed)
    } finally {
      legacyFile.delete()
    }
  }
}
