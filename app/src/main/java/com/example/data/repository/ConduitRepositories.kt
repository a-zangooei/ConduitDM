package com.example.data.repository

import com.example.data.local.AccountDao
import com.example.data.local.AccountEntity
import com.example.data.local.ApiProfileDao
import com.example.data.local.ApiProfileEntity
import com.example.data.local.AppSettingEntity
import com.example.data.local.DailyStatEntity
import com.example.data.local.DownloadDao
import com.example.data.local.DownloadTaskEntity
import com.example.data.local.LogDao
import com.example.data.local.LogEntryEntity
import com.example.data.local.ProxyDao
import com.example.data.local.ProxyProfileEntity
import com.example.data.local.ScheduleDao
import com.example.data.local.ScheduleRuleEntity
import com.example.data.local.SettingsDao
import com.example.data.local.StatsDao
import com.example.domain.model.AccountAuthState
import com.example.domain.model.ApiCredentialProfile
import com.example.domain.model.AppSettings
import com.example.domain.model.DailyStatModel
import com.example.domain.model.DownloadPriority
import com.example.domain.model.DownloadStatus
import com.example.domain.model.DownloadTaskModel
import com.example.domain.model.LogEntryModel
import com.example.domain.model.LogSeverity
import com.example.domain.model.LogTag
import com.example.domain.model.ProxyCategory
import com.example.domain.model.ProxyHealthStatus
import com.example.domain.model.ProxyProfileModel
import com.example.domain.model.ProxyProtocol
import com.example.domain.model.RetryBackoffMode
import com.example.domain.model.ScheduleRuleModel
import com.example.domain.model.TelegramAccountModel
import com.example.domain.model.ThemeMode
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private inline fun <reified T : Enum<T>> enumOrDefault(name: String, default: T): T =
  runCatching { enumValueOf<T>(name) }.getOrDefault(default)

class AccountRepository(
  private val apiProfileDao: ApiProfileDao,
  private val accountDao: AccountDao
) {
  val apiProfiles: Flow<List<ApiCredentialProfile>> = apiProfileDao.observeAll().map { list ->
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

  val accounts: Flow<List<TelegramAccountModel>> = accountDao.observeAll().map { list ->
    list.map {
      TelegramAccountModel(
        id = it.id,
        label = it.label,
        maskedPhone = it.maskedPhone,
        credentialProfileId = it.credentialProfileId,
        authState = enumOrDefault(it.authState, AccountAuthState.AWAITING_ENGINE),
        isActive = it.isActive,
        sessionDirName = it.sessionDirName,
        createdAtMillis = it.createdAtMillis
      )
    }
  }

  suspend fun saveApiProfile(profile: ApiCredentialProfile): Long {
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

  suspend fun setActiveApiProfile(id: Long) = apiProfileDao.setActive(id)
  suspend fun deleteApiProfile(id: Long) = apiProfileDao.deleteById(id)

  suspend fun saveAccount(account: TelegramAccountModel): Long {
    val entity = AccountEntity(
      id = account.id,
      label = account.label,
      maskedPhone = account.maskedPhone,
      credentialProfileId = account.credentialProfileId,
      authState = account.authState.name,
      isActive = account.isActive,
      sessionDirName = account.sessionDirName,
      createdAtMillis = account.createdAtMillis
    )
    return if (account.id == 0L) accountDao.insert(entity)
    else {
      accountDao.update(entity)
      account.id
    }
  }

  suspend fun setActiveAccount(id: Long) = accountDao.setActive(id)
  suspend fun deleteAccount(id: Long) = accountDao.deleteById(id)
}

class DownloadRepository(private val downloadDao: DownloadDao) {
  val tasks: Flow<List<DownloadTaskModel>> = downloadDao.observeAll().map { list ->
    list.map { it.toDomain() }
  }

  suspend fun getById(id: Long): DownloadTaskModel? = downloadDao.getById(id)?.toDomain()

  suspend fun saveTask(task: DownloadTaskModel): Long {
    val now = System.currentTimeMillis()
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
      createdAtMillis = if (task.id == 0L) now else task.createdAtMillis,
      updatedAtMillis = now
    )
    return if (task.id == 0L) downloadDao.insert(entity)
    else {
      downloadDao.update(entity)
      task.id
    }
  }

  suspend fun updateStatus(id: Long, status: DownloadStatus, reason: String? = null) =
    downloadDao.updateStatus(id, status.name, System.currentTimeMillis(), reason)

  suspend fun updatePriority(id: Long, priority: DownloadPriority) =
    downloadDao.updatePriority(id, priority.name, System.currentTimeMillis())

  suspend fun retryTask(id: Long) =
    downloadDao.incrementRetry(id, DownloadStatus.QUEUED.name, System.currentTimeMillis())

  suspend fun deleteTask(id: Long) = downloadDao.deleteById(id)

  suspend fun clearFinished() = downloadDao.clearFinished()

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
    createdAtMillis = createdAtMillis,
    updatedAtMillis = updatedAtMillis
  )
}

