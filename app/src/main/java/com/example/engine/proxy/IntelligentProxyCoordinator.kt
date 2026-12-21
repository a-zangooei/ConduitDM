package com.example.engine.proxy

import com.example.domain.contracts.SecretCipher
import com.example.domain.engine.DownloadFailoverGate
import com.example.domain.engine.ProxyEngine
import com.example.domain.model.AppSettings
import com.example.domain.model.LogTag
import com.example.domain.model.ProxyCategory
import com.example.domain.model.ProxyFailoverPhase
import com.example.domain.model.ProxyFailoverState
import com.example.domain.model.ProxyFailureKind
import com.example.domain.model.ProxyHealthEventModel
import com.example.domain.model.ProxyHealthEventType
import com.example.domain.model.ProxyHealthStatus
import com.example.domain.model.ProxyProfileModel
import com.example.domain.model.ProxyProtocol
import com.example.domain.model.TunnelState
import com.example.domain.model.TunnelVerificationStatus
import com.example.domain.model.TwoStageProbeResult
import com.example.domain.repository.ProxyRepositoryContract
import com.example.domain.repository.SettingsRepositoryContract
import com.example.domain.util.ProxySelectorEngine
import com.example.domain.util.RotationDecision
import com.example.domain.util.RotationPolicyEvaluator
import com.example.engine.TdlibEngineManager
import com.example.monitoring.ConduitLogger
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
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
import java.net.InetSocketAddress
import java.net.SocketTimeoutException
import java.util.Locale
import java.util.concurrent.atomic.AtomicLong
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory

/**
 * Fallback probe checking whether official Telegram DC TLS endpoints are reachable over the
 * currently active app network route (used when an active VPN tunnel runs before any TDLib session
 * has been initialized).
 */
interface TelegramEndpointProbe {
  suspend fun probeTelegramThroughActiveRoute(timeoutMs: Int): Result<Long>
}

class DirectTelegramDcTlsProbe : TelegramEndpointProbe {
  private val dcEndpoints = listOf(
    "149.154.175.53" to 443, // DC1
    "149.154.167.51" to 443, // DC2
    "149.154.175.100" to 443, // DC3
    "149.154.167.91" to 443 // DC4
  )

  override suspend fun probeTelegramThroughActiveRoute(timeoutMs: Int): Result<Long> =
    withContext(Dispatchers.IO) {
      val clampedTimeout = timeoutMs.toLong().coerceAtLeast(500L)
      withTimeoutOrNull(clampedTimeout) {
        val perHostTimeout = (timeoutMs / 2).coerceIn(800, 3_500)
        var lastError: Throwable? = null
        for ((host, port) in dcEndpoints) {
          val startNanos = System.nanoTime()
          val attempt = runCatching {
            val socket = SSLSocketFactory.getDefault().createSocket() as SSLSocket
            socket.use { ssl ->
              ssl.soTimeout = perHostTimeout
              ssl.connect(InetSocketAddress(host, port), perHostTimeout)
              ssl.startHandshake()
            }
            ((System.nanoTime() - startNanos) / 1_000_000L).coerceAtLeast(1L)
          }
          if (attempt.isSuccess) return@withTimeoutOrNull attempt
          lastError = attempt.exceptionOrNull()
        }
        Result.failure(
          lastError ?: IllegalStateException("Telegram DC TLS handshake failed over active route.")
        )
      } ?: Result.failure(SocketTimeoutException("Telegram DC verification timed out after ${timeoutMs} ms."))
    }
}

/**
 * Abstraction for applying and verifying a chosen proxy or embedded VPN tunnel route.
 * Allows production wiring (TDLib + SingBoxTunnelEngine) and deterministic simulation testing.
 */
interface ProxyRouteActivator {
  suspend fun activateTelegramProxy(proxy: ProxyProfileModel): Result<Int?>
  suspend fun disableTelegramProxies(): Result<Unit>
  suspend fun startTunnel(proxy: ProxyProfileModel): Result<Unit>
  suspend fun stopTunnel(): Result<Unit>
  fun isVpnConsentGranted(): Boolean
  fun isTunnelActive(): Boolean
  fun currentTunnelSessionToken(): Long? = null
  suspend fun verifyTelegramConnectivity(proxy: ProxyProfileModel, timeoutMs: Int = 4500): TwoStageProbeResult
}

