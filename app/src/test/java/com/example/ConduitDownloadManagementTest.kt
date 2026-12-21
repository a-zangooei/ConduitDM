package com.example

import android.content.Context
import android.content.pm.PackageManager
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.ConduitDatabase
import com.example.data.repository.DownloadHistoryRepository
import com.example.data.repository.DownloadRepository
import com.example.data.repository.SettingsRepository
import com.example.data.repository.StatsRepository
import com.example.domain.model.AppSettings
import com.example.domain.model.DownloadCategory
import com.example.domain.model.DownloadPriority
import com.example.domain.model.DownloadStatus
import com.example.domain.model.DownloadTaskModel
import com.example.domain.model.DuplicateMatchType
import com.example.domain.model.DuplicatePolicy
import com.example.domain.model.QueueReorderDirection
import com.example.domain.model.ResolvedTelegramFile
import com.example.domain.model.SavedMediaItem
import com.example.domain.util.DownloadCategoryResolver
import com.example.domain.util.DuplicateDetector
import com.example.domain.util.FairQueueScheduler
import com.example.engine.download.ConduitDownloadEngine
import com.example.engine.download.TelegramFileGateway
import com.example.storage.StorageMonitor
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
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
import java.nio.file.Files
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

private class Phase4FakeGateway : TelegramFileGateway {
  val payloads = ConcurrentHashMap<String, ByteArray>()
  val fileIdToRemote = ConcurrentHashMap<Int, String>()
  val remoteToFileId = ConcurrentHashMap<String, Int>()
  val activeRequests = AtomicInteger(0)
  val peakActiveRequests = AtomicInteger(0)
  val chunkDelayMs = AtomicLong(0L)
  val failRemoteIds = ConcurrentHashMap.newKeySet<String>()
  val dispatchedFileIds = java.util.concurrent.CopyOnWriteArrayList<Int>()
  private val nextId = AtomicInteger(500)

  fun register(
    remoteId: String,
    fileName: String,
    mimeType: String,
    bytes: ByteArray,
    uniqueId: String = "uniq_$remoteId"
  ): ResolvedTelegramFile {
    val fid = nextId.incrementAndGet()
    payloads[remoteId] = bytes
    fileIdToRemote[fid] = remoteId
    remoteToFileId[remoteId] = fid
    return ResolvedTelegramFile(
      accountId = 1L,
      chatId = -1001L,
      messageId = fid.toLong(),
      telegramFileId = fid,
      remoteFileId = remoteId,
      uniqueFileId = uniqueId,
      fileName = fileName,
      mimeType = mimeType,
      totalBytes = bytes.size.toLong(),
      sourceReference = "https://t.me/test/$fid"
    )
  }

  override suspend fun resolveMessageLink(accountId: Long, link: String): Result<ResolvedTelegramFile> =
    Result.failure(UnsupportedOperationException("Not used"))

  override suspend fun listSavedMedia(accountId: Long, fromMessageId: Long, limit: Int): Result<List<SavedMediaItem>> =
    Result.success(emptyList())

  override suspend fun resolveRemoteFile(accountId: Long, remoteFileId: String): Result<Int> =
    remoteToFileId[remoteFileId]?.let { Result.success(it) }
      ?: Result.failure(IllegalStateException("Missing remote file $remoteFileId"))

  override suspend fun downloadRange(
    accountId: Long,
    fileId: Int,
    priority: Int,
    offset: Long,
    limit: Long
  ): Result<Unit> {
    val remote = fileIdToRemote[fileId] ?: return Result.failure(IllegalStateException("Missing file"))
    val current = activeRequests.incrementAndGet()
    peakActiveRequests.updateAndGet { maxOf(it, current) }
    try {
      dispatchedFileIds.add(fileId)
      if (chunkDelayMs.get() > 0L) delay(chunkDelayMs.get())
      if (remote in failRemoteIds) {
        return Result.failure(IllegalStateException("Permanent mock failure for $remote"))
      }
      return Result.success(Unit)
    } finally {
      activeRequests.decrementAndGet()
    }
  }

  private val tdlibFiles = ConcurrentHashMap<Int, File>()
  var tdlibCacheRoot: File? = null

