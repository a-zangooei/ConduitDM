package com.example.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

@Dao
interface ApiProfileDao {
  @Query("SELECT * FROM api_profiles ORDER BY isActive DESC, createdAtMillis DESC")
  fun observeAll(): Flow<List<ApiProfileEntity>>

  @Insert(onConflict = OnConflictStrategy.REPLACE)
  suspend fun insert(entity: ApiProfileEntity): Long

  @Update
  suspend fun update(entity: ApiProfileEntity)

  @Query("UPDATE api_profiles SET isActive = (id = :id)")
  suspend fun setActive(id: Long)

  @Query("DELETE FROM api_profiles WHERE id = :id")
  suspend fun deleteById(id: Long)
}

@Dao
interface AccountDao {
  @Query("SELECT * FROM accounts ORDER BY isActive DESC, createdAtMillis DESC")
  fun observeAll(): Flow<List<AccountEntity>>

  @Query("SELECT * FROM accounts WHERE id = :id LIMIT 1")
  suspend fun getById(id: Long): AccountEntity?

  @Insert(onConflict = OnConflictStrategy.REPLACE)
  suspend fun insert(entity: AccountEntity): Long

  @Update
  suspend fun update(entity: AccountEntity)

  @Query("UPDATE accounts SET isActive = (id = :id)")
  suspend fun setActive(id: Long)

  @Query("UPDATE accounts SET dbKeyEncrypted = :encryptedKey WHERE id = :id")
  suspend fun updateDbKey(id: Long, encryptedKey: String?)

  @Query("UPDATE accounts SET authState = :authState, lastConnectionState = :connectionState, lastConnectedAtMillis = :connectedAt WHERE id = :id")
  suspend fun updateConnectionState(id: Long, authState: String, connectionState: String, connectedAt: Long?)

  @Query(
    """
    UPDATE accounts
    SET telegramUserId = :userId,
        displayName = :displayName,
        username = :username,
        maskedPhone = :maskedPhone,
        authState = 'AUTHORIZED',
        lastConnectionState = 'CONNECTED',
        lastConnectedAtMillis = :connectedAt
    WHERE id = :id
    """
  )
  suspend fun updateAuthorizedProfile(
    id: Long,
    userId: Long,
    displayName: String,
    username: String?,
    maskedPhone: String,
    connectedAt: Long
  )

  @Query(
    """
    UPDATE accounts
    SET dbKeyEncrypted = NULL,
        telegramUserId = NULL,
        displayName = NULL,
        username = NULL,
        authState = 'LOGGED_OUT',
        lastConnectionState = 'DISCONNECTED',
        lastConnectedAtMillis = NULL
    WHERE id = :id
    """
  )
  suspend fun clearAuthorizedSession(id: Long)

  @Query("DELETE FROM accounts WHERE id = :id")
  suspend fun deleteById(id: Long)
}

@Dao
interface DownloadDao {
  @Query("SELECT * FROM downloads ORDER BY queueOrder ASC, updatedAtMillis DESC")
  fun observeAll(): Flow<List<DownloadTaskEntity>>

  @Query("SELECT * FROM downloads WHERE id = :id LIMIT 1")
  suspend fun getById(id: Long): DownloadTaskEntity?

  @Query("SELECT COALESCE(MAX(queueOrder), 0) FROM downloads")
  suspend fun getMaxQueueOrder(): Int

  @Insert(onConflict = OnConflictStrategy.REPLACE)
  suspend fun insert(entity: DownloadTaskEntity): Long

  @Update
  suspend fun update(entity: DownloadTaskEntity)

  @Query("SELECT * FROM downloads WHERE status IN ('QUEUED', 'PREPARING', 'ACTIVE', 'VERIFYING') ORDER BY queueOrder ASC, queuedAtMillis ASC, id ASC")
  suspend fun getPendingOrActiveTasks(): List<DownloadTaskEntity>

  @Query("SELECT * FROM downloads WHERE status = 'FAILED' ORDER BY queueOrder ASC, id ASC")
  suspend fun getFailedTasks(): List<DownloadTaskEntity>

  @Query("UPDATE downloads SET downloadedBytes = :downloadedBytes, bytesPerSecond = :bytesPerSecond, averageBytesPerSecond = :averageBytesPerSecond, updatedAtMillis = :updatedAt WHERE id = :id")
  suspend fun updateProgress(
    id: Long,
    downloadedBytes: Long,
    bytesPerSecond: Long,
    averageBytesPerSecond: Long,
    updatedAt: Long
  )

