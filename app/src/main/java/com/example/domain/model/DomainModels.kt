package com.example.domain.model

enum class ThemeMode(val label: String) {
  SYSTEM("System"),
  DARK("Dark"),
  LIGHT("Light")
}

enum class AccentPreset(val label: String, val summary: String) {
  CYAN("Cyan-Teal", "Precision technical cyan"),
  INDIGO("Indigo", "Cool slate indigo"),
  EMERALD("Emerald", "High-contrast signal green"),
  AMBER("Amber", "Warm muted industrial amber")
}

enum class NotificationEventType(
  val label: String,
  val channelId: String,
  val defaultEnabled: Boolean
) {
  DOWNLOAD_STARTED("Download started", "conduit_events_downloads", false),
  DOWNLOAD_COMPLETED("Download completed", "conduit_events_downloads", true),
  DOWNLOAD_FAILED("Download failed", "conduit_events_downloads", true),
  QUEUE_COMPLETED("Queue completed", "conduit_events_downloads", true),
  PROXY_DISCONNECTED("Proxy disconnected", "conduit_events_proxy", true),
  PROXY_SWITCHED("Proxy switched", "conduit_events_proxy", true),
  SCHEDULED_DOWNLOAD_STARTED("Scheduled download started", "conduit_events_scheduler", true)
}

enum class StatsRange(val label: String) {
  DAILY("Daily"),
  WEEKLY("Weekly"),
  MONTHLY("Monthly")
}

enum class LogDateFilter(val label: String) {
  ALL("All dates"),
  TODAY("Today"),
  LAST_24H("Last 24h"),
  LAST_7D("Last 7d"),
  CUSTOM("Custom")
}

enum class LogExportFormat(val label: String, val extension: String, val mimeType: String) {
  PLAIN_TEXT("Plain Text (.log)", "log", "text/plain"),
  JSON("Structured JSON (.json)", "json", "application/json")
}

enum class RetryBackoffMode(val label: String) {
  EXPONENTIAL("Exponential"),
  LINEAR("Linear"),
  FIXED("Fixed")
}

enum class AccountAuthState(val label: String) {
  IDLE("Idle"),
  AWAITING_ENGINE("Awaiting TDLib Engine"),
  CODE_REQUIRED("Code Required"),
  PASSWORD_REQUIRED("2FA Required"),
  QR_WAITING("Awaiting QR Scan"),
  AUTHORIZED("Authorized"),
  LOGGED_OUT("Logged Out"),
  ERROR("Error")
}

enum class DownloadStatus(val label: String) {
  QUEUED("Queued"),
  PREPARING("Preparing"),
  ACTIVE("Active"),
  PAUSED("Paused"),
  VERIFYING("Verifying"),
  COMPLETED("Completed"),
  FAILED("Failed"),
  CANCELLED("Cancelled")
}

enum class DownloadHoldReason(val storageKey: String, val label: String) {
  BATTERY_SAVER("BATTERY_SAVER", "Battery Saver"),
  DAILY_LIMIT("DAILY_LIMIT", "Daily transfer limit"),
  SCHEDULE_WINDOW("SCHEDULE_WINDOW", "Outside schedule window"),
  CONDITION("CONDITION", "Connectivity / condition unmet"),
  PROXY_FAILOVER("PROXY_FAILOVER", "Proxy failover"),
  STORAGE_PERMISSION("STORAGE_PERMISSION", "Storage permission required");

  companion object {
    fun encodeSet(reasons: Set<DownloadHoldReason>): String =
      reasons.map { it.storageKey }.sorted().joinToString(",")

    fun decodeSet(raw: String?): Set<DownloadHoldReason> {
      if (raw.isNullOrBlank()) return emptySet()
      return raw.split(',')
        .mapNotNull { token ->
          val key = token.trim()
          entries.firstOrNull { it.storageKey == key || it.name == key }
        }
        .toSet()
    }
  }
}

enum class DownloadPriority(val label: String, val weight: Int) {
  LOW("Low", 0),
  NORMAL("Normal", 1),
  HIGH("High", 2),
  CRITICAL("Critical", 3)
}

