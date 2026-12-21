package com.example

import android.app.Application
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
import com.example.domain.model.DownloadPriority
import com.example.domain.model.DownloadStatus
import com.example.domain.model.ResolvedTelegramFile
import com.example.domain.model.SavedMediaItem
import com.example.engine.TdFileSnapshot
import com.example.engine.download.ConduitDownloadEngine
import com.example.engine.download.TelegramFileGateway
import com.example.engine.proxy.SubscriptionFetcher
import com.example.security.LogRedactor
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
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
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

private class StressTelegramFileGateway(
  private val tdlibCacheRoot: File
) : TelegramFileGateway {
  val payloads = ConcurrentHashMap<String, ByteArray>()
  val fileIdToRemote = ConcurrentHashMap<Int, String>()
  val remoteToFileId = ConcurrentHashMap<String, Int>()
  val cacheFiles = ConcurrentHashMap<Int, File>()
  val downloadedPrefix = ConcurrentHashMap<Int, Long>()
  val perChunkDelayMs = AtomicLong(0L)
  val activeNow = AtomicInteger(0)
  val peakWorkers = AtomicInteger(0)
  val failNextCount = AtomicInteger(0)
  private val nextId = AtomicInteger(1000)

  fun registerFile(remoteId: String, bytes: ByteArray): ResolvedTelegramFile {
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
      uniqueFileId = "uniq_$remoteId",
      fileName = "$remoteId.bin",
      mimeType = "application/octet-stream",
      totalBytes = bytes.size.toLong(),
      sourceReference = "https://t.me/stress/$fid"
    )
  }

  override suspend fun resolveMessageLink(accountId: Long, link: String): Result<ResolvedTelegramFile> {
    return Result.failure(UnsupportedOperationException("Not used in stress harness"))
  }

  override suspend fun listSavedMedia(
    accountId: Long,
    fromMessageId: Long,
    limit: Int
  ): Result<List<SavedMediaItem>> = Result.success(emptyList())

  override suspend fun resolveRemoteFile(accountId: Long, remoteFileId: String): Result<Int> {
    val id = remoteToFileId[remoteFileId]
      ?: return Result.failure(IllegalStateException("Missing remote file $remoteFileId"))
    return Result.success(id)
  }

  override suspend fun getFileSnapshot(accountId: Long, fileId: Int): Result<TdFileSnapshot> {
    val remote = fileIdToRemote[fileId]
      ?: return Result.failure(IllegalStateException("Unknown fileId=$fileId"))
    val data = payloads[remote]
      ?: return Result.failure(IllegalStateException("Missing payload for $remote"))
    val file = cacheFiles[fileId]
    val dl = downloadedPrefix[fileId] ?: 0L
    return Result.success(
      TdFileSnapshot(
        fileId = fileId,
        totalSize = data.size.toLong(),
        path = if (file != null && file.exists()) file.absolutePath else "",
        canBeDownloaded = true,
        canBeDeleted = true,
        isDownloadingActive = false,
        isDownloadingCompleted = dl >= data.size.toLong(),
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
    val now = activeNow.incrementAndGet()
    peakWorkers.updateAndGet { maxOf(it, now) }
    try {
      val delayMs = perChunkDelayMs.get()
      if (delayMs > 0L) delay(delayMs)
      if (failNextCount.get() > 0 && failNextCount.decrementAndGet() >= 0) {
        return Result.failure(IllegalStateException("Transient failover drop"))
      }
      val remote = fileIdToRemote[fileId]
        ?: return Result.failure(IllegalStateException("Unknown fileId=$fileId"))
      val data = payloads[remote]
        ?: return Result.failure(IllegalStateException("Missing payload for $remote"))
      val file = cacheFiles.getOrPut(fileId) {
        tdlibCacheRoot.mkdirs()
        File(tdlibCacheRoot, "$remote.bin")
      }
      val start = offset.coerceIn(0L, data.size.toLong()).toInt()
      val end = if (limit <= 0L) data.size else (offset + limit).coerceIn(start.toLong(), data.size.toLong()).toInt()
      java.io.RandomAccessFile(file, "rw").use { raf ->
        raf.seek(start.toLong())
        raf.write(data, start, end - start)
      }
      val newMax = maxOf(downloadedPrefix[fileId] ?: 0L, end.toLong())
      downloadedPrefix[fileId] = newMax
      return Result.success(
        TdFileSnapshot(
          fileId = fileId,
          totalSize = data.size.toLong(),
          path = file.absolutePath,
          canBeDownloaded = true,
          canBeDeleted = true,
          isDownloadingActive = false,
          isDownloadingCompleted = newMax >= data.size.toLong(),
          downloadOffset = 0L,
          downloadedPrefixSize = newMax,
          downloadedSize = newMax
        )
      )
    } finally {
      activeNow.decrementAndGet()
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
    cacheFiles.remove(fileId)?.delete()
    downloadedPrefix.remove(fileId)
    return Result.success(Unit)
  }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ConduitReleaseReadinessTest {

  private lateinit var context: Context
  private lateinit var db: ConduitDatabase
  private lateinit var tempRoot: File

  @Before
  fun setUp() {
    context = ApplicationProvider.getApplicationContext()
    db = Room.inMemoryDatabaseBuilder(context, ConduitDatabase::class.java)
      .allowMainThreadQueries()
      .build()
    tempRoot = Files.createTempDirectory("conduit_release_readiness_").toFile()
  }

  @After
  fun tearDown() {
    db.close()
    tempRoot.deleteRecursively()
  }

  private fun sha256Hex(bytes: ByteArray): String =
    MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

  private fun newEngine(gateway: TelegramFileGateway): ConduitDownloadEngine =
    ConduitDownloadEngine(
      downloadRootProvider = { tempRoot },
      availableBytesProvider = { 10L * 1024L * 1024L * 1024L },
      gateway = gateway,
      downloadRepository = DownloadRepository(db.downloadDao()),
      historyRepository = DownloadHistoryRepository(db.downloadHistoryDao()),
      statsRepository = StatsRepository(db.statsDao()),
      settingsRepository = SettingsRepository(db.settingsDao())
    )

  @Test
  fun concurrencyMatrixReportsOfflineThroughputAndPreservesIntegrity() = runBlocking {
    val payloadSize = 4 * 1024 * 1024 // 4 MiB
    val payload = ByteArray(payloadSize) { ((it * 31) xor (it ushr 5)).toByte() }
    val expectedHash = sha256Hex(payload)
    val settingsRepo = SettingsRepository(db.settingsDao())
    val dlRepo = DownloadRepository(db.downloadDao())

    for (chunks in listOf(1, 2, 4, 8)) {
      val gateway = StressTelegramFileGateway(File(tempRoot, ".tdlib/stress_$chunks")).apply { perChunkDelayMs.set(4L) }
      val file = gateway.registerFile("matrix_$chunks", payload)
      settingsRepo.update(
        AppSettings(
          defaultChunkCeiling = chunks,
          globalMaxChunkRequests = 16,
          maxConcurrentDownloads = 1,
          globalSpeedLimitKbps = 0
        )
      )
      val engine = newEngine(gateway)
      val runtime = Runtime.getRuntime()
      val heapBefore = (runtime.totalMemory() - runtime.freeMemory()) / 1024L
      val startedAt = System.currentTimeMillis()
      val taskId = engine.enqueueResolvedFile(
        file = file,
        priority = DownloadPriority.NORMAL,
        chunkLimit = chunks,
        speedLimitKbps = 0
      ).getOrThrow()

      val finished = withTimeout(15_000) {
        while (true) {
          val latest = dlRepo.getById(taskId)
          if (latest?.status == DownloadStatus.COMPLETED || latest?.status == DownloadStatus.FAILED) {
            break
          }
          delay(25)
        }
        dlRepo.getById(taskId)!!
      }
      val elapsed = (System.currentTimeMillis() - startedAt).coerceAtLeast(1L)
      val heapAfter = (runtime.totalMemory() - runtime.freeMemory()) / 1024L
      val mbPerSec = (payloadSize / (1024.0 * 1024.0)) / (elapsed / 1000.0)
      println(
        "PERF_MATRIX chunks=$chunks elapsedMs=$elapsed throughputMBs=${"%.2f".format(mbPerSec)} " +
          "heapDeltaKiB=${heapAfter - heapBefore} peakWorkers=${gateway.peakWorkers.get()}"
      )
      assertEquals("Matrix chunks=$chunks failed: ${finished.failureReason}", DownloadStatus.COMPLETED, finished.status)
      assertEquals(expectedHash, finished.sha256Checksum)
      engine.shutdown()
    }
  }

  @Test
  fun stressQueueHandlesFiftyTasksWithoutCorruption() = runBlocking {
    val gateway = StressTelegramFileGateway(File(tempRoot, ".tdlib/stress_queue"))
    val settingsRepo = SettingsRepository(db.settingsDao())
    val dlRepo = DownloadRepository(db.downloadDao())
    settingsRepo.update(
      AppSettings(
        maxConcurrentDownloads = 3,
        defaultChunkCeiling = 2,
        globalMaxChunkRequests = 8,
        globalSpeedLimitKbps = 0
      )
    )
    val engine = newEngine(gateway)
    val expectedHashes = mutableMapOf<Long, String>()
    val startedAt = System.currentTimeMillis()

    for (i in 1..50) {
      val data = ByteArray(48 * 1024) { ((it + i * 17) and 0xFF).toByte() }
      val resolved = gateway.registerFile("queue_$i", data)
      val taskId = engine.enqueueResolvedFile(
        file = resolved,
        priority = DownloadPriority.NORMAL,
        chunkLimit = 2,
        speedLimitKbps = 0
      ).getOrThrow()
      expectedHashes[taskId] = sha256Hex(data)
    }

    withTimeout(30_000) {
      while (true) {
        val all = dlRepo.tasks.first()
        val done = all.count { it.status == DownloadStatus.COMPLETED || it.status == DownloadStatus.FAILED }
        if (done == 50) break
        delay(30)
      }
    }
    val elapsed = (System.currentTimeMillis() - startedAt).coerceAtLeast(1L)
    val finalTasks = dlRepo.tasks.first()
    val completed = finalTasks.count { it.status == DownloadStatus.COMPLETED }
    println("STRESS_QUEUE_50 elapsedMs=$elapsed completed=$completed peakWorkers=${gateway.peakWorkers.get()}")
    assertEquals(50, completed)
    for (task in finalTasks) {
      assertEquals(expectedHashes[task.id], task.sha256Checksum)
    }
    engine.shutdown()
  }

  @Test
  fun stressRepeatedFailoverAndFlapsPreservesCompletedBytes() = runBlocking {
    val payload = ByteArray(1024 * 1024) { ((it * 13) and 0xFF).toByte() }
    val expectedHash = sha256Hex(payload)
    val gateway = StressTelegramFileGateway(File(tempRoot, ".tdlib/stress_flap")).apply {
      perChunkDelayMs.set(5L)
      failNextCount.set(2)
    }
    val dlRepo = DownloadRepository(db.downloadDao())
    val engine = newEngine(gateway)
    val file = gateway.registerFile("flap_target", payload)
    val taskId = engine.enqueueResolvedFile(
      file = file,
      priority = DownloadPriority.HIGH,
      chunkLimit = 2,
      speedLimitKbps = 0
    ).getOrThrow()

    repeat(3) { cycle ->
      delay(15)
      engine.holdForProxyFailover("flap_$cycle")
      delay(20)
      engine.resumeAfterProxyFailover("flap_$cycle")
    }

    val saved = withTimeout(20_000) {
      while (true) {
        val latest = dlRepo.getById(taskId)
        if (latest?.status == DownloadStatus.COMPLETED || latest?.status == DownloadStatus.FAILED) {
          break
        }
        if (latest?.status == DownloadStatus.PAUSED && latest.failureReason?.startsWith(ConduitDownloadEngine.FAILOVER_HOLD_PREFIX) == true) {
          engine.resumeAfterProxyFailover("safety_release")
        }
        delay(30)
      }
      dlRepo.getById(taskId)!!
    }
    assertEquals("Failover stress ended unexpectedly: reason=${saved.failureReason}", DownloadStatus.COMPLETED, saved.status)
    assertEquals(expectedHash, saved.sha256Checksum)
    engine.shutdown()
  }

  @Test
  fun securitySsrfRedactionAndManifestHardeningHold() {
    val blockedHosts = listOf(
      "localhost",
      "api.localhost",
      "127.0.0.1",
      "::1",
      "0.0.0.0",
      "10.0.0.5",
      "172.16.0.1",
      "192.168.1.1",
      "169.254.169.254",
      "100.64.0.1",
      "100.127.255.254",
      "fc00::1",
      "fd12:3456:789a::1",
      "fe80::1",
      "[fe80::1]"
    )
    for (host in blockedHosts) {
      assertTrue("Expected SSRF block for host=$host", SubscriptionFetcher.isBlockedLocalHost(host))
    }
    assertFalse(SubscriptionFetcher.isBlockedLocalHost("example.com"))

    val rawError = "connect failed api_hash=0123456789abcdef0123456789abcdef password=supersecret token=abc123"
    val redacted = LogRedactor.redact(rawError)
    assertFalse(redacted.contains("0123456789abcdef0123456789abcdef"))
    assertFalse(redacted.contains("supersecret"))
    assertFalse(redacted.contains("abc123"))

    val pm = context.packageManager
    val flags = PackageManager.GET_ACTIVITIES or
      PackageManager.GET_SERVICES or
      PackageManager.GET_RECEIVERS or
      PackageManager.GET_PROVIDERS
    @Suppress("DEPRECATION")
    val pkgInfo = pm.getPackageInfo(context.packageName, flags)

    val appActivities = pkgInfo.activities.orEmpty().filter { it.name.startsWith("com.example.") }
    val exportedAppActivities = appActivities.filter { it.exported }.map { it.name }
    assertEquals(listOf("com.example.MainActivity"), exportedAppActivities)

    pkgInfo.services.orEmpty().forEach { svc ->
      if (svc.name.startsWith("com.example.")) {
        assertFalse("App service ${svc.name} must not be exported", svc.exported)
      } else if (svc.exported) {
        assertTrue(
          "Library-exported service ${svc.name} must require a permission",
          !svc.permission.isNullOrBlank()
        )
      }
    }
    pkgInfo.receivers.orEmpty().filter { it.name.startsWith("com.example.") }.forEach { rcv ->
      assertFalse("App receiver ${rcv.name} must not be exported", rcv.exported)
    }
    pkgInfo.providers.orEmpty().filter { it.name.startsWith("com.example.") }.forEach { prv ->
      assertFalse("App provider ${prv.name} must not be exported", prv.exported)
    }
  }

  @Test
  fun appContainerInitializesCleanlyWithOperationalEngineLabels() {
    val app = context as Application
    val startMs = System.currentTimeMillis()
    val container = AppContainer(app)
    val initMs = System.currentTimeMillis() - startMs
    println("PERF_STARTUP appContainerInitMs=$initMs")

    try {
      assertEquals("Operational", container.telegramEngine.readiness.value.phaseLabel)
      assertEquals("Operational", container.downloadEngine.readiness.value.phaseLabel)
      assertEquals("Operational", container.tunnelEngine.readiness.value.phaseLabel)
      assertTrue(container.telegramEngine.readiness.value.isOperational)
      assertTrue(container.downloadEngine.readiness.value.isOperational)
      assertTrue(container.tunnelEngine.readiness.value.isOperational)
    } finally {
      container.release()
      container.database.close()
    }
  }
}