class ProxyRepository(private val proxyDao: ProxyDao) {
  val proxies: Flow<List<ProxyProfileModel>> = proxyDao.observeAll().map { list ->
    list.map {
      ProxyProfileModel(
        id = it.id,
        label = it.label,
        category = enumOrDefault(it.category, ProxyCategory.TELEGRAM_PROXY),
        protocol = enumOrDefault(it.protocol, ProxyProtocol.SOCKS5),
        host = it.host,
        port = it.port,
        username = it.username,
        secretEncrypted = it.secretEncrypted,
        hasSecret = it.hasSecret,
        lastLatencyMs = it.lastLatencyMs,
        healthStatus = enumOrDefault(it.healthStatus, ProxyHealthStatus.UNTESTED),
        lastTestedAtMillis = it.lastTestedAtMillis,
        lastError = it.lastError,
        failoverPriority = it.failoverPriority,
        isEnabled = it.isEnabled,
        createdAtMillis = it.createdAtMillis
      )
    }
  }

  suspend fun saveProxy(proxy: ProxyProfileModel): Long {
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
      createdAtMillis = proxy.createdAtMillis
    )
    return if (proxy.id == 0L) proxyDao.insert(entity)
    else {
      proxyDao.update(entity)
      proxy.id
    }
  }

  suspend fun updateProbeResult(
    id: Long,
    status: ProxyHealthStatus,
    latencyMs: Long?,
    error: String?
  ) = proxyDao.updateProbeResult(id, status.name, latencyMs, System.currentTimeMillis(), error)

  suspend fun setEnabled(id: Long, enabled: Boolean) = proxyDao.setEnabled(id, enabled)

  suspend fun updatePriority(id: Long, priority: Int) = proxyDao.updatePriority(id, priority)

  suspend fun deleteProxy(id: Long) = proxyDao.deleteById(id)
}

class ScheduleRepository(private val scheduleDao: ScheduleDao) {
  val rules: Flow<List<ScheduleRuleModel>> = scheduleDao.observeAll().map { list ->
    list.map {
      ScheduleRuleModel(
        id = it.id,
        label = it.label,
        isEnabled = it.isEnabled,
        startMinuteOfDay = it.startMinuteOfDay,
        endMinuteOfDay = it.endMinuteOfDay,
        daysOfWeekMask = it.daysOfWeekMask,
        requireUnmeteredWifi = it.requireUnmeteredWifi,
        requireCharging = it.requireCharging,
        maxConcurrent = it.maxConcurrent,
        speedCapKbps = it.speedCapKbps,
        autoPauseOutsideWindow = it.autoPauseOutsideWindow,
        createdAtMillis = it.createdAtMillis
      )
    }
  }

  suspend fun saveRule(rule: ScheduleRuleModel): Long {
    val entity = ScheduleRuleEntity(
      id = rule.id,
      label = rule.label,
      isEnabled = rule.isEnabled,
      startMinuteOfDay = rule.startMinuteOfDay,
      endMinuteOfDay = rule.endMinuteOfDay,
      daysOfWeekMask = rule.daysOfWeekMask,
      requireUnmeteredWifi = rule.requireUnmeteredWifi,
      requireCharging = rule.requireCharging,
      maxConcurrent = rule.maxConcurrent,
      speedCapKbps = rule.speedCapKbps,
      autoPauseOutsideWindow = rule.autoPauseOutsideWindow,
      createdAtMillis = rule.createdAtMillis
    )
    return if (rule.id == 0L) scheduleDao.insert(entity)
    else {
      scheduleDao.update(entity)
      rule.id
    }
  }

  suspend fun setEnabled(id: Long, enabled: Boolean) = scheduleDao.setEnabled(id, enabled)
  suspend fun deleteRule(id: Long) = scheduleDao.deleteById(id)
}

class LogRepository(private val logDao: LogDao) {
  fun observeRecent(limit: Int = 500): Flow<List<LogEntryModel>> =
    logDao.observeRecent(limit).map { list ->
      list.map {
        LogEntryModel(
          id = it.id,
          timestampMillis = it.timestampMillis,
          severity = enumOrDefault(it.severity, LogSeverity.INFO),
          tag = enumOrDefault(it.tag, LogTag.UI),
          message = it.message
        )
      }
    }

  val count: Flow<Int> = logDao.observeCount()

