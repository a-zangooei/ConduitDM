package com.example.domain.repository

import com.example.domain.model.ApiCredentialProfile
import com.example.domain.model.AppSettings
import com.example.domain.model.DailyStatModel
import com.example.domain.model.DownloadHistoryModel
import com.example.domain.model.DownloadPriority
import com.example.domain.model.DownloadStatus
import com.example.domain.model.DownloadTaskModel
import com.example.domain.model.LogEntryModel
import com.example.domain.model.ProxyHealthStatus
import com.example.domain.model.ProxyProfileModel
import com.example.domain.model.ScheduleRuleModel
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
  suspend fun saveTask(task: DownloadTaskModel): Long
  suspend fun updateStatus(id: Long, status: DownloadStatus, reason: String? = null)
  suspend fun updatePriority(id: Long, priority: DownloadPriority)
  suspend fun retryTask(id: Long)
  suspend fun deleteTask(id: Long)
  suspend fun clearFinished()
}

interface DownloadHistoryRepositoryContract {
  val history: Flow<List<DownloadHistoryModel>>
  suspend fun record(entry: DownloadHistoryModel): Long
  suspend fun deleteById(id: Long)
  suspend fun clearAll()
}

interface ProxyRepositoryContract {
  val proxies: Flow<List<ProxyProfileModel>>
  suspend fun saveProxy(proxy: ProxyProfileModel): Long
  suspend fun updateProbeResult(id: Long, status: ProxyHealthStatus, latencyMs: Long?, error: String?)
  suspend fun setEnabled(id: Long, enabled: Boolean)
  suspend fun updatePriority(id: Long, priority: Int)
  suspend fun deleteProxy(id: Long)
}

interface ScheduleRepositoryContract {
  val rules: Flow<List<ScheduleRuleModel>>
  suspend fun saveRule(rule: ScheduleRuleModel): Long
  suspend fun setEnabled(id: Long, enabled: Boolean)
  suspend fun deleteRule(id: Long)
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
}

interface SettingsRepositoryContract {
  val settings: Flow<AppSettings>
  suspend fun update(settings: AppSettings)
}
