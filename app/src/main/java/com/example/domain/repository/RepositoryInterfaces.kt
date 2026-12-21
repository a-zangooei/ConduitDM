package com.example.domain.repository

import com.example.domain.model.ApiCredentialProfile
import com.example.domain.model.AppSettings
import com.example.domain.model.DailyStatModel
import com.example.domain.model.DownloadHistoryModel
import com.example.domain.model.DownloadHoldReason
import com.example.domain.model.DownloadPriority
import com.example.domain.model.DownloadStatus
import com.example.domain.model.DownloadTaskModel
import com.example.domain.model.LogEntryModel
import com.example.domain.model.AutomationRuleModel
import com.example.domain.model.ProxyFailureKind
import com.example.domain.model.ProxyHealthEventModel
import com.example.domain.model.ProxyHealthStatus
import com.example.domain.model.ProxyProfileModel
import com.example.domain.model.ScheduleRuleModel
import com.example.domain.model.SchedulerExecutionEventModel
import com.example.domain.model.TelegramAccountModel
import kotlinx.coroutines.flow.Flow

interface AccountRepositoryContract {
  val apiProfiles: Flow<List<ApiCredentialProfile>>
  val accounts: Flow<List<TelegramAccountModel>>
  suspend fun saveApiProfile(profile: ApiCredentialProfile): Long
  suspend fun setActiveApiProfile(id: Long)
  suspend fun deleteApiProfile(id: Long)
  suspend fun getAccountById(id: Long): TelegramAccountModel?
  suspend fun saveAccount(account: TelegramAccountModel): Long
  suspend fun setActiveAccount(id: Long)
  suspend fun updateAccountDbKey(id: Long, encryptedKey: String?)
  suspend fun updateAccountConnectionState(
    id: Long,
    authState: com.example.domain.model.AccountAuthState,
    connectionState: com.example.domain.model.TelegramConnectionState,
    connectedAtMillis: Long? = null
  )
  suspend fun updateAuthorizedProfile(
    id: Long,
    userId: Long,
    displayName: String,
    username: String?,
    maskedPhone: String
  )
  suspend fun clearAuthorizedSession(id: Long)
  suspend fun deleteAccount(id: Long)
}

interface DownloadRepositoryContract {
  val tasks: Flow<List<DownloadTaskModel>>
  suspend fun getById(id: Long): DownloadTaskModel?
  suspend fun getPendingOrActiveTasks(): List<DownloadTaskModel>
  suspend fun getFailedTasks(): List<DownloadTaskModel>
  suspend fun getMaxQueueOrder(): Int
  suspend fun saveTask(task: DownloadTaskModel): Long
  suspend fun updateProgress(
    id: Long,
    downloadedBytes: Long,
    bytesPerSecond: Long,
    averageBytesPerSecond: Long = 0L
  )
  suspend fun markStartedAt(id: Long, startedAtMillis: Long)
  suspend fun updateTelegramFileId(id: Long, fileId: Int)
  suspend fun updateFilePreparation(id: Long, totalBytes: Long, tempRelativePath: String?)
  suspend fun markCompleted(
    id: Long,
    finalBytes: Long,
    finalRelativePath: String,
    sha256: String,
    integrityNote: String
  )
  suspend fun updateStatus(id: Long, status: DownloadStatus, reason: String? = null)
  suspend fun updateStatusAndHolds(
    id: Long,
    status: DownloadStatus,
    reason: String? = null,
    policyHoldReasons: Set<DownloadHoldReason> = emptySet()
  ) = updateStatus(id, status, reason)
  suspend fun updatePriority(id: Long, priority: DownloadPriority)
  suspend fun updateQueueOrder(id: Long, queueOrder: Int)
  suspend fun swapQueueOrder(idA: Long, orderA: Int, idB: Long, orderB: Int)
  suspend fun updateSpeedLimit(id: Long, speedLimitKbps: Int)
  suspend fun updateChunkLimit(id: Long, chunkLimit: Int)
  suspend fun updateExportedSafUri(id: Long, safUri: String?)
  suspend fun retryTask(id: Long)
  suspend fun deleteTask(id: Long)
  suspend fun clearFinished()
  suspend fun clearFinishedWithSnapshot(): com.example.domain.util.ClearedFinishedSnapshot {
    clearFinished()
    return com.example.domain.util.ClearedFinishedSnapshot(emptyList(), emptyMap())
  }
  suspend fun restoreFinishedSnapshot(snapshot: com.example.domain.util.ClearedFinishedSnapshot) = Unit

