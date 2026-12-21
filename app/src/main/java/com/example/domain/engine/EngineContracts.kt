package com.example.domain.engine

import com.example.domain.model.EngineReadiness
import com.example.domain.model.ProbeResult
import com.example.domain.model.ProxyProfileModel
import com.example.domain.model.TelegramAccountSessionSnapshot
import kotlinx.coroutines.flow.StateFlow

/**
 * Contract for the multi-account Telegram connectivity engine (backed by TDLib).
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
  suspend fun submitEmailAddress(accountId: Long, email: String): Result<Unit> =
    Result.failure(UnsupportedOperationException("Email authentication is not implemented."))
  suspend fun submitEmailCode(accountId: Long, code: String): Result<Unit> =
    Result.failure(UnsupportedOperationException("Email code verification is not implemented."))
  suspend fun resendEmailCode(accountId: Long): Result<Unit> =
    Result.failure(UnsupportedOperationException("Resending email code is not implemented."))
  suspend fun resetEmailAddress(accountId: Long): Result<Unit> =
    Result.failure(UnsupportedOperationException("Resetting email address is not implemented."))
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
  suspend fun resumeScheduledQueue() = applySettingsNow()
  suspend fun pauseAll()
  suspend fun resumeAll()
  suspend fun retryAllFailed()
  suspend fun moveTask(taskId: Long, direction: com.example.domain.model.QueueReorderDirection)
  suspend fun updateTaskSpeedLimit(taskId: Long, speedLimitKbps: Int)
  suspend fun updateTaskChunkLimit(taskId: Long, chunkLimit: Int)
  suspend fun applySettingsNow()
  suspend fun reconcileAfterRestart()
  suspend fun holdForProxyFailover(reason: String) = Unit
  suspend fun resumeAfterProxyFailover(reason: String) = Unit
  suspend fun pauseOnFailoverExhausted(reason: String) = Unit
  suspend fun holdByPolicy(reasonPrefix: String, reason: String) = Unit
  suspend fun resumeByPolicy(reasonPrefix: String, reason: String) = Unit
  suspend fun pauseActiveByPolicy(reasonPrefix: String, reason: String) = Unit
  suspend fun onStorageAccessRevoked() = Unit
  suspend fun onStorageAccessGranted() = Unit
  suspend fun shutdown()
}

/**
 * Contract for Telegram-compatible proxy probing & two-stage failover checks.
 */
interface ProxyEngine {
  suspend fun testProxy(proxy: ProxyProfileModel, timeoutMs: Int = 4500): ProbeResult

  suspend fun probeDetailed(proxy: ProxyProfileModel, timeoutMs: Int = 4500): com.example.domain.model.TwoStageProbeResult {
    return when (val r = testProxy(proxy, timeoutMs)) {
      is ProbeResult.TelegramVerified -> com.example.domain.model.TwoStageProbeResult(
        reachabilityOk = true,
        dnsResolvedOk = true,
        telegramOk = true,
        latencyMs = r.latencyMs,
        failureKind = com.example.domain.model.ProxyFailureKind.NONE
      )
      is ProbeResult.Reachable -> com.example.domain.model.TwoStageProbeResult(
        reachabilityOk = true,
        dnsResolvedOk = true,
        telegramOk = false,
        latencyMs = r.latencyMs,
        failureKind = com.example.domain.model.ProxyFailureKind.NONE,
        note = r.note
      )
      is ProbeResult.ConfigValid -> com.example.domain.model.TwoStageProbeResult(
        reachabilityOk = true,
        dnsResolvedOk = true,
        telegramOk = false,
        latencyMs = r.latencyMs,
        failureKind = com.example.domain.model.ProxyFailureKind.NONE,
        note = r.note
      )
      is ProbeResult.Unreachable -> com.example.domain.model.TwoStageProbeResult(
        reachabilityOk = false,
        dnsResolvedOk = false,
        telegramOk = false,
        failureKind = com.example.domain.model.ProxyFailureKind.PROXY_UNREACHABLE,
        reason = r.reason
      )
      is ProbeResult.PendingEngine -> com.example.domain.model.TwoStageProbeResult(
        reachabilityOk = false,
        dnsResolvedOk = true,
        telegramOk = false,
        failureKind = com.example.domain.model.ProxyFailureKind.UNKNOWN,
        reason = r.message
      )
    }
  }
}

/**
 * Coordinates holding new download chunk requests during proxy failover,
 * reporting active connection failures/timeouts and transferred bytes,
 * and releasing/resuming eligible transfers once the replacement route is verified.
 */
interface DownloadFailoverGate {
  val isHolding: StateFlow<Boolean>
  suspend fun awaitReadyIfHolding()
  fun onBytesTransferred(bytesDelta: Long)
  fun onTransferError(errorMessage: String, isTimeout: Boolean)
}

/**
 * Contract for embedded network tunnel protocols (backed by sing-box libbox).
 */
interface TunnelEngine {
  val readiness: StateFlow<EngineReadiness>
  val tunnelState: StateFlow<com.example.domain.model.TunnelState>
  suspend fun startTunnel(profile: ProxyProfileModel): Result<Unit>
  suspend fun stopTunnel(): Result<Unit>
  suspend fun reconcileAfterRestart() = Unit
}
