package com.example.engine

import com.example.domain.contracts.SecretCipher
import com.example.domain.engine.ProxyEngine
import com.example.domain.engine.TunnelEngine
import com.example.domain.model.AppSettings
import com.example.domain.model.EngineReadiness
import com.example.domain.model.ProbeResult
import com.example.domain.model.ProxyCategory
import com.example.domain.model.ProxyFailureKind
import com.example.domain.model.ProxyProfileModel
import com.example.domain.model.ProxyProtocol
import com.example.domain.model.TunnelNetworkConfig
import com.example.domain.model.TunnelState
import com.example.domain.model.TwoStageProbeResult
import com.example.domain.repository.SettingsRepositoryContract
import com.example.engine.proxy.SingBoxTunnelEngine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.net.SocketTimeoutException
import java.net.UnknownHostException

/**
 * Real DNS + TCP socket reachability and RTT latency probe for proxy endpoints.
 * Categorizes DNS_FAILURE vs TIMEOUT vs PROXY_UNREACHABLE on Dispatchers.IO.
 */
class TcpProxyProbe : ProxyEngine {
  override suspend fun testProxy(proxy: ProxyProfileModel, timeoutMs: Int): ProbeResult {
    if (proxy.category == ProxyCategory.TUNNEL) {
      return ProbeResult.PendingEngine(
        "Embedded tunnel (${proxy.protocol.label}) requires sing-box integration."
      )
    }
    val detailed = probeDetailed(proxy, timeoutMs)
    return if (detailed.reachabilityOk) {
      ProbeResult.Reachable(detailed.latencyMs ?: 1L, detailed.note)
    } else {
      ProbeResult.Unreachable(detailed.reason ?: detailed.failureKind.label)
    }
  }

  override suspend fun probeDetailed(proxy: ProxyProfileModel, timeoutMs: Int): TwoStageProbeResult =
    withContext(Dispatchers.IO) {
      val host = proxy.host.trim()
      if (host.isBlank()) {
        return@withContext TwoStageProbeResult(
          reachabilityOk = false,
          dnsResolvedOk = false,
          telegramOk = false,
          failureKind = ProxyFailureKind.DNS_FAILURE,
          reason = "Empty proxy host"
        )
      }

      val resolvedAddress = try {
        InetAddress.getAllByName(host).firstOrNull()
      } catch (e: UnknownHostException) {
        return@withContext TwoStageProbeResult(
          reachabilityOk = false,
          dnsResolvedOk = false,
          telegramOk = false,
          failureKind = ProxyFailureKind.DNS_FAILURE,
          reason = "DNS resolution failed for $host"
        )
      } catch (e: Exception) {
        return@withContext TwoStageProbeResult(
          reachabilityOk = false,
          dnsResolvedOk = false,
          telegramOk = false,
          failureKind = ProxyFailureKind.DNS_FAILURE,
          reason = "DNS error: ${e.message?.take(80) ?: e.javaClass.simpleName}"
        )
      }

      if (resolvedAddress == null) {
        return@withContext TwoStageProbeResult(
          reachabilityOk = false,
          dnsResolvedOk = false,
          telegramOk = false,
          failureKind = ProxyFailureKind.DNS_FAILURE,
          reason = "No DNS records for $host"
        )
      }

      val startNanos = System.nanoTime()
      try {
        Socket().use { socket ->
          socket.soTimeout = timeoutMs
          socket.connect(InetSocketAddress(resolvedAddress, proxy.port), timeoutMs)
        }
        val elapsedMs = ((System.nanoTime() - startNanos) / 1_000_000L).coerceAtLeast(1L)
        TwoStageProbeResult(
          reachabilityOk = true,
          dnsResolvedOk = true,
          telegramOk = false,
          latencyMs = elapsedMs,
          failureKind = ProxyFailureKind.NONE,
          note = "TCP reachable (${elapsedMs} ms)"
        )
      } catch (_: SocketTimeoutException) {
        TwoStageProbeResult(
          reachabilityOk = false,
          dnsResolvedOk = true,
          telegramOk = false,
          failureKind = ProxyFailureKind.TIMEOUT,
          reason = "TCP handshake timed out after ${timeoutMs} ms"
        )
      } catch (e: Exception) {
        val raw = e.message?.takeIf { it.isNotBlank() } ?: e.javaClass.simpleName
        val isTimeout = raw.contains("timeout", ignoreCase = true) || raw.contains("timed out", ignoreCase = true)
        TwoStageProbeResult(
          reachabilityOk = false,
          dnsResolvedOk = true,
          telegramOk = false,
          failureKind = if (isTimeout) ProxyFailureKind.TIMEOUT else ProxyFailureKind.PROXY_UNREACHABLE,
          reason = raw
        )
      }
    }
}