  fun observeChunksForTask(taskId: Long): Flow<List<com.example.domain.model.DownloadChunkModel>>
  suspend fun getChunksForTask(taskId: Long): List<com.example.domain.model.DownloadChunkModel>
  suspend fun replaceChunksForTask(taskId: Long, chunks: List<com.example.domain.model.DownloadChunkModel>)
  suspend fun updateChunkProgress(
    taskId: Long,
    chunkIndex: Int,
    writtenBytes: Long,
    isComplete: Boolean,
    verified: Boolean,
    error: String? = null
  )
  suspend fun incrementChunkRetry(taskId: Long, chunkIndex: Int, error: String?)
}

interface DownloadHistoryRepositoryContract {
  val history: Flow<List<DownloadHistoryModel>>
  suspend fun record(entry: DownloadHistoryModel): Long
  suspend fun deleteById(id: Long)
  suspend fun clearAll()
}

interface ProxyRepositoryContract {
  val proxies: Flow<List<ProxyProfileModel>>
  fun observeHealthEvents(limit: Int = 200): Flow<List<ProxyHealthEventModel>>
  fun observeHealthEventsForProxy(proxyId: Long, limit: Int = 50): Flow<List<ProxyHealthEventModel>>
  suspend fun getById(id: Long): ProxyProfileModel?
  suspend fun saveProxy(proxy: ProxyProfileModel): Long
  suspend fun updateProbeResult(id: Long, status: ProxyHealthStatus, latencyMs: Long?, error: String?)
  suspend fun recordHealthTelemetry(
    id: Long,
    status: ProxyHealthStatus,
    latencyMs: Long?,
    isSuccess: Boolean,
    isTimeout: Boolean,
    failureKind: ProxyFailureKind,
    error: String?,
    countAsConnectionAttempt: Boolean = true,
    connectedAtMillis: Long? = null
  )
  suspend fun addTransferredBytes(id: Long, bytesDelta: Long)
  suspend fun addUptimeMillis(id: Long, uptimeDeltaMs: Long)
  suspend fun recordHealthEvent(event: ProxyHealthEventModel, retentionLimit: Int = 200)
  suspend fun clearHealthEventsForProxy(proxyId: Long)
  suspend fun setEnabled(id: Long, enabled: Boolean)
  suspend fun updatePriority(id: Long, priority: Int)
  suspend fun updateTdlibProxyId(id: Long, tdlibProxyId: Int?)
  suspend fun setActiveTunnel(id: Long)
  suspend fun clearAllActiveTunnels()
  suspend fun deleteProxy(id: Long)
}

interface ScheduleRepositoryContract {
  val rules: Flow<List<ScheduleRuleModel>>
  suspend fun getAll(): List<ScheduleRuleModel> = emptyList()
  suspend fun getById(id: Long): ScheduleRuleModel? = null
  suspend fun saveRule(rule: ScheduleRuleModel): Long
  suspend fun setEnabled(id: Long, enabled: Boolean)
  suspend fun updateExecutionState(
    id: Long,
    nextRunAtMillis: Long?,
    lastTriggeredAtMillis: Long?,
    lastExecutedWindowKey: String?,
    timezoneId: String
  ) = Unit
  suspend fun deleteRule(id: Long)
}

interface AutomationRuleRepositoryContract {
  val rules: Flow<List<AutomationRuleModel>>
  suspend fun getAll(): List<AutomationRuleModel>
  suspend fun getById(id: Long): AutomationRuleModel?
  suspend fun saveRule(rule: AutomationRuleModel): Long
  suspend fun setEnabled(id: Long, enabled: Boolean)
  suspend fun markExecuted(id: Long, executedAtMillis: Long)
  suspend fun deleteRule(id: Long)
}

interface SchedulerHistoryRepositoryContract {
  fun observeRecent(limit: Int = 200): Flow<List<SchedulerExecutionEventModel>>
  suspend fun countExecutedForWindow(
    sourceType: com.example.domain.model.SchedulerEventSource,
    sourceId: Long,
    windowKey: String
  ): Int
  suspend fun record(event: SchedulerExecutionEventModel, retentionLimit: Int = 500): Long
  suspend fun clearAll()
}

interface LogRepositoryContract {
  fun observeRecent(limit: Int = 500): Flow<List<LogEntryModel>>
  val count: Flow<Int>
  suspend fun insert(entry: LogEntryModel, retentionLimit: Int = 500)
  suspend fun clearAll()
}

interface StatsRepositoryContract {
  val recentDays: Flow<List<DailyStatModel>>
  suspend fun upsert(stat: DailyStatModel)
  suspend fun getByDateIso(dateIso: String): DailyStatModel? = null
  suspend fun recordSpeedSample(dateIso: String, bytesPerSecond: Long) = Unit
  suspend fun recordTransferOutcome(
    dateIso: String,
    bytesDelta: Long = 0L,
    completedDelta: Int = 0,
    failedDelta: Int = 0,
    durationMillisDelta: Long = 0L
  ) = Unit
}

interface SettingsRepositoryContract {
  val settings: Flow<AppSettings>
  suspend fun update(settings: AppSettings)
}
