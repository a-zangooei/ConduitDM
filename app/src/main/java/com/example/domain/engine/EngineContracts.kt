package com.example.domain.engine

import com.example.domain.model.EngineReadiness
import com.example.domain.model.ProbeResult
import com.example.domain.model.ProxyProfileModel
import com.example.domain.model.TelegramAccountSessionSnapshot
import kotlinx.coroutines.flow.StateFlow

/**
 * Contract for multi-account Telegram connectivity engine (backed by TDLib in Phase 2).
 */
interface TelegramEngine {
  val readiness: StateFlow<EngineReadiness>
  val sessions: StateFlow<Map<Long, TelegramAccountSessionSnapshot>>

  suspend fun startSession(
    accountId: Long,
    apiId: Int,
    apiHash: String,
    sessionDir: String,
    useTestDc: Boolean = false
  ): Result<Unit>

  suspend fun submitPhoneNumber(accountId: Long, phoneNumber: String): Result<Unit>
  suspend fun submitAuthCode(accountId: Long, code: String): Result<Unit>
  suspend fun resendAuthCode(accountId: Long): Result<Unit>
  suspend fun submitTwoFactorPassword(accountId: Long, password: String): Result<Unit>
  suspend fun requestQrAuthentication(accountId: Long): Result<Unit>
  suspend fun cancelQrAuthentication(accountId: Long): Result<Unit>
  suspend fun reconnect(accountId: Long): Result<Unit>
  suspend fun logout(accountId: Long): Result<Unit>
  suspend fun restoreAuthorizedSessions()
  suspend fun shutdown()
}

/**
 * Contract for orchestrated, persistent, chunk-based Telegram file downloads.
 */
interface DownloadEngine {
  val readiness: StateFlow<EngineReadiness>
  val liveMetrics: StateFlow<Map<Long, com.example.domain.model.TransferMetrics>>
  val hasActiveDownloads: StateFlow<Boolean>
  val isQueuePaused: StateFlow<Boolean>

  suspend fun enqueueResolvedFile(
    file: com.example.domain.model.ResolvedTelegramFile,
    priority: com.example.domain.model.DownloadPriority,
    chunkLimit: Int,
    speedLimitKbps: Int
  ): Result<Long>

  suspend fun enqueueTask(taskId: Long): Result<Unit>
  suspend fun pauseTask(taskId: Long): Result<Unit>
  suspend fun resumeTask(taskId: Long): Result<Unit>
  suspend fun cancelTask(taskId: Long): Result<Unit>
  suspend fun startQueue()
  suspend fun pauseQueue()
  suspend fun resumeQueue()
  suspend fun pauseAll()
  suspend fun resumeAll()
  suspend fun retryAllFailed()
  suspend fun moveTask(taskId: Long, direction: com.example.domain.model.QueueReorderDirection)
  suspend fun updateTaskSpeedLimit(taskId: Long, speedLimitKbps: Int)
  suspend fun updateTaskChunkLimit(taskId: Long, chunkLimit: Int)
  suspend fun applySettingsNow()
  suspend fun reconcileAfterRestart()
  suspend fun shutdown()
}

/**
 * Contract for Telegram-compatible proxy probing & failover checks.
 */
interface ProxyEngine {
  suspend fun testProxy(proxy: ProxyProfileModel, timeoutMs: Int = 4500): ProbeResult
}

/**
 * Contract for embedded network tunnel protocols (Phase 3: sing-box libbox.aar).
 */
interface TunnelEngine {
  val readiness: StateFlow<EngineReadiness>
  val tunnelState: StateFlow<com.example.domain.model.TunnelState>
  suspend fun startTunnel(profile: ProxyProfileModel): Result<Unit>
  suspend fun stopTunnel(): Result<Unit>
  suspend fun reconcileAfterRestart() = Unit
}
