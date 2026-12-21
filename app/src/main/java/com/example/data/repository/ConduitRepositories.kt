package com.example.data.repository

import com.example.data.local.AccountDao
import com.example.data.local.AccountEntity
import com.example.data.local.ApiProfileDao
import com.example.data.local.ApiProfileEntity
import com.example.data.local.AppSettingEntity
import com.example.data.local.AutomationRuleDao
import com.example.data.local.AutomationRuleEntity
import com.example.data.local.DailyStatEntity
import com.example.data.local.DownloadChunkEntity
import com.example.data.local.DownloadDao
import com.example.data.local.DownloadHistoryDao
import com.example.data.local.DownloadHistoryEntity
import com.example.data.local.DownloadTaskEntity
import com.example.data.local.LogDao
import com.example.data.local.LogEntryEntity
import com.example.data.local.ProxyDao
import com.example.data.local.ProxyHealthEventDao
import com.example.data.local.ProxyHealthEventEntity
import com.example.data.local.ProxyProfileEntity
import com.example.data.local.ScheduleDao
import com.example.data.local.ScheduleRuleEntity
import com.example.data.local.SchedulerExecutionEventEntity
import com.example.data.local.SchedulerHistoryDao
import com.example.data.local.SettingsDao
import com.example.data.local.StatsDao
import com.example.domain.model.AccentPreset
import com.example.domain.model.AccountAuthState
import com.example.domain.model.ApiCredentialProfile
import com.example.domain.model.AppSettings
import com.example.domain.model.AutomationActionType
import com.example.domain.model.AutomationRuleModel
import com.example.domain.model.AutomationTriggerType
import com.example.domain.model.DailyStatModel
import com.example.domain.model.DownloadCategory
import com.example.domain.model.DownloadChunkModel
import com.example.domain.model.DownloadHistoryModel
import com.example.domain.model.DownloadHoldReason
import com.example.domain.model.DownloadPriority
import com.example.domain.model.DownloadStatus
import com.example.domain.model.DownloadTaskModel
import com.example.domain.model.DuplicatePolicy
import com.example.domain.model.LogCategory
import com.example.domain.model.LogEntryModel
import com.example.domain.model.LogSeverity
import com.example.domain.model.LogTag
import com.example.domain.model.ProxyCategory
import com.example.domain.model.ProxyFailoverScope
import com.example.domain.model.ProxyFailureKind
import com.example.domain.model.ProxyHealthEventModel
import com.example.domain.model.ProxyHealthEventType
import com.example.domain.model.ProxyHealthStatus
import com.example.domain.model.ProxyProfileModel
import com.example.domain.model.ProxyProtocol
import com.example.domain.model.ProxySelectionStrategy
import com.example.domain.model.ProxySourceType
import com.example.domain.model.RetryBackoffMode
import com.example.domain.model.ScheduleNetworkMode
import com.example.domain.model.ScheduleRuleModel
import com.example.domain.model.ScheduleType
import com.example.domain.model.SchedulerEventOutcome
import com.example.domain.model.SchedulerEventSource
import com.example.domain.model.SchedulerEventType
import com.example.domain.model.SchedulerExecutionEventModel
import com.example.domain.model.TelegramAccountModel
import com.example.domain.model.TelegramConnectionState
import com.example.domain.model.ThemeMode
import com.example.domain.repository.AccountRepositoryContract
import com.example.domain.repository.AutomationRuleRepositoryContract
import com.example.domain.repository.DownloadHistoryRepositoryContract
import com.example.domain.repository.DownloadRepositoryContract
import com.example.domain.repository.LogRepositoryContract
import com.example.domain.repository.ProxyRepositoryContract
import com.example.domain.repository.ScheduleRepositoryContract
import com.example.domain.repository.SchedulerHistoryRepositoryContract
import com.example.domain.repository.SettingsRepositoryContract
import com.example.domain.repository.StatsRepositoryContract
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map

private inline fun <reified T : Enum<T>> enumOrDefault(name: String, default: T): T =
  runCatching { enumValueOf<T>(name) }.getOrDefault(default)

class AccountRepository(
  private val apiProfileDao: ApiProfileDao,
  private val accountDao: AccountDao
) : AccountRepositoryContract {
  override val apiProfiles: Flow<List<ApiCredentialProfile>> = apiProfileDao.observeAll().map { list ->
    list.map {
      ApiCredentialProfile(
        id = it.id,
        label = it.label,
        apiId = it.apiId,
        apiHashEncrypted = it.apiHashEncrypted,
        apiHashMasked = it.apiHashMasked,
        isActive = it.isActive,
        createdAtMillis = it.createdAtMillis
      )
    }
  }

  override val accounts: Flow<List<TelegramAccountModel>> = accountDao.observeAll().map { list ->
    list.map { it.toDomain() }
  }

  override suspend fun getAccountById(id: Long): TelegramAccountModel? =
    accountDao.getById(id)?.toDomain()

  override suspend fun saveApiProfile(profile: ApiCredentialProfile): Long {
    val entity = ApiProfileEntity(
      id = profile.id,
      label = profile.label,
      apiId = profile.apiId,
      apiHashEncrypted = profile.apiHashEncrypted,
      apiHashMasked = profile.apiHashMasked,
      isActive = profile.isActive,
      createdAtMillis = profile.createdAtMillis
    )
    return if (profile.id == 0L) apiProfileDao.insert(entity)
    else {
      apiProfileDao.update(entity)
      profile.id
    }
  }

  override suspend fun setActiveApiProfile(id: Long) = apiProfileDao.setActive(id)
  override suspend fun deleteApiProfile(id: Long) = apiProfileDao.deleteById(id)

  override suspend fun saveAccount(account: TelegramAccountModel): Long {
    val entity = AccountEntity(
      id = account.id,
      label = account.label,
      maskedPhone = account.maskedPhone,
      credentialProfileId = account.credentialProfileId,
      authState = account.authState.name,
      isActive = account.isActive,
      sessionDirName = account.sessionDirName,
      dbKeyEncrypted = account.dbKeyEncrypted,
      useTestDc = account.useTestDc,
      telegramUserId = account.telegramUserId,
      displayName = account.displayName,
      username = account.username,
      lastConnectionState = account.lastConnectionState.name,
      lastConnectedAtMillis = account.lastConnectedAtMillis,
      createdAtMillis = account.createdAtMillis
    )
    return if (account.id == 0L) accountDao.insert(entity)
    else {
      accountDao.update(entity)
      account.id
    }
  }

  override suspend fun setActiveAccount(id: Long) = accountDao.setActive(id)

  override suspend fun updateAccountDbKey(id: Long, encryptedKey: String?) =
    accountDao.updateDbKey(id, encryptedKey)

  override suspend fun updateAccountConnectionState(
    id: Long,
    authState: AccountAuthState,
    connectionState: TelegramConnectionState,
    connectedAtMillis: Long?
  ) = accountDao.updateConnectionState(id, authState.name, connectionState.name, connectedAtMillis)

  override suspend fun updateAuthorizedProfile(
    id: Long,
    userId: Long,
    displayName: String,
    username: String?,
    maskedPhone: String
  ) = accountDao.updateAuthorizedProfile(
    id = id,
    userId = userId,
    displayName = displayName,
    username = username,
    maskedPhone = maskedPhone,
    connectedAt = System.currentTimeMillis()
  )

  override suspend fun clearAuthorizedSession(id: Long) = accountDao.clearAuthorizedSession(id)

  override suspend fun deleteAccount(id: Long) = accountDao.deleteById(id)

  private fun AccountEntity.toDomain() = TelegramAccountModel(
    id = id,
    label = label,
    maskedPhone = maskedPhone,
    credentialProfileId = credentialProfileId,
    authState = enumOrDefault(authState, AccountAuthState.IDLE),
    isActive = isActive,
    sessionDirName = sessionDirName,
    dbKeyEncrypted = dbKeyEncrypted,
    useTestDc = useTestDc,
    telegramUserId = telegramUserId,
    displayName = displayName,
    username = username,
    lastConnectionState = enumOrDefault(lastConnectionState, TelegramConnectionState.DISCONNECTED),
    lastConnectedAtMillis = lastConnectedAtMillis,
    createdAtMillis = createdAtMillis
  )
}

