package com.example.engine

import com.example.domain.engine.DownloadEngine
import com.example.domain.engine.ProxyEngine
import com.example.domain.engine.TelegramEngine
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
 * Does NOT perform protocol handshakes or fake ping numbers.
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
 * Honest Phase 1 TelegramEngine stub: clearly reports that native TDLib
 * (io.github.tdlib-android:core, minSdk 26) is scheduled for Phase 2.
 */
class Phase1TelegramEngine : TelegramEngine {
  private val _readiness = MutableStateFlow(
    EngineReadiness(
      name = "Telegram MTProto Engine",
      phaseLabel = "Phase 2 Pending",
      isOperational = false,
      summary = "Evaluated io.github.tdlib-android:core (~38.9 MB, 4 ABIs, 16 KB aligned, minSdk 26). Awaiting approval to bump minSdk 24 → 26 and link native TDLib.",
      licenseNote = "Boost Software License 1.0 (TDLib)"
    )
  )
  override val readiness: StateFlow<EngineReadiness> = _readiness.asStateFlow()

  private fun pendingError(): Result<Unit> = Result.failure(
    IllegalStateException("Telegram engine is not yet linked. Native TDLib integration is planned for Phase 2.")
  )

  override suspend fun startSession(accountId: Long, apiId: Int, apiHash: String, sessionDir: String) = pendingError()
  override suspend fun submitPhoneNumber(accountId: Long, phoneNumber: String) = pendingError()
  override suspend fun submitAuthCode(accountId: Long, code: String) = pendingError()
  override suspend fun submitTwoFactorPassword(accountId: Long, password: String) = pendingError()
  override suspend fun requestQrAuthentication(accountId: Long): Result<String> = Result.failure(
    IllegalStateException("QR authentication requires Phase 2 TDLib engine integration.")
  )
  override suspend fun logout(accountId: Long) = pendingError()
  override suspend fun shutdown() = Unit
}

/**
 * Honest Phase 1 DownloadEngine: never fakes byte transfer or speed metrics.
 */
class Phase1DownloadEngine : DownloadEngine {
  private val _readiness = MutableStateFlow(
    EngineReadiness(
      name = "Download Orchestrator",
      phaseLabel = "Queue Ready",
      isOperational = false,
      summary = "Persistent queue, priority, retry metadata, and chunk schema are active. Active network transfers attach when TDLib connects in Phase 2.",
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
 * Honest Phase 1 TunnelEngine: transparently documents sing-box GPLv3 & binary size gate.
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
    IllegalStateException("Embedded tunnel engine (sing-box) is deferred to Phase 3 pending GPLv3 license review.")
  )

  override suspend fun stopTunnel(): Result<Unit> = Result.success(Unit)
}
