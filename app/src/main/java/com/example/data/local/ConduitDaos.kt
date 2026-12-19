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
  @Query("SELECT * FROM downloads ORDER BY updatedAtMillis DESC")
  fun observeAll(): Flow<List<DownloadTaskEntity>>

  @Query("SELECT * FROM downloads WHERE id = :id LIMIT 1")
  suspend fun getById(id: Long): DownloadTaskEntity?

  @Insert(onConflict = OnConflictStrategy.REPLACE)
  suspend fun insert(entity: DownloadTaskEntity): Long

  @Update
  suspend fun update(entity: DownloadTaskEntity)

  @Query("UPDATE downloads SET status = :status, updatedAtMillis = :updatedAt, failureReason = :reason WHERE id = :id")
  suspend fun updateStatus(id: Long, status: String, updatedAt: Long, reason: String? = null)

  @Query("UPDATE downloads SET priority = :priority, updatedAtMillis = :updatedAt WHERE id = :id")
  suspend fun updatePriority(id: Long, priority: String, updatedAt: Long)

  @Query("UPDATE downloads SET retryCount = retryCount + 1, status = :status, updatedAtMillis = :updatedAt, failureReason = NULL WHERE id = :id")
  suspend fun incrementRetry(id: Long, status: String, updatedAt: Long)

  @Query("DELETE FROM downloads WHERE id = :id")
  suspend fun deleteById(id: Long)

  @Query("DELETE FROM downloads WHERE status IN ('COMPLETED', 'CANCELLED')")
  suspend fun clearFinished()

  @Query("SELECT * FROM download_chunks WHERE taskId = :taskId ORDER BY chunkIndex ASC")
  fun observeChunksForTask(taskId: Long): Flow<List<DownloadChunkEntity>>

  @Insert(onConflict = OnConflictStrategy.REPLACE)
  suspend fun insertChunk(chunk: DownloadChunkEntity)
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

  @Insert(onConflict = OnConflictStrategy.REPLACE)
  suspend fun insert(entity: ProxyProfileEntity): Long

  @Update
  suspend fun update(entity: ProxyProfileEntity)

  @Query("UPDATE proxies SET healthStatus = :status, lastLatencyMs = :latencyMs, lastTestedAtMillis = :testedAt, lastError = :error WHERE id = :id")
  suspend fun updateProbeResult(
    id: Long,
    status: String,
    latencyMs: Long?,
    testedAt: Long,
    error: String?
  )

  @Query("UPDATE proxies SET isEnabled = :enabled WHERE id = :id")
  suspend fun setEnabled(id: Long, enabled: Boolean)

  @Query("UPDATE proxies SET failoverPriority = :priority WHERE id = :id")
  suspend fun updatePriority(id: Long, priority: Int)

  @Query("DELETE FROM proxies WHERE id = :id")
  suspend fun deleteById(id: Long)
}

@Dao
interface ScheduleDao {
  @Query("SELECT * FROM schedules ORDER BY createdAtMillis DESC")
  fun observeAll(): Flow<List<ScheduleRuleEntity>>

  @Insert(onConflict = OnConflictStrategy.REPLACE)
  suspend fun insert(entity: ScheduleRuleEntity): Long

  @Update
  suspend fun update(entity: ScheduleRuleEntity)

  @Query("UPDATE schedules SET isEnabled = :enabled WHERE id = :id")
  suspend fun setEnabled(id: Long, enabled: Boolean)

  @Query("DELETE FROM schedules WHERE id = :id")
  suspend fun deleteById(id: Long)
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
  @Query("SELECT * FROM stats_daily ORDER BY dateIso DESC LIMIT 30")
  fun observeRecentDays(): Flow<List<DailyStatEntity>>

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