class DownloadRepository(private val downloadDao: DownloadDao) : DownloadRepositoryContract {
  override val tasks: Flow<List<DownloadTaskModel>> = downloadDao.observeAll().map { list ->
    list.map { it.toDomain() }
  }

  override suspend fun getById(id: Long): DownloadTaskModel? = downloadDao.getById(id)?.toDomain()

  override suspend fun getPendingOrActiveTasks(): List<DownloadTaskModel> =
    downloadDao.getPendingOrActiveTasks().map { it.toDomain() }

  override suspend fun getFailedTasks(): List<DownloadTaskModel> =
    downloadDao.getFailedTasks().map { it.toDomain() }

  override suspend fun getMaxQueueOrder(): Int = downloadDao.getMaxQueueOrder()

  override suspend fun saveTask(task: DownloadTaskModel): Long {
    val now = System.currentTimeMillis()
    val assignedOrder = if (task.id == 0L && task.queueOrder == 0) {
      downloadDao.getMaxQueueOrder() + 1
    } else {
      task.queueOrder
    }
    val entity = DownloadTaskEntity(
      id = task.id,
      accountId = task.accountId,
      fileName = task.fileName,
      mimeType = task.mimeType,
      sourceReference = task.sourceReference,
      totalBytes = task.totalBytes,
      downloadedBytes = task.downloadedBytes,
      status = task.status.name,
      priority = task.priority.name,
      chunkLimit = task.chunkLimit,
      speedLimitKbps = task.speedLimitKbps,
      retryCount = task.retryCount,
      maxRetries = task.maxRetries,
      destinationRelativePath = task.destinationRelativePath,
      sha256Checksum = task.sha256Checksum,
      failureReason = task.failureReason,
      policyHoldReasons = DownloadHoldReason.encodeSet(task.policyHoldReasons),
      chatId = task.chatId,
      messageId = task.messageId,
      telegramFileId = task.telegramFileId,
      remoteFileId = task.remoteFileId,
      uniqueFileId = task.uniqueFileId,
      tempRelativePath = task.tempRelativePath,
      bytesPerSecond = task.bytesPerSecond,
      averageBytesPerSecond = task.averageBytesPerSecond,
      integrityNote = task.integrityNote,
      queueOrder = assignedOrder,
      category = task.category.name,
      queuedAtMillis = if (task.queuedAtMillis <= 0L) now else task.queuedAtMillis,
      startedAtMillis = task.startedAtMillis,
      exportedSafUri = task.exportedSafUri,
      createdAtMillis = if (task.id == 0L) now else task.createdAtMillis,
      updatedAtMillis = now
    )
    return if (task.id == 0L) downloadDao.insert(entity)
    else {
      downloadDao.update(entity)
      task.id
    }
  }

  override suspend fun updateProgress(
    id: Long,
    downloadedBytes: Long,
    bytesPerSecond: Long,
    averageBytesPerSecond: Long
  ) = downloadDao.updateProgress(
    id,
    downloadedBytes,
    bytesPerSecond,
    averageBytesPerSecond,
    System.currentTimeMillis()
  )

  override suspend fun markStartedAt(id: Long, startedAtMillis: Long) =
    downloadDao.markStartedAt(id, startedAtMillis)

  override suspend fun updateTelegramFileId(id: Long, fileId: Int) =
    downloadDao.updateTelegramFileId(id, fileId, System.currentTimeMillis())

  override suspend fun updateFilePreparation(id: Long, totalBytes: Long, tempRelativePath: String?) =
    downloadDao.updateFilePreparation(id, totalBytes, tempRelativePath, System.currentTimeMillis())

  override suspend fun markCompleted(
    id: Long,
    finalBytes: Long,
    finalRelativePath: String,
    sha256: String,
    integrityNote: String
  ) = downloadDao.markCompleted(
    id = id,
    finalBytes = finalBytes,
    finalRelativePath = finalRelativePath,
    sha256 = sha256,
    integrityNote = integrityNote,
    updatedAt = System.currentTimeMillis()
  )

  override suspend fun updateStatus(id: Long, status: DownloadStatus, reason: String?) =
    downloadDao.updateStatus(id, status.name, System.currentTimeMillis(), reason)

  override suspend fun updateStatusAndHolds(
    id: Long,
    status: DownloadStatus,
    reason: String?,
    policyHoldReasons: Set<DownloadHoldReason>
  ) = downloadDao.updateStatusAndHolds(
    id = id,
    status = status.name,
    updatedAt = System.currentTimeMillis(),
    reason = reason,
    policyHoldReasons = DownloadHoldReason.encodeSet(policyHoldReasons)
  )

  override suspend fun updatePriority(id: Long, priority: DownloadPriority) =
    downloadDao.updatePriority(id, priority.name, System.currentTimeMillis())

  override suspend fun updateQueueOrder(id: Long, queueOrder: Int) =
    downloadDao.updateQueueOrder(id, queueOrder, System.currentTimeMillis())

  override suspend fun swapQueueOrder(idA: Long, orderA: Int, idB: Long, orderB: Int) =
    downloadDao.swapQueueOrder(idA, orderA, idB, orderB, System.currentTimeMillis())

  override suspend fun updateSpeedLimit(id: Long, speedLimitKbps: Int) =
    downloadDao.updateSpeedLimit(id, speedLimitKbps.coerceAtLeast(0), System.currentTimeMillis())

  override suspend fun updateChunkLimit(id: Long, chunkLimit: Int) =
    downloadDao.updateChunkLimit(id, chunkLimit.coerceIn(1, 16), System.currentTimeMillis())

  override suspend fun updateExportedSafUri(id: Long, safUri: String?) =
    downloadDao.updateExportedSafUri(id, safUri, System.currentTimeMillis())

  override suspend fun retryTask(id: Long) =
    downloadDao.incrementRetry(id, DownloadStatus.QUEUED.name, System.currentTimeMillis())

  override suspend fun deleteTask(id: Long) = downloadDao.deleteById(id)

  override suspend fun clearFinished() = downloadDao.clearFinished()

  override suspend fun clearFinishedWithSnapshot(): com.example.domain.util.ClearedFinishedSnapshot {
    val finished = downloadDao.getFinishedTasks().map { it.toDomain() }
    val chunksByTaskId = finished.associate { task ->
      task.id to downloadDao.getChunksForTask(task.id).map { it.toDomain() }
    }
    downloadDao.clearFinished()
    return com.example.domain.util.ClearedFinishedSnapshot(
      tasks = finished,
      chunksByTaskId = chunksByTaskId
    )
  }

  override suspend fun restoreFinishedSnapshot(snapshot: com.example.domain.util.ClearedFinishedSnapshot) {
    if (snapshot.isEmpty) return
    val taskEntities = snapshot.tasks.map { it.toEntityPreservingTimestamps() }
    val chunkEntities = snapshot.chunksByTaskId.values.flatten().map { it.toEntity() }
    downloadDao.restoreFinishedTasks(taskEntities, chunkEntities)
  }

  override fun observeChunksForTask(taskId: Long): Flow<List<DownloadChunkModel>> =
    downloadDao.observeChunksForTask(taskId).map { list -> list.map { it.toDomain() } }

  override suspend fun getChunksForTask(taskId: Long): List<DownloadChunkModel> =
    downloadDao.getChunksForTask(taskId).map { it.toDomain() }

  override suspend fun replaceChunksForTask(taskId: Long, chunks: List<DownloadChunkModel>) {
    downloadDao.deleteChunksForTask(taskId)
    if (chunks.isNotEmpty()) {
      downloadDao.insertChunks(chunks.map { it.toEntity() })
    }
  }

  override suspend fun updateChunkProgress(
    taskId: Long,
    chunkIndex: Int,
    writtenBytes: Long,
    isComplete: Boolean,
    verified: Boolean,
    error: String?
  ) = downloadDao.updateChunkProgress(
    taskId = taskId,
    chunkIndex = chunkIndex,
    writtenBytes = writtenBytes,
    isComplete = isComplete,
    verified = verified,
    error = error,
    updatedAt = System.currentTimeMillis()
  )