enum class ProxyCategory(val label: String) {
  TELEGRAM_PROXY("Telegram Proxy"),
  TUNNEL("Embedded Tunnel")
}

enum class ProxyProtocol(val label: String, val category: ProxyCategory, val defaultPort: Int) {
  MTPROTO("MTProto", ProxyCategory.TELEGRAM_PROXY, 443),
  SOCKS5("SOCKS5", ProxyCategory.TELEGRAM_PROXY, 1080),
  HTTP("HTTP", ProxyCategory.TELEGRAM_PROXY, 8080),
  HTTPS("HTTPS", ProxyCategory.TELEGRAM_PROXY, 443),
  VLESS("VLESS", ProxyCategory.TUNNEL, 443),
  VMESS("VMess", ProxyCategory.TUNNEL, 443),
  SHADOWSOCKS("Shadowsocks", ProxyCategory.TUNNEL, 8388),
  TROJAN("Trojan", ProxyCategory.TUNNEL, 443),
  HYSTERIA2("Hysteria2", ProxyCategory.TUNNEL, 443),
  TUIC("TUIC", ProxyCategory.TUNNEL, 443),
  WIREGUARD("WireGuard", ProxyCategory.TUNNEL, 51820)
}

enum class ProxyHealthStatus(val label: String) {
  UNTESTED("Untested"),
  TESTING("Testing…"),
  REACHABLE("Proxy Reachable"),
  TELEGRAM_VERIFIED("Telegram Verified"),
  CONFIG_VALID("Config Valid"),
  UNREACHABLE("Unreachable"),
  ENGINE_PENDING("Engine Pending")
}

enum class ProxySelectionStrategy(val label: String, val summary: String) {
  AUTO_BEST("Auto Best Score", "Combines reliability, multi-sample latency, priority & group"),
  LOWEST_LATENCY("Lowest Latency", "Prefers lowest smoothed latency with sample confidence"),
  HIGHEST_RELIABILITY("Highest Reliability", "Prefers highest connection success rate"),
  MANUAL_PRIORITY("Manual Priority", "Follows explicit failover priority order"),
  PREFERRED_GROUP("Preferred Group", "Prefers profiles inside the configured group first")
}

enum class ProxyFailoverScope(val label: String, val summary: String) {
  PREFER_TELEGRAM_ALLOW_FALLBACK(
    "Prefer Telegram Proxies",
    "Use MTProto/SOCKS5/HTTP first; fall back to consented VPN tunnel if needed"
  ),
  TELEGRAM_ONLY(
    "Telegram Proxies Only",
    "Never switch into an embedded VPN tunnel automatically"
  ),
  UNIFIED_POOL(
    "Unified Pool",
    "Score enabled Telegram proxies and consented VPN tunnels together"
  )
}

enum class ProxyFailureKind(val label: String) {
  NONE("Healthy"),
  DNS_FAILURE("DNS Failure"),
  TIMEOUT("Timeout"),
  PROXY_UNREACHABLE("Proxy Unreachable"),
  TELEGRAM_UNREACHABLE("Telegram Unreachable"),
  TUNNEL_ERROR("Tunnel Error"),
  UNKNOWN("Unknown Failure")
}

enum class ProxyHealthEventType(val label: String) {
  HEALTH_CHECK("Health Probe"),
  CONNECTION_OPENED("Connected"),
  CONNECTION_FAILED("Connection Failed"),
  FAILOVER_SWITCH("Failover Switch"),
  ROTATION("Policy Rotation"),
  RECOVERY("Recovered")
}

enum class LogSeverity(val label: String, val level: Int) {
  DEBUG("DEBUG", 0),
  INFO("INFO", 1),
  WARN("WARN", 2),
  ERROR("ERROR", 3)
}

enum class LogCategory(val label: String) {
  APPLICATION("Application"),
  TELEGRAM("Telegram"),
  AUTHENTICATION("Authentication"),
  DOWNLOAD_ENGINE("Download Engine"),
  PROXY_ENGINE("Proxy Engine"),
  SCHEDULER("Scheduler"),
  STORAGE("Storage"),
  DATABASE("Database"),
  ANDROID_SERVICES("Android Services")
}