/**
 * Two-stage health probe engine explicitly distinguishing:
 *   Stage 1: Proxy reachability (DNS resolution + TCP socket / sing-box tunnel config & reachability)
 *   Stage 2: Actual Telegram connectivity (TDLib PingProxy / TestProxy DC2)
 */
class CompositeProxyEngine(
  private val tdlibManager: TdlibEngineManager,
  private val secretCipher: SecretCipher,
  private val tunnelEngine: SingBoxTunnelEngine,
  private val settingsRepository: SettingsRepositoryContract
) : ProxyEngine {
  private val tcpProbe = TcpProxyProbe()

  override suspend fun testProxy(proxy: ProxyProfileModel, timeoutMs: Int): ProbeResult {
    val detailed = probeDetailed(proxy, timeoutMs)
    return when {
      proxy.category == ProxyCategory.TUNNEL -> {
        if (!detailed.dnsResolvedOk || (!detailed.reachabilityOk && detailed.failureKind != ProxyFailureKind.NONE)) {
          ProbeResult.Unreachable(detailed.reason ?: detailed.failureKind.label)
        } else if (detailed.telegramOk) {
          ProbeResult.TelegramVerified(detailed.latencyMs ?: 1L)
        } else {
          ProbeResult.ConfigValid(detailed.latencyMs, detailed.note ?: "Config valid")
        }
      }
      detailed.telegramOk -> ProbeResult.TelegramVerified(detailed.latencyMs ?: 1L)
      detailed.reachabilityOk -> ProbeResult.Reachable(
        latencyMs = detailed.latencyMs ?: 1L,
        note = detailed.note ?: detailed.reason ?: "Proxy reachable; Telegram path unverified"
      )
      else -> ProbeResult.Unreachable(detailed.reason ?: detailed.failureKind.label)
    }
  }

  override suspend fun probeDetailed(proxy: ProxyProfileModel, timeoutMs: Int): TwoStageProbeResult {
    if (proxy.category == ProxyCategory.TUNNEL) {
      val settings = runCatching { settingsRepository.settings.first() }.getOrDefault(AppSettings())
      val netConfig = TunnelNetworkConfig(
        ipv6Enabled = settings.tunnelIpv6Enabled,
        primaryDns = settings.tunnelPrimaryDns,
        fallbackDns = settings.tunnelFallbackDns,
        mtu = settings.tunnelMtu,
        routeAllApps = false
      )
      val cfgResult = tunnelEngine.validateTunnelConfig(proxy, netConfig)
      if (cfgResult.isFailure) {
        return TwoStageProbeResult(
          reachabilityOk = false,
          dnsResolvedOk = false,
          telegramOk = false,
          failureKind = ProxyFailureKind.TUNNEL_ERROR,
          reason = cfgResult.exceptionOrNull()?.message ?: "Invalid tunnel configuration"
        )
      }

      val isUdpQuic = proxy.protocol in setOf(
        ProxyProtocol.WIREGUARD,
        ProxyProtocol.HYSTERIA2,
        ProxyProtocol.TUIC
      )
      val stage1 = tcpProbe.probeDetailed(proxy, timeoutMs)
      if (stage1.failureKind == ProxyFailureKind.DNS_FAILURE) {
        return stage1
      }
      if (!stage1.reachabilityOk && !isUdpQuic) {
        return stage1
      }
      return TwoStageProbeResult(
        reachabilityOk = true,
        dnsResolvedOk = true,
        telegramOk = false,
        latencyMs = stage1.latencyMs,
        failureKind = ProxyFailureKind.NONE,
        note = if (isUdpQuic && !stage1.reachabilityOk) {
          "DNS & config valid (UDP/QUIC endpoint)"
        } else {
          "Config valid · TCP ${stage1.latencyMs} ms"
        }
      )
    }

    // Stage 1: Check DNS + Proxy TCP reachability BEFORE checking Telegram handshake.
    val stage1 = tcpProbe.probeDetailed(proxy, timeoutMs)
    if (!stage1.reachabilityOk) {
      return stage1
    }

    // Stage 2: Check actual Telegram connectivity when a TDLib transport is initialized.
    val decodedCfg = tunnelEngine.decodeProfileConfig(proxy).getOrNull()
    val secretOrPass = decodedCfg?.let {
      if (proxy.protocol == ProxyProtocol.MTPROTO) it.secret else it.password
    } ?: proxy.secretEncrypted?.let { secretCipher.decrypt(it).getOrNull() }.orEmpty()

    if (!tdlibManager.hasAnyTransport()) {
      return stage1.copy(
        telegramOk = false,
        note = "Proxy reachable (${stage1.latencyMs} ms); connect an account to verify Telegram"
      )
    }

    val tgRes = tdlibManager.testTelegramProxy(
      protocol = proxy.protocol,
      host = proxy.host,
      port = proxy.port,
      username = proxy.username,
      secretOrPassword = secretOrPass,
      timeoutMs = timeoutMs
    )
    return tgRes.fold(
      onSuccess = { rttMs ->
        TwoStageProbeResult(
          reachabilityOk = true,
          dnsResolvedOk = true,
          telegramOk = true,
          latencyMs = rttMs,
          failureKind = ProxyFailureKind.NONE,
          note = "Telegram verified (${rttMs} ms)"
        )
      },
      onFailure = { err ->
        val raw = err.message?.take(120) ?: "Telegram connectivity failed"
        val isTimeout = raw.contains("timeout", ignoreCase = true) || raw.contains("timed out", ignoreCase = true)
        TwoStageProbeResult(
          reachabilityOk = true,
          dnsResolvedOk = true,
          telegramOk = false,
          latencyMs = stage1.latencyMs,
          failureKind = if (isTimeout) ProxyFailureKind.TIMEOUT else ProxyFailureKind.TELEGRAM_UNREACHABLE,
          reason = "Proxy reachable, Telegram failed: $raw",
          note = "Proxy reachable (${stage1.latencyMs} ms), Telegram unreachable"
        )
      }
    )
  }
}

/**
 * Legacy stub retained strictly for fallback tests.
 */
class Phase1TunnelEngine : TunnelEngine {
  private val _readiness = MutableStateFlow(
    EngineReadiness(
      name = "Embedded Tunnel Engine",
      phaseLabel = "Stub",
      isOperational = false,
      summary = "Inactive fallback tunnel stub; replaced by SingBoxTunnelEngine.",
      licenseNote = "GNU GPLv3"
    )
  )
  override val readiness: StateFlow<EngineReadiness> = _readiness.asStateFlow()
  override val tunnelState: StateFlow<TunnelState> = MutableStateFlow(TunnelState.Stopped).asStateFlow()

  override suspend fun startTunnel(profile: ProxyProfileModel): Result<Unit> = Result.failure(
    IllegalStateException("Use SingBoxTunnelEngine.")
  )

  override suspend fun stopTunnel(): Result<Unit> = Result.success(Unit)
}