  override suspend fun incrementChunkRetry(taskId: Long, chunkIndex: Int, error: String?) =
    downloadDao.incrementChunkRetry(taskId, chunkIndex, error, System.currentTimeMillis())

  private fun DownloadTaskEntity.toDomain() = DownloadTaskModel(
    id = id,
    accountId = accountId,
    fileName = fileName,
    mimeType = mimeType,
    sourceReference = sourceReference,
    totalBytes = totalBytes,
    downloadedBytes = downloadedBytes,
    status = enumOrDefault(status, DownloadStatus.QUEUED),
    priority = enumOrDefault(priority, DownloadPriority.NORMAL),
    chunkLimit = chunkLimit,
    speedLimitKbps = speedLimitKbps,
    retryCount = retryCount,
    maxRetries = maxRetries,
    destinationRelativePath = destinationRelativePath,
    sha256Checksum = sha256Checksum,
    failureReason = failureReason,
    policyHoldReasons = DownloadHoldReason.decodeSet(policyHoldReasons),
    chatId = chatId,
    messageId = messageId,
    telegramFileId = telegramFileId,
    remoteFileId = remoteFileId,
    uniqueFileId = uniqueFileId,
    tempRelativePath = tempRelativePath,
    bytesPerSecond = bytesPerSecond,
    averageBytesPerSecond = averageBytesPerSecond,
    integrityNote = integrityNote,
    queueOrder = queueOrder,
    category = enumOrDefault(category, DownloadCategory.OTHER),
    queuedAtMillis = if (queuedAtMillis <= 0L) createdAtMillis else queuedAtMillis,
    startedAtMillis = startedAtMillis,
    exportedSafUri = exportedSafUri,
    createdAtMillis = createdAtMillis,
    updatedAtMillis = updatedAtMillis
  )

  private fun DownloadChunkEntity.toDomain() = DownloadChunkModel(
    taskId = taskId,
    chunkIndex = chunkIndex,
    startOffset = startOffset,
    endOffset = endOffset,
    writtenBytes = writtenBytes,
    isComplete = isComplete,
    checksumVerified = checksumVerified,
    retryCount = retryCount,
    lastError = lastError,
    updatedAtMillis = updatedAtMillis
  )

  private fun DownloadChunkModel.toEntity() = DownloadChunkEntity(
    taskId = taskId,
    chunkIndex = chunkIndex,
    startOffset = startOffset,
    endOffset = endOffset,
    writtenBytes = writtenBytes,
    isComplete = isComplete,
    checksumVerified = checksumVerified,
    retryCount = retryCount,
    lastError = lastError,
    updatedAtMillis = if (updatedAtMillis == 0L) System.currentTimeMillis() else updatedAtMillis
  )

  private fun DownloadTaskModel.toEntityPreservingTimestamps() = DownloadTaskEntity(
    id = id,
    accountId = accountId,
    fileName = fileName,
    mimeType = mimeType,
    sourceReference = sourceReference,
    totalBytes = totalBytes,
    downloadedBytes = downloadedBytes,
    status = status.name,
    priority = priority.name,
    chunkLimit = chunkLimit,
    speedLimitKbps = speedLimitKbps,
    retryCount = retryCount,
    maxRetries = maxRetries,
    destinationRelativePath = destinationRelativePath,
    sha256Checksum = sha256Checksum,
    failureReason = failureReason,
    policyHoldReasons = DownloadHoldReason.encodeSet(policyHoldReasons),
    chatId = chatId,
    messageId = messageId,
    telegramFileId = telegramFileId,
    remoteFileId = remoteFileId,
    uniqueFileId = uniqueFileId,
    tempRelativePath = tempRelativePath,
    bytesPerSecond = bytesPerSecond,
    averageBytesPerSecond = averageBytesPerSecond,
    integrityNote = integrityNote,
    queueOrder = queueOrder,
    category = category.name,
    queuedAtMillis = if (queuedAtMillis <= 0L) createdAtMillis else queuedAtMillis,
    startedAtMillis = startedAtMillis,
    exportedSafUri = exportedSafUri,
    createdAtMillis = createdAtMillis,
    updatedAtMillis = updatedAtMillis
  )
}

class DownloadHistoryRepository(
  private val historyDao: DownloadHistoryDao
) : DownloadHistoryRepositoryContract {
  override val history: Flow<List<DownloadHistoryModel>> = historyDao.observeAll().map { list ->
    list.map {
      DownloadHistoryModel(
        id = it.id,
        taskId = it.taskId,
        fileName = it.fileName,
        totalBytes = it.totalBytes,
        finalStatus = enumOrDefault(it.finalStatus, DownloadStatus.COMPLETED),
        destinationRelativePath = it.destinationRelativePath,
        sha256Checksum = it.sha256Checksum,
        durationMillis = it.durationMillis,
        completedAtMillis = it.completedAtMillis
      )
    }
  }

  override suspend fun record(entry: DownloadHistoryModel): Long {
    return historyDao.insert(
      DownloadHistoryEntity(
        id = entry.id,
        taskId = entry.taskId,
        fileName = entry.fileName,
        totalBytes = entry.totalBytes,
        finalStatus = entry.finalStatus.name,
        destinationRelativePath = entry.destinationRelativePath,
        sha256Checksum = entry.sha256Checksum,
        durationMillis = entry.durationMillis,
        completedAtMillis = entry.completedAtMillis
      )
    )
  }

  override suspend fun deleteById(id: Long) = historyDao.deleteById(id)

  override suspend fun clearAll() = historyDao.clearAll()
}