enum class LogTag(val label: String) {
  ENGINE("ENGINE"),
  DOWNLOAD("DOWNLOAD"),
  PROXY("PROXY"),
  SCHEDULER("SCHEDULER"),
  SECURITY("SECURITY"),
  STORAGE("STORAGE"),
  UI("UI");

  fun toCategory(): LogCategory = when (this) {
    ENGINE -> LogCategory.TELEGRAM
    DOWNLOAD -> LogCategory.DOWNLOAD_ENGINE
    PROXY -> LogCategory.PROXY_ENGINE
    SCHEDULER -> LogCategory.SCHEDULER
    SECURITY -> LogCategory.AUTHENTICATION
    STORAGE -> LogCategory.STORAGE
    UI -> LogCategory.APPLICATION
  }
}

data class EngineReadiness(
  val name: String,
  val phaseLabel: String,
  val isOperational: Boolean,
  val summary: String,
  val licenseNote: String
)

data class NetworkSnapshot(
  val isConnected: Boolean = false,
  val transportLabel: String = "Offline",
  val isMetered: Boolean = false,
  val isWifi: Boolean = false
)

data class StorageSnapshot(
  val directoryPath: String = "",
  val totalBytes: Long = 0L,
  val availableBytes: Long = 0L,
  val usedByAppBytes: Long = 0L,
  val fileCount: Int = 0
) {
  val usedBytes: Long get() = (totalBytes - availableBytes).coerceAtLeast(0L)
  val usedFraction: Float
    get() = if (totalBytes > 0L) (usedBytes.toFloat() / totalBytes.toFloat()).coerceIn(0f, 1f) else 0f
  val isLowSpace: Boolean
    get() = totalBytes > 0L && availableBytes < 512L * 1024L * 1024L
}

data class ManagedFileInfo(
  val name: String,
  val relativePath: String,
  val sizeBytes: Long,
  val lastModifiedMillis: Long,
  val extension: String,
  val category: DownloadCategory = DownloadCategory.OTHER,
  val isPartial: Boolean = false,
  val sha256Checksum: String? = null
)

data class AppSettings(
  val themeMode: ThemeMode = ThemeMode.DARK,
  val accentPreset: AccentPreset = AccentPreset.CYAN,
  val dynamicColor: Boolean = false,
  val notificationsEnabled: Boolean = true,
  val notifyDownloadStarted: Boolean = false,
  val notifyDownloadCompleted: Boolean = true,
  val notifyDownloadFailed: Boolean = true,
  val notifyProxyDisconnected: Boolean = true,
  val notifyProxySwitched: Boolean = true,
  val notifyQueueCompleted: Boolean = true,
  val notifyScheduledDownloadStarted: Boolean = true,
  val maxConcurrentDownloads: Int = 3,
  val maxConcurrentDownloadsPerAccount: Int = 0, // 0 = follow global cap; >0 enforces per-account cap
  val defaultChunkCeiling: Int = 4,
  val globalMaxChunkRequests: Int = 8,
  val globalSpeedLimitKbps: Int = 0, // 0 = unlimited
  val retryMaxAttempts: Int = 5,
  val retryIntervalSeconds: Int = 30,
  val retryBackoffMode: RetryBackoffMode = RetryBackoffMode.EXPONENTIAL,
  val logRetentionLimit: Int = 500,
  val autoFailoverProxy: Boolean = true,
  val proxySelectionStrategy: ProxySelectionStrategy = ProxySelectionStrategy.AUTO_BEST,
  val proxyFailoverScope: ProxyFailoverScope = ProxyFailoverScope.PREFER_TELEGRAM_ALLOW_FALLBACK,
  val preferredProxyGroup: String = "",
  val proxyRotationOnFailure: Boolean = true,
  val proxyTimeoutThreshold: Int = 2,
  val proxyRotationIntervalMinutes: Int = 0, // 0 = disabled by default
  val proxyRotationDataMb: Int = 0, // 0 = disabled by default
  val proxyCooldownSeconds: Int = 20,
  val requireWifiDefault: Boolean = false,
  val maxDailyTransferMb: Int = 0, // 0 = unlimited
  val minAvailableStorageMb: Int = 512,
  val pauseOnBatterySaver: Boolean = true,
  val resumeOnConnectivityRestored: Boolean = true,
  val enforceRestrictedHoursPause: Boolean = true,
  val duplicatePolicy: DuplicatePolicy = DuplicatePolicy.WARN,
  val duplicateUseContentHash: Boolean = true,
  val priorityAgingMinutes: Int = 15,
  val queuePaused: Boolean = false,
  val tunnelIpv6Enabled: Boolean = true,
  val tunnelPrimaryDns: String = "1.1.1.1",
  val tunnelFallbackDns: String = "8.8.8.8",
  val tunnelMtu: Int = 1420,
  val lastActiveTunnelId: Long? = null,
  val activePolicyHoldReasons: Set<DownloadHoldReason> = emptySet(),
  val lastDailyLimitHoldDateIso: String? = null
) {
  fun isNotificationEnabled(type: NotificationEventType): Boolean {
    if (!notificationsEnabled) return false
    return when (type) {
      NotificationEventType.DOWNLOAD_STARTED -> notifyDownloadStarted
      NotificationEventType.DOWNLOAD_COMPLETED -> notifyDownloadCompleted
      NotificationEventType.DOWNLOAD_FAILED -> notifyDownloadFailed
      NotificationEventType.QUEUE_COMPLETED -> notifyQueueCompleted
      NotificationEventType.PROXY_DISCONNECTED -> notifyProxyDisconnected
      NotificationEventType.PROXY_SWITCHED -> notifyProxySwitched
      NotificationEventType.SCHEDULED_DOWNLOAD_STARTED -> notifyScheduledDownloadStarted
    }
  }
}

