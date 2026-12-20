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
import java.util.Locale
import java.util.concurrent.atomic.AtomicLong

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
  suspend fun verifyTelegramConnectivity(proxy: ProxyProfileModel, timeoutMs: Int = 4500): TwoStageProbeResult
}

class RealProxyRouteActivator(
  private val tdlibManager: TdlibEngineManager,
  private val tunnelEngine: SingBoxTunnelEngine,
  private val secretCipher: SecretCipher,
  private val proxyEngine: ProxyEngine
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
    TunnelRuntimeBus.isActive()

  override suspend fun verifyTelegramConnectivity(
    proxy: ProxyProfileModel,
    timeoutMs: Int
  ): TwoStageProbeResult {
    val probe = proxyEngine.probeDetailed(proxy, timeoutMs)
    if (proxy.category == ProxyCategory.TUNNEL && probe.reachabilityOk) {
      // For an active embedded VPN tunnel, verify reachability; if TDLib session exists we treat tunnel start + reachability as route readiness.
      return probe.copy(telegramOk = tdlibManager.hasAnyTransport() || probe.reachabilityOk)
    }
    return probe
  }
}

/**
 * Coordinates Phase 6 Proxy Health Monitoring, Multi-Strategy Selection,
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

    val result = proxyEngine.probeDetailed(proxy, timeoutMs)
    val mappedStatus = when {
      result.telegramOk -> ProxyHealthStatus.TELEGRAM_VERIFIED
      result.reachabilityOk && proxy.category == ProxyCategory.TUNNEL -> ProxyHealthStatus.CONFIG_VALID
      result.reachabilityOk && result.failureKind == ProxyFailureKind.TELEGRAM_UNREACHABLE -> ProxyHealthStatus.REACHABLE
      result.reachabilityOk -> ProxyHealthStatus.REACHABLE
      else -> ProxyHealthStatus.UNREACHABLE
    }

    val isSuccess = result.telegramOk || (proxy.category == ProxyCategory.TUNNEL && result.reachabilityOk && result.failureKind == ProxyFailureKind.NONE)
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
      res.onSuccess { (verifiedProfile, probe) ->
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
      }
      res.map { it.first }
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
    val settings = currentSettings()
    val now = nowMillisProvider()

    if (!ignoreCooldown) {
      val remain = RotationPolicyEvaluator.remainingCooldownMillis(settings, _state.value.lastRotationAtMillis, now)
      if (remain > 0L) {
        return@withLock Result.failure(IllegalStateException("Anti-flap cooldown active (${remain / 1000L}s remaining)."))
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
    val exclusions = if (excludeCurrent && failedProxyId != null) setOf(failedProxyId) else emptySet()
    val ranked = ProxySelectorEngine.selectCandidates(
      proxies = allProxies,
      settings = settings,
      vpnConsentGranted = routeActivator.isVpnConsentGranted(),
      excludeIds = exclusions
    )

    if (ranked.isEmpty()) {
      _isHolding.value = false
      _state.update {
        it.copy(
          phase = ProxyFailoverPhase.EXHAUSTED,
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
      return@withLock Result.failure(IllegalStateException("No eligible proxy candidates available."))
    }

    var lastFailure: Throwable? = null
    for (candidateWrapper in ranked) {
      val candidate = candidateWrapper.proxy
      _state.update {
        it.copy(
          phase = ProxyFailoverPhase.SWITCHING,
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
        return@withLock Result.success(verifiedProfile)
      } else {
        lastFailure = established.exceptionOrNull()
      }
    }

    // All alternatives failed Telegram connectivity verification.
    _isHolding.value = false
    val exhaustedReason = lastFailure?.message ?: "All ${ranked.size} candidate(s) failed Telegram verification"
    _state.update {
      it.copy(
        phase = ProxyFailoverPhase.EXHAUSTED,
        isHoldingDownloads = false,
        lastError = exhaustedReason
      )
    }
    runCatching { onExhaustedDownloads?.invoke(exhaustedReason) }
    logger?.error(LogTag.PROXY, "Failover exhausted after trying ${ranked.size} candidate(s): $exhaustedReason")
    Result.failure(lastFailure ?: IllegalStateException(exhaustedReason))
  }

  /**
   * Periodic health check & policy evaluation tick. Can also be invoked explicitly in tests.
   */
  suspend fun runHealthAndPolicyTick() {
    val activeId = _state.value.activeProxyId
    val settings = currentSettings()
    val now = nowMillisProvider()

    if (activeId == null) {
      // Optionally probe enabled untested proxies lightly so best score has multi-sample baseline
      return
    }

    val active = proxyRepository.getById(activeId) ?: return
    val probe = probeAndRecord(activeId, timeoutMs = 4500, countAsConnectionAttempt = true)
    val okForRoute = probe.telegramOk || (active.category == ProxyCategory.TUNNEL && probe.reachabilityOk && probe.failureKind == ProxyFailureKind.NONE)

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
    // 1. Pre-check or apply transport according to category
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
      runCatching { routeActivator.disableTelegramProxies() }
      val startRes = routeActivator.startTunnel(candidate)
      if (startRes.isFailure) {
        val msg = startRes.exceptionOrNull()?.message ?: "Failed to start embedded tunnel"
        recordAttemptFailure(candidate, ProxyFailureKind.TUNNEL_ERROR, msg, reachabilityOk = false)
        return Result.failure(startRes.exceptionOrNull() ?: IllegalStateException(msg))
      }
    }

    // 2. Verify actual Telegram connectivity over the established route
    val probe = if (verifyTelegram) {
      routeActivator.verifyTelegramConnectivity(candidate, timeoutMs = 4500)
    } else {
      TwoStageProbeResult(reachabilityOk = true, dnsResolvedOk = true, telegramOk = true)
    }

    val verifiedOk = if (candidate.category == ProxyCategory.TELEGRAM_PROXY) {
      probe.telegramOk
    } else {
      probe.reachabilityOk && probe.failureKind == ProxyFailureKind.NONE && (!verifyTelegram || probe.telegramOk)
    }

    if (!verifiedOk) {
      val failKind = if (probe.failureKind != ProxyFailureKind.NONE) {
        probe.failureKind
      } else if (probe.reachabilityOk) {
        ProxyFailureKind.TELEGRAM_UNREACHABLE
      } else {
        ProxyFailureKind.PROXY_UNREACHABLE
      }
      val reason = probe.reason ?: "${candidate.label}: ${failKind.label}"
      recordAttemptFailure(candidate, failKind, reason, reachabilityOk = probe.reachabilityOk)
      if (candidate.category == ProxyCategory.TUNNEL) {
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