class ProxyRepository(
  private val proxyDao: ProxyDao,
  private val healthEventDao: ProxyHealthEventDao? = null
) : ProxyRepositoryContract {
  override val proxies: Flow<List<ProxyProfileModel>> = proxyDao.observeAll().map { list ->
    list.map { it.toDomain() }
  }

  override fun observeHealthEvents(limit: Int): Flow<List<ProxyHealthEventModel>> =
    healthEventDao?.observeRecent(limit)?.map { list -> list.map { it.toDomain() } }
      ?: flowOf(emptyList())

  override fun observeHealthEventsForProxy(proxyId: Long, limit: Int): Flow<List<ProxyHealthEventModel>> =
    healthEventDao?.observeForProxy(proxyId, limit)?.map { list -> list.map { it.toDomain() } }
      ?: flowOf(emptyList())

  override suspend fun getById(id: Long): ProxyProfileModel? = proxyDao.getById(id)?.toDomain()

  override suspend fun saveProxy(proxy: ProxyProfileModel): Long {
    val now = System.currentTimeMillis()
    val entity = ProxyProfileEntity(
      id = proxy.id,
      label = proxy.label,
      category = proxy.category.name,
      protocol = proxy.protocol.name,
      host = proxy.host,
      port = proxy.port,
      username = proxy.username,
      secretEncrypted = proxy.secretEncrypted,
      hasSecret = proxy.hasSecret,
      lastLatencyMs = proxy.lastLatencyMs,
      healthStatus = proxy.healthStatus.name,
      lastTestedAtMillis = proxy.lastTestedAtMillis,
      lastError = proxy.lastError,
      failoverPriority = proxy.failoverPriority,
      isEnabled = proxy.isEnabled,
      groupName = proxy.groupName.ifBlank { "Default" },
      sourceType = proxy.sourceType.name,
      configSummary = proxy.configSummary,
      configMetadataJson = proxy.configMetadataJson,
      configEncrypted = proxy.configEncrypted,
      subscriptionUrlEncrypted = proxy.subscriptionUrlEncrypted,
      tdlibProxyId = proxy.tdlibProxyId,
      isActiveTunnel = proxy.isActiveTunnel,
      totalConnections = proxy.totalConnections,
      successfulConnections = proxy.successfulConnections,
      failedConnections = proxy.failedConnections,
      consecutiveTimeouts = proxy.consecutiveTimeouts,
      averageLatencyMs = proxy.averageLatencyMs,
      latencySamplesCount = proxy.latencySamplesCount,
      totalTransferredBytes = proxy.totalTransferredBytes,
      totalUptimeMillis = proxy.totalUptimeMillis,
      lastConnectedAtMillis = proxy.lastConnectedAtMillis,
      lastFailureKind = proxy.lastFailureKind.name,
      createdAtMillis = if (proxy.id == 0L) now else proxy.createdAtMillis,
      updatedAtMillis = now
    )
    return if (proxy.id == 0L) proxyDao.insert(entity)
    else {
      proxyDao.update(entity)
      proxy.id
    }
  }

  override suspend fun updateProbeResult(
    id: Long,
    status: ProxyHealthStatus,
    latencyMs: Long?,
    error: String?
  ) = proxyDao.updateProbeResult(id, status.name, latencyMs, System.currentTimeMillis(), error)

  override suspend fun recordHealthTelemetry(
    id: Long,
    status: ProxyHealthStatus,
    latencyMs: Long?,
    isSuccess: Boolean,
    isTimeout: Boolean,
    failureKind: ProxyFailureKind,
    error: String?,
    countAsConnectionAttempt: Boolean,
    connectedAtMillis: Long?
  ) {
    val existing = proxyDao.getById(id) ?: return
    val now = System.currentTimeMillis()
    proxyDao.updateProbeResult(id, status.name, latencyMs, now, error)

    val newTotal = if (countAsConnectionAttempt) existing.totalConnections + 1 else existing.totalConnections
    val newSuccess = if (countAsConnectionAttempt && isSuccess) existing.successfulConnections + 1 else existing.successfulConnections
    val newFailed = if (countAsConnectionAttempt && !isSuccess) existing.failedConnections + 1 else existing.failedConnections
    val newConsecutiveTimeouts = when {
      isSuccess -> 0
      isTimeout -> existing.consecutiveTimeouts + 1
      else -> existing.consecutiveTimeouts
    }

    val (newAvgLatency, newSamples) = if (latencyMs != null && latencyMs > 0L) {
      val prevAvg = existing.averageLatencyMs
      val prevCount = existing.latencySamplesCount.coerceAtLeast(0)
      val nextAvg = if (prevAvg == null || prevCount == 0) {
        latencyMs
      } else if (prevCount < 5) {
        ((prevAvg * prevCount) + latencyMs) / (prevCount + 1)
      } else {
        // Exponential moving average (alpha = 0.30) to prevent single-sample spikes from whipping selection
        ((prevAvg * 7L) + (latencyMs * 3L)) / 10L
      }
      nextAvg to (prevCount + 1)
    } else {
      existing.averageLatencyMs to existing.latencySamplesCount
    }

    proxyDao.updateTelemetry(
      id = id,
      totalConnections = newTotal,
      successfulConnections = newSuccess,
      failedConnections = newFailed,
      consecutiveTimeouts = newConsecutiveTimeouts,
      averageLatencyMs = newAvgLatency,
      latencySamplesCount = newSamples,
      totalUptimeMillis = existing.totalUptimeMillis,
      lastConnectedAtMillis = connectedAtMillis ?: existing.lastConnectedAtMillis,
      lastFailureKind = if (isSuccess) ProxyFailureKind.NONE.name else failureKind.name,
      updatedAt = now
    )
  }

  override suspend fun addTransferredBytes(id: Long, bytesDelta: Long) {
    if (bytesDelta <= 0L) return
    proxyDao.addTransferredBytes(id, bytesDelta, System.currentTimeMillis())
  }

  override suspend fun addUptimeMillis(id: Long, uptimeDeltaMs: Long) {
    if (uptimeDeltaMs <= 0L) return
    proxyDao.addUptimeMillis(id, uptimeDeltaMs, System.currentTimeMillis())
  }

  override suspend fun recordHealthEvent(event: ProxyHealthEventModel, retentionLimit: Int) {
    val dao = healthEventDao ?: return
    dao.insert(
      ProxyHealthEventEntity(
        id = event.id,
        proxyId = event.proxyId,
        proxyLabel = event.proxyLabel,
        eventType = event.eventType.name,
        failureKind = event.failureKind.name,
        reachabilityOk = event.reachabilityOk,
        telegramOk = event.telegramOk,
        latencyMs = event.latencyMs,
        transferredBytesDelta = event.transferredBytesDelta,
        detail = event.detail,
        timestampMillis = event.timestampMillis
      )
    )
    if (retentionLimit > 0) {
      dao.trimToLimit(retentionLimit)
    }
  }

  override suspend fun clearHealthEventsForProxy(proxyId: Long) {
    healthEventDao?.deleteForProxy(proxyId)
  }

  override suspend fun setEnabled(id: Long, enabled: Boolean) = proxyDao.setEnabled(id, enabled)

  override suspend fun updatePriority(id: Long, priority: Int) = proxyDao.updatePriority(id, priority)

  override suspend fun updateTdlibProxyId(id: Long, tdlibProxyId: Int?) =
    proxyDao.updateTdlibProxyId(id, tdlibProxyId)

  override suspend fun setActiveTunnel(id: Long) = proxyDao.setActiveTunnel(id)

  override suspend fun clearAllActiveTunnels() = proxyDao.clearAllActiveTunnels()

  override suspend fun deleteProxy(id: Long) = proxyDao.deleteById(id)

  private fun ProxyProfileEntity.toDomain() = ProxyProfileModel(
    id = id,
    label = label,
    category = enumOrDefault(category, ProxyCategory.TELEGRAM_PROXY),
    protocol = enumOrDefault(protocol, ProxyProtocol.SOCKS5),
    host = host,
    port = port,
    username = username,
    secretEncrypted = secretEncrypted,
    hasSecret = hasSecret,
    lastLatencyMs = lastLatencyMs,
    healthStatus = enumOrDefault(healthStatus, ProxyHealthStatus.UNTESTED),
    lastTestedAtMillis = lastTestedAtMillis,
    lastError = lastError,
    failoverPriority = failoverPriority,
    isEnabled = isEnabled,
    groupName = groupName.ifBlank { "Default" },
    sourceType = enumOrDefault(sourceType, ProxySourceType.MANUAL),
    configSummary = configSummary,
    configMetadataJson = configMetadataJson,
    configEncrypted = configEncrypted,
    subscriptionUrlEncrypted = subscriptionUrlEncrypted,
    tdlibProxyId = tdlibProxyId,
    isActiveTunnel = isActiveTunnel,
    totalConnections = totalConnections,
    successfulConnections = successfulConnections,
    failedConnections = failedConnections,
    consecutiveTimeouts = consecutiveTimeouts,
    averageLatencyMs = averageLatencyMs,
    latencySamplesCount = latencySamplesCount,
    totalTransferredBytes = totalTransferredBytes,
    totalUptimeMillis = totalUptimeMillis,
    lastConnectedAtMillis = lastConnectedAtMillis,
    lastFailureKind = enumOrDefault(lastFailureKind, ProxyFailureKind.NONE),
    createdAtMillis = createdAtMillis,
    updatedAtMillis = if (updatedAtMillis <= 0L) createdAtMillis else updatedAtMillis
  )

  private fun ProxyHealthEventEntity.toDomain() = ProxyHealthEventModel(
    id = id,
    proxyId = proxyId,
    proxyLabel = proxyLabel,
    eventType = enumOrDefault(eventType, ProxyHealthEventType.HEALTH_CHECK),
    failureKind = enumOrDefault(failureKind, ProxyFailureKind.NONE),
    reachabilityOk = reachabilityOk,
    telegramOk = telegramOk,
    latencyMs = latencyMs,
    transferredBytesDelta = transferredBytesDelta,
    detail = detail,
    timestampMillis = timestampMillis
  )
}

class ScheduleRepository(private val scheduleDao: ScheduleDao) : ScheduleRepositoryContract {
  override val rules: Flow<List<ScheduleRuleModel>> = scheduleDao.observeAll().map { list ->
    list.map { it.toDomain() }
  }