data class ApiCredentialProfile(
  val id: Long = 0,
  val label: String,
  val apiId: Int,
  val apiHashEncrypted: String,
  val apiHashMasked: String,
  val isActive: Boolean = false,
  val createdAtMillis: Long = System.currentTimeMillis()
)

data class TelegramAccountModel(
  val id: Long = 0,
  val label: String,
  val maskedPhone: String,
  val credentialProfileId: Long?,
  val authState: AccountAuthState = AccountAuthState.AWAITING_ENGINE,
  val isActive: Boolean = false,
  val sessionDirName: String,
  val dbKeyEncrypted: String? = null,
  val useTestDc: Boolean = false,
  val telegramUserId: Long? = null,
  val displayName: String? = null,
  val username: String? = null,
  val lastConnectionState: TelegramConnectionState = TelegramConnectionState.DISCONNECTED,
  val lastConnectedAtMillis: Long? = null,
  val createdAtMillis: Long = System.currentTimeMillis()
)

data class DownloadTaskModel(
  val id: Long = 0,
  val accountId: Long? = null,
  val fileName: String,
  val mimeType: String = "application/octet-stream",
  val sourceReference: String = "",
  val totalBytes: Long = 0L,
  val downloadedBytes: Long = 0L,
  val status: DownloadStatus = DownloadStatus.QUEUED,
  val priority: DownloadPriority = DownloadPriority.NORMAL,
  val chunkLimit: Int = 4,
  val speedLimitKbps: Int = 0,
  val retryCount: Int = 0,
  val maxRetries: Int = 5,
  val destinationRelativePath: String = "",
  val sha256Checksum: String? = null,
  val failureReason: String? = null,
  val policyHoldReasons: Set<DownloadHoldReason> = emptySet(),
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
  val category: DownloadCategory = DownloadCategory.OTHER,
  val queuedAtMillis: Long = System.currentTimeMillis(),
  val startedAtMillis: Long? = null,
  val exportedSafUri: String? = null,
  val createdAtMillis: Long = System.currentTimeMillis(),
  val updatedAtMillis: Long = System.currentTimeMillis()
) {
  val progressFraction: Float
    get() = if (totalBytes > 0L) (downloadedBytes.toFloat() / totalBytes.toFloat()).coerceIn(0f, 1f) else 0f

  val hasTelegramSource: Boolean
    get() = !remoteFileId.isNullOrBlank() || (telegramFileId != null && telegramFileId != 0)

  val isHeldByPolicy: Boolean
    get() = status == DownloadStatus.PAUSED && policyHoldReasons.isNotEmpty()
}