  @Query("UPDATE downloads SET startedAtMillis = COALESCE(startedAtMillis, :startedAt), updatedAtMillis = :startedAt WHERE id = :id")
  suspend fun markStartedAt(id: Long, startedAt: Long)

  @Query("UPDATE downloads SET telegramFileId = :fileId, updatedAtMillis = :updatedAt WHERE id = :id")
  suspend fun updateTelegramFileId(id: Long, fileId: Int, updatedAt: Long)

  @Query("UPDATE downloads SET totalBytes = :totalBytes, tempRelativePath = :tempPath, updatedAtMillis = :updatedAt WHERE id = :id")
  suspend fun updateFilePreparation(id: Long, totalBytes: Long, tempPath: String?, updatedAt: Long)

  @Query(
    """
    UPDATE downloads
    SET status = 'COMPLETED',
        downloadedBytes = :finalBytes,
        totalBytes = :finalBytes,
        bytesPerSecond = 0,
        destinationRelativePath = :finalRelativePath,
        tempRelativePath = NULL,
        sha256Checksum = :sha256,
        integrityNote = :integrityNote,
        failureReason = NULL,
        policyHoldReasons = '',
        updatedAtMillis = :updatedAt
    WHERE id = :id
    """
  )
  suspend fun markCompleted(
    id: Long,
    finalBytes: Long,
    finalRelativePath: String,
    sha256: String,
    integrityNote: String,
    updatedAt: Long
  )

  @Query("UPDATE downloads SET status = :status, bytesPerSecond = 0, updatedAtMillis = :updatedAt, failureReason = :reason WHERE id = :id")
  suspend fun updateStatus(id: Long, status: String, updatedAt: Long, reason: String? = null)

  @Query("UPDATE downloads SET status = :status, bytesPerSecond = 0, updatedAtMillis = :updatedAt, failureReason = :reason, policyHoldReasons = :policyHoldReasons WHERE id = :id")
  suspend fun updateStatusAndHolds(
    id: Long,
    status: String,
    updatedAt: Long,
    reason: String? = null,
    policyHoldReasons: String = ""
  )

  @Query("UPDATE downloads SET priority = :priority, updatedAtMillis = :updatedAt WHERE id = :id")
  suspend fun updatePriority(id: Long, priority: String, updatedAt: Long)

  @Query("UPDATE downloads SET queueOrder = :queueOrder, updatedAtMillis = :updatedAt WHERE id = :id")
  suspend fun updateQueueOrder(id: Long, queueOrder: Int, updatedAt: Long)

  @Transaction
  suspend fun swapQueueOrder(idA: Long, orderA: Int, idB: Long, orderB: Int, updatedAt: Long) {
    updateQueueOrder(idA, orderB, updatedAt)
    updateQueueOrder(idB, orderA, updatedAt)
  }

  @Query("UPDATE downloads SET speedLimitKbps = :speedLimitKbps, updatedAtMillis = :updatedAt WHERE id = :id")
  suspend fun updateSpeedLimit(id: Long, speedLimitKbps: Int, updatedAt: Long)

  @Query("UPDATE downloads SET chunkLimit = :chunkLimit, updatedAtMillis = :updatedAt WHERE id = :id")
  suspend fun updateChunkLimit(id: Long, chunkLimit: Int, updatedAt: Long)

  @Query("UPDATE downloads SET exportedSafUri = :safUri, updatedAtMillis = :updatedAt WHERE id = :id")
  suspend fun updateExportedSafUri(id: Long, safUri: String?, updatedAt: Long)

  @Query("UPDATE downloads SET retryCount = retryCount + 1, status = :status, bytesPerSecond = 0, updatedAtMillis = :updatedAt, failureReason = NULL, policyHoldReasons = '' WHERE id = :id")
  suspend fun incrementRetry(id: Long, status: String, updatedAt: Long)

  @Query("DELETE FROM downloads WHERE id = :id")
  suspend fun deleteById(id: Long)

  @Query("SELECT * FROM downloads WHERE status IN ('COMPLETED', 'CANCELLED') ORDER BY queueOrder ASC, updatedAtMillis DESC")
  suspend fun getFinishedTasks(): List<DownloadTaskEntity>

  @Query("DELETE FROM downloads WHERE status IN ('COMPLETED', 'CANCELLED')")
  suspend fun clearFinished()

  @Transaction
  suspend fun restoreFinishedTasks(tasks: List<DownloadTaskEntity>, chunks: List<DownloadChunkEntity>) {
    tasks.forEach { insert(it) }
    if (chunks.isNotEmpty()) {
      insertChunks(chunks)
    }
  }