  override suspend fun getAll(): List<ScheduleRuleModel> = scheduleDao.getAll().map { it.toDomain() }

  override suspend fun getById(id: Long): ScheduleRuleModel? = scheduleDao.getById(id)?.toDomain()

  override suspend fun saveRule(rule: ScheduleRuleModel): Long {
    val entity = ScheduleRuleEntity(
      id = rule.id,
      label = rule.label,
      isEnabled = rule.isEnabled,
      scheduleType = rule.scheduleType.name,
      startMinuteOfDay = rule.startMinuteOfDay,
      endMinuteOfDay = rule.endMinuteOfDay,
      daysOfWeekMask = rule.daysOfWeekMask,
      oneTimeTriggerMillis = rule.oneTimeTriggerMillis,
      repeatIntervalMinutes = rule.repeatIntervalMinutes.coerceAtLeast(15),
      timezoneId = rule.timezoneId.ifBlank { java.util.TimeZone.getDefault().id },
      networkMode = rule.networkMode.name,
      requireUnmeteredWifi = rule.requireUnmeteredWifi || rule.networkMode != ScheduleNetworkMode.ANY,
      requireCharging = rule.requireCharging,
      minStorageMb = rule.minStorageMb.coerceAtLeast(0),
      maxDailyTransferMb = rule.maxDailyTransferMb.coerceAtLeast(0),
      maxConcurrent = rule.maxConcurrent.coerceIn(1, 8),
      speedCapKbps = rule.speedCapKbps.coerceAtLeast(0),
      autoPauseOutsideWindow = rule.autoPauseOutsideWindow,
      nextRunAtMillis = rule.nextRunAtMillis,
      lastTriggeredAtMillis = rule.lastTriggeredAtMillis,
      lastExecutedWindowKey = rule.lastExecutedWindowKey,
      createdAtMillis = rule.createdAtMillis
    )
    return if (rule.id == 0L) scheduleDao.insert(entity)
    else {
      scheduleDao.update(entity)
      rule.id
    }
  }

  override suspend fun setEnabled(id: Long, enabled: Boolean) = scheduleDao.setEnabled(id, enabled)

  override suspend fun updateExecutionState(
    id: Long,
    nextRunAtMillis: Long?,
    lastTriggeredAtMillis: Long?,
    lastExecutedWindowKey: String?,
    timezoneId: String
  ) = scheduleDao.updateExecutionState(
    id = id,
    nextRunAtMillis = nextRunAtMillis,
    lastTriggeredAtMillis = lastTriggeredAtMillis,
    lastExecutedWindowKey = lastExecutedWindowKey,
    timezoneId = timezoneId
  )

  override suspend fun deleteRule(id: Long) = scheduleDao.deleteById(id)

  private fun ScheduleRuleEntity.toDomain(): ScheduleRuleModel {
    val parsedNetworkMode = enumOrDefault(
      networkMode,
      if (requireUnmeteredWifi) ScheduleNetworkMode.WIFI_ONLY else ScheduleNetworkMode.ANY
    )
    return ScheduleRuleModel(
      id = id,
      label = label,
      isEnabled = isEnabled,
      scheduleType = enumOrDefault(scheduleType, ScheduleType.WEEKLY),
      startMinuteOfDay = startMinuteOfDay,
      endMinuteOfDay = endMinuteOfDay,
      daysOfWeekMask = daysOfWeekMask,
      oneTimeTriggerMillis = oneTimeTriggerMillis,
      repeatIntervalMinutes = repeatIntervalMinutes.coerceAtLeast(15),
      timezoneId = timezoneId.ifBlank { java.util.TimeZone.getDefault().id },
      networkMode = parsedNetworkMode,
      requireUnmeteredWifi = parsedNetworkMode != ScheduleNetworkMode.ANY,
      requireCharging = requireCharging,
      minStorageMb = minStorageMb.coerceAtLeast(0),
      maxDailyTransferMb = maxDailyTransferMb.coerceAtLeast(0),
      maxConcurrent = maxConcurrent.coerceIn(1, 8),
      speedCapKbps = speedCapKbps.coerceAtLeast(0),
      autoPauseOutsideWindow = autoPauseOutsideWindow,
      nextRunAtMillis = nextRunAtMillis,
      lastTriggeredAtMillis = lastTriggeredAtMillis,
      lastExecutedWindowKey = lastExecutedWindowKey,
      createdAtMillis = createdAtMillis
    )
  }
}

class AutomationRuleRepository(
  private val automationRuleDao: AutomationRuleDao
) : AutomationRuleRepositoryContract {
  override val rules: Flow<List<AutomationRuleModel>> = automationRuleDao.observeAll().map { list ->
    list.map { it.toDomain() }
  }

  override suspend fun getAll(): List<AutomationRuleModel> =
    automationRuleDao.getAll().map { it.toDomain() }

  override suspend fun getById(id: Long): AutomationRuleModel? =
    automationRuleDao.getById(id)?.toDomain()

  override suspend fun saveRule(rule: AutomationRuleModel): Long {
    val now = System.currentTimeMillis()
    val entity = AutomationRuleEntity(
      id = rule.id,
      label = rule.label.trim(),
      isEnabled = rule.isEnabled,
      triggerType = rule.triggerType.name,
      linkedScheduleId = rule.linkedScheduleId,
      networkMode = rule.networkMode.name,
      requireCharging = rule.requireCharging,
      pauseInBatterySaver = rule.pauseInBatterySaver,
      minStorageMb = rule.minStorageMb.coerceAtLeast(0),
      maxDailyTransferMb = rule.maxDailyTransferMb.coerceAtLeast(0),
      requireActiveScheduleWindow = rule.requireActiveScheduleWindow,
      actionType = rule.actionType.name,
      speedCapKbps = rule.speedCapKbps.coerceAtLeast(0),
      maxConcurrent = rule.maxConcurrent.coerceIn(0, 8),
      lastExecutedAtMillis = rule.lastExecutedAtMillis,
      createdAtMillis = if (rule.createdAtMillis <= 0L) now else rule.createdAtMillis,
      updatedAtMillis = now
    )
    return if (rule.id == 0L) automationRuleDao.insert(entity)
    else {
      automationRuleDao.update(entity)
      rule.id
    }
  }

  override suspend fun setEnabled(id: Long, enabled: Boolean) =
    automationRuleDao.setEnabled(id, enabled)

  override suspend fun markExecuted(id: Long, executedAtMillis: Long) =
    automationRuleDao.markExecuted(id, executedAtMillis)

  override suspend fun deleteRule(id: Long) = automationRuleDao.deleteById(id)

  private fun AutomationRuleEntity.toDomain() = AutomationRuleModel(
    id = id,
    label = label,
    isEnabled = isEnabled,
    triggerType = enumOrDefault(triggerType, AutomationTriggerType.SCHEDULE_WINDOW_START),
    linkedScheduleId = linkedScheduleId,
    networkMode = enumOrDefault(networkMode, ScheduleNetworkMode.WIFI_ONLY),
    requireCharging = requireCharging,
    pauseInBatterySaver = pauseInBatterySaver,
    minStorageMb = minStorageMb.coerceAtLeast(0),
    maxDailyTransferMb = maxDailyTransferMb.coerceAtLeast(0),
    requireActiveScheduleWindow = requireActiveScheduleWindow,
    actionType = enumOrDefault(actionType, AutomationActionType.START_QUEUE),
    speedCapKbps = speedCapKbps.coerceAtLeast(0),
    maxConcurrent = maxConcurrent.coerceIn(0, 8),
    lastExecutedAtMillis = lastExecutedAtMillis,
    createdAtMillis = createdAtMillis,
    updatedAtMillis = updatedAtMillis
  )
}