data class ProxyProfileModel(
  val id: Long = 0,
  val label: String,
  val category: ProxyCategory,
  val protocol: ProxyProtocol,
  val host: String,
  val port: Int,
  val username: String = "",
  val secretEncrypted: String? = null,
  val hasSecret: Boolean = false,
  val lastLatencyMs: Long? = null,
  val healthStatus: ProxyHealthStatus = ProxyHealthStatus.UNTESTED,
  val lastTestedAtMillis: Long? = null,
  val lastError: String? = null,
  val failoverPriority: Int = 100,
  val isEnabled: Boolean = true,
  val groupName: String = "Default",
  val sourceType: ProxySourceType = ProxySourceType.MANUAL,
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
  val lastFailureKind: ProxyFailureKind = ProxyFailureKind.NONE,
  val createdAtMillis: Long = System.currentTimeMillis(),
  val updatedAtMillis: Long = System.currentTimeMillis()
) {
  val successRatePercent: Int
    get() = if (totalConnections <= 0) 0
    else ((successfulConnections * 100.0) / totalConnections.toDouble()).toInt().coerceIn(0, 100)
}

data class ProxyHealthEventModel(
  val id: Long = 0L,
  val proxyId: Long,
  val proxyLabel: String,
  val eventType: ProxyHealthEventType,
  val failureKind: ProxyFailureKind = ProxyFailureKind.NONE,
  val reachabilityOk: Boolean = false,
  val telegramOk: Boolean = false,
  val latencyMs: Long? = null,
  val transferredBytesDelta: Long = 0L,
  val detail: String = "",
  val timestampMillis: Long = System.currentTimeMillis()
)

enum class ProxyFailoverPhase(val label: String) {
  IDLE("Direct / Standby"),
  ACTIVE_VERIFIED("Telegram Verified"),
  ACTIVE_REACHABLE_ONLY("Proxy Reachable Only"),
  HOLDING_TRANSFERS("Holding Transfers"),
  SWITCHING("Switching Proxy…"),
  VERIFYING_TELEGRAM("Verifying Telegram…"),
  EXHAUSTED("No Healthy Proxy")
}

enum class TunnelVerificationStatus(val label: String) {
  UNVERIFIED("Unverified"),
  CONFIG_VALID("Config Valid"),
  STARTING_TUNNEL("Starting Tunnel…"),
  TUNNEL_CONNECTED_VERIFYING("Tunnel Connected · Verifying Telegram…"),
  VERIFIED("Telegram Verified"),
  TELEGRAM_UNREACHABLE("Telegram Unreachable"),
  TIMED_OUT("Verification Timed Out"),
  FAILED("Verification Failed")
}

data class ProxyFailoverState(
  val phase: ProxyFailoverPhase = ProxyFailoverPhase.IDLE,
  val activeProxyId: Long? = null,
  val activeProxyLabel: String? = null,
  val activeCategory: ProxyCategory? = null,
  val reachabilityOk: Boolean = false,
  val telegramVerified: Boolean = false,
  val verificationStatus: TunnelVerificationStatus = TunnelVerificationStatus.UNVERIFIED,
  val activeTunnelSessionToken: Long? = null,
  val smoothedLatencyMs: Long? = null,
  val activeSessionStartedMillis: Long? = null,
  val bytesSinceLastRotation: Long = 0L,
  val rotationCount: Int = 0,
  val lastRotationReason: String? = null,
  val lastRotationAtMillis: Long? = null,
  val lastError: String? = null,
  val isHoldingDownloads: Boolean = false
)

data class TwoStageProbeResult(
  val reachabilityOk: Boolean,
  val dnsResolvedOk: Boolean,
  val telegramOk: Boolean,
  val latencyMs: Long? = null,
  val failureKind: ProxyFailureKind = ProxyFailureKind.NONE,
  val reason: String? = null,
  val note: String? = null,
  val verificationStatus: TunnelVerificationStatus = when {
    telegramOk -> TunnelVerificationStatus.VERIFIED
    failureKind == ProxyFailureKind.TIMEOUT -> TunnelVerificationStatus.TIMED_OUT
    failureKind == ProxyFailureKind.TELEGRAM_UNREACHABLE -> TunnelVerificationStatus.TELEGRAM_UNREACHABLE
    failureKind != ProxyFailureKind.NONE -> TunnelVerificationStatus.FAILED
    reachabilityOk -> TunnelVerificationStatus.CONFIG_VALID
    else -> TunnelVerificationStatus.UNVERIFIED
  },
  val verifiedSessionToken: Long? = null
)

