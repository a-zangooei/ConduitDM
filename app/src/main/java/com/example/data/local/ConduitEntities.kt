package com.example.data.local

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(tableName = "api_profiles")
data class ApiProfileEntity(
  @PrimaryKey(autoGenerate = true) val id: Long = 0,
  val label: String,
  val apiId: Int,
  val apiHashEncrypted: String,
  val apiHashMasked: String,
  val isActive: Boolean = false,
  val createdAtMillis: Long = System.currentTimeMillis()
)

@Entity(
  tableName = "accounts",
  indices = [Index("credentialProfileId")],
  foreignKeys = [
    ForeignKey(
      entity = ApiProfileEntity::class,
      parentColumns = ["id"],
      childColumns = ["credentialProfileId"],
      onDelete = ForeignKey.SET_NULL
    )
  ]
)
data class AccountEntity(
  @PrimaryKey(autoGenerate = true) val id: Long = 0,
  val label: String,
  val maskedPhone: String,
  val credentialProfileId: Long?,
  val authState: String,
  val isActive: Boolean = false,
  val sessionDirName: String,
  val dbKeyEncrypted: String? = null,
  val useTestDc: Boolean = false,
  val telegramUserId: Long? = null,
  val displayName: String? = null,
  val username: String? = null,
  val lastConnectionState: String = "DISCONNECTED",
  val lastConnectedAtMillis: Long? = null,
  val createdAtMillis: Long = System.currentTimeMillis()
)

@Entity(
  tableName = "downloads",
  indices = [Index("status"), Index("accountId")]
)
data class DownloadTaskEntity(
  @PrimaryKey(autoGenerate = true) val id: Long = 0,
  val accountId: Long? = null,
  val fileName: String,
  val mimeType: String,
  val sourceReference: String,
  val totalBytes: Long,
  val downloadedBytes: Long,
  val status: String,
  val priority: String,
  val chunkLimit: Int,
  val speedLimitKbps: Int,
  val retryCount: Int,
  val maxRetries: Int,
  val destinationRelativePath: String,
  val sha256Checksum: String?,
  val failureReason: String?,
  val policyHoldReasons: String = "",
  val chatId: Long? = null,
  val messageId: Long? = null,
  val telegramFileId: Int? = null,
  val remoteFileId: String? = null,
  val uniqueFileId: String? = null,
  val tempRelativePath: String? = null,
  val bytesPerSecond: Long = 0L,
  val averageBytesPerSecond: Long = 0L,
  val integrityNote: String? = null,
  val queueOrder: Int = 0,
  val category: String = "OTHER",
  val queuedAtMillis: Long = 0L,
  val startedAtMillis: Long? = null,
  val exportedSafUri: String? = null,
  val createdAtMillis: Long,
  val updatedAtMillis: Long
)

@Entity(
  tableName = "download_chunks",
  primaryKeys = ["taskId", "chunkIndex"],
  foreignKeys = [
    ForeignKey(
      entity = DownloadTaskEntity::class,
      parentColumns = ["id"],
      childColumns = ["taskId"],
      onDelete = ForeignKey.CASCADE
    )
  ]
)
data class DownloadChunkEntity(
  val taskId: Long,
  val chunkIndex: Int,
  val startOffset: Long,
  val endOffset: Long,
  val writtenBytes: Long,
  val isComplete: Boolean,
  val checksumVerified: Boolean,
  val retryCount: Int = 0,
  val lastError: String? = null,
  val updatedAtMillis: Long = 0L
)

@Entity(
  tableName = "proxies",
  indices = [Index("category"), Index("failoverPriority"), Index("groupName")]
)
data class ProxyProfileEntity(
  @PrimaryKey(autoGenerate = true) val id: Long = 0,
  val label: String,
  val category: String,
  val protocol: String,
  val host: String,
  val port: Int,
  val username: String,
  val secretEncrypted: String?,
  val hasSecret: Boolean,
  val lastLatencyMs: Long?,
  val healthStatus: String,
  val lastTestedAtMillis: Long?,
  val lastError: String?,
  val failoverPriority: Int,
  val isEnabled: Boolean,
  val groupName: String = "Default",
  val sourceType: String = "MANUAL",
  val configSummary: String = "",
  val configMetadataJson: String? = null,
  val configEncrypted: String? = null,
  val subscriptionUrlEncrypted: String? = null,
  val tdlibProxyId: Int? = null,
  val isActiveTunnel: Boolean = false,
  val totalConnections: Int = 0,
  val successfulConnections: Int = 0,
  val failedConnections: Int = 0,
  val consecutiveTimeouts: Int = 0,
  val averageLatencyMs: Long? = null,
  val latencySamplesCount: Int = 0,
  val totalTransferredBytes: Long = 0L,
  val totalUptimeMillis: Long = 0L,
  val lastConnectedAtMillis: Long? = null,
  val lastFailureKind: String = "NONE",
  val createdAtMillis: Long,
  val updatedAtMillis: Long = createdAtMillis
)

