package com.example

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.ConduitDatabase
import com.example.data.repository.DownloadHistoryRepository
import com.example.data.repository.DownloadRepository
import com.example.data.repository.ProxyRepository
import com.example.data.repository.SettingsRepository
import com.example.data.repository.StatsRepository
import com.example.domain.engine.ProxyEngine
import com.example.domain.model.AppSettings
import com.example.domain.model.DownloadPriority
import com.example.domain.model.DownloadStatus
import com.example.domain.model.ProbeResult
import com.example.domain.model.ProxyCategory
import com.example.domain.model.ProxyFailoverPhase
import com.example.domain.model.ProxyFailoverScope
import com.example.domain.model.ProxyFailureKind
import com.example.domain.model.ProxyHealthEventType
import com.example.domain.model.ProxyHealthStatus
import com.example.domain.model.ProxyProfileModel
import com.example.domain.model.ProxyProtocol
import com.example.domain.model.ProxySelectionStrategy
import com.example.domain.model.ResolvedTelegramFile
import com.example.domain.model.SavedMediaItem
import com.example.domain.model.TwoStageProbeResult
import com.example.domain.util.ProxySelectorEngine
import com.example.domain.util.RotationDecision
import com.example.domain.util.RotationPolicyEvaluator
import com.example.engine.download.ConduitDownloadEngine
import com.example.engine.download.TelegramFileGateway
import com.example.data.repository.AccountRepository
import com.example.domain.contracts.SecretCipher
import com.example.domain.model.TunnelState
import com.example.domain.model.TunnelVerificationStatus
import com.example.engine.TdlibEngineManager
import com.example.engine.proxy.ConduitVpnService
import com.example.engine.proxy.IntelligentProxyCoordinator
import com.example.engine.proxy.ProxyRouteActivator
import com.example.engine.proxy.RealProxyRouteActivator
import com.example.engine.proxy.SingBoxTunnelEngine
import com.example.engine.proxy.TelegramEndpointProbe
import com.example.engine.proxy.TunnelServiceLauncher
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
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

private class SimulatedProxyEnvironment : ProxyEngine, ProxyRouteActivator {
  val probeBehaviors = ConcurrentHashMap<Long, TwoStageProbeResult>()
  val activatedRoutes = CopyOnWriteArrayList<Long>()
  val startedTunnels = CopyOnWriteArrayList<Long>()
  val stoppedTunnelCount = AtomicInteger(0)
  val vpnConsent = AtomicBoolean(true)
  val tunnelActive = AtomicBoolean(false)
  @Volatile var activeTelegramRouteId: Long? = null

  override suspend fun testProxy(proxy: ProxyProfileModel, timeoutMs: Int): ProbeResult {
    val d = probeDetailed(proxy, timeoutMs)
    return when {
      d.telegramOk -> ProbeResult.TelegramVerified(d.latencyMs ?: 10L)
      d.reachabilityOk && proxy.category == ProxyCategory.TUNNEL -> ProbeResult.ConfigValid(d.latencyMs, d.note ?: "")
      d.reachabilityOk -> ProbeResult.Reachable(d.latencyMs ?: 10L, d.reason)
      else -> ProbeResult.Unreachable(d.reason ?: "Unreachable")
    }
  }

  override suspend fun probeDetailed(proxy: ProxyProfileModel, timeoutMs: Int): TwoStageProbeResult {
    return probeBehaviors[proxy.id] ?: TwoStageProbeResult(
      reachabilityOk = false,
      dnsResolvedOk = false,
      telegramOk = false,
      failureKind = ProxyFailureKind.PROXY_UNREACHABLE,
      reason = "Simulated unreachable (${proxy.label})"
    )
  }

  override suspend fun activateTelegramProxy(proxy: ProxyProfileModel): Result<Int?> {
    activatedRoutes.add(proxy.id)
    activeTelegramRouteId = proxy.id
    tunnelActive.set(false)
    return Result.success(proxy.id.toInt())
  }

  override suspend fun disableTelegramProxies(): Result<Unit> {
    activeTelegramRouteId = null
    return Result.success(Unit)
  }

  override suspend fun startTunnel(proxy: ProxyProfileModel): Result<Unit> {
    val probe = probeBehaviors[proxy.id]
    if (probe != null && !probe.reachabilityOk) {
      return Result.failure(IllegalStateException(probe.reason ?: "Tunnel start error"))
    }
    startedTunnels.add(proxy.id)
    tunnelActive.set(true)
    activeTelegramRouteId = null
    return Result.success(Unit)
  }

  override suspend fun stopTunnel(): Result<Unit> {
    if (tunnelActive.getAndSet(false)) {
      stoppedTunnelCount.incrementAndGet()
    }
    return Result.success(Unit)
  }

  override fun isVpnConsentGranted(): Boolean = vpnConsent.get()
  override fun isTunnelActive(): Boolean = tunnelActive.get()

  override suspend fun verifyTelegramConnectivity(proxy: ProxyProfileModel, timeoutMs: Int): TwoStageProbeResult =
    probeDetailed(proxy, timeoutMs)
}