  @Query("SELECT * FROM download_chunks WHERE taskId = :taskId ORDER BY chunkIndex ASC")
  fun observeChunksForTask(taskId: Long): Flow<List<DownloadChunkEntity>>

  @Query("SELECT * FROM download_chunks WHERE taskId = :taskId ORDER BY chunkIndex ASC")
  suspend fun getChunksForTask(taskId: Long): List<DownloadChunkEntity>

  @Insert(onConflict = OnConflictStrategy.REPLACE)
  suspend fun insertChunk(chunk: DownloadChunkEntity)

  @Insert(onConflict = OnConflictStrategy.REPLACE)
  suspend fun insertChunks(chunks: List<DownloadChunkEntity>)

  @Query("DELETE FROM download_chunks WHERE taskId = :taskId")
  suspend fun deleteChunksForTask(taskId: Long)

  @Query(
    """
    UPDATE download_chunks
    SET writtenBytes = :writtenBytes,
        isComplete = :isComplete,
        checksumVerified = :verified,
        lastError = :error,
        updatedAtMillis = :updatedAt
    WHERE taskId = :taskId AND chunkIndex = :chunkIndex
    """
  )
  suspend fun updateChunkProgress(
    taskId: Long,
    chunkIndex: Int,
    writtenBytes: Long,
    isComplete: Boolean,
    verified: Boolean,
    error: String?,
    updatedAt: Long
  )

  @Query("UPDATE download_chunks SET retryCount = retryCount + 1, lastError = :error, updatedAtMillis = :updatedAt WHERE taskId = :taskId AND chunkIndex = :chunkIndex")
  suspend fun incrementChunkRetry(taskId: Long, chunkIndex: Int, error: String?, updatedAt: Long)
}

@Dao
interface DownloadHistoryDao {
  @Query("SELECT * FROM download_history ORDER BY completedAtMillis DESC")
  fun observeAll(): Flow<List<DownloadHistoryEntity>>

  @Insert(onConflict = OnConflictStrategy.REPLACE)
  suspend fun insert(entity: DownloadHistoryEntity): Long

  @Query("DELETE FROM download_history WHERE id = :id")
  suspend fun deleteById(id: Long)

  @Query("DELETE FROM download_history")
  suspend fun clearAll()
}

@Dao
interface ProxyDao {
  @Query("SELECT * FROM proxies ORDER BY failoverPriority ASC, createdAtMillis DESC")
  fun observeAll(): Flow<List<ProxyProfileEntity>>

  @Query("SELECT * FROM proxies WHERE id = :id LIMIT 1")
  suspend fun getById(id: Long): ProxyProfileEntity?

  @Insert(onConflict = OnConflictStrategy.REPLACE)
  suspend fun insert(entity: ProxyProfileEntity): Long

  @Update
  suspend fun update(entity: ProxyProfileEntity)

  @Query("UPDATE proxies SET healthStatus = :status, lastLatencyMs = :latencyMs, lastTestedAtMillis = :testedAt, lastError = :error, updatedAtMillis = :testedAt WHERE id = :id")
  suspend fun updateProbeResult(
    id: Long,
    status: String,
    latencyMs: Long?,
    testedAt: Long,
    error: String?
  )

  @Query("UPDATE proxies SET isEnabled = :enabled, updatedAtMillis = :updatedAt WHERE id = :id")
  suspend fun setEnabled(id: Long, enabled: Boolean, updatedAt: Long = System.currentTimeMillis())

  @Query("UPDATE proxies SET failoverPriority = :priority, updatedAtMillis = :updatedAt WHERE id = :id")
  suspend fun updatePriority(id: Long, priority: Int, updatedAt: Long = System.currentTimeMillis())

  @Query("UPDATE proxies SET tdlibProxyId = :tdlibProxyId, updatedAtMillis = :updatedAt WHERE id = :id")
  suspend fun updateTdlibProxyId(id: Long, tdlibProxyId: Int?, updatedAt: Long = System.currentTimeMillis())

  @Query("UPDATE proxies SET isActiveTunnel = (id = :id), updatedAtMillis = :updatedAt")
  suspend fun setActiveTunnel(id: Long, updatedAt: Long = System.currentTimeMillis())

  @Query("UPDATE proxies SET isActiveTunnel = 0, updatedAtMillis = :updatedAt WHERE isActiveTunnel = 1")
  suspend fun clearAllActiveTunnels(updatedAt: Long = System.currentTimeMillis())