class RealProxyRouteActivator(
  private val tdlibManager: TdlibEngineManager,
  private val tunnelEngine: SingBoxTunnelEngine,
  private val secretCipher: SecretCipher,
  private val proxyEngine: ProxyEngine,
  private val telegramEndpointProbe: TelegramEndpointProbe = DirectTelegramDcTlsProbe(),
  private val tunnelStateProvider: () -> TunnelState = { TunnelRuntimeBus.state.value }
) : ProxyRouteActivator {

  override suspend fun activateTelegramProxy(proxy: ProxyProfileModel): Result<Int?> {
    if (!tdlibManager.hasAnyTransport()) {
      return Result.failure(IllegalStateException("Connect a Telegram account before applying a Telegram proxy."))
    }
    val decodedCfg = tunnelEngine.decodeProfileConfig(proxy).getOrNull()
    val secretOrPass = decodedCfg?.let {
      if (proxy.protocol == ProxyProtocol.MTPROTO) it.secret else it.password
    } ?: proxy.secretEncrypted?.let { secretCipher.decrypt(it).getOrNull() }.orEmpty()

    return tdlibManager.applyTelegramProxyManually(
      existingTdlibId = proxy.tdlibProxyId,
      protocol = proxy.protocol,
      host = proxy.host,
      port = proxy.port,
      username = proxy.username,
      secretOrPassword = secretOrPass,
      comment = proxy.label
    ).map { it }
  }

  override suspend fun disableTelegramProxies(): Result<Unit> =
    tdlibManager.disableTelegramProxyManually()

  override suspend fun startTunnel(proxy: ProxyProfileModel): Result<Unit> =
    tunnelEngine.startTunnel(proxy)

  override suspend fun stopTunnel(): Result<Unit> =
    tunnelEngine.stopTunnel()

  override fun isVpnConsentGranted(): Boolean =
    tunnelEngine.prepareVpnIntent() == null

  override fun isTunnelActive(): Boolean =
    when (tunnelStateProvider()) {
      is TunnelState.Starting, is TunnelState.Connected, TunnelState.Stopping -> true
      else -> false
    }

  override fun currentTunnelSessionToken(): Long? =
    (tunnelStateProvider() as? TunnelState.Connected)?.sessionToken

  override suspend fun verifyTelegramConnectivity(
    proxy: ProxyProfileModel,
    timeoutMs: Int
  ): TwoStageProbeResult {
    // Logically separate Telegram proxies and VPN tunnels: never reuse tunnel checks for MTProto/SOCKS/HTTP
    // and never trust tunnel config/endpoint reachability alone as proof of Telegram connectivity.
    if (proxy.category == ProxyCategory.TELEGRAM_PROXY) {
      return proxyEngine.probeDetailed(proxy, timeoutMs)
    }

    val stateBefore = tunnelStateProvider()
    if (stateBefore !is TunnelState.Connected || stateBefore.profileId != proxy.id) {
      return TwoStageProbeResult(
        reachabilityOk = false,
        dnsResolvedOk = false,
        telegramOk = false,
        failureKind = ProxyFailureKind.TUNNEL_ERROR,
        reason = "Tunnel is not in Connected state for '${proxy.label}'.",
        verificationStatus = TunnelVerificationStatus.FAILED
      )
    }
    val expectedToken = stateBefore.sessionToken

    // Ensure no direct TDLib proxy overrides traffic away from the active VPN TUN.
    if (tdlibManager.hasAnyTransport()) {
      runCatching { tdlibManager.disableTelegramProxyManually() }
    }

    val probeResult = if (tdlibManager.hasActiveNetworkCapableTransport()) {
      tdlibManager.verifyActiveTelegramConnectivity(timeoutMs)
    } else {
      telegramEndpointProbe.probeTelegramThroughActiveRoute(timeoutMs)
    }

    // Re-check that the exact same tunnel session is STILL connected after the probe finished,
    // preventing stale results from a previous/torn-down tunnel connection.
    val stateAfter = tunnelStateProvider()
    if (stateAfter !is TunnelState.Connected ||
      stateAfter.profileId != proxy.id ||
      stateAfter.sessionToken != expectedToken
    ) {
      return TwoStageProbeResult(
        reachabilityOk = false,
        dnsResolvedOk = true,
        telegramOk = false,
        failureKind = ProxyFailureKind.TUNNEL_ERROR,
        reason = "Tunnel session disconnected or changed before Telegram verification completed.",
        verificationStatus = TunnelVerificationStatus.FAILED
      )
    }

    return probeResult.fold(
      onSuccess = { rttMs ->
        TwoStageProbeResult(
          reachabilityOk = true,
          dnsResolvedOk = true,
          telegramOk = true,
          latencyMs = rttMs,
          failureKind = ProxyFailureKind.NONE,
          note = "Telegram verified over active tunnel (${rttMs} ms)",
          verificationStatus = TunnelVerificationStatus.VERIFIED,
          verifiedSessionToken = expectedToken
        )
      },
      onFailure = { err ->
        val raw = err.message?.take(120) ?: err.javaClass.simpleName
        val isTimeout = err is SocketTimeoutException ||
          raw.contains("timeout", ignoreCase = true) ||
          raw.contains("timed out", ignoreCase = true)
        val kind = if (isTimeout) ProxyFailureKind.TIMEOUT else ProxyFailureKind.TELEGRAM_UNREACHABLE
        val status = if (isTimeout) TunnelVerificationStatus.TIMED_OUT else TunnelVerificationStatus.TELEGRAM_UNREACHABLE
        TwoStageProbeResult(
          reachabilityOk = true,
          dnsResolvedOk = true,
          telegramOk = false,
          failureKind = kind,
          reason = "Tunnel connected, Telegram unreachable: $raw",
          note = status.label,
          verificationStatus = status,
          verifiedSessionToken = null
        )
      }
    )
  }
}

/**
 * Coordinates proxy health monitoring, multi-strategy selection,
 * Automatic Failover (7-step pipeline), Rotation Policies, and Download Recovery.
 *
 * Note: Existing sockets cannot seamlessly migrate mid-connection between proxies.
 * During failover, active chunk requests are held/cancelled safely while completed chunks remain
 * preserved in Room + `.part`, the replacement route is verified for Telegram connectivity,
 * and incomplete transfers are auto-resumed over the new connection.
 */
