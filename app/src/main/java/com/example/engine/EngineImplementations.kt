package com.example.engine

import com.example.domain.engine.ProxyEngine
import com.example.domain.engine.TunnelEngine
import com.example.domain.model.EngineReadiness
import com.example.domain.model.ProbeResult
import com.example.domain.model.ProxyCategory
import com.example.domain.model.ProxyProfileModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import java.net.InetSocketAddress
import java.net.Socket

/**
 * Real TCP socket reachability and RTT latency probe for Telegram-compatible
 * proxy endpoints (MTProto, SOCKS5, HTTP, HTTPS). Runs strictly on Dispatchers.IO.
 */
class TcpProxyProbe : ProxyEngine {
  override suspend fun testProxy(proxy: ProxyProfileModel, timeoutMs: Int): ProbeResult {
    if (proxy.category == ProxyCategory.TUNNEL) {
      return ProbeResult.PendingEngine(
        "Embedded tunnel (${proxy.protocol.label}) requires sing-box integration."
      )
    }

    return withContext(Dispatchers.IO) {
      val startNanos = System.nanoTime()
      try {
        Socket().use { socket ->
          socket.soTimeout = timeoutMs
          socket.connect(InetSocketAddress(proxy.host, proxy.port), timeoutMs)
        }
        val elapsedMs = ((System.nanoTime() - startNanos) / 1_000_000L).coerceAtLeast(1L)
        ProbeResult.Reachable(elapsedMs)
      } catch (e: Exception) {
        val reason = e.message?.takeIf { it.isNotBlank() } ?: e.javaClass.simpleName
        ProbeResult.Unreachable(reason)
      }
    }
  }
}

class CompositeProxyEngine(
  private val tdlibManager: TdlibEngineManager,
  private val secretCipher: com.example.domain.contracts.SecretCipher,
  private val tunnelEngine: com.example.engine.proxy.SingBoxTunnelEngine,
  private val settingsRepository: com.example.domain.repository.SettingsRepositoryContract
) : ProxyEngine {
  private val tcpFallback = TcpProxyProbe()

  override suspend fun testProxy(proxy: ProxyProfileModel, timeoutMs: Int): ProbeResult {
    if (proxy.category == ProxyCategory.TUNNEL) {
      val settings = runCatching {
        settingsRepository.settings.first()
      }.getOrDefault(com.example.domain.model.AppSettings())
      val netConfig = com.example.domain.model.TunnelNetworkConfig(
        ipv6Enabled = settings.tunnelIpv6Enabled,
        primaryDns = settings.tunnelPrimaryDns,
        fallbackDns = settings.tunnelFallbackDns,
        mtu = settings.tunnelMtu,
        routeAllApps = false
      )
      val cfgResult = tunnelEngine.validateTunnelConfig(proxy, netConfig)
      if (cfgResult.isFailure) {
        return ProbeResult.Unreachable(cfgResult.exceptionOrNull()?.message ?: "Invalid tunnel configuration")
      }
      return when (val tcp = tcpFallback.testProxy(proxy, timeoutMs)) {
        is ProbeResult.Reachable -> ProbeResult.ConfigValid(tcp.latencyMs, "Config valid · TCP ${tcp.latencyMs} ms")
        is ProbeResult.Unreachable -> {
          // UDP-based protocols (WireGuard, Hysteria2, TUIC) won't respond to TCP SYN.
          if (proxy.protocol in setOf(
              com.example.domain.model.ProxyProtocol.WIREGUARD,
              com.example.domain.model.ProxyProtocol.HYSTERIA2,
              com.example.domain.model.ProxyProtocol.TUIC
            )
          ) {
            ProbeResult.ConfigValid(null, "Config valid (UDP/QUIC)")
          } else {
            ProbeResult.Unreachable("Config valid, TCP failed: ${tcp.reason}")
          }
        }
        else -> ProbeResult.ConfigValid(null, "Config valid")
      }
    }

    val decodedCfg = tunnelEngine.decodeProfileConfig(proxy).getOrNull()
    val secretOrPass = decodedCfg?.let {
      if (proxy.protocol == com.example.domain.model.ProxyProtocol.MTPROTO) it.secret else it.password
    } ?: proxy.secretEncrypted?.let { secretCipher.decrypt(it).getOrNull() }.orEmpty()

    if (tdlibManager.hasAnyTransport()) {
      val tgRes = tdlibManager.testTelegramProxy(
        protocol = proxy.protocol,
        host = proxy.host,
        port = proxy.port,
        username = proxy.username,
        secretOrPassword = secretOrPass,
        timeoutMs = timeoutMs
      )
      return tgRes.fold(
        onSuccess = { rttMs -> ProbeResult.TelegramVerified(rttMs) },
        onFailure = { err ->
          ProbeResult.Unreachable(err.message?.take(120) ?: "Telegram proxy test failed")
        }
      )
    }

    return when (val tcp = tcpFallback.testProxy(proxy, timeoutMs)) {
      is ProbeResult.Reachable -> ProbeResult.Reachable(
        latencyMs = tcp.latencyMs,
        note = "TCP reachable (connect an account for full Telegram test)"
      )
      else -> tcp
    }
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
      summary = "Replaced by SingBoxTunnelEngine in Phase 5.",
      licenseNote = "GNU GPLv3"
    )
  )
  override val readiness: StateFlow<EngineReadiness> = _readiness.asStateFlow()
  override val tunnelState: StateFlow<com.example.domain.model.TunnelState> =
    MutableStateFlow(com.example.domain.model.TunnelState.Stopped).asStateFlow()

  override suspend fun startTunnel(profile: ProxyProfileModel): Result<Unit> = Result.failure(
    IllegalStateException("Use SingBoxTunnelEngine.")
  )

  override suspend fun stopTunnel(): Result<Unit> = Result.success(Unit)
}