class SchedulerHistoryRepository(
  private val schedulerHistoryDao: SchedulerHistoryDao
) : SchedulerHistoryRepositoryContract {
  override fun observeRecent(limit: Int): Flow<List<SchedulerExecutionEventModel>> =
    schedulerHistoryDao.observeRecent(limit).map { list ->
      list.map { it.toDomain() }
    }

  override suspend fun countExecutedForWindow(
    sourceType: SchedulerEventSource,
    sourceId: Long,
    windowKey: String
  ): Int = schedulerHistoryDao.countExecutedForWindow(sourceType.name, sourceId, windowKey)

  override suspend fun record(event: SchedulerExecutionEventModel, retentionLimit: Int): Long {
    val id = schedulerHistoryDao.insert(
      SchedulerExecutionEventEntity(
        id = event.id,
        sourceType = event.sourceType.name,
        sourceId = event.sourceId,
        sourceLabel = event.sourceLabel,
        eventType = event.eventType.name,
        windowKey = event.windowKey,
        outcome = event.outcome.name,
        detail = event.detail,
        executedAtMillis = event.executedAtMillis
      )
    )
    if (retentionLimit > 0) {
      schedulerHistoryDao.trimToLimit(retentionLimit)
    }
    return id
  }

  override suspend fun clearAll() = schedulerHistoryDao.clearAll()

  private fun SchedulerExecutionEventEntity.toDomain() = SchedulerExecutionEventModel(
    id = id,
    sourceType = enumOrDefault(sourceType, SchedulerEventSource.SCHEDULE),
    sourceId = sourceId,
    sourceLabel = sourceLabel,
    eventType = enumOrDefault(eventType, SchedulerEventType.TRIGGERED),
    windowKey = windowKey,
    outcome = enumOrDefault(outcome, SchedulerEventOutcome.SUCCESS),
    detail = detail,
    executedAtMillis = executedAtMillis
  )
}

class LogRepository(private val logDao: LogDao) : LogRepositoryContract {
  override fun observeRecent(limit: Int): Flow<List<LogEntryModel>> =
    logDao.observeRecent(limit).map { list ->
      list.map {
        val tag = enumOrDefault(it.tag, LogTag.UI)
        val category = enumOrDefault(it.category, tag.toCategory())
        LogEntryModel(
          id = it.id,
          timestampMillis = it.timestampMillis,
          severity = enumOrDefault(it.severity, LogSeverity.INFO),
          tag = tag,
          message = it.message,
          category = category,
          component = it.component.ifBlank { tag.label },
          event = it.event.ifBlank { "log" },
          errorCode = it.errorCode?.takeIf { code -> code.isNotBlank() },
          diagnosticContext = it.diagnosticContext?.takeIf { ctx -> ctx.isNotBlank() }
        )
      }
    }

  override val count: Flow<Int> = logDao.observeCount()

  override suspend fun insert(entry: LogEntryModel, retentionLimit: Int) {
    logDao.insert(
      LogEntryEntity(
        timestampMillis = entry.timestampMillis,
        severity = entry.severity.name,
        tag = entry.tag.name,
        message = entry.message,
        category = entry.category.name,
        component = entry.component,
        event = entry.event,
        errorCode = entry.errorCode,
        diagnosticContext = entry.diagnosticContext
      )
    )
    if (retentionLimit > 0) {
      logDao.trimToLimit(retentionLimit)
    }
  }

  override suspend fun clearAll() = logDao.clearAll()
}

class StatsRepository(private val statsDao: StatsDao) : StatsRepositoryContract {
  override val recentDays: Flow<List<DailyStatModel>> = statsDao.observeRecentDays().map { list ->
    list.map { it.toDomain() }
  }

  override suspend fun getByDateIso(dateIso: String): DailyStatModel? =
    statsDao.getByDateIso(dateIso)?.toDomain()

  override suspend fun upsert(stat: DailyStatModel) {
    statsDao.upsert(
      DailyStatEntity(
        dateIso = stat.dateIso,
        bytesDownloaded = stat.bytesDownloaded.coerceAtLeast(0L),
        filesCompleted = stat.filesCompleted.coerceAtLeast(0),
        filesFailed = stat.filesFailed.coerceAtLeast(0),
        peakSpeedBps = stat.peakSpeedBps.coerceAtLeast(0L),
        avgSpeedSumBps = stat.avgSpeedSumBps.coerceAtLeast(0L),
        avgSpeedSamples = stat.avgSpeedSamples.coerceAtLeast(0),
        totalTransferDurationMillis = stat.totalTransferDurationMillis.coerceAtLeast(0L)
      )
    )
  }

  override suspend fun recordSpeedSample(dateIso: String, bytesPerSecond: Long) {
    if (bytesPerSecond <= 0L) return
    val current = statsDao.getByDateIso(dateIso)
    statsDao.upsert(
      DailyStatEntity(
        dateIso = dateIso,
        bytesDownloaded = current?.bytesDownloaded ?: 0L,
        filesCompleted = current?.filesCompleted ?: 0,
        filesFailed = current?.filesFailed ?: 0,
        peakSpeedBps = maxOf(current?.peakSpeedBps ?: 0L, bytesPerSecond),
        avgSpeedSumBps = (current?.avgSpeedSumBps ?: 0L) + bytesPerSecond,
        avgSpeedSamples = (current?.avgSpeedSamples ?: 0) + 1,
        totalTransferDurationMillis = current?.totalTransferDurationMillis ?: 0L
      )
    )
  }

  override suspend fun recordTransferOutcome(
    dateIso: String,
    bytesDelta: Long,
    completedDelta: Int,
    failedDelta: Int,
    durationMillisDelta: Long
  ) {
    val current = statsDao.getByDateIso(dateIso)
    statsDao.upsert(
      DailyStatEntity(
        dateIso = dateIso,
        bytesDownloaded = ((current?.bytesDownloaded ?: 0L) + bytesDelta).coerceAtLeast(0L),
        filesCompleted = ((current?.filesCompleted ?: 0) + completedDelta).coerceAtLeast(0),
        filesFailed = ((current?.filesFailed ?: 0) + failedDelta).coerceAtLeast(0),
        peakSpeedBps = current?.peakSpeedBps ?: 0L,
        avgSpeedSumBps = current?.avgSpeedSumBps ?: 0L,
        avgSpeedSamples = current?.avgSpeedSamples ?: 0,
        totalTransferDurationMillis = ((current?.totalTransferDurationMillis ?: 0L) + durationMillisDelta).coerceAtLeast(0L)
      )
    )
  }

  private fun DailyStatEntity.toDomain() = DailyStatModel(
    dateIso = dateIso,
    bytesDownloaded = bytesDownloaded,
    filesCompleted = filesCompleted,
    filesFailed = filesFailed,
    peakSpeedBps = peakSpeedBps,
    avgSpeedSumBps = avgSpeedSumBps,
    avgSpeedSamples = avgSpeedSamples,
    totalTransferDurationMillis = totalTransferDurationMillis
  )
}