data class ScheduleRuleModel(
  val id: Long = 0,
  val label: String,
  val isEnabled: Boolean = true,
  val scheduleType: ScheduleType = ScheduleType.WEEKLY,
  val startMinuteOfDay: Int = 60,   // 01:00
  val endMinuteOfDay: Int = 360,    // 06:00
  val daysOfWeekMask: Int = 0b1111111, // bit 0 = Mon .. bit 6 = Sun
  val oneTimeTriggerMillis: Long? = null,
  val repeatIntervalMinutes: Int = 60,
  val timezoneId: String = java.util.TimeZone.getDefault().id,
  val networkMode: ScheduleNetworkMode = ScheduleNetworkMode.WIFI_ONLY,
  val requireUnmeteredWifi: Boolean = true,
  val requireCharging: Boolean = false,
  val minStorageMb: Int = 512,
  val maxDailyTransferMb: Int = 0,
  val maxConcurrent: Int = 2,
  val speedCapKbps: Int = 0,
  val autoPauseOutsideWindow: Boolean = true,
  val nextRunAtMillis: Long? = null,
  val lastTriggeredAtMillis: Long? = null,
  val lastExecutedWindowKey: String? = null,
  val createdAtMillis: Long = System.currentTimeMillis()
)

data class LogEntryModel(
  val id: Long = 0,
  val timestampMillis: Long = System.currentTimeMillis(),
  val severity: LogSeverity,
  val tag: LogTag,
  val message: String,
  val category: LogCategory = tag.toCategory(),
  val component: String = tag.label,
  val event: String = "log",
  val errorCode: String? = null,
  val diagnosticContext: String? = null
)

data class DailyStatModel(
  val dateIso: String,
  val bytesDownloaded: Long = 0L,
  val filesCompleted: Int = 0,
  val filesFailed: Int = 0,
  val peakSpeedBps: Long = 0L,
  val avgSpeedSumBps: Long = 0L,
  val avgSpeedSamples: Int = 0,
  val totalTransferDurationMillis: Long = 0L
) {
  val averageSpeedBps: Long
    get() = if (avgSpeedSamples > 0) avgSpeedSumBps / avgSpeedSamples else 0L
}

data class DownloadHistoryModel(
  val id: Long = 0,
  val taskId: Long? = null,
  val fileName: String,
  val totalBytes: Long = 0L,
  val finalStatus: DownloadStatus,
  val destinationRelativePath: String = "",
  val sha256Checksum: String? = null,
  val durationMillis: Long = 0L,
  val completedAtMillis: Long = System.currentTimeMillis()
)

sealed interface ProbeResult {
  data class Reachable(val latencyMs: Long, val note: String? = null) : ProbeResult
  data class TelegramVerified(val latencyMs: Long) : ProbeResult
  data class ConfigValid(val latencyMs: Long? = null, val note: String = "") : ProbeResult
  data class Unreachable(val reason: String) : ProbeResult
  data class PendingEngine(val message: String) : ProbeResult
}

enum class ProxySourceType(val label: String) {
  MANUAL("Manual"),
  SHARE_LINK("Share Link"),
  CLIPBOARD("Clipboard"),
  QR_CODE("QR Code"),
  FILE_IMPORT("Config File"),
  SUBSCRIPTION("Subscription")
}

enum class ProxyExportMode(val label: String) {
  REDACTED_SUMMARY("Redacted Summary"),
  FULL_CREDENTIALS("Full Credentials")
}