  @Query(
    """
    UPDATE proxies
    SET totalConnections = :totalConnections,
        successfulConnections = :successfulConnections,
        failedConnections = :failedConnections,
        consecutiveTimeouts = :consecutiveTimeouts,
        averageLatencyMs = :averageLatencyMs,
        latencySamplesCount = :latencySamplesCount,
        totalUptimeMillis = :totalUptimeMillis,
        lastConnectedAtMillis = :lastConnectedAtMillis,
        lastFailureKind = :lastFailureKind,
        updatedAtMillis = :updatedAt
    WHERE id = :id
    """
  )
  suspend fun updateTelemetry(
    id: Long,
    totalConnections: Int,
    successfulConnections: Int,
    failedConnections: Int,
    consecutiveTimeouts: Int,
    averageLatencyMs: Long?,
    latencySamplesCount: Int,
    totalUptimeMillis: Long,
    lastConnectedAtMillis: Long?,
    lastFailureKind: String,
    updatedAt: Long = System.currentTimeMillis()
  )

  @Query("UPDATE proxies SET totalTransferredBytes = totalTransferredBytes + :bytesDelta, updatedAtMillis = :updatedAt WHERE id = :id")
  suspend fun addTransferredBytes(id: Long, bytesDelta: Long, updatedAt: Long = System.currentTimeMillis())

  @Query("UPDATE proxies SET totalUptimeMillis = totalUptimeMillis + :uptimeDeltaMs, updatedAtMillis = :updatedAt WHERE id = :id")
  suspend fun addUptimeMillis(id: Long, uptimeDeltaMs: Long, updatedAt: Long = System.currentTimeMillis())

  @Query("DELETE FROM proxies WHERE id = :id")
  suspend fun deleteById(id: Long)
}

@Dao
interface ProxyHealthEventDao {
  @Query("SELECT * FROM proxy_health_events ORDER BY timestampMillis DESC, id DESC LIMIT :limit")
  fun observeRecent(limit: Int = 200): Flow<List<ProxyHealthEventEntity>>

  @Query("SELECT * FROM proxy_health_events WHERE proxyId = :proxyId ORDER BY timestampMillis DESC, id DESC LIMIT :limit")
  fun observeForProxy(proxyId: Long, limit: Int = 50): Flow<List<ProxyHealthEventEntity>>

  @Query("SELECT * FROM proxy_health_events WHERE proxyId = :proxyId ORDER BY timestampMillis DESC, id DESC LIMIT :limit")
  suspend fun getForProxy(proxyId: Long, limit: Int = 50): List<ProxyHealthEventEntity>

  @Insert(onConflict = OnConflictStrategy.REPLACE)
  suspend fun insert(entity: ProxyHealthEventEntity): Long

  @Query("DELETE FROM proxy_health_events WHERE id NOT IN (SELECT id FROM proxy_health_events ORDER BY timestampMillis DESC, id DESC LIMIT :keepLimit)")
  suspend fun trimToLimit(keepLimit: Int)

  @Query("DELETE FROM proxy_health_events WHERE proxyId = :proxyId")
  suspend fun deleteForProxy(proxyId: Long)

  @Query("DELETE FROM proxy_health_events")
  suspend fun clearAll()
}

@Dao
interface ScheduleDao {
  @Query("SELECT * FROM schedules ORDER BY createdAtMillis DESC")
  fun observeAll(): Flow<List<ScheduleRuleEntity>>

  @Query("SELECT * FROM schedules ORDER BY createdAtMillis DESC")
  suspend fun getAll(): List<ScheduleRuleEntity>

  @Query("SELECT * FROM schedules WHERE id = :id LIMIT 1")
  suspend fun getById(id: Long): ScheduleRuleEntity?

  @Insert(onConflict = OnConflictStrategy.REPLACE)
  suspend fun insert(entity: ScheduleRuleEntity): Long

  @Update
  suspend fun update(entity: ScheduleRuleEntity)

  @Query("UPDATE schedules SET isEnabled = :enabled WHERE id = :id")
  suspend fun setEnabled(id: Long, enabled: Boolean)

  @Query(
    """
    UPDATE schedules
    SET nextRunAtMillis = :nextRunAtMillis,
        lastTriggeredAtMillis = :lastTriggeredAtMillis,
        lastExecutedWindowKey = :lastExecutedWindowKey,
        timezoneId = :timezoneId
    WHERE id = :id
    """
  )
  suspend fun updateExecutionState(
    id: Long,
    nextRunAtMillis: Long?,
    lastTriggeredAtMillis: Long?,
    lastExecutedWindowKey: String?,
    timezoneId: String
  )

