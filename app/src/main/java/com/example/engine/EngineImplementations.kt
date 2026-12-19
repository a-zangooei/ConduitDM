package com.example.engine

import com.example.domain.engine.DownloadEngine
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
        "Embedded tunnel (${proxy.protocol.label}) requires sing-box integration (Phase 3)."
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

/**
 * Download orchestrator remains queue-only in Phase 2 (full download engine is a later phase).
 */
class Phase1DownloadEngine : DownloadEngine {
  private val _readiness = MutableStateFlow(
    EngineReadiness(
      name = "Download Orchestrator",
      phaseLabel = "Queue Ready",
      isOperational = false,
      summary = "Persistent queue, priority, retry metadata, and chunk schema are ready. Full parallel download pipeline is deferred to the Download Engine phase.",
      licenseNote = "Internal Conduit DM module"
    )
  )
  override val readiness: StateFlow<EngineReadiness> = _readiness.asStateFlow()

  override suspend fun enqueueTask(taskId: Long): Result<Unit> = Result.success(Unit)
  override suspend fun pauseTask(taskId: Long): Result<Unit> = Result.success(Unit)
  override suspend fun resumeTask(taskId: Long): Result<Unit> = Result.success(Unit)
  override suspend fun cancelTask(taskId: Long): Result<Unit> = Result.success(Unit)
}

/**
 * Honest tunnel status: transparently documents sing-box GPLv3 & binary size gate.
 */
class Phase1TunnelEngine : TunnelEngine {
  private val _readiness = MutableStateFlow(
    EngineReadiness(
      name = "Embedded Tunnel Engine",
      phaseLabel = "Phase 3 Pending",
      isOperational = false,
      summary = "VLESS, VMess, Shadowsocks, Trojan, Hysteria2, TUIC, and WireGuard profiles can be stored. Requires sing-box libbox.aar (~20–40+ MB) & Android VpnService.",
      licenseNote = "GNU GPLv3 copyleft (requires source disclosure)"
    )
  )
  override val readiness: StateFlow<EngineReadiness> = _readiness.asStateFlow()

  override suspend fun startTunnel(profile: ProxyProfileModel): Result<Unit> = Result.failure(
    IllegalStateException("Embedded tunnel engine (sing-box) is deferred pending GPLv3 license review.")
  )

  override suspend fun stopTunnel(): Result<Unit> = Result.success(Unit)
}