class IntelligentProxyCoordinator(
  private val proxyRepository: ProxyRepositoryContract,
  private val settingsRepository: SettingsRepositoryContract,
  private val proxyEngine: ProxyEngine,
  private val routeActivator: ProxyRouteActivator,
  private val logger: ConduitLogger? = null,
  private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
  private val nowMillisProvider: () -> Long = { System.currentTimeMillis() }
) : DownloadFailoverGate {

  private val scope = CoroutineScope(SupervisorJob() + ioDispatcher)
  private val switchMutex = Mutex()
  private val pendingBytesBuffer = AtomicLong(0L)
  @Volatile private var monitorJob: Job? = null
  @Volatile private var lastUptimeFlushedAtMillis: Long? = null
  @Volatile private var onHoldDownloads: (suspend (String) -> Unit)? = null
  @Volatile private var onResumeDownloads: (suspend (String) -> Unit)? = null
  @Volatile private var onExhaustedDownloads: (suspend (String) -> Unit)? = null
  @Volatile private var onProxyDisconnected: ((proxyLabel: String, reason: String) -> Unit)? = null
  @Volatile private var onProxySwitched: ((fromLabel: String?, toLabel: String, reason: String) -> Unit)? = null

  private val _state = MutableStateFlow(ProxyFailoverState())
  val state: StateFlow<ProxyFailoverState> = _state.asStateFlow()

  private val _isHolding = MutableStateFlow(false)
  override val isHolding: StateFlow<Boolean> = _isHolding.asStateFlow()

  fun attachDownloadCallbacks(
    onHold: suspend (reason: String) -> Unit,
    onResume: suspend (reason: String) -> Unit,
    onExhausted: suspend (reason: String) -> Unit
  ) {
    onHoldDownloads = onHold
    onResumeDownloads = onResume
    onExhaustedDownloads = onExhausted
  }

  fun attachNotificationCallbacks(
    onDisconnected: (proxyLabel: String, reason: String) -> Unit,
    onSwitched: (fromLabel: String?, toLabel: String, reason: String) -> Unit
  ) {
    onProxyDisconnected = onDisconnected
    onProxySwitched = onSwitched
  }

  fun startMonitoring(intervalMs: Long = 30_000L) {
    if (monitorJob?.isActive == true) return
    monitorJob = scope.launch {
      while (isActive) {
        delay(intervalMs.coerceAtLeast(1_000L))
        runCatching { runHealthAndPolicyTick() }
          .onFailure { err ->
            logger?.warn(LogTag.PROXY, "Health monitor tick skipped: ${err.javaClass.simpleName}")
          }
      }
    }
  }

  fun stopMonitoring() {
    monitorJob?.cancel()
    monitorJob = null
  }

  override suspend fun awaitReadyIfHolding() {
    while (_isHolding.value) {
      delay(40L)
    }
  }

  override fun onBytesTransferred(bytesDelta: Long) {
    if (bytesDelta <= 0L) return
    val currentActiveId = _state.value.activeProxyId ?: return
    _state.update { it.copy(bytesSinceLastRotation = it.bytesSinceLastRotation + bytesDelta) }

    val buffered = pendingBytesBuffer.addAndGet(bytesDelta)
    if (buffered >= 256L * 1024L) {
      val toFlush = pendingBytesBuffer.getAndSet(0L)
      if (toFlush > 0L) {
        scope.launch {
          proxyRepository.addTransferredBytes(currentActiveId, toFlush)
        }
      }
    }

    val bytesSince = _state.value.bytesSinceLastRotation
    scope.launch {
      val settings = currentSettings()
      if (settings.proxyRotationDataMb > 0) {
        val decision = RotationPolicyEvaluator.evaluatePeriodicTriggers(
          settings = settings,
          activeSessionStartedMillis = _state.value.activeSessionStartedMillis,
          bytesSinceLastRotation = bytesSince,
          lastRotationAtMillis = _state.value.lastRotationAtMillis,
          nowMillis = nowMillisProvider()
        )
        if (decision is RotationDecision.Rotate) {
          rotateNow(reason = decision.reason, ignoreCooldown = false)
        }
      }
    }
  }

  override fun onTransferError(errorMessage: String, isTimeout: Boolean) {
    val activeId = _state.value.activeProxyId ?: return
    val failureKind = classifyError(errorMessage, isTimeout)
    scope.launch {
      val active = proxyRepository.getById(activeId) ?: return@launch
      val nextTimeouts = if (isTimeout) active.consecutiveTimeouts + 1 else active.consecutiveTimeouts
      val newStatus = if (active.category == ProxyCategory.TELEGRAM_PROXY && isTimeout) {
        ProxyHealthStatus.UNREACHABLE
      } else if (failureKind != ProxyFailureKind.NONE) {
        ProxyHealthStatus.UNREACHABLE
      } else {
        active.healthStatus
      }

      proxyRepository.recordHealthTelemetry(
        id = activeId,
        status = newStatus,
        latencyMs = null,
        isSuccess = false,
        isTimeout = isTimeout,
        failureKind = failureKind,
        error = errorMessage.take(160),
        countAsConnectionAttempt = true
      )
      proxyRepository.recordHealthEvent(
        ProxyHealthEventModel(
          proxyId = activeId,
          proxyLabel = active.label,
          eventType = ProxyHealthEventType.CONNECTION_FAILED,
          failureKind = failureKind,
          reachabilityOk = failureKind != ProxyFailureKind.DNS_FAILURE && failureKind != ProxyFailureKind.PROXY_UNREACHABLE,
          telegramOk = false,
          detail = errorMessage.take(160),
          timestampMillis = nowMillisProvider()
        )
      )

      val settings = currentSettings()
      val decision = RotationPolicyEvaluator.evaluateFailureTrigger(
        settings = settings,
        failureKind = failureKind,
        consecutiveTimeouts = nextTimeouts,
        lastRotationAtMillis = _state.value.lastRotationAtMillis,
        nowMillis = nowMillisProvider()
      )
      when (decision) {
        is RotationDecision.Rotate -> {
          rotateNow(reason = decision.reason, ignoreCooldown = false)
        }
        is RotationDecision.BlockedByCooldown -> {
          val remainSec = (decision.remainingMillis / 1000L).coerceAtLeast(1L)
          logger?.info(
            LogTag.PROXY,
            "Anti-flap cooldown active for '${active.label}' (${remainSec}s left); skipping immediate rotation."
          )
        }
        RotationDecision.NotRequired -> Unit
      }
    }
  }

  /**
   * Probes a single proxy with Stage 1 (DNS/TCP/config) vs Stage 2 (actual Telegram connectivity),
   * persists stats + health history, and returns the detailed breakdown.
   */
  suspend fun probeAndRecord(
    proxyId: Long,
    timeoutMs: Int = 4500,
    countAsConnectionAttempt: Boolean = true
  ): TwoStageProbeResult {
    val proxy = proxyRepository.getById(proxyId)
      ?: return TwoStageProbeResult(
        reachabilityOk = false,
        dnsResolvedOk = false,
        telegramOk = false,
        failureKind = ProxyFailureKind.UNKNOWN,
        reason = "Proxy #$proxyId not found"
      )

    val isCurrentlyActiveTunnel =
      proxy.category == ProxyCategory.TUNNEL &&
        _state.value.activeProxyId == proxyId &&
        routeActivator.isTunnelActive()

    val result = if (isCurrentlyActiveTunnel) {
      routeActivator.verifyTelegramConnectivity(proxy, timeoutMs)
    } else {
      proxyEngine.probeDetailed(proxy, timeoutMs)
    }
    val mappedStatus = when {
      result.telegramOk -> ProxyHealthStatus.TELEGRAM_VERIFIED
      result.reachabilityOk && proxy.category == ProxyCategory.TUNNEL && !isCurrentlyActiveTunnel -> ProxyHealthStatus.CONFIG_VALID
      result.reachabilityOk -> ProxyHealthStatus.REACHABLE
      else -> ProxyHealthStatus.UNREACHABLE
    }

    val isSuccess = if (isCurrentlyActiveTunnel || proxy.category == ProxyCategory.TELEGRAM_PROXY) {
      result.telegramOk
    } else {
      result.reachabilityOk && result.failureKind == ProxyFailureKind.NONE
    }
    val isTimeout = result.failureKind == ProxyFailureKind.TIMEOUT
    val errorSummary = when {
      isSuccess -> result.note?.takeIf { !it.startsWith("Telegram verified", ignoreCase = true) }
      else -> result.reason ?: result.failureKind.label
    }

    proxyRepository.recordHealthTelemetry(
      id = proxyId,
      status = mappedStatus,
      latencyMs = result.latencyMs,
      isSuccess = isSuccess,
      isTimeout = isTimeout,
      failureKind = result.failureKind,
      error = errorSummary,
      countAsConnectionAttempt = countAsConnectionAttempt
    )
    proxyRepository.recordHealthEvent(
      ProxyHealthEventModel(
        proxyId = proxyId,
        proxyLabel = proxy.label,
        eventType = ProxyHealthEventType.HEALTH_CHECK,
        failureKind = result.failureKind,
        reachabilityOk = result.reachabilityOk,
        telegramOk = result.telegramOk,
        latencyMs = result.latencyMs,
        detail = result.reason ?: result.note ?: mappedStatus.label,
        timestampMillis = nowMillisProvider()
      )
    )

    // Keep live state card updated if probing the currently active proxy
    if (_state.value.activeProxyId == proxyId) {
      val refreshed = proxyRepository.getById(proxyId)
      _state.update {
        it.copy(
          reachabilityOk = result.reachabilityOk,
          telegramVerified = result.telegramOk,
          verificationStatus = result.verificationStatus,
          activeTunnelSessionToken = if (result.telegramOk) result.verifiedSessionToken ?: it.activeTunnelSessionToken else it.activeTunnelSessionToken,
          smoothedLatencyMs = refreshed?.averageLatencyMs ?: result.latencyMs ?: it.smoothedLatencyMs,
          phase = when {
            result.telegramOk -> ProxyFailoverPhase.ACTIVE_VERIFIED
            result.reachabilityOk -> ProxyFailoverPhase.ACTIVE_REACHABLE_ONLY
            else -> it.phase
          },
          lastError = if (isSuccess) null else result.reason ?: result.failureKind.label
        )
      }
    }
    return result
  }

  /**
   * Manually or programmatically switches to a specific proxy/tunnel profile and marks it as the active route.
   */
  suspend fun activateProfile(profileId: Long, verifyTelegram: Boolean = true): Result<ProxyProfileModel> =
    switchMutex.withLock {
      val profile = proxyRepository.getById(profileId)
        ?: return@withLock Result.failure(IllegalArgumentException("Proxy profile #$profileId not found."))
      if (!profile.isEnabled) {
        return@withLock Result.failure(IllegalStateException("'${profile.label}' is disabled."))
      }

      flushActiveSessionTelemetryLocked()
      val res = establishAndVerifyProfileLocked(profile, verifyTelegram)
      if (res.isSuccess) {
        val (verifiedProfile, probe) = res.getOrThrow()
        val now = nowMillisProvider()
        pendingBytesBuffer.set(0L)
        lastUptimeFlushedAtMillis = now
        _state.update {
          it.copy(
            phase = if (probe.telegramOk) ProxyFailoverPhase.ACTIVE_VERIFIED else ProxyFailoverPhase.ACTIVE_REACHABLE_ONLY,
            activeProxyId = verifiedProfile.id,
            activeProxyLabel = verifiedProfile.label,
            activeCategory = verifiedProfile.category,
            reachabilityOk = probe.reachabilityOk,
            telegramVerified = probe.telegramOk,
            verificationStatus = probe.verificationStatus,
            activeTunnelSessionToken = probe.verifiedSessionToken ?: routeActivator.currentTunnelSessionToken(),
            smoothedLatencyMs = verifiedProfile.averageLatencyMs ?: probe.latencyMs,
            activeSessionStartedMillis = now,
            bytesSinceLastRotation = 0L,
            lastError = null
          )
        }
        proxyRepository.recordHealthEvent(
          ProxyHealthEventModel(
            proxyId = verifiedProfile.id,
            proxyLabel = verifiedProfile.label,
            eventType = ProxyHealthEventType.CONNECTION_OPENED,
            failureKind = ProxyFailureKind.NONE,
            reachabilityOk = probe.reachabilityOk,
            telegramOk = probe.telegramOk,
            latencyMs = probe.latencyMs,
            detail = probe.note ?: "Activated route",
            timestampMillis = now
          )
        )
        logger?.info(LogTag.PROXY, "Active route set to '${verifiedProfile.label}' (${verifiedProfile.protocol.label}).")
        return@withLock Result.success(verifiedProfile)
      }

      val err = res.exceptionOrNull() ?: IllegalStateException("Route verification failed")
      if (profile.category == ProxyCategory.TUNNEL) {
        // Never leave stale active route pointing at a tunnel whose startup/verification failed.
        _state.update { current ->
          val clearActive = current.activeProxyId == null || current.activeCategory == ProxyCategory.TUNNEL
          current.copy(
            phase = if (clearActive) ProxyFailoverPhase.IDLE else current.phase,
            activeProxyId = if (clearActive) null else current.activeProxyId,
            activeProxyLabel = if (clearActive) null else current.activeProxyLabel,
            activeCategory = if (clearActive) null else current.activeCategory,
            reachabilityOk = if (clearActive) false else current.reachabilityOk,
            telegramVerified = if (clearActive) false else current.telegramVerified,
            verificationStatus = probeStatusFromError(err),
            activeTunnelSessionToken = if (clearActive) null else current.activeTunnelSessionToken,
            lastError = err.message ?: "Tunnel verification failed"
          )
        }
        val settings = currentSettings()
        if (verifyTelegram && settings.autoFailoverProxy) {
          return@withLock rotateLocked(
            reason = err.message ?: "Tunnel Telegram verification failed",
            ignoreCooldown = true,
            explicitExclusions = setOf(profileId)
          )
        }
      }
      Result.failure(err)
    }

  suspend fun deactivateActiveRoute(reason: String = "Direct connection restored") {
    switchMutex.withLock {
      flushActiveSessionTelemetryLocked()
      runCatching { routeActivator.disableTelegramProxies() }
      runCatching { routeActivator.stopTunnel() }
      pendingBytesBuffer.set(0L)
      lastUptimeFlushedAtMillis = null
      _isHolding.value = false
      _state.update {
        it.copy(
          phase = ProxyFailoverPhase.IDLE,
          activeProxyId = null,
          activeProxyLabel = null,
          activeCategory = null,
          reachabilityOk = false,
          telegramVerified = false,
          verificationStatus = TunnelVerificationStatus.UNVERIFIED,
          activeTunnelSessionToken = null,
          smoothedLatencyMs = null,
          activeSessionStartedMillis = null,
          bytesSinceLastRotation = 0L,
          lastError = null,
          isHoldingDownloads = false
        )
      }
      logger?.info(LogTag.PROXY, reason)
    }
  }

  /**
   * Executes the full 7-step failover / rotation workflow:
   * 1. Detect failure / trigger
   * 2. Stop sending new requests through failed connection & hold download engine
   * 3. Select available alternative via configured strategy & routing scope
   * 4. Establish new connection (cleanly stopping conflicting tunnel/proxy first)
   * 5. Verify actual Telegram connectivity before declaring success
   * 6. Notify download engine (and persist telemetry/history)
   * 7. Resume eligible incomplete transfers automatically
   */
  suspend fun rotateNow(
    reason: String = "Manual rotation",
    ignoreCooldown: Boolean = true,
    excludeCurrent: Boolean = true
  ): Result<ProxyProfileModel> = switchMutex.withLock {
    val failedProxyId = _state.value.activeProxyId
    val exclusions = if (excludeCurrent && failedProxyId != null) setOf(failedProxyId) else emptySet()
    rotateLocked(reason = reason, ignoreCooldown = ignoreCooldown, explicitExclusions = exclusions)
  }

  private suspend fun rotateLocked(
    reason: String,
    ignoreCooldown: Boolean,
    explicitExclusions: Set<Long>
  ): Result<ProxyProfileModel> {
    val settings = currentSettings()
    val now = nowMillisProvider()

    if (!ignoreCooldown) {
      val remain = RotationPolicyEvaluator.remainingCooldownMillis(settings, _state.value.lastRotationAtMillis, now)
      if (remain > 0L) {
        return Result.failure(IllegalStateException("Anti-flap cooldown active (${remain / 1000L}s remaining)."))
      }
    }

    val failedProxyId = _state.value.activeProxyId
    val failedLabel = _state.value.activeProxyLabel

    // Step 2: Stop sending new requests through failed connection & hold incomplete transfers safely.
    _isHolding.value = true
    _state.update {
      it.copy(
        phase = ProxyFailoverPhase.HOLDING_TRANSFERS,
        isHoldingDownloads = true
      )
    }
    runCatching { onHoldDownloads?.invoke(reason) }
    flushActiveSessionTelemetryLocked()
    pendingBytesBuffer.set(0L)

    // Step 3: Select available alternative(s) using multi-sample scoring + routing scope.
    val allProxies = proxyRepository.proxies.first()
    val exclusions = explicitExclusions + setOfNotNull(failedProxyId)
    val ranked = ProxySelectorEngine.selectCandidates(
      proxies = allProxies,
      settings = settings,
      vpnConsentGranted = routeActivator.isVpnConsentGranted(),
      excludeIds = exclusions
    )

    if (ranked.isEmpty()) {
      runCatching { routeActivator.stopTunnel() }
      _isHolding.value = false
      _state.update {
        it.copy(
          phase = ProxyFailoverPhase.EXHAUSTED,
          activeProxyId = null,
          activeProxyLabel = null,
          activeCategory = null,
          reachabilityOk = false,
          telegramVerified = false,
          verificationStatus = TunnelVerificationStatus.UNVERIFIED,
          activeTunnelSessionToken = null,
          isHoldingDownloads = false,
          lastError = "No eligible proxy candidates available ($reason)"
        )
      }
      runCatching { onExhaustedDownloads?.invoke("No eligible proxy candidates") }
      runCatching { onProxyDisconnected?.invoke(failedLabel ?: "Active proxy", reason) }
      logger?.warnStructured(
        category = com.example.domain.model.LogCategory.PROXY_ENGINE,
        component = "IntelligentProxyCoordinator",
        event = "failover_exhausted",
        message = "Failover exhausted ($reason): no eligible enabled proxies.",
        errorCode = "PROXY_EXHAUSTED",
        diagnosticContext = "failedProxy=${failedLabel ?: "none"}"
      )
      return Result.failure(IllegalStateException("No eligible proxy candidates available."))
    }

    var lastFailure: Throwable? = null
    for (candidateWrapper in ranked) {
      val candidate = candidateWrapper.proxy
      _state.update {
        it.copy(
          phase = ProxyFailoverPhase.SWITCHING,
          verificationStatus = if (candidate.category == ProxyCategory.TUNNEL) {
            TunnelVerificationStatus.STARTING_TUNNEL
          } else {
            TunnelVerificationStatus.UNVERIFIED
          },
          lastError = null
        )
      }

      // Step 4 & Step 5: Establish new connection & verify Telegram connectivity.
      _state.update { it.copy(phase = ProxyFailoverPhase.VERIFYING_TELEGRAM) }
      val established = establishAndVerifyProfileLocked(candidate, verifyTelegram = true)
      if (established.isSuccess) {
        val (verifiedProfile, probe) = established.getOrThrow()
        val switchTime = nowMillisProvider()
        lastUptimeFlushedAtMillis = switchTime

        _state.update {
          it.copy(
            phase = if (probe.telegramOk) ProxyFailoverPhase.ACTIVE_VERIFIED else ProxyFailoverPhase.ACTIVE_REACHABLE_ONLY,
            activeProxyId = verifiedProfile.id,
            activeProxyLabel = verifiedProfile.label,
            activeCategory = verifiedProfile.category,
            reachabilityOk = probe.reachabilityOk,
            telegramVerified = probe.telegramOk,
            verificationStatus = probe.verificationStatus,
            activeTunnelSessionToken = probe.verifiedSessionToken ?: routeActivator.currentTunnelSessionToken(),
            smoothedLatencyMs = verifiedProfile.averageLatencyMs ?: probe.latencyMs,
            activeSessionStartedMillis = switchTime,
            bytesSinceLastRotation = 0L,
            rotationCount = it.rotationCount + 1,
            lastRotationReason = reason,
            lastRotationAtMillis = switchTime,
            lastError = null,
            isHoldingDownloads = false
          )
        }

        val detailMsg = buildString {
          append("Switched")
          if (!failedLabel.isNullOrBlank()) append(" from '$failedLabel'")
          append(" to '${verifiedProfile.label}' ($reason)")
          probe.latencyMs?.let { append(" · ${it} ms") }
        }
        proxyRepository.recordHealthEvent(
          ProxyHealthEventModel(
            proxyId = verifiedProfile.id,
            proxyLabel = verifiedProfile.label,
            eventType = if (reason.contains("Manual", ignoreCase = true) || reason.contains("interval", ignoreCase = true) || reason.contains("Transferred", ignoreCase = true)) {
              ProxyHealthEventType.ROTATION
            } else {
              ProxyHealthEventType.FAILOVER_SWITCH
            },
            failureKind = ProxyFailureKind.NONE,
            reachabilityOk = probe.reachabilityOk,
            telegramOk = probe.telegramOk,
            latencyMs = probe.latencyMs,
            detail = detailMsg,
            timestampMillis = switchTime
          )
        )
        logger?.infoStructured(
          category = com.example.domain.model.LogCategory.PROXY_ENGINE,
          component = "IntelligentProxyCoordinator",
          event = "proxy_switched",
          message = detailMsg,
          diagnosticContext = "from=${failedLabel ?: "direct"}, to=${verifiedProfile.label}, latencyMs=${probe.latencyMs ?: -1}"
        )
        runCatching { onProxySwitched?.invoke(failedLabel, verifiedProfile.label, reason) }

        // Step 6 & Step 7: Release gate, notify download engine, and auto-resume eligible incomplete transfers.
        _isHolding.value = false
        runCatching { onResumeDownloads?.invoke("Switched to ${verifiedProfile.label}") }
        return Result.success(verifiedProfile)
      } else {
        lastFailure = established.exceptionOrNull()
      }
    }

    // All alternatives failed Telegram connectivity verification. Stop any residual tunnel and never resume downloads.
    runCatching { routeActivator.stopTunnel() }
    _isHolding.value = false
    val exhaustedReason = lastFailure?.message ?: "All ${ranked.size} candidate(s) failed Telegram verification"
    _state.update {
      it.copy(
        phase = ProxyFailoverPhase.EXHAUSTED,
        activeProxyId = null,
        activeProxyLabel = null,
        activeCategory = null,
        reachabilityOk = false,
        telegramVerified = false,
        verificationStatus = probeStatusFromError(lastFailure),
        activeTunnelSessionToken = null,
        isHoldingDownloads = false,
        lastError = exhaustedReason
      )
    }
    runCatching { onExhaustedDownloads?.invoke(exhaustedReason) }
    logger?.error(LogTag.PROXY, "Failover exhausted after trying ${ranked.size} candidate(s): $exhaustedReason")
    return Result.failure(lastFailure ?: IllegalStateException(exhaustedReason))
  }

  /**
   * Periodic health check & policy evaluation tick. Can also be invoked explicitly in tests.
   */
  suspend fun runHealthAndPolicyTick() {
    val snapshot = _state.value
    if (snapshot.phase == ProxyFailoverPhase.EXHAUSTED ||
      snapshot.phase == ProxyFailoverPhase.SWITCHING ||
      snapshot.phase == ProxyFailoverPhase.VERIFYING_TELEGRAM ||
      snapshot.phase == ProxyFailoverPhase.HOLDING_TRANSFERS
    ) {
      // Do not spin an infinite reconnect/failover loop once exhausted or mid-switch.
      return
    }

    val activeId = snapshot.activeProxyId ?: return
    val settings = currentSettings()
    val now = nowMillisProvider()
    val active = proxyRepository.getById(activeId) ?: return

    // If an active tunnel stopped outside the coordinator (e.g., revoked or crashed), stop trusting it immediately.
    if (active.category == ProxyCategory.TUNNEL && !routeActivator.isTunnelActive()) {
      recordAttemptFailure(active, ProxyFailureKind.TUNNEL_ERROR, "Tunnel disconnected unexpectedly", reachabilityOk = false)
      _state.update {
        it.copy(
          reachabilityOk = false,
          telegramVerified = false,
          verificationStatus = TunnelVerificationStatus.FAILED,
          lastError = "Tunnel disconnected unexpectedly"
        )
      }
      if (settings.autoFailoverProxy && settings.proxyRotationOnFailure) {
        val decision = RotationPolicyEvaluator.evaluateFailureTrigger(
          settings = settings,
          failureKind = ProxyFailureKind.TUNNEL_ERROR,
          consecutiveTimeouts = active.consecutiveTimeouts,
          lastRotationAtMillis = _state.value.lastRotationAtMillis,
          nowMillis = now
        )
        if (decision is RotationDecision.Rotate) {
          rotateNow(reason = decision.reason, ignoreCooldown = false)
        }
      }
      return
    }

    val probe = probeAndRecord(activeId, timeoutMs = 4500, countAsConnectionAttempt = true)
    val okForRoute = probe.telegramOk

    if (!okForRoute) {
      val updated = proxyRepository.getById(activeId) ?: active
      val decision = RotationPolicyEvaluator.evaluateFailureTrigger(
        settings = settings,
        failureKind = probe.failureKind,
        consecutiveTimeouts = updated.consecutiveTimeouts,
        lastRotationAtMillis = _state.value.lastRotationAtMillis,
        nowMillis = now
      )
      if (decision is RotationDecision.Rotate) {
        rotateNow(reason = decision.reason, ignoreCooldown = false)
        return
      }
    } else {
      // Flush periodic uptime while healthy without resetting activeSessionStartedMillis
      val flushedAt = lastUptimeFlushedAtMillis ?: _state.value.activeSessionStartedMillis
      if (flushedAt != null && now > flushedAt) {
        proxyRepository.addUptimeMillis(activeId, now - flushedAt)
        lastUptimeFlushedAtMillis = now
      }
    }

    val periodicDecision = RotationPolicyEvaluator.evaluatePeriodicTriggers(
      settings = settings,
      activeSessionStartedMillis = _state.value.activeSessionStartedMillis,
      bytesSinceLastRotation = _state.value.bytesSinceLastRotation,
      lastRotationAtMillis = _state.value.lastRotationAtMillis,
      nowMillis = now
    )
    if (periodicDecision is RotationDecision.Rotate) {
      rotateNow(reason = periodicDecision.reason, ignoreCooldown = false)
    }
  }

  suspend fun flushPendingTelemetry() = switchMutex.withLock {
    flushActiveSessionTelemetryLocked()
  }

  fun shutdown() {
    monitorJob?.cancel()
    monitorJob = null
    scope.cancel()
  }

  private suspend fun establishAndVerifyProfileLocked(
    candidate: ProxyProfileModel,
    verifyTelegram: Boolean
  ): Result<Pair<ProxyProfileModel, TwoStageProbeResult>> {
    // 1. Pre-check or apply transport according to category (strictly separated)
    if (candidate.category == ProxyCategory.TELEGRAM_PROXY) {
      if (routeActivator.isTunnelActive()) {
        runCatching { routeActivator.stopTunnel() }
      }
      val applyRes = routeActivator.activateTelegramProxy(candidate)
      if (applyRes.isFailure) {
        val msg = applyRes.exceptionOrNull()?.message ?: "Failed to apply TDLib proxy"
        val kind = classifyError(msg, isTimeout = msg.contains("timeout", ignoreCase = true))
        recordAttemptFailure(candidate, kind, msg, reachabilityOk = false)
        return Result.failure(applyRes.exceptionOrNull() ?: IllegalStateException(msg))
      }
      applyRes.getOrNull()?.let { tdId ->
        if (tdId != candidate.tdlibProxyId) {
          proxyRepository.updateTdlibProxyId(candidate.id, tdId)
        }
      }
    } else {
      // Embedded Tunnel: disable direct TDLib proxy so traffic enters VpnService cleanly
      _state.update { it.copy(verificationStatus = TunnelVerificationStatus.STARTING_TUNNEL) }
      runCatching { routeActivator.disableTelegramProxies() }
      val startRes = routeActivator.startTunnel(candidate)
      if (startRes.isFailure) {
        val msg = startRes.exceptionOrNull()?.message ?: "Failed to start embedded tunnel"
        recordAttemptFailure(candidate, ProxyFailureKind.TUNNEL_ERROR, msg, reachabilityOk = false)
        return Result.failure(startRes.exceptionOrNull() ?: IllegalStateException(msg))
      }
      _state.update {
        it.copy(
          verificationStatus = if (verifyTelegram) TunnelVerificationStatus.TUNNEL_CONNECTED_VERIFYING else TunnelVerificationStatus.UNVERIFIED
        )
      }
    }

    // 2. Verify actual Telegram connectivity over the established route
    val probe = if (verifyTelegram) {
      routeActivator.verifyTelegramConnectivity(candidate, timeoutMs = 4500)
    } else {
      TwoStageProbeResult(
        reachabilityOk = true,
        dnsResolvedOk = true,
        telegramOk = true,
        verificationStatus = TunnelVerificationStatus.VERIFIED,
        verifiedSessionToken = routeActivator.currentTunnelSessionToken()
      )
    }

    // Genuine end-to-end Telegram connectivity is required whenever verifyTelegram = true, for BOTH
    // Telegram proxies and VPN tunnels — never treat tunnel startup or endpoint reachability alone as verified.
    val verifiedOk = probe.failureKind == ProxyFailureKind.NONE &&
      probe.reachabilityOk &&
      (!verifyTelegram || probe.telegramOk)

    if (!verifiedOk) {
      val failKind = if (probe.failureKind != ProxyFailureKind.NONE) {
        probe.failureKind
      } else if (probe.reachabilityOk) {
        ProxyFailureKind.TELEGRAM_UNREACHABLE
      } else if (candidate.category == ProxyCategory.TUNNEL) {
        ProxyFailureKind.TUNNEL_ERROR
      } else {
        ProxyFailureKind.PROXY_UNREACHABLE
      }
      val reason = probe.reason ?: "${candidate.label}: ${failKind.label}"
      recordAttemptFailure(candidate, failKind, reason, reachabilityOk = probe.reachabilityOk)
      if (candidate.category == ProxyCategory.TUNNEL) {
        // Unverified tunnels MUST be stopped cleanly before reporting failure or trying another candidate.
        runCatching { routeActivator.stopTunnel() }
      }
      return Result.failure(IllegalStateException(reason))
    }

    val now = nowMillisProvider()
    val status = if (probe.telegramOk) ProxyHealthStatus.TELEGRAM_VERIFIED else ProxyHealthStatus.CONFIG_VALID
    proxyRepository.recordHealthTelemetry(
      id = candidate.id,
      status = status,
      latencyMs = probe.latencyMs,
      isSuccess = true,
      isTimeout = false,
      failureKind = ProxyFailureKind.NONE,
      error = null,
      countAsConnectionAttempt = true,
      connectedAtMillis = now
    )
    val refreshed = proxyRepository.getById(candidate.id) ?: candidate
    return Result.success(refreshed to probe)
  }

  private fun probeStatusFromError(error: Throwable?): TunnelVerificationStatus {
    val msg = error?.message.orEmpty()
    return when {
      msg.contains("timed out", ignoreCase = true) || msg.contains("timeout", ignoreCase = true) ->
        TunnelVerificationStatus.TIMED_OUT
      msg.contains("telegram", ignoreCase = true) || msg.contains("unreachable", ignoreCase = true) ->
        TunnelVerificationStatus.TELEGRAM_UNREACHABLE
      else -> TunnelVerificationStatus.FAILED
    }
  }

  private suspend fun recordAttemptFailure(
    candidate: ProxyProfileModel,
    kind: ProxyFailureKind,
    reason: String,
    reachabilityOk: Boolean
  ) {
    val isTimeout = kind == ProxyFailureKind.TIMEOUT
    val status = if (reachabilityOk) ProxyHealthStatus.REACHABLE else ProxyHealthStatus.UNREACHABLE
    proxyRepository.recordHealthTelemetry(
      id = candidate.id,
      status = status,
      latencyMs = null,
      isSuccess = false,
      isTimeout = isTimeout,
      failureKind = kind,
      error = reason.take(160),
      countAsConnectionAttempt = true
    )
    proxyRepository.recordHealthEvent(
      ProxyHealthEventModel(
        proxyId = candidate.id,
        proxyLabel = candidate.label,
        eventType = ProxyHealthEventType.CONNECTION_FAILED,
        failureKind = kind,
        reachabilityOk = reachabilityOk,
        telegramOk = false,
        detail = reason.take(160),
        timestampMillis = nowMillisProvider()
      )
    )
  }

  private suspend fun flushActiveSessionTelemetryLocked() {
    val activeId = _state.value.activeProxyId ?: return
    val pendingBytes = pendingBytesBuffer.getAndSet(0L)
    if (pendingBytes > 0L) {
      proxyRepository.addTransferredBytes(activeId, pendingBytes)
    }
    val flushedAt = lastUptimeFlushedAtMillis ?: _state.value.activeSessionStartedMillis
    val now = nowMillisProvider()
    if (flushedAt != null && now > flushedAt) {
      proxyRepository.addUptimeMillis(activeId, now - flushedAt)
      lastUptimeFlushedAtMillis = now
    }
  }

  private suspend fun currentSettings(): AppSettings =
    runCatching { settingsRepository.settings.first() }.getOrDefault(AppSettings())

  companion object {
    fun classifyError(message: String, isTimeout: Boolean): ProxyFailureKind {
      val upper = message.uppercase(Locale.US)
      return when {
        isTimeout || upper.contains("TIMEOUT") || upper.contains("TIMED OUT") -> ProxyFailureKind.TIMEOUT
        upper.contains("DNS") || upper.contains("UNKNOWNHOST") || upper.contains("UNABLE TO RESOLVE") -> ProxyFailureKind.DNS_FAILURE
        upper.contains("TUNNEL") || upper.contains("LIBBOX") || upper.contains("VPN") -> ProxyFailureKind.TUNNEL_ERROR
        upper.contains("TELEGRAM") || upper.contains("DC") || upper.contains("PING") -> ProxyFailureKind.TELEGRAM_UNREACHABLE
        upper.contains("REFUSED") || upper.contains("UNREACHABLE") || upper.contains("RESET") || upper.contains("SOCKET") -> ProxyFailureKind.PROXY_UNREACHABLE
        else -> ProxyFailureKind.UNKNOWN
      }
    }
  }
}