  suspend fun insert(entry: LogEntryModel, retentionLimit: Int = 500) {
    logDao.insert(
      LogEntryEntity(
        timestampMillis = entry.timestampMillis,
        severity = entry.severity.name,
        tag = entry.tag.name,
        message = entry.message
      )
    )
    if (retentionLimit > 0) {
      logDao.trimToLimit(retentionLimit)
    }
  }

  suspend fun clearAll() = logDao.clearAll()
}

class StatsRepository(private val statsDao: StatsDao) {
  val recentDays: Flow<List<DailyStatModel>> = statsDao.observeRecentDays().map { list ->
    list.map {
      DailyStatModel(
        dateIso = it.dateIso,
        bytesDownloaded = it.bytesDownloaded,
        filesCompleted = it.filesCompleted,
        filesFailed = it.filesFailed
      )
    }
  }

  suspend fun upsert(stat: DailyStatModel) {
    statsDao.upsert(
      DailyStatEntity(
        dateIso = stat.dateIso,
        bytesDownloaded = stat.bytesDownloaded,
        filesCompleted = stat.filesCompleted,
        filesFailed = stat.filesFailed
      )
    )
  }
}

class SettingsRepository(private val settingsDao: SettingsDao) {
  val settings: Flow<AppSettings> = settingsDao.observeAll().map { rows ->
    val map = rows.associate { it.key to it.value }
    AppSettings(
      themeMode = map[KEY_THEME_MODE]?.let { enumOrDefault(it, ThemeMode.DARK) } ?: ThemeMode.DARK,
      dynamicColor = map[KEY_DYNAMIC_COLOR]?.toBooleanStrictOrNull() ?: false,
      maxConcurrentDownloads = map[KEY_MAX_CONCURRENT]?.toIntOrNull()?.coerceIn(1, 8) ?: 3,
      defaultChunkCeiling = map[KEY_CHUNK_CEILING]?.toIntOrNull()?.coerceIn(1, 16) ?: 4,
      globalSpeedLimitKbps = map[KEY_GLOBAL_SPEED_KBPS]?.toIntOrNull()?.coerceAtLeast(0) ?: 0,
      retryMaxAttempts = map[KEY_RETRY_ATTEMPTS]?.toIntOrNull()?.coerceIn(0, 20) ?: 5,
      retryBackoffMode = map[KEY_RETRY_BACKOFF]?.let { enumOrDefault(it, RetryBackoffMode.EXPONENTIAL) }
        ?: RetryBackoffMode.EXPONENTIAL,
      logRetentionLimit = map[KEY_LOG_RETENTION]?.toIntOrNull()?.coerceIn(100, 2000) ?: 500,
      autoFailoverProxy = map[KEY_AUTO_FAILOVER]?.toBooleanStrictOrNull() ?: true,
      requireWifiDefault = map[KEY_REQUIRE_WIFI]?.toBooleanStrictOrNull() ?: false
    )
  }

  suspend fun update(settings: AppSettings) {
    settingsDao.putAll(
      listOf(
        AppSettingEntity(KEY_THEME_MODE, settings.themeMode.name),
        AppSettingEntity(KEY_DYNAMIC_COLOR, settings.dynamicColor.toString()),
        AppSettingEntity(KEY_MAX_CONCURRENT, settings.maxConcurrentDownloads.toString()),
        AppSettingEntity(KEY_CHUNK_CEILING, settings.defaultChunkCeiling.toString()),
        AppSettingEntity(KEY_GLOBAL_SPEED_KBPS, settings.globalSpeedLimitKbps.toString()),
        AppSettingEntity(KEY_RETRY_ATTEMPTS, settings.retryMaxAttempts.toString()),
        AppSettingEntity(KEY_RETRY_BACKOFF, settings.retryBackoffMode.name),
        AppSettingEntity(KEY_LOG_RETENTION, settings.logRetentionLimit.toString()),
        AppSettingEntity(KEY_AUTO_FAILOVER, settings.autoFailoverProxy.toString()),
        AppSettingEntity(KEY_REQUIRE_WIFI, settings.requireWifiDefault.toString())
      )
    )
  }

  companion object {
    private const val KEY_THEME_MODE = "theme_mode"
    private const val KEY_DYNAMIC_COLOR = "dynamic_color"
    private const val KEY_MAX_CONCURRENT = "max_concurrent"
    private const val KEY_CHUNK_CEILING = "chunk_ceiling"
    private const val KEY_GLOBAL_SPEED_KBPS = "global_speed_kbps"
    private const val KEY_RETRY_ATTEMPTS = "retry_attempts"
    private const val KEY_RETRY_BACKOFF = "retry_backoff"
    private const val KEY_LOG_RETENTION = "log_retention"
    private const val KEY_AUTO_FAILOVER = "auto_failover"
    private const val KEY_REQUIRE_WIFI = "require_wifi"
  }
}