  @Query("DELETE FROM schedules WHERE id = :id")
  suspend fun deleteById(id: Long)
}

@Dao
interface AutomationRuleDao {
  @Query("SELECT * FROM automation_rules ORDER BY isEnabled DESC, createdAtMillis DESC")
  fun observeAll(): Flow<List<AutomationRuleEntity>>

  @Query("SELECT * FROM automation_rules ORDER BY isEnabled DESC, createdAtMillis DESC")
  suspend fun getAll(): List<AutomationRuleEntity>

  @Query("SELECT * FROM automation_rules WHERE id = :id LIMIT 1")
  suspend fun getById(id: Long): AutomationRuleEntity?

  @Insert(onConflict = OnConflictStrategy.REPLACE)
  suspend fun insert(entity: AutomationRuleEntity): Long

  @Update
  suspend fun update(entity: AutomationRuleEntity)

  @Query("UPDATE automation_rules SET isEnabled = :enabled, updatedAtMillis = :updatedAt WHERE id = :id")
  suspend fun setEnabled(id: Long, enabled: Boolean, updatedAt: Long = System.currentTimeMillis())

  @Query("UPDATE automation_rules SET lastExecutedAtMillis = :executedAt, updatedAtMillis = :executedAt WHERE id = :id")
  suspend fun markExecuted(id: Long, executedAt: Long)

  @Query("DELETE FROM automation_rules WHERE id = :id")
  suspend fun deleteById(id: Long)
}

@Dao
interface SchedulerHistoryDao {
  @Query("SELECT * FROM scheduler_execution_history ORDER BY executedAtMillis DESC, id DESC LIMIT :limit")
  fun observeRecent(limit: Int = 200): Flow<List<SchedulerExecutionEventEntity>>

  @Query("SELECT COUNT(*) FROM scheduler_execution_history WHERE sourceType = :sourceType AND sourceId = :sourceId AND windowKey = :windowKey AND outcome = 'SUCCESS'")
  suspend fun countExecutedForWindow(sourceType: String, sourceId: Long, windowKey: String): Int

  @Insert(onConflict = OnConflictStrategy.REPLACE)
  suspend fun insert(entity: SchedulerExecutionEventEntity): Long

  @Query("DELETE FROM scheduler_execution_history WHERE id NOT IN (SELECT id FROM scheduler_execution_history ORDER BY executedAtMillis DESC, id DESC LIMIT :keepLimit)")
  suspend fun trimToLimit(keepLimit: Int)

  @Query("DELETE FROM scheduler_execution_history")
  suspend fun clearAll()
}

@Dao
interface LogDao {
  @Query("SELECT * FROM logs ORDER BY timestampMillis DESC, id DESC LIMIT :limit")
  fun observeRecent(limit: Int = 500): Flow<List<LogEntryEntity>>

  @Insert(onConflict = OnConflictStrategy.REPLACE)
  suspend fun insert(entity: LogEntryEntity): Long

  @Query("DELETE FROM logs WHERE id NOT IN (SELECT id FROM logs ORDER BY timestampMillis DESC, id DESC LIMIT :keepLimit)")
  suspend fun trimToLimit(keepLimit: Int)

  @Query("DELETE FROM logs")
  suspend fun clearAll()

  @Query("SELECT COUNT(*) FROM logs")
  fun observeCount(): Flow<Int>
}

@Dao
interface StatsDao {
  @Query("SELECT * FROM stats_daily ORDER BY dateIso DESC LIMIT 365")
  fun observeRecentDays(): Flow<List<DailyStatEntity>>

  @Query("SELECT * FROM stats_daily WHERE dateIso = :dateIso LIMIT 1")
  suspend fun getByDateIso(dateIso: String): DailyStatEntity?

  @Insert(onConflict = OnConflictStrategy.REPLACE)
  suspend fun upsert(entity: DailyStatEntity)
}

@Dao
interface SettingsDao {
  @Query("SELECT * FROM app_settings")
  fun observeAll(): Flow<List<AppSettingEntity>>

  @Insert(onConflict = OnConflictStrategy.REPLACE)
  suspend fun put(entity: AppSettingEntity)

  @Transaction
  suspend fun putAll(entries: List<AppSettingEntity>) {
    entries.forEach { put(it) }
  }
}