class SettingsRepository(private val settingsDao: SettingsDao) : SettingsRepositoryContract {
  override val settings: Flow<AppSettings> = settingsDao.observeAll().map { rows ->
    val map = rows.associate { it.key to it.value }
    AppSettings(
      themeMode = map[KEY_THEME_MODE]?.let { enumOrDefault(it, ThemeMode.DARK) } ?: ThemeMode.DARK,
      accentPreset = map[KEY_ACCENT_PRESET]?.let { enumOrDefault(it, AccentPreset.CYAN) } ?: AccentPreset.CYAN,
      dynamicColor = map[KEY_DYNAMIC_COLOR]?.toBooleanStrictOrNull() ?: false,
      notificationsEnabled = map[KEY_NOTIFICATIONS_ENABLED]?.toBooleanStrictOrNull() ?: true,
      notifyDownloadStarted = map[KEY_NOTIFY_DL_STARTED]?.toBooleanStrictOrNull() ?: false,
      notifyDownloadCompleted = map[KEY_NOTIFY_DL_COMPLETED]?.toBooleanStrictOrNull() ?: true,
      notifyDownloadFailed = map[KEY_NOTIFY_DL_FAILED]?.toBooleanStrictOrNull() ?: true,
      notifyProxyDisconnected = map[KEY_NOTIFY_PROXY_DISCONNECTED]?.toBooleanStrictOrNull() ?: true,
      notifyProxySwitched = map[KEY_NOTIFY_PROXY_SWITCHED]?.toBooleanStrictOrNull() ?: true,
      notifyQueueCompleted = map[KEY_NOTIFY_QUEUE_COMPLETED]?.toBooleanStrictOrNull() ?: true,
      notifyScheduledDownloadStarted = map[KEY_NOTIFY_SCHEDULE_STARTED]?.toBooleanStrictOrNull() ?: true,
      maxConcurrentDownloads = map[KEY_MAX_CONCURRENT]?.toIntOrNull()?.coerceIn(1, 8) ?: 3,
      maxConcurrentDownloadsPerAccount = map[KEY_MAX_CONCURRENT_PER_ACCOUNT]?.toIntOrNull()?.coerceIn(0, 8) ?: 0,
      defaultChunkCeiling = map[KEY_CHUNK_CEILING]?.toIntOrNull()?.coerceIn(1, 16) ?: 4,
      globalMaxChunkRequests = map[KEY_GLOBAL_MAX_REQUESTS]?.toIntOrNull()?.coerceIn(2, 32) ?: 8,
      globalSpeedLimitKbps = map[KEY_GLOBAL_SPEED_KBPS]?.toIntOrNull()?.coerceAtLeast(0) ?: 0,
      retryMaxAttempts = map[KEY_RETRY_ATTEMPTS]?.toIntOrNull()?.coerceIn(0, 20) ?: 5,
      retryIntervalSeconds = map[KEY_RETRY_INTERVAL_SEC]?.toIntOrNull()?.coerceIn(5, 3600) ?: 30,
      retryBackoffMode = map[KEY_RETRY_BACKOFF]?.let { enumOrDefault(it, RetryBackoffMode.EXPONENTIAL) }
        ?: RetryBackoffMode.EXPONENTIAL,
      logRetentionLimit = map[KEY_LOG_RETENTION]?.toIntOrNull()?.coerceIn(100, 2000) ?: 500,
      autoFailoverProxy = map[KEY_AUTO_FAILOVER]?.toBooleanStrictOrNull() ?: true,
      proxySelectionStrategy = map[KEY_PROXY_STRATEGY]
        ?.let { enumOrDefault(it, ProxySelectionStrategy.AUTO_BEST) }
        ?: ProxySelectionStrategy.AUTO_BEST,
      proxyFailoverScope = map[KEY_PROXY_SCOPE]
        ?.let { enumOrDefault(it, ProxyFailoverScope.PREFER_TELEGRAM_ALLOW_FALLBACK) }
        ?: ProxyFailoverScope.PREFER_TELEGRAM_ALLOW_FALLBACK,
      preferredProxyGroup = map[KEY_PREFERRED_GROUP].orEmpty(),
      proxyRotationOnFailure = map[KEY_ROTATE_ON_FAILURE]?.toBooleanStrictOrNull() ?: true,
      proxyTimeoutThreshold = map[KEY_TIMEOUT_THRESHOLD]?.toIntOrNull()?.coerceIn(1, 10) ?: 2,
      proxyRotationIntervalMinutes = map[KEY_ROTATE_INTERVAL_MIN]?.toIntOrNull()?.coerceIn(0, 1440) ?: 0,
      proxyRotationDataMb = map[KEY_ROTATE_DATA_MB]?.toIntOrNull()?.coerceIn(0, 100_000) ?: 0,
      proxyCooldownSeconds = map[KEY_COOLDOWN_SEC]?.toIntOrNull()?.coerceIn(5, 300) ?: 20,
      requireWifiDefault = map[KEY_REQUIRE_WIFI]?.toBooleanStrictOrNull() ?: false,
      maxDailyTransferMb = map[KEY_MAX_DAILY_TRANSFER_MB]?.toIntOrNull()?.coerceIn(0, 1_000_000) ?: 0,
      minAvailableStorageMb = map[KEY_MIN_STORAGE_MB]?.toIntOrNull()?.coerceIn(0, 100_000) ?: 512,
      pauseOnBatterySaver = map[KEY_PAUSE_BATTERY_SAVER]?.toBooleanStrictOrNull() ?: true,
      resumeOnConnectivityRestored = map[KEY_RESUME_CONNECTIVITY]?.toBooleanStrictOrNull() ?: true,
      enforceRestrictedHoursPause = map[KEY_ENFORCE_RESTRICTED_HOURS]?.toBooleanStrictOrNull() ?: true,
      duplicatePolicy = map[KEY_DUPLICATE_POLICY]?.let { enumOrDefault(it, DuplicatePolicy.WARN) }
        ?: DuplicatePolicy.WARN,
      duplicateUseContentHash = map[KEY_DUPLICATE_HASH]?.toBooleanStrictOrNull() ?: true,
      priorityAgingMinutes = map[KEY_PRIORITY_AGING_MIN]?.toIntOrNull()?.coerceIn(0, 180) ?: 15,
      queuePaused = map[KEY_QUEUE_PAUSED]?.toBooleanStrictOrNull() ?: false,
      tunnelIpv6Enabled = map[KEY_TUNNEL_IPV6]?.toBooleanStrictOrNull() ?: true,
      tunnelPrimaryDns = map[KEY_TUNNEL_DNS_PRIMARY]?.takeIf { it.isNotBlank() } ?: "1.1.1.1",
      tunnelFallbackDns = map[KEY_TUNNEL_DNS_FALLBACK]?.takeIf { it.isNotBlank() } ?: "8.8.8.8",
      tunnelMtu = map[KEY_TUNNEL_MTU]?.toIntOrNull()?.coerceIn(1280, 1500) ?: 1420,
      lastActiveTunnelId = map[KEY_LAST_ACTIVE_TUNNEL_ID]?.toLongOrNull(),
      activePolicyHoldReasons = DownloadHoldReason.decodeSet(map[KEY_ACTIVE_POLICY_HOLD_REASONS]),
      lastDailyLimitHoldDateIso = map[KEY_LAST_DAILY_LIMIT_HOLD_DATE_ISO]?.takeIf { it.isNotBlank() }
    )
  }