data class ParsedProxyConfig(
  val label: String = "",
  val protocol: ProxyProtocol,
  val host: String,
  val port: Int,
  val username: String = "",
  val password: String = "",
  val secret: String = "",
  val uuid: String = "",
  val cipher: String = "",
  val alterId: Int = 0,
  val tlsEnabled: Boolean = false,
  val serverName: String = "",
  val alpn: String = "",
  val fingerprint: String = "",
  val allowInsecure: Boolean = false,
  val transportType: String = "tcp",
  val transportPath: String = "",
  val transportHost: String = "",
  val serviceName: String = "",
  val flow: String = "",
  val realityPublicKey: String = "",
  val realityShortId: String = "",
  val obfsType: String = "",
  val obfsPassword: String = "",
  val congestionControl: String = "bbr",
  val udpRelayMode: String = "native",
  val wgPrivateKey: String = "",
  val wgPeerPublicKey: String = "",
  val wgPreSharedKey: String = "",
  val wgLocalAddress: String = "10.0.0.2/32",
  val wgMtu: Int = 1420,
  val wgReserved: String = "",
  val groupName: String = "Default",
  val rawSourceUri: String = "",
  val sourceType: ProxySourceType = ProxySourceType.MANUAL
) {
  val category: ProxyCategory
    get() = protocol.category

  fun hasAnySecret(): Boolean =
    password.isNotBlank() ||
      secret.isNotBlank() ||
      uuid.isNotBlank() ||
      wgPrivateKey.isNotBlank() ||
      wgPreSharedKey.isNotBlank()

  fun toNonSensitiveSummary(): String = when (protocol) {
    ProxyProtocol.MTPROTO -> "MTProto · ${host}:${port}"
    ProxyProtocol.SOCKS5, ProxyProtocol.HTTP, ProxyProtocol.HTTPS ->
      buildList {
        add(protocol.label)
        if (username.isNotBlank()) add("auth")
        if (tlsEnabled) add("TLS")
      }.joinToString(" · ")
    ProxyProtocol.VLESS, ProxyProtocol.VMESS, ProxyProtocol.TROJAN ->
      buildList {
        add(transportType.ifBlank { "tcp" }.uppercase())
        when {
          realityPublicKey.isNotBlank() -> add("REALITY")
          tlsEnabled -> add("TLS")
        }
        if (serverName.isNotBlank()) add("SNI $serverName")
      }.joinToString(" · ")
    ProxyProtocol.SHADOWSOCKS -> "Cipher ${cipher.ifBlank { "aes-256-gcm" }}"
    ProxyProtocol.HYSTERIA2 ->
      buildList {
        add("QUIC/TLS")
        if (obfsType.isNotBlank()) add("Obfs $obfsType")
        if (serverName.isNotBlank()) add("SNI $serverName")
      }.joinToString(" · ")
    ProxyProtocol.TUIC -> "QUIC/TLS · ${congestionControl.ifBlank { "bbr" }}/${udpRelayMode.ifBlank { "native" }}"
    ProxyProtocol.WIREGUARD -> "MTU $wgMtu · ${wgLocalAddress.ifBlank { "10.0.0.2/32" }}"
  }
}

data class SubscriptionPreviewItem(
  val id: Int,
  val rawLine: String,
  val config: ParsedProxyConfig?,
  val isValid: Boolean,
  val errorReason: String? = null,
  val isSelected: Boolean = isValid
)

data class TunnelNetworkConfig(
  val ipv6Enabled: Boolean = true,
  val primaryDns: String = "1.1.1.1",
  val fallbackDns: String = "8.8.8.8",
  val mtu: Int = 1420,
  val routeAllApps: Boolean = false
) {
  fun dnsSummary(): String =
    if (fallbackDns.isNotBlank() && fallbackDns != primaryDns) "$primaryDns, $fallbackDns"
    else primaryDns
}

sealed interface TunnelState {
  data object Stopped : TunnelState
  data object PreparingPermission : TunnelState
  data class Starting(
    val profileId: Long,
    val label: String,
    val sessionToken: Long = 0L
  ) : TunnelState
  data class Connected(
    val profileId: Long,
    val label: String,
    val server: String,
    val protocol: ProxyProtocol,
    val dualStack: Boolean,
    val dnsSummary: String,
    val connectedSinceMillis: Long = System.currentTimeMillis(),
    val sessionToken: Long = 0L
  ) : TunnelState
  data object Stopping : TunnelState
  data class Error(
    val reason: String,
    val profileId: Long? = null,
    val sessionToken: Long = 0L
  ) : TunnelState
}