  override suspend fun getFileSnapshot(accountId: Long, fileId: Int): Result<com.example.engine.TdFileSnapshot> {
    val remote = fileIdToRemote[fileId] ?: return Result.failure(IllegalStateException("Missing file"))
    val data = payloads[remote] ?: return Result.failure(IllegalStateException("Missing payload"))
    val cacheFile = tdlibFiles[fileId]
    val exists = cacheFile != null && cacheFile.exists()
    return Result.success(
      com.example.engine.TdFileSnapshot(
        fileId = fileId,
        totalSize = data.size.toLong(),
        path = if (exists) cacheFile.absolutePath else "",
        isDownloadingCompleted = exists && cacheFile.length() == data.size.toLong(),
        downloadOffset = 0L,
        downloadedPrefixSize = if (exists) cacheFile.length() else 0L,
        downloadedSize = if (exists) cacheFile.length() else 0L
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
  ): Result<com.example.engine.TdFileSnapshot> {
    val remote = fileIdToRemote[fileId] ?: return Result.failure(IllegalStateException("Missing file"))
    val data = payloads[remote] ?: return Result.failure(IllegalStateException("Missing payload"))
    val current = activeRequests.incrementAndGet()
    peakActiveRequests.updateAndGet { maxOf(it, current) }
    try {
      dispatchedFileIds.add(fileId)
      if (chunkDelayMs.get() > 0L) delay(chunkDelayMs.get())
      if (remote in failRemoteIds) {
        return Result.failure(IllegalStateException("Permanent mock failure for $remote"))
      }
      val dir = tdlibCacheRoot ?: return Result.failure(IllegalStateException("No tdlibCacheRoot configured"))
      dir.mkdirs()
      val cacheFile = tdlibFiles.getOrPut(fileId) { File(dir, "$remote.bin") }
      val raf = java.io.RandomAccessFile(cacheFile, "rw")
      try {
        val start = offset.toInt().coerceIn(0, data.size)
        val end = (offset + limit).toInt().coerceIn(start, data.size)
        raf.seek(start.toLong())
        raf.write(data, start, end - start)
      } finally {
        raf.close()
      }
      val endOffset = (offset + limit).coerceAtMost(data.size.toLong())
      return Result.success(
        com.example.engine.TdFileSnapshot(
          fileId = fileId,
          totalSize = data.size.toLong(),
          path = cacheFile.absolutePath,
          isDownloadingCompleted = cacheFile.length() >= data.size.toLong(),
          downloadOffset = 0L,
          downloadedPrefixSize = endOffset,
          downloadedSize = cacheFile.length()
        )
      )
    } finally {
      activeRequests.decrementAndGet()
    }
  }

  override suspend fun readRangePart(accountId: Long, fileId: Int, offset: Long, count: Int): Result<ByteArray> =
    Result.failure(UnsupportedOperationException("readRangePart must not be used in single-copy mode"))

  override suspend fun cancelFileDownload(accountId: Long, fileId: Int): Result<Unit> = Result.success(Unit)
  override suspend fun deleteCachedFile(accountId: Long, fileId: Int): Result<Unit> {
    tdlibFiles.remove(fileId)?.delete()
    return Result.success(Unit)
  }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ConduitDownloadManagementTest {

  private lateinit var context: Context
  private lateinit var db: ConduitDatabase
  private lateinit var downloadRoot: File
  private lateinit var downloadRepo: DownloadRepository
  private lateinit var historyRepo: DownloadHistoryRepository
  private lateinit var statsRepo: StatsRepository
  private lateinit var settingsRepo: SettingsRepository
  private lateinit var gateway: Phase4FakeGateway
  private val nowClock = AtomicLong(1_700_000_000_000L)

  @Before
  fun setUp() {
    context = ApplicationProvider.getApplicationContext()
    db = Room.inMemoryDatabaseBuilder(context, ConduitDatabase::class.java)
      .allowMainThreadQueries()
      .build()
    downloadRoot = Files.createTempDirectory("conduit_p4_test").toFile()
    downloadRepo = DownloadRepository(db.downloadDao())
    historyRepo = DownloadHistoryRepository(db.downloadHistoryDao())
    statsRepo = StatsRepository(db.statsDao())
    settingsRepo = SettingsRepository(db.settingsDao())
    gateway = Phase4FakeGateway().apply {
      tdlibCacheRoot = File(downloadRoot, ".tdlib/test_acct")
    }
    nowClock.set(1_700_000_000_000L)
  }

  @After
  fun tearDown() {
    db.close()
    downloadRoot.deleteRecursively()
  }

  private fun createEngine(
    onFinalized: ((File, String?) -> Unit)? = null
  ) = ConduitDownloadEngine(
    downloadRootProvider = { downloadRoot },
    availableBytesProvider = { 2L * 1024L * 1024L * 1024L },
    gateway = gateway,
    downloadRepository = downloadRepo,
    historyRepository = historyRepo,
    statsRepository = statsRepo,
    settingsRepository = settingsRepo,
    ioDispatcher = Dispatchers.IO,
    storageSafetyHeadroomBytes = 1024L,
    nowMillisProvider = { nowClock.get() },
    onFileFinalized = onFinalized
  )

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
  fun categoryResolver_classifiesAllSixCategoriesAndPaths() {
    assertEquals(DownloadCategory.VIDEO, DownloadCategoryResolver.resolve("video/mp4", "clip.bin"))
    assertEquals(DownloadCategory.AUDIO, DownloadCategoryResolver.resolve("audio/flac", "track.bin"))
    assertEquals(DownloadCategory.DOCUMENTS, DownloadCategoryResolver.resolve("application/pdf", "spec.bin"))
    assertEquals(DownloadCategory.ARCHIVES, DownloadCategoryResolver.resolve("application/zip", "pack.bin"))
    assertEquals(DownloadCategory.IMAGES, DownloadCategoryResolver.resolve("image/png", "photo.bin"))
    assertEquals(DownloadCategory.OTHER, DownloadCategoryResolver.resolve("application/octet-stream", "blob.dat"))

    // Extension fallback
    assertEquals(DownloadCategory.VIDEO, DownloadCategoryResolver.resolve("", "movie.mkv"))
    assertEquals(DownloadCategory.AUDIO, DownloadCategoryResolver.resolve("", "podcast.opus"))
    assertEquals(DownloadCategory.DOCUMENTS, DownloadCategoryResolver.resolve("", "notes.md"))
    assertEquals(DownloadCategory.ARCHIVES, DownloadCategoryResolver.resolve("", "backup.tar.zst"))
    assertEquals(DownloadCategory.IMAGES, DownloadCategoryResolver.resolve("", "banner.webp"))

    // Relative path classification
    assertEquals(DownloadCategory.ARCHIVES, DownloadCategoryResolver.resolveFromRelativePath("Archives/release.zip"))
    assertEquals(DownloadCategory.VIDEO, DownloadCategoryResolver.resolveFromRelativePath("Video/sample.mp4"))
  }

  @Test
  fun duplicateDetector_neverMatchesFilenameAloneAndChecksReliableSignals() {
    val existing = DownloadTaskModel(
      id = 1L,
      accountId = 1L,
      fileName = "report.pdf",
      mimeType = "application/pdf",
      totalBytes = 2048L,
      status = DownloadStatus.COMPLETED,
      chatId = -1L,
      messageId = 10L,
      telegramFileId = 100,
      remoteFileId = "rem_1",
      uniqueFileId = "uniq_alpha",
      sha256Checksum = "deadbeef1234"
    )

    // 1. Same filename ONLY, different uniqueId, size, and hash -> NOT a duplicate
    val sameNameOnly = ResolvedTelegramFile(
      accountId = 1L, chatId = -1L, messageId = 11L, telegramFileId = 101,
      remoteFileId = "rem_2", uniqueFileId = "uniq_beta",
      fileName = "report.pdf", mimeType = "application/pdf", totalBytes = 9999L, sourceReference = ""
    )
    assertNull(DuplicateDetector.findMatch(sameNameOnly, listOf(existing)))

    // 2. Same Telegram uniqueFileId -> UNIQUE_FILE_ID match
    val byUniqueId = sameNameOnly.copy(fileName = "renamed.pdf", uniqueFileId = "uniq_alpha")
    assertEquals(DuplicateMatchType.UNIQUE_FILE_ID, DuplicateDetector.findMatch(byUniqueId, listOf(existing))?.matchType)

    // 3. Local SHA-256 content hash match
    val byHash = sameNameOnly.copy(fileName = "different.pdf")
    assertEquals(
      DuplicateMatchType.LOCAL_SHA256,
      DuplicateDetector.findMatch(byHash, listOf(existing), useContentHash = true, candidateSha256 = "DEADBEEF1234")?.matchType
    )

    // 4. Specific MIME + exact size match (not content-verified)
    val byMeta = sameNameOnly.copy(fileName = "copy.pdf", totalBytes = 2048L)
    val metaMatch = DuplicateDetector.findMatch(byMeta, listOf(existing))
    assertEquals(DuplicateMatchType.SIZE_AND_MIME, metaMatch?.matchType)
    assertTrue(metaMatch!!.detail.contains("not content-verified", ignoreCase = true))

    // 5. Generic application/octet-stream must NOT trigger metadata match
    val genericExisting = existing.copy(mimeType = "application/octet-stream", uniqueFileId = "uniq_g1")
    val genericCandidate = byMeta.copy(mimeType = "application/octet-stream", uniqueFileId = "uniq_g2")
    assertNull(DuplicateDetector.findMatch(genericCandidate, listOf(genericExisting)))
  }

  @Test
  fun fairQueueScheduler_ageBoostPreventsLowPriorityStarvation() {
    val t0 = 1_700_000_000_000L
    val oldLow = DownloadTaskModel(
      id = 1L, fileName = "old_low.bin", priority = DownloadPriority.LOW, queueOrder = 1, queuedAtMillis = t0
    )
    val earlyHigh = DownloadTaskModel(
      id = 2L, fileName = "early_high.bin", priority = DownloadPriority.HIGH, queueOrder = 2, queuedAtMillis = t0 + 5 * 60_000L
    )

    // Initially at +10 min (below 15-min aging step), earlyHigh (weight 2) beats oldLow (weight 0)
    assertEquals(2L, FairQueueScheduler.sortForDispatch(listOf(oldLow, earlyHigh), nowMillis = t0 + 10 * 60_000L, agingStepMinutes = 15).first().id)

    // At +45 min, oldLow has waited 45 min (3 boost steps -> score 0 + 3 = 3) and beats a fresh HIGH task (weight 2)
    val freshHigh = earlyHigh.copy(queuedAtMillis = t0 + 44 * 60_000L)
    val afterWait = t0 + 45 * 60_000L
    assertTrue(FairQueueScheduler.isAgeBoosted(oldLow, afterWait, agingStepMinutes = 15))
    assertEquals(3, FairQueueScheduler.effectiveScore(oldLow, afterWait, agingStepMinutes = 15))
    assertEquals(1L, FairQueueScheduler.sortForDispatch(listOf(oldLow, freshHigh), nowMillis = afterWait, agingStepMinutes = 15).first().id)
  }

  @Test
  fun queuePauseResumeAndReorder_persistInRoomAndGateDispatch() = runBlocking {
    settingsRepo.update(AppSettings(maxConcurrentDownloads = 1, queuePaused = false))
    val engine = createEngine()
    try {
      engine.pauseQueue()
      assertTrue(engine.isQueuePaused.value)
      assertTrue(settingsRepo.settings.first().queuePaused)

      val f1 = gateway.register("r1", "a.bin", "application/octet-stream", ByteArray(64 * 1024))
      val f2 = gateway.register("r2", "b.bin", "application/octet-stream", ByteArray(64 * 1024))
      val f3 = gateway.register("r3", "c.bin", "application/octet-stream", ByteArray(64 * 1024))

      val id1 = engine.enqueueResolvedFile(f1, DownloadPriority.NORMAL, 1, 0).getOrThrow()
      val id2 = engine.enqueueResolvedFile(f2, DownloadPriority.NORMAL, 1, 0).getOrThrow()
      val id3 = engine.enqueueResolvedFile(f3, DownloadPriority.NORMAL, 1, 0).getOrThrow()

      // While queue is paused, nothing dispatches
      delay(120L)
      assertTrue(gateway.dispatchedFileIds.isEmpty())

      // Reorder: move id3 to TOP, move id1 DOWN
      engine.moveTask(id3, QueueReorderDirection.TOP)
      var ordered = downloadRepo.tasks.first().map { it.id }
      assertEquals(listOf(id3, id1, id2), ordered)

      engine.moveTask(id1, QueueReorderDirection.DOWN)
      ordered = downloadRepo.tasks.first().map { it.id }
      assertEquals(listOf(id3, id2, id1), ordered)

      engine.moveTask(id1, QueueReorderDirection.UP)
      ordered = downloadRepo.tasks.first().map { it.id }
      assertEquals(listOf(id3, id1, id2), ordered)

      // Resume queue and verify all finish in flat public root
      engine.resumeQueue()
      assertFalse(engine.isQueuePaused.value)
      listOf(id1, id2, id3).forEach { waitForStatus(it, setOf(DownloadStatus.COMPLETED)) }
      assertEquals(DownloadCategory.OTHER, downloadRepo.getById(id3)!!.category)
      assertEquals("c.bin", downloadRepo.getById(id3)!!.destinationRelativePath)
    } finally {
      engine.shutdown()
    }
  }

  @Test
  fun globalMaxChunkRequests_capsSimultaneousChunkReadsAcrossFiles() = runBlocking {
    settingsRepo.update(AppSettings(maxConcurrentDownloads = 2, defaultChunkCeiling = 4, globalMaxChunkRequests = 2))
    gateway.chunkDelayMs.set(35L)
    val engine = createEngine()
    try {
      val f1 = gateway.register("g1", "one.mp4", "video/mp4", ByteArray(4 * 256 * 1024))
      val f2 = gateway.register("g2", "two.mp4", "video/mp4", ByteArray(4 * 256 * 1024))

      val id1 = engine.enqueueResolvedFile(f1, DownloadPriority.HIGH, chunkLimit = 4, speedLimitKbps = 0).getOrThrow()
      val id2 = engine.enqueueResolvedFile(f2, DownloadPriority.HIGH, chunkLimit = 4, speedLimitKbps = 0).getOrThrow()

      waitForStatus(id1, setOf(DownloadStatus.COMPLETED))
      waitForStatus(id2, setOf(DownloadStatus.COMPLETED))

      assertTrue(
        "Peak active chunk requests (${gateway.peakActiveRequests.get()}) exceeded global cap of 2",
        gateway.peakActiveRequests.get() <= 2
      )
      assertEquals(DownloadCategory.VIDEO, downloadRepo.getById(id1)!!.category)
    } finally {
      engine.shutdown()
    }
  }

  @Test
  fun retryAllFailedAndSingleCopyFlatFinalizationWork() = runBlocking {
    val scannedFlag = AtomicBoolean(false)
    settingsRepo.update(AppSettings(maxConcurrentDownloads = 1))
    val engine = createEngine(
      onFinalized = { file, mime ->
        assertTrue(file.exists())
        assertEquals("guide.pdf", file.name)
        assertEquals(downloadRoot.canonicalPath, file.parentFile?.canonicalPath)
        assertEquals("application/pdf", mime)
        scannedFlag.set(true)
      }
    )
    try {
      val doc = gateway.register("doc_fail", "guide.pdf", "application/pdf", ByteArray(128 * 1024))
      gateway.failRemoteIds.add("doc_fail")

      val id = engine.enqueueResolvedFile(doc, DownloadPriority.NORMAL, 1, 0).getOrThrow()
      waitForStatus(id, setOf(DownloadStatus.FAILED))

      gateway.failRemoteIds.remove("doc_fail")
      engine.retryAllFailed()
      waitForStatus(id, setOf(DownloadStatus.COMPLETED))

      val completed = downloadRepo.getById(id)!!
      assertTrue(scannedFlag.get())
      assertEquals("guide.pdf", completed.destinationRelativePath)
    } finally {
      engine.shutdown()
    }
  }

  @Test
  fun cancelAndOrphanCleanup_protectPausedPartFiles() = runBlocking {
    val engine = createEngine()
    try {
      val monitor = StorageMonitor(context)
      val monitorRoot = monitor.downloadRoot
      val pausedRel = "Video/keep_me.mp4.part"
      val orphanRel = "Other/orphan.bin.part"
      val pausedFile = File(monitorRoot, pausedRel).apply { parentFile?.mkdirs(); writeBytes(ByteArray(32)) }
      val orphanFile = File(monitorRoot, orphanRel).apply { parentFile?.mkdirs(); writeBytes(ByteArray(32)) }

      val removed = monitor.deleteOrphanedPartialFiles(protectedTempPaths = setOf(pausedRel))
      assertEquals(1, removed)
      assertTrue("Protected paused .part must survive cleanup", pausedFile.exists())
      assertFalse("Orphaned .part must be removed", orphanFile.exists())
      pausedFile.delete()

      // Cancel deletes only the cancelled task's .part file
      val f = gateway.register("cancel_me", "temp.zip", "application/zip", ByteArray(256 * 1024))
      val taskId = downloadRepo.saveTask(
        DownloadTaskModel(
          accountId = 1L,
          fileName = f.fileName,
          mimeType = f.mimeType,
          totalBytes = f.totalBytes,
          status = DownloadStatus.PAUSED,
          category = DownloadCategory.ARCHIVES,
          telegramFileId = f.telegramFileId,
          remoteFileId = f.remoteFileId,
          destinationRelativePath = "Archives/temp.zip",
          tempRelativePath = "Archives/temp.zip.part"
        )
      )
      val cancelPart = File(downloadRoot, "Archives/temp.zip.part").apply { parentFile?.mkdirs(); writeBytes(ByteArray(64)) }
      val enginePausedKeep = File(downloadRoot, pausedRel).apply { parentFile?.mkdirs(); writeBytes(ByteArray(32)) }
      engine.cancelTask(taskId)
      assertFalse(cancelPart.exists())
      assertTrue(enginePausedKeep.exists())
    } finally {
      engine.shutdown()
    }
  }

  @Test
  fun settingsRepository_persistsDownloadPreferencesWithoutSafKeys() = runBlocking {
    val expected = AppSettings(
      globalMaxChunkRequests = 14,
      globalSpeedLimitKbps = 0,
      duplicatePolicy = DuplicatePolicy.AUTO_SKIP,
      duplicateUseContentHash = false,
      priorityAgingMinutes = 25,
      queuePaused = true
    )
    settingsRepo.update(expected)
    val loaded = settingsRepo.settings.first()
    assertEquals(14, loaded.globalMaxChunkRequests)
    assertEquals(0, loaded.globalSpeedLimitKbps)
    assertEquals(DuplicatePolicy.AUTO_SKIP, loaded.duplicatePolicy)
    assertFalse(loaded.duplicateUseContentHash)
    assertEquals(25, loaded.priorityAgingMinutes)
    assertTrue(loaded.queuePaused)
  }

  @Test
  fun manifest_declaresAllFilesAccessAndFileProvider() {
    val pm = context.packageManager
    val pkgInfo = pm.getPackageInfo(
      context.packageName,
      PackageManager.GET_PERMISSIONS or PackageManager.GET_PROVIDERS
    )
    val permissions = pkgInfo.requestedPermissions?.toSet().orEmpty()
    assertTrue(permissions.contains("android.permission.MANAGE_EXTERNAL_STORAGE"))
    assertFalse(permissions.contains("android.permission.READ_MEDIA_IMAGES"))
    assertFalse(permissions.contains("android.permission.READ_MEDIA_VIDEO"))

    val expectedAuthority = "${context.packageName}.fileprovider"
    val provider = pkgInfo.providers?.firstOrNull { it.authority == expectedAuthority }
    assertNotNull("FileProvider authority $expectedAuthority must be registered", provider)
    assertFalse("FileProvider must not be exported", provider!!.exported)
    assertTrue("FileProvider must grant URI permissions", provider.grantUriPermissions)
  }
}