@Entity(
  tableName = "proxy_health_events",
  indices = [Index("proxyId"), Index("timestampMillis")],
  foreignKeys = [
    ForeignKey(
      entity = ProxyProfileEntity::class,
      parentColumns = ["id"],
      childColumns = ["proxyId"],
      onDelete = ForeignKey.CASCADE
    )
  ]
)
data class ProxyHealthEventEntity(
  @PrimaryKey(autoGenerate = true) val id: Long = 0,
  val proxyId: Long,
  val proxyLabel: String,
  val eventType: String,
  val failureKind: String,
  val reachabilityOk: Boolean,
  val telegramOk: Boolean,
  val latencyMs: Long?,
  val transferredBytesDelta: Long,
  val detail: String,
  val timestampMillis: Long
)

@Entity(tableName = "schedules")
data class ScheduleRuleEntity(
  @PrimaryKey(autoGenerate = true) val id: Long = 0,
  val label: String,
  val isEnabled: Boolean,
  val startMinuteOfDay: Int,
  val endMinuteOfDay: Int,
  val daysOfWeekMask: Int,
  val requireUnmeteredWifi: Boolean,
  val requireCharging: Boolean,
  val maxConcurrent: Int,
  val speedCapKbps: Int,
  val autoPauseOutsideWindow: Boolean,
  val createdAtMillis: Long,
  val scheduleType: String = "WEEKLY",
  val oneTimeTriggerMillis: Long? = null,
  val repeatIntervalMinutes: Int = 60,
  val timezoneId: String = "UTC",
  val networkMode: String = "WIFI_ONLY",
  val minStorageMb: Int = 512,
  val maxDailyTransferMb: Int = 0,
  val nextRunAtMillis: Long? = null,
  val lastTriggeredAtMillis: Long? = null,
  val lastExecutedWindowKey: String? = null
)

@Entity(
  tableName = "automation_rules",
  indices = [Index("linkedScheduleId"), Index("triggerType"), Index("isEnabled")],
  foreignKeys = [
    ForeignKey(
      entity = ScheduleRuleEntity::class,
      parentColumns = ["id"],
      childColumns = ["linkedScheduleId"],
      onDelete = ForeignKey.SET_NULL
    )
  ]
)
data class AutomationRuleEntity(
  @PrimaryKey(autoGenerate = true) val id: Long = 0,
  val label: String,
  val isEnabled: Boolean,
  val triggerType: String,
  val linkedScheduleId: Long? = null,
  val networkMode: String = "WIFI_ONLY",
  val requireCharging: Boolean = false,
  val pauseInBatterySaver: Boolean = true,
  val minStorageMb: Int = 512,
  val maxDailyTransferMb: Int = 0,
  val requireActiveScheduleWindow: Boolean = false,
  val actionType: String,
  val speedCapKbps: Int = 0,
  val maxConcurrent: Int = 0,
  val lastExecutedAtMillis: Long? = null,
  val createdAtMillis: Long,
  val updatedAtMillis: Long
)

@Entity(
  tableName = "scheduler_execution_history",
  indices = [Index("executedAtMillis"), Index("sourceType"), Index("sourceId")]
)
data class SchedulerExecutionEventEntity(
  @PrimaryKey(autoGenerate = true) val id: Long = 0,
  val sourceType: String,
  val sourceId: Long? = null,
  val sourceLabel: String,
  val eventType: String,
  val windowKey: String? = null,
  val outcome: String,
  val detail: String,
  val executedAtMillis: Long
)

@Entity(
  tableName = "logs",
  indices = [Index("timestampMillis"), Index("severity"), Index("tag"), Index("category")]
)
data class LogEntryEntity(
  @PrimaryKey(autoGenerate = true) val id: Long = 0,
  val timestampMillis: Long,
  val severity: String,
  val tag: String,
  val message: String,
  val category: String = "APPLICATION",
  val component: String = "",
  val event: String = "",
  val errorCode: String? = null,
  val diagnosticContext: String? = null
)

@Entity(tableName = "stats_daily")
data class DailyStatEntity(
  @PrimaryKey val dateIso: String,
  val bytesDownloaded: Long,
  val filesCompleted: Int,
  val filesFailed: Int,
  val peakSpeedBps: Long = 0L,
  val avgSpeedSumBps: Long = 0L,
  val avgSpeedSamples: Int = 0,
  val totalTransferDurationMillis: Long = 0L
)

@Entity(
  tableName = "download_history",
  indices = [Index("completedAtMillis"), Index("finalStatus")]
)
data class DownloadHistoryEntity(
  @PrimaryKey(autoGenerate = true) val id: Long = 0,
  val taskId: Long?,
  val fileName: String,
  val totalBytes: Long,
  val finalStatus: String,
  val destinationRelativePath: String,
  val sha256Checksum: String?,
  val durationMillis: Long,
  val completedAtMillis: Long
)

@Entity(tableName = "app_settings")
data class AppSettingEntity(
  @PrimaryKey val key: String,
  val value: String
)