  override suspend fun update(settings: AppSettings) {
    val entries = mutableListOf(
      AppSettingEntity(KEY_THEME_MODE, settings.themeMode.name),
      AppSettingEntity(KEY_ACCENT_PRESET, settings.accentPreset.name),
      AppSettingEntity(KEY_DYNAMIC_COLOR, settings.dynamicColor.toString()),
      AppSettingEntity(KEY_NOTIFICATIONS_ENABLED, settings.notificationsEnabled.toString()),
      AppSettingEntity(KEY_NOTIFY_DL_STARTED, settings.notifyDownloadStarted.toString()),
      AppSettingEntity(KEY_NOTIFY_DL_COMPLETED, settings.notifyDownloadCompleted.toString()),
      AppSettingEntity(KEY_NOTIFY_DL_FAILED, settings.notifyDownloadFailed.toString()),
      AppSettingEntity(KEY_NOTIFY_PROXY_DISCONNECTED, settings.notifyProxyDisconnected.toString()),
      AppSettingEntity(KEY_NOTIFY_PROXY_SWITCHED, settings.notifyProxySwitched.toString()),
      AppSettingEntity(KEY_NOTIFY_QUEUE_COMPLETED, settings.notifyQueueCompleted.toString()),
      AppSettingEntity(KEY_NOTIFY_SCHEDULE_STARTED, settings.notifyScheduledDownloadStarted.toString()),
      AppSettingEntity(KEY_MAX_CONCURRENT, settings.maxConcurrentDownloads.toString()),
      AppSettingEntity(KEY_MAX_CONCURRENT_PER_ACCOUNT, settings.maxConcurrentDownloadsPerAccount.coerceIn(0, 8).toString()),
      AppSettingEntity(KEY_CHUNK_CEILING, settings.defaultChunkCeiling.toString()),
      AppSettingEntity(KEY_GLOBAL_MAX_REQUESTS, settings.globalMaxChunkRequests.toString()),
      AppSettingEntity(KEY_GLOBAL_SPEED_KBPS, settings.globalSpeedLimitKbps.toString()),
      AppSettingEntity(KEY_RETRY_ATTEMPTS, settings.retryMaxAttempts.toString()),
      AppSettingEntity(KEY_RETRY_INTERVAL_SEC, settings.retryIntervalSeconds.coerceIn(5, 3600).toString()),
      AppSettingEntity(KEY_RETRY_BACKOFF, settings.retryBackoffMode.name),
      AppSettingEntity(KEY_LOG_RETENTION, settings.logRetentionLimit.toString()),
      AppSettingEntity(KEY_AUTO_FAILOVER, settings.autoFailoverProxy.toString()),
      AppSettingEntity(KEY_PROXY_STRATEGY, settings.proxySelectionStrategy.name),
      AppSettingEntity(KEY_PROXY_SCOPE, settings.proxyFailoverScope.name),
      AppSettingEntity(KEY_PREFERRED_GROUP, settings.preferredProxyGroup.trim()),
      AppSettingEntity(KEY_ROTATE_ON_FAILURE, settings.proxyRotationOnFailure.toString()),
      AppSettingEntity(KEY_TIMEOUT_THRESHOLD, settings.proxyTimeoutThreshold.coerceIn(1, 10).toString()),
      AppSettingEntity(KEY_ROTATE_INTERVAL_MIN, settings.proxyRotationIntervalMinutes.coerceIn(0, 1440).toString()),
      AppSettingEntity(KEY_ROTATE_DATA_MB, settings.proxyRotationDataMb.coerceIn(0, 100_000).toString()),
      AppSettingEntity(KEY_COOLDOWN_SEC, settings.proxyCooldownSeconds.coerceIn(5, 300).toString()),
      AppSettingEntity(KEY_REQUIRE_WIFI, settings.requireWifiDefault.toString()),
      AppSettingEntity(KEY_MAX_DAILY_TRANSFER_MB, settings.maxDailyTransferMb.coerceIn(0, 1_000_000).toString()),
      AppSettingEntity(KEY_MIN_STORAGE_MB, settings.minAvailableStorageMb.coerceIn(0, 100_000).toString()),
      AppSettingEntity(KEY_PAUSE_BATTERY_SAVER, settings.pauseOnBatterySaver.toString()),
      AppSettingEntity(KEY_RESUME_CONNECTIVITY, settings.resumeOnConnectivityRestored.toString()),
      AppSettingEntity(KEY_ENFORCE_RESTRICTED_HOURS, settings.enforceRestrictedHoursPause.toString()),
      AppSettingEntity(KEY_DUPLICATE_POLICY, settings.duplicatePolicy.name),
      AppSettingEntity(KEY_DUPLICATE_HASH, settings.duplicateUseContentHash.toString()),
      AppSettingEntity(KEY_PRIORITY_AGING_MIN, settings.priorityAgingMinutes.toString()),
      AppSettingEntity(KEY_QUEUE_PAUSED, settings.queuePaused.toString()),
      AppSettingEntity(KEY_TUNNEL_IPV6, settings.tunnelIpv6Enabled.toString()),
      AppSettingEntity(KEY_TUNNEL_DNS_PRIMARY, settings.tunnelPrimaryDns.ifBlank { "1.1.1.1" }),
      AppSettingEntity(KEY_TUNNEL_DNS_FALLBACK, settings.tunnelFallbackDns.ifBlank { "8.8.8.8" }),
      AppSettingEntity(KEY_TUNNEL_MTU, settings.tunnelMtu.coerceIn(1280, 1500).toString()),
      AppSettingEntity(KEY_LAST_ACTIVE_TUNNEL_ID, settings.lastActiveTunnelId?.toString().orEmpty()),
      AppSettingEntity(KEY_ACTIVE_POLICY_HOLD_REASONS, DownloadHoldReason.encodeSet(settings.activePolicyHoldReasons)),
      AppSettingEntity(KEY_LAST_DAILY_LIMIT_HOLD_DATE_ISO, settings.lastDailyLimitHoldDateIso.orEmpty())
    )
    settingsDao.putAll(entries)
  }

  companion object {
    private const val KEY_THEME_MODE = "theme_mode"
    private const val KEY_ACCENT_PRESET = "accent_preset"
    private const val KEY_DYNAMIC_COLOR = "dynamic_color"
    private const val KEY_NOTIFICATIONS_ENABLED = "notifications_enabled"
    private const val KEY_NOTIFY_DL_STARTED = "notify_download_started"
    private const val KEY_NOTIFY_DL_COMPLETED = "notify_download_completed"
    private const val KEY_NOTIFY_DL_FAILED = "notify_download_failed"
    private const val KEY_NOTIFY_PROXY_DISCONNECTED = "notify_proxy_disconnected"
    private const val KEY_NOTIFY_PROXY_SWITCHED = "notify_proxy_switched"
    private const val KEY_NOTIFY_QUEUE_COMPLETED = "notify_queue_completed"
    private const val KEY_NOTIFY_SCHEDULE_STARTED = "notify_scheduled_download_started"
    private const val KEY_MAX_CONCURRENT = "max_concurrent"
    private const val KEY_MAX_CONCURRENT_PER_ACCOUNT = "max_concurrent_per_account"
    private const val KEY_CHUNK_CEILING = "chunk_ceiling"
    private const val KEY_GLOBAL_MAX_REQUESTS = "global_max_requests"
    private const val KEY_GLOBAL_SPEED_KBPS = "global_speed_kbps"
    private const val KEY_RETRY_ATTEMPTS = "retry_attempts"
    private const val KEY_RETRY_INTERVAL_SEC = "retry_interval_seconds"
    private const val KEY_RETRY_BACKOFF = "retry_backoff"
    private const val KEY_LOG_RETENTION = "log_retention"
    private const val KEY_AUTO_FAILOVER = "auto_failover"
    private const val KEY_PROXY_STRATEGY = "proxy_selection_strategy"
    private const val KEY_PROXY_SCOPE = "proxy_failover_scope"
    private const val KEY_PREFERRED_GROUP = "preferred_proxy_group"
    private const val KEY_ROTATE_ON_FAILURE = "proxy_rotation_on_failure"
    private const val KEY_TIMEOUT_THRESHOLD = "proxy_timeout_threshold"
    private const val KEY_ROTATE_INTERVAL_MIN = "proxy_rotation_interval_minutes"
    private const val KEY_ROTATE_DATA_MB = "proxy_rotation_data_mb"
    private const val KEY_COOLDOWN_SEC = "proxy_cooldown_seconds"
    private const val KEY_REQUIRE_WIFI = "require_wifi"
    private const val KEY_MAX_DAILY_TRANSFER_MB = "max_daily_transfer_mb"
    private const val KEY_MIN_STORAGE_MB = "min_available_storage_mb"
    private const val KEY_PAUSE_BATTERY_SAVER = "pause_on_battery_saver"
    private const val KEY_RESUME_CONNECTIVITY = "resume_on_connectivity_restored"
    private const val KEY_ENFORCE_RESTRICTED_HOURS = "enforce_restricted_hours_pause"
    private const val KEY_DUPLICATE_POLICY = "duplicate_policy"
    private const val KEY_DUPLICATE_HASH = "duplicate_use_hash"
    private const val KEY_PRIORITY_AGING_MIN = "priority_aging_minutes"
    private const val KEY_QUEUE_PAUSED = "queue_paused"
    private const val KEY_TUNNEL_IPV6 = "tunnel_ipv6_enabled"
    private const val KEY_TUNNEL_DNS_PRIMARY = "tunnel_primary_dns"
    private const val KEY_TUNNEL_DNS_FALLBACK = "tunnel_fallback_dns"
    private const val KEY_TUNNEL_MTU = "tunnel_mtu"
    private const val KEY_LAST_ACTIVE_TUNNEL_ID = "last_active_tunnel_id"
    private const val KEY_ACTIVE_POLICY_HOLD_REASONS = "active_policy_hold_reasons"
    private const val KEY_LAST_DAILY_LIMIT_HOLD_DATE_ISO = "last_daily_limit_hold_date_iso"
  }
}