private class FakeFailoverDownloadGateway(
  private val simEnv: SimulatedProxyEnvironment,
  private val tdlibCacheRoot: File
) : TelegramFileGateway {
  val payloads = ConcurrentHashMap<String, ByteArray>()
  val fileIdToRemote = ConcurrentHashMap<Int, String>()
  val remoteToFileId = ConcurrentHashMap<String, Int>()
  val cacheFiles = ConcurrentHashMap<Int, File>()
  val downloadedPrefix = ConcurrentHashMap<Int, Long>()
  val downloadOffsets = CopyOnWriteArrayList<Long>()
  val offsetProxyRouteLog = CopyOnWriteArrayList<Pair<Long, Long?>>()
  val failOffsetWhileOnProxyId = ConcurrentHashMap<Pair<Long, Long>, String>()
  val chunk1EnteredFailover = AtomicBoolean(false)
  val waitChunk0BeforeOffset = AtomicLong(-1L)
  val chunk0CompletedOnDisk = AtomicBoolean(false)
  private val nextFileId = AtomicInteger(500)

  fun registerFile(remoteId: String, bytes: ByteArray): ResolvedTelegramFile {
    val fid = nextFileId.incrementAndGet()
    payloads[remoteId] = bytes
    fileIdToRemote[fid] = remoteId
    remoteToFileId[remoteId] = fid
    return ResolvedTelegramFile(
      accountId = 1L,
      chatId = -1001L,
      messageId = 88L,
      telegramFileId = fid,
      remoteFileId = remoteId,
      uniqueFileId = "uniq_$remoteId",
      fileName = "$remoteId.bin",
      mimeType = "application/octet-stream",
      totalBytes = bytes.size.toLong(),
      sourceReference = "https://t.me/test/$fid"
    )
  }

  override suspend fun resolveMessageLink(accountId: Long, link: String): Result<ResolvedTelegramFile> =
    Result.failure(UnsupportedOperationException("Unused in simulation"))

  override suspend fun listSavedMedia(accountId: Long, fromMessageId: Long, limit: Int): Result<List<SavedMediaItem>> =
    Result.success(emptyList())

  override suspend fun resolveRemoteFile(accountId: Long, remoteFileId: String): Result<Int> =
    remoteToFileId[remoteFileId]?.let { Result.success(it) }
      ?: Result.failure(IllegalStateException("Missing remote file"))

  override suspend fun getFileSnapshot(accountId: Long, fileId: Int): Result<com.example.engine.TdFileSnapshot> {
    val remote = fileIdToRemote[fileId] ?: return Result.failure(IllegalStateException("Unknown fileId"))
    val data = payloads[remote] ?: return Result.failure(IllegalStateException("Missing payload"))
    val file = cacheFiles[fileId]
    val dl = downloadedPrefix[fileId] ?: 0L
    return Result.success(
      com.example.engine.TdFileSnapshot(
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
  ): Result<com.example.engine.TdFileSnapshot> {
    if (offset == waitChunk0BeforeOffset.get()) {
      var waited = 0
      while (!chunk0CompletedOnDisk.get() && waited < 100) {
        delay(20L)
        waited++
      }
      // Small grace margin so Chunk 0 persists its Room completion row before Chunk 1 triggers failover
      delay(80L)
    }
    val routeId = simEnv.activeTelegramRouteId
    val injectedError = routeId?.let { rId -> failOffsetWhileOnProxyId[offset to rId] }
    if (injectedError != null) {
      chunk1EnteredFailover.set(true)
      // Simulate failing route becoming unreachable during transfer
      simEnv.probeBehaviors[routeId] = TwoStageProbeResult(
        reachabilityOk = false,
        dnsResolvedOk = false,
        telegramOk = false,
        failureKind = ProxyFailureKind.PROXY_UNREACHABLE,
        reason = injectedError
      )
      return Result.failure(IllegalStateException(injectedError))
    }
    downloadOffsets.add(offset)
    offsetProxyRouteLog.add(offset to routeId)
    val remote = fileIdToRemote[fileId] ?: return Result.failure(IllegalStateException("Unknown fileId"))
    val data = payloads[remote] ?: return Result.failure(IllegalStateException("Missing payload"))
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
    val newPrefix = maxOf(downloadedPrefix[fileId] ?: 0L, end.toLong())
    downloadedPrefix[fileId] = newPrefix
    if (end >= 262144 && start < 262144) {
      chunk0CompletedOnDisk.set(true)
    }
    return Result.success(
      com.example.engine.TdFileSnapshot(
        fileId = fileId,
        totalSize = data.size.toLong(),
        path = file.absolutePath,
        canBeDownloaded = true,
        canBeDeleted = true,
        isDownloadingActive = false,
        isDownloadingCompleted = newPrefix >= data.size.toLong(),
        downloadOffset = 0L,
        downloadedPrefixSize = newPrefix,
        downloadedSize = newPrefix
      )
    )
  }

  override suspend fun downloadRange(
    accountId: Long,
    fileId: Int,
    priority: Int,
    offset: Long,
    limit: Long
  ): Result<Unit> = downloadChunk(accountId, fileId, priority, offset, limit, "legacy").map { }

  override suspend fun readRangePart(accountId: Long, fileId: Int, offset: Long, count: Int): Result<ByteArray> =
    Result.failure(AssertionError("readRangePart must not be called in single-copy engine"))

  override suspend fun cancelFileDownload(accountId: Long, fileId: Int): Result<Unit> = Result.success(Unit)
  override suspend fun deleteCachedFile(accountId: Long, fileId: Int): Result<Unit> {
    cacheFiles.remove(fileId)?.delete()
    downloadedPrefix.remove(fileId)
    return Result.success(Unit)
  }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ConduitProxyFailoverTest {

  private lateinit var db: ConduitDatabase
  private lateinit var proxyRepo: ProxyRepository
  private lateinit var settingsRepo: SettingsRepository
  private lateinit var downloadRepo: DownloadRepository
  private lateinit var historyRepo: DownloadHistoryRepository
  private lateinit var statsRepo: StatsRepository
  private lateinit var simEnv: SimulatedProxyEnvironment
  private lateinit var downloadRoot: File
  private val clockMillis = AtomicLong(1_700_000_000_000L)

  @Before
  fun setUp() {
    val context = ApplicationProvider.getApplicationContext<Context>()
    db = Room.inMemoryDatabaseBuilder(context, ConduitDatabase::class.java)
      .allowMainThreadQueries()
      .build()
    proxyRepo = ProxyRepository(db.proxyDao(), db.proxyHealthEventDao())
    settingsRepo = SettingsRepository(db.settingsDao())
    downloadRepo = DownloadRepository(db.downloadDao())
    historyRepo = DownloadHistoryRepository(db.downloadHistoryDao())
    statsRepo = StatsRepository(db.statsDao())
    simEnv = SimulatedProxyEnvironment()
    downloadRoot = Files.createTempDirectory("conduit_failover_test").toFile()
    clockMillis.set(1_700_000_000_000L)
  }

  @After
  fun tearDown() {
    db.close()
    downloadRoot.deleteRecursively()
  }

  private fun createCoordinator(): IntelligentProxyCoordinator {
    return IntelligentProxyCoordinator(
      proxyRepository = proxyRepo,
      settingsRepository = settingsRepo,
      proxyEngine = simEnv,
      routeActivator = simEnv,
      logger = null,
      ioDispatcher = Dispatchers.IO,
      nowMillisProvider = { clockMillis.get() }
    )
  }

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

  private suspend fun waitUntil(timeoutMs: Long = 10_000L, predicate: suspend () -> Boolean) {
    withTimeout(timeoutMs) {
      while (!predicate()) {
        delay(25L)
      }
    }
  }

  @Test
  fun proxyReachableButTelegramBlocked_distinguishedAndFailsOverToVerifiedProxy() = runBlocking {
    val proxyA = proxyRepo.saveProxy(
      ProxyProfileModel(
        label = "Proxy Reachable / TG Blocked",
        category = ProxyCategory.TELEGRAM_PROXY,
        protocol = ProxyProtocol.MTPROTO,
        host = "203.0.113.10",
        port = 443,
        isEnabled = true,
        failoverPriority = 10
      )
    )
    val proxyB = proxyRepo.saveProxy(
      ProxyProfileModel(
        label = "Proxy B Verified",
        category = ProxyCategory.TELEGRAM_PROXY,
        protocol = ProxyProtocol.SOCKS5,
        host = "203.0.113.20",
        port = 1080,
        isEnabled = true,
        failoverPriority = 20
      )
    )

    simEnv.probeBehaviors[proxyA] = TwoStageProbeResult(
      reachabilityOk = true,
      dnsResolvedOk = true,
      telegramOk = false,
      latencyMs = 14L,
      failureKind = ProxyFailureKind.TELEGRAM_UNREACHABLE,
      reason = "Proxy socket reachable but Telegram DC handshake failed"
    )
    simEnv.probeBehaviors[proxyB] = TwoStageProbeResult(
      reachabilityOk = true,
      dnsResolvedOk = true,
      telegramOk = true,
      latencyMs = 34L,
      failureKind = ProxyFailureKind.NONE,
      note = "Telegram verified"
    )

    val coordinator = createCoordinator()
    val probeA = coordinator.probeAndRecord(proxyA)
    assertTrue(probeA.reachabilityOk)
    assertFalse(probeA.telegramOk)
    assertEquals(ProxyFailureKind.TELEGRAM_UNREACHABLE, probeA.failureKind)

    val savedA = proxyRepo.getById(proxyA)!!
    assertEquals(ProxyHealthStatus.REACHABLE, savedA.healthStatus)
    assertEquals(1, savedA.failedConnections)
    assertEquals(0, savedA.successfulConnections)

    // Probe B as well, then activate A unverified and run health tick -> auto-failover to B
    coordinator.probeAndRecord(proxyB)
    coordinator.activateProfile(proxyA, verifyTelegram = false).getOrThrow()

    coordinator.runHealthAndPolicyTick()
    assertEquals(proxyB, coordinator.state.value.activeProxyId)
    assertEquals(ProxyFailoverPhase.ACTIVE_VERIFIED, coordinator.state.value.phase)
    assertTrue(coordinator.state.value.telegramVerified)

    val events = proxyRepo.observeHealthEvents(20).first()
    assertTrue(events.any { it.proxyId == proxyA && it.reachabilityOk && !it.telegramOk && it.failureKind == ProxyFailureKind.TELEGRAM_UNREACHABLE })
    assertTrue(events.any { it.proxyId == proxyB && it.eventType == ProxyHealthEventType.FAILOVER_SWITCH && it.telegramOk })
    coordinator.shutdown()
  }

  @Test
  fun dnsFailure_classifiedAndTriggersAutomaticFailover() = runBlocking {
    val proxyA = proxyRepo.saveProxy(
      ProxyProfileModel(
        label = "Broken DNS Proxy",
        category = ProxyCategory.TELEGRAM_PROXY,
        protocol = ProxyProtocol.HTTP,
        host = "nonexistent.invalid.example",
        port = 8080,
        isEnabled = true,
        failoverPriority = 10
      )
    )
    val proxyB = proxyRepo.saveProxy(
      ProxyProfileModel(
        label = "Healthy Backup",
        category = ProxyCategory.TELEGRAM_PROXY,
        protocol = ProxyProtocol.SOCKS5,
        host = "203.0.113.25",
        port = 1080,
        isEnabled = true,
        failoverPriority = 20
      )
    )

    simEnv.probeBehaviors[proxyA] = TwoStageProbeResult(
      reachabilityOk = true,
      dnsResolvedOk = true,
      telegramOk = true,
      latencyMs = 22L
    )
    simEnv.probeBehaviors[proxyB] = TwoStageProbeResult(
      reachabilityOk = true,
      dnsResolvedOk = true,
      telegramOk = true,
      latencyMs = 45L
    )

    val coordinator = createCoordinator()
    coordinator.activateProfile(proxyA, verifyTelegram = true).getOrThrow()

    // Inject DNS failure on active proxy A
    simEnv.probeBehaviors[proxyA] = TwoStageProbeResult(
      reachabilityOk = false,
      dnsResolvedOk = false,
      telegramOk = false,
      failureKind = ProxyFailureKind.DNS_FAILURE,
      reason = "DNS resolution failed: UnknownHostException"
    )

    coordinator.runHealthAndPolicyTick()

    assertEquals(proxyB, coordinator.state.value.activeProxyId)
    assertEquals(ProxyFailoverPhase.ACTIVE_VERIFIED, coordinator.state.value.phase)
    val refreshedA = proxyRepo.getById(proxyA)!!
    assertEquals(ProxyFailureKind.DNS_FAILURE, refreshedA.lastFailureKind)
    assertEquals(ProxyHealthStatus.UNREACHABLE, refreshedA.healthStatus)
    coordinator.shutdown()
  }

  @Test
  fun selectionStrategies_doNotPickSingleLatencyFlukeOverMultiSampleReliableProxy() = runBlocking {
    val singleSampleFluke = ProxyProfileModel(
      id = 1L,
      label = "1-Sample Fluke",
      category = ProxyCategory.TELEGRAM_PROXY,
      protocol = ProxyProtocol.SOCKS5,
      host = "198.51.100.1",
      port = 1080,
      isEnabled = true,
      healthStatus = ProxyHealthStatus.TELEGRAM_VERIFIED,
      lastLatencyMs = 8L,
      averageLatencyMs = 8L,
      latencySamplesCount = 1,
      totalConnections = 1,
      successfulConnections = 1,
      failoverPriority = 10,
      groupName = "General"
    )
    val provenReliable = ProxyProfileModel(
      id = 2L,
      label = "Proven Fast-EU",
      category = ProxyCategory.TELEGRAM_PROXY,
      protocol = ProxyProtocol.MTPROTO,
      host = "198.51.100.2",
      port = 443,
      isEnabled = true,
      healthStatus = ProxyHealthStatus.TELEGRAM_VERIFIED,
      lastLatencyMs = 36L,
      averageLatencyMs = 36L,
      latencySamplesCount = 6,
      totalConnections = 12,
      successfulConnections = 12,
      failoverPriority = 20,
      groupName = "Fast-EU"
    )
    val highLatencyUnreliable = ProxyProfileModel(
      id = 3L,
      label = "Slow Flaky",
      category = ProxyCategory.TELEGRAM_PROXY,
      protocol = ProxyProtocol.HTTP,
      host = "198.51.100.3",
      port = 8080,
      isEnabled = true,
      healthStatus = ProxyHealthStatus.REACHABLE,
      lastLatencyMs = 450L,
      averageLatencyMs = 450L,
      latencySamplesCount = 5,
      totalConnections = 10,
      successfulConnections = 4,
      failedConnections = 6,
      failoverPriority = 5,
      groupName = "Slow"
    )

    val pool = listOf(singleSampleFluke, provenReliable, highLatencyUnreliable)

    val autoBest = ProxySelectorEngine.selectCandidates(
      pool,
      AppSettings(proxySelectionStrategy = ProxySelectionStrategy.AUTO_BEST),
      vpnConsentGranted = true
    )
    assertEquals(provenReliable.id, autoBest.first().proxy.id)

    val lowestLatency = ProxySelectorEngine.selectCandidates(
      pool,
      AppSettings(proxySelectionStrategy = ProxySelectionStrategy.LOWEST_LATENCY),
      vpnConsentGranted = true
    )
    assertEquals(provenReliable.id, lowestLatency.first().proxy.id)

    val highestReliability = ProxySelectorEngine.selectCandidates(
      pool,
      AppSettings(proxySelectionStrategy = ProxySelectionStrategy.HIGHEST_RELIABILITY),
      vpnConsentGranted = true
    )
    assertEquals(provenReliable.id, highestReliability.first().proxy.id)

    val manualPriority = ProxySelectorEngine.selectCandidates(
      pool,
      AppSettings(proxySelectionStrategy = ProxySelectionStrategy.MANUAL_PRIORITY),
      vpnConsentGranted = true
    )
    assertEquals(highLatencyUnreliable.id, manualPriority.first().proxy.id)

    val preferredGroup = ProxySelectorEngine.selectCandidates(
      pool,
      AppSettings(
        proxySelectionStrategy = ProxySelectionStrategy.PREFERRED_GROUP,
        preferredProxyGroup = "Fast-EU"
      ),
      vpnConsentGranted = true
    )
    assertEquals(provenReliable.id, preferredGroup.first().proxy.id)

    // Verify EMA smoothing in ProxyRepository resists single extreme spike
    val id = proxyRepo.saveProxy(
      ProxyProfileModel(
        label = "EMA Test",
        category = ProxyCategory.TELEGRAM_PROXY,
        protocol = ProxyProtocol.SOCKS5,
        host = "198.51.100.55",
        port = 1080,
        isEnabled = true
      )
    )
    repeat(5) {
      proxyRepo.recordHealthTelemetry(
        id = id,
        status = ProxyHealthStatus.TELEGRAM_VERIFIED,
        latencyMs = 40L,
        isSuccess = true,
        isTimeout = false,
        failureKind = ProxyFailureKind.NONE,
        error = null
      )
    }
    proxyRepo.recordHealthTelemetry(
      id = id,
      status = ProxyHealthStatus.TELEGRAM_VERIFIED,
      latencyMs = 440L,
      isSuccess = true,
      isTimeout = false,
      failureKind = ProxyFailureKind.NONE,
      error = null
    )
    val smoothed = proxyRepo.getById(id)!!
    assertEquals(6, smoothed.latencySamplesCount)
    assertEquals(160L, smoothed.averageLatencyMs) // 0.7 * 40 + 0.3 * 440 = 160
  }

  @Test
  fun repeatedTimeoutsAntiFlapCooldownAndPeriodicRotationPolicies() = runBlocking {
    settingsRepo.update(
      AppSettings(
        autoFailoverProxy = true,
        proxyRotationOnFailure = true,
        proxyTimeoutThreshold = 2,
        proxyCooldownSeconds = 30,
        proxyRotationIntervalMinutes = 10,
        proxyRotationDataMb = 1
      )
    )

    val proxyA = proxyRepo.saveProxy(
      ProxyProfileModel(
        label = "Primary A",
        category = ProxyCategory.TELEGRAM_PROXY,
        protocol = ProxyProtocol.MTPROTO,
        host = "198.51.100.11",
        port = 443,
        isEnabled = true,
        failoverPriority = 10
      )
    )
    val proxyB = proxyRepo.saveProxy(
      ProxyProfileModel(
        label = "Backup B",
        category = ProxyCategory.TELEGRAM_PROXY,
        protocol = ProxyProtocol.SOCKS5,
        host = "198.51.100.12",
        port = 1080,
        isEnabled = true,
        failoverPriority = 20
      )
    )

    simEnv.probeBehaviors[proxyA] = TwoStageProbeResult(true, true, true, latencyMs = 25L)
    simEnv.probeBehaviors[proxyB] = TwoStageProbeResult(true, true, true, latencyMs = 30L)

    val coordinator = createCoordinator()
    coordinator.activateProfile(proxyA, verifyTelegram = true).getOrThrow()

    // Timeout #1: below threshold (2), must NOT rotate yet
    simEnv.probeBehaviors[proxyA] = TwoStageProbeResult(
      reachabilityOk = false,
      dnsResolvedOk = true,
      telegramOk = false,
      failureKind = ProxyFailureKind.TIMEOUT,
      reason = "SocketTimeoutException #1"
    )
    coordinator.runHealthAndPolicyTick()
    assertEquals(proxyA, coordinator.state.value.activeProxyId)
    assertEquals(1, proxyRepo.getById(proxyA)!!.consecutiveTimeouts)

    // Timeout #2: meets threshold (2) -> triggers failover to B
    coordinator.runHealthAndPolicyTick()
    assertEquals(proxyB, coordinator.state.value.activeProxyId)
    assertEquals(1, coordinator.state.value.rotationCount)

    // Immediate failure on B inside 30s cooldown -> Blocked by anti-flap cooldown
    clockMillis.addAndGet(5_000L)
    simEnv.probeBehaviors[proxyA] = TwoStageProbeResult(true, true, true, latencyMs = 20L)
    val blocked = coordinator.rotateNow(reason = "Immediate retry", ignoreCooldown = false)
    assertTrue(blocked.isFailure)
    assertEquals(proxyB, coordinator.state.value.activeProxyId)

    val failureDecision = RotationPolicyEvaluator.evaluateFailureTrigger(
      settings = settingsRepo.settings.first(),
      failureKind = ProxyFailureKind.PROXY_UNREACHABLE,
      consecutiveTimeouts = 0,
      lastRotationAtMillis = coordinator.state.value.lastRotationAtMillis,
      nowMillis = clockMillis.get()
    )
    assertTrue(failureDecision is RotationDecision.BlockedByCooldown)

    // Advance past 30s cooldown and verify interval / data-cap policy triggers
    clockMillis.addAndGet(31_000L)
    coordinator.onBytesTransferred(1024L * 1024L)
    waitUntil { coordinator.state.value.activeProxyId == proxyA && coordinator.state.value.rotationCount >= 2 }

    // Advance 11 minutes -> interval rotation policy triggers back to B
    clockMillis.addAndGet(11 * 60_000L)
    coordinator.runHealthAndPolicyTick()
    assertEquals(proxyB, coordinator.state.value.activeProxyId)
    assertTrue(coordinator.state.value.rotationCount >= 3)

    // Manual rotation overrides cooldown immediately
    val manual = coordinator.rotateNow(reason = "Manual test rotation", ignoreCooldown = true)
    assertTrue(manual.isSuccess)
    assertEquals(proxyA, manual.getOrThrow().id)
    coordinator.shutdown()
  }

  @Test
  fun multipleUnavailableProxies_crossFallbackToConsentedTunnelAndExhaustionHandling() = runBlocking {
    val tg1 = proxyRepo.saveProxy(
      ProxyProfileModel(
        label = "Dead TG 1",
        category = ProxyCategory.TELEGRAM_PROXY,
        protocol = ProxyProtocol.MTPROTO,
        host = "198.51.100.31",
        port = 443,
        isEnabled = true,
        failoverPriority = 10
      )
    )
    val tg2 = proxyRepo.saveProxy(
      ProxyProfileModel(
        label = "Dead TG 2",
        category = ProxyCategory.TELEGRAM_PROXY,
        protocol = ProxyProtocol.SOCKS5,
        host = "198.51.100.32",
        port = 1080,
        isEnabled = true,
        failoverPriority = 20
      )
    )
    val tunnel = proxyRepo.saveProxy(
      ProxyProfileModel(
        label = "Embedded VLESS Fallback",
        category = ProxyCategory.TUNNEL,
        protocol = ProxyProtocol.VLESS,
        host = "198.51.100.99",
        port = 443,
        isEnabled = true,
        failoverPriority = 5
      )
    )

    simEnv.probeBehaviors[tg1] = TwoStageProbeResult(false, true, false, failureKind = ProxyFailureKind.PROXY_UNREACHABLE, reason = "Refused")
    simEnv.probeBehaviors[tg2] = TwoStageProbeResult(true, true, false, failureKind = ProxyFailureKind.TELEGRAM_UNREACHABLE, reason = "TG timeout")
    simEnv.probeBehaviors[tunnel] = TwoStageProbeResult(true, true, true, latencyMs = 55L, note = "Tunnel validated")

    // Case A: PREFER_TELEGRAM_ALLOW_FALLBACK with consent -> skips failed TG proxies and falls back to consented tunnel
    simEnv.vpnConsent.set(true)
    settingsRepo.update(AppSettings(proxyFailoverScope = ProxyFailoverScope.PREFER_TELEGRAM_ALLOW_FALLBACK))
    val coordinator = createCoordinator()
    val res = coordinator.rotateNow(reason = "All TG proxies failed", ignoreCooldown = true)
    assertTrue(res.isSuccess)
    assertEquals(tunnel, res.getOrThrow().id)
    assertTrue(simEnv.startedTunnels.contains(tunnel))
    assertEquals(ProxyFailoverPhase.ACTIVE_VERIFIED, coordinator.state.value.phase)

    // Case B: TELEGRAM_ONLY must NOT touch the tunnel even when consented; marks EXHAUSTED
    settingsRepo.update(AppSettings(proxyFailoverScope = ProxyFailoverScope.TELEGRAM_ONLY))
    val exhaustedNotified = AtomicBoolean(false)
    coordinator.attachDownloadCallbacks(
      onHold = {},
      onResume = {},
      onExhausted = { exhaustedNotified.set(true) }
    )
    val exhausted = coordinator.rotateNow(reason = "Scope restricted", ignoreCooldown = true)
    assertTrue(exhausted.isFailure)
    assertTrue(exhaustedNotified.get())
    assertEquals(ProxyFailoverPhase.EXHAUSTED, coordinator.state.value.phase)
    coordinator.shutdown()
  }

  @Test
  fun endToEndDownloadRecovery_preservesCompletedChunksAndCompletesWithExactSha256() = runBlocking {
    settingsRepo.update(
      AppSettings(
        maxConcurrentDownloads = 1,
        defaultChunkCeiling = 2,
        globalMaxChunkRequests = 2,
        autoFailoverProxy = true,
        proxyRotationOnFailure = true,
        proxyTimeoutThreshold = 1,
        proxyCooldownSeconds = 5
      )
    )

    val proxyA = proxyRepo.saveProxy(
      ProxyProfileModel(
        label = "Proxy Alpha",
        category = ProxyCategory.TELEGRAM_PROXY,
        protocol = ProxyProtocol.MTPROTO,
        host = "203.0.113.101",
        port = 443,
        isEnabled = true,
        failoverPriority = 10
      )
    )
    val proxyB = proxyRepo.saveProxy(
      ProxyProfileModel(
        label = "Proxy Beta",
        category = ProxyCategory.TELEGRAM_PROXY,
        protocol = ProxyProtocol.SOCKS5,
        host = "203.0.113.102",
        port = 1080,
        isEnabled = true,
        failoverPriority = 20
      )
    )

    simEnv.probeBehaviors[proxyA] = TwoStageProbeResult(true, true, true, latencyMs = 20L, note = "Alpha OK")
    simEnv.probeBehaviors[proxyB] = TwoStageProbeResult(true, true, true, latencyMs = 28L, note = "Beta OK")

    val payload = deterministicBytes(512 * 1024, seed = 42) // 2 x 256 KiB aligned chunks (0L & 262144L)
    val expectedSha = sha256(payload)
    val gateway = FakeFailoverDownloadGateway(simEnv, File(downloadRoot, ".tdlib/failover_test"))
    val file = gateway.registerFile("failover_bundle", payload)

    // Fail chunk 1 (offset 262144L) while routed over Proxy Alpha after Chunk 0 writes cleanly
    gateway.waitChunk0BeforeOffset.set(262144L)
    gateway.failOffsetWhileOnProxyId[262144L to proxyA] = "Connection reset by proxy peer"

    val coordinator = createCoordinator()
    val engine = ConduitDownloadEngine(
      downloadRootProvider = { downloadRoot },
      availableBytesProvider = { 2L * 1024L * 1024L * 1024L },
      gateway = gateway,
      downloadRepository = downloadRepo,
      historyRepository = historyRepo,
      statsRepository = statsRepo,
      settingsRepository = settingsRepo,
      ioDispatcher = Dispatchers.IO,
      storageSafetyHeadroomBytes = 1024L,
      failoverGate = coordinator
    )
    coordinator.attachDownloadCallbacks(
      onHold = { reason -> engine.holdForProxyFailover(reason) },
      onResume = { reason -> engine.resumeAfterProxyFailover(reason) },
      onExhausted = { reason -> engine.pauseOnFailoverExhausted(reason) }
    )

    coordinator.activateProfile(proxyA, verifyTelegram = true).getOrThrow()
    val taskId = engine.enqueueResolvedFile(
      file = file,
      priority = DownloadPriority.HIGH,
      chunkLimit = 2,
      speedLimitKbps = 0
    ).getOrThrow()

    // Wait until download completes AFTER automatic failover to Proxy Beta
    waitUntil(timeoutMs = 15_000L) {
      downloadRepo.getById(taskId)?.status == DownloadStatus.COMPLETED
    }

    val completedTask = downloadRepo.getById(taskId)!!
    assertEquals(expectedSha, completedTask.sha256Checksum)
    assertEquals(payload.size.toLong(), completedTask.downloadedBytes)

    // Verify replacement route Proxy Beta was activated via automatic failover
    assertEquals(proxyB, coordinator.state.value.activeProxyId)
    assertTrue(coordinator.state.value.rotationCount >= 1)
    assertTrue(gateway.chunk1EnteredFailover.get())

    // Crucial acceptance criterion: completed Chunk 0 (offset 0L) must NOT be downloaded again!
    assertEquals(1, gateway.downloadOffsets.count { it == 0L })
    assertEquals(1, gateway.downloadOffsets.count { it == 262144L })
    // Chunk 0 fetched via Proxy Alpha, Chunk 1 completed cleanly over Proxy Beta
    assertTrue(gateway.offsetProxyRouteLog.contains(0L to proxyA))
    assertTrue(gateway.offsetProxyRouteLog.contains(262144L to proxyB))

    // Verify finalized file bytes match 100%
    val finalizedFile = File(downloadRoot, completedTask.destinationRelativePath)
    assertTrue(finalizedFile.exists())
    assertEquals(expectedSha, sha256(finalizedFile.readBytes()))

    coordinator.flushPendingTelemetry()
    val statsB = proxyRepo.getById(proxyB)!!
    assertTrue("Expected transferred bytes recorded on Proxy B", statsB.totalTransferredBytes > 0L)

    engine.shutdown()
    coordinator.shutdown()
  }

  @Test
  fun realRouteActivator_rejectsUnconnectedAndUnverifiedTunnels_andPreventsStaleTokenReuse() = runBlocking {
    val context = ApplicationProvider.getApplicationContext<Context>()
    val tunnelProfile = ProxyProfileModel(
      id = 77L,
      label = "VLESS Real Check",
      category = ProxyCategory.TUNNEL,
      protocol = ProxyProtocol.VLESS,
      host = "tunnel.example.com",
      port = 443,
      isEnabled = true
    )
    val cipher = object : SecretCipher {
      override fun encrypt(plaintext: String): Result<String> = Result.success(plaintext)
      override fun decrypt(encoded: String): Result<String> = Result.success(encoded)
      override fun checkHealth(): SecretCipher.VaultHealth = SecretCipher.VaultHealth(true, "test")
    }
    val accountRepo = AccountRepository(db.apiProfileDao(), db.accountDao())
    val tdlibManager = TdlibEngineManager(Files.createTempDirectory("td_probe_test").toFile(), accountRepo, cipher)
    val singBoxEngine = SingBoxTunnelEngine(
      context = context,
      proxyRepository = proxyRepo,
      settingsRepository = settingsRepo,
      secretCipher = cipher,
      serviceLauncher = object : TunnelServiceLauncher {
        override fun prepareVpnIntent(context: Context) = null
        override fun startVpnService(context: Context, intent: android.content.Intent) = Unit
        override fun stopVpnService(context: Context, intent: android.content.Intent) = Unit
      }
    )

    val currentState = java.util.concurrent.atomic.AtomicReference<TunnelState>(TunnelState.Stopped)
    val probeBehavior = java.util.concurrent.atomic.AtomicReference<suspend () -> Result<Long>>({ Result.success(25L) })
    val activator = RealProxyRouteActivator(
      tdlibManager = tdlibManager,
      tunnelEngine = singBoxEngine,
      secretCipher = cipher,
      proxyEngine = simEnv,
      telegramEndpointProbe = object : TelegramEndpointProbe {
        override suspend fun probeTelegramThroughActiveRoute(timeoutMs: Int): Result<Long> =
          probeBehavior.get().invoke()
      },
      tunnelStateProvider = { currentState.get() }
    )

    // 1) Stopped / Starting state must fail verification
    currentState.set(TunnelState.Starting(tunnelProfile.id, tunnelProfile.label, sessionToken = 10L))
    val startingRes = activator.verifyTelegramConnectivity(tunnelProfile, timeoutMs = 1000)
    assertFalse(startingRes.telegramOk)
    assertEquals(TunnelVerificationStatus.FAILED, startingRes.verificationStatus)

    // 2) Connected tunnel with unreachable Telegram DC endpoint must report TELEGRAM_UNREACHABLE (never ok!)
    currentState.set(
      TunnelState.Connected(
        profileId = tunnelProfile.id,
        label = tunnelProfile.label,
        server = "tunnel.example.com:443",
        protocol = ProxyProtocol.VLESS,
        dualStack = true,
        dnsSummary = "1.1.1.1",
        sessionToken = 11L
      )
    )
    probeBehavior.set { Result.failure(java.io.IOException("Connection reset by tunnel exit")) }
    val blockedRes = activator.verifyTelegramConnectivity(tunnelProfile, timeoutMs = 1000)
    assertTrue(blockedRes.reachabilityOk)
    assertFalse(blockedRes.telegramOk)
    assertEquals(ProxyFailureKind.TELEGRAM_UNREACHABLE, blockedRes.failureKind)
    assertEquals(TunnelVerificationStatus.TELEGRAM_UNREACHABLE, blockedRes.verificationStatus)

    // 3) Mid-probe disconnect / token rotation invalidates result
    probeBehavior.set {
      currentState.set(TunnelState.Stopped)
      Result.success(19L)
    }
    val staleRes = activator.verifyTelegramConnectivity(tunnelProfile, timeoutMs = 1000)
    assertFalse(staleRes.telegramOk)
    assertEquals(TunnelVerificationStatus.FAILED, staleRes.verificationStatus)

    // 4) Matching connected session + passing Telegram DC TLS probe -> VERIFIED with session token
    currentState.set(
      TunnelState.Connected(
        profileId = tunnelProfile.id,
        label = tunnelProfile.label,
        server = "tunnel.example.com:443",
        protocol = ProxyProtocol.VLESS,
        dualStack = true,
        dnsSummary = "1.1.1.1",
        sessionToken = 12L
      )
    )
    probeBehavior.set { Result.success(31L) }
    val verifiedRes = activator.verifyTelegramConnectivity(tunnelProfile, timeoutMs = 1000)
    assertTrue(verifiedRes.telegramOk)
    assertEquals(31L, verifiedRes.latencyMs)
    assertEquals(TunnelVerificationStatus.VERIFIED, verifiedRes.verificationStatus)
    assertEquals(12L, verifiedRes.verifiedSessionToken)

    tdlibManager.shutdown()
  }

  @Test
  fun tunnelConnectsButTelegramVerificationFails_stopsUnverifiedTunnelAndFallsBackWithoutInfiniteLoop() = runBlocking {
    settingsRepo.update(
      AppSettings(
        autoFailoverProxy = true,
        proxyRotationOnFailure = true,
        proxyCooldownSeconds = 0,
        proxyFailoverScope = ProxyFailoverScope.UNIFIED_POOL
      )
    )
    val tunnelA = proxyRepo.saveProxy(
      ProxyProfileModel(
        label = "Tunnel A Unverified",
        category = ProxyCategory.TUNNEL,
        protocol = ProxyProtocol.VLESS,
        host = "198.51.100.81",
        port = 443,
        isEnabled = true,
        failoverPriority = 10
      )
    )
    val tunnelB = proxyRepo.saveProxy(
      ProxyProfileModel(
        label = "Tunnel B Verified",
        category = ProxyCategory.TUNNEL,
        protocol = ProxyProtocol.TROJAN,
        host = "198.51.100.82",
        port = 443,
        isEnabled = true,
        failoverPriority = 20
      )
    )

    // Tunnel A connects (reachabilityOk=true), but Telegram verification fails!
    simEnv.probeBehaviors[tunnelA] = TwoStageProbeResult(
      reachabilityOk = true,
      dnsResolvedOk = true,
      telegramOk = false,
      failureKind = ProxyFailureKind.TELEGRAM_UNREACHABLE,
      reason = "Tunnel connected, Telegram DC blocked",
      verificationStatus = TunnelVerificationStatus.TELEGRAM_UNREACHABLE
    )
    simEnv.probeBehaviors[tunnelB] = TwoStageProbeResult(
      reachabilityOk = true,
      dnsResolvedOk = true,
      telegramOk = true,
      latencyMs = 44L,
      failureKind = ProxyFailureKind.NONE,
      verificationStatus = TunnelVerificationStatus.VERIFIED,
      verifiedSessionToken = 99L
    )

    val coordinator = createCoordinator()
    val exhaustedCount = AtomicInteger(0)
    coordinator.attachDownloadCallbacks(
      onHold = {},
      onResume = {},
      onExhausted = { exhaustedCount.incrementAndGet() }
    )

    // Activate Tunnel A with verifyTelegram = true: A connects -> verification fails -> stops unverified A -> auto-switches to B!
    val firstRes = coordinator.activateProfile(tunnelA, verifyTelegram = true)
    assertTrue(firstRes.isSuccess)
    assertEquals(tunnelB, firstRes.getOrThrow().id)
    assertTrue("Unverified tunnel A must be stopped", simEnv.stoppedTunnelCount.get() >= 1)
    assertEquals(TunnelVerificationStatus.VERIFIED, coordinator.state.value.verificationStatus)
    assertEquals(ProxyFailoverPhase.ACTIVE_VERIFIED, coordinator.state.value.phase)

    // Now make Tunnel B also fail Telegram verification and rotate -> terminates cleanly in EXHAUSTED without looping back to A
    simEnv.probeBehaviors[tunnelB] = TwoStageProbeResult(
      reachabilityOk = true,
      dnsResolvedOk = true,
      telegramOk = false,
      failureKind = ProxyFailureKind.TIMEOUT,
      reason = "Tunnel connected, Telegram timed out",
      verificationStatus = TunnelVerificationStatus.TIMED_OUT
    )
    val secondRes = coordinator.rotateNow(reason = "All tunnels block Telegram", ignoreCooldown = true)
    assertTrue(secondRes.isFailure)
    assertFalse("No unverified tunnel may remain active", simEnv.isTunnelActive())
    assertEquals(ProxyFailoverPhase.EXHAUSTED, coordinator.state.value.phase)
    assertTrue(exhaustedCount.get() >= 1)
    coordinator.shutdown()
  }
}
