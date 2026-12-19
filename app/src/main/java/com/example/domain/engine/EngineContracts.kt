package com.example.domain.engine

import com.example.domain.model.EngineReadiness
import com.example.domain.model.ProbeResult
import com.example.domain.model.ProxyProfileModel
import kotlinx.coroutines.flow.StateFlow

/**
 * Contract for the Telegram connectivity engine.
 * Phase 1 defines the stable boundary. Phase 2 evaluates and binds
 * io.github.tdlib-android:core (requires minSdk 26) or a fallback MTProto core.
 */
interface TelegramEngine {
  val readiness: StateFlow<EngineReadiness>

  suspend fun startSession(accountId: Long, apiId: Int, apiHash: String, sessionDir: String): Result<Unit>
  suspend fun submitPhoneNumber(accountId: Long, phoneNumber: String): Result<Unit>
  suspend fun submitAuthCode(accountId: Long, code: String): Result<Unit>
  suspend fun submitTwoFactorPassword(accountId: Long, password: String): Result<Unit>
  suspend fun requestQrAuthentication(accountId: Long): Result<String>
  suspend fun logout(accountId: Long): Result<Unit>
  suspend fun shutdown()
}

/**
 * Contract for orchestrated file download execution.
 * Never fabricates transfer progress: Phase 1 manages persistent queue state only.
 */
interface DownloadEngine {
  val readiness: StateFlow<EngineReadiness>
  suspend fun enqueueTask(taskId: Long): Result<Unit>
  suspend fun pauseTask(taskId: Long): Result<Unit>
  suspend fun resumeTask(taskId: Long): Result<Unit>
  suspend fun cancelTask(taskId: Long): Result<Unit>
}

/**
 * Contract for Telegram-compatible proxy probing & failover checks.
 */
interface ProxyEngine {
  suspend fun testProxy(proxy: ProxyProfileModel, timeoutMs: Int = 4500): ProbeResult
}

/**
 * Contract for embedded network tunnel protocols (VLESS, VMess, Shadowsocks, Trojan,
 * Hysteria2, TUIC, WireGuard). Phase 3 targets sing-box libbox.aar pending GPLv3 review.
 */
interface TunnelEngine {
  val readiness: StateFlow<EngineReadiness>
  suspend fun startTunnel(profile: ProxyProfileModel): Result<Unit>
  suspend fun stopTunnel(): Result<Unit>
}
