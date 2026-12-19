package com.example.engine.proxy

import android.content.Context
import android.content.Intent
import android.net.VpnService
import androidx.core.content.ContextCompat
import com.example.domain.contracts.SecretCipher
import com.example.domain.engine.TunnelEngine
import com.example.domain.model.EngineReadiness
import com.example.domain.model.LogTag
import com.example.domain.model.ParsedProxyConfig
import com.example.domain.model.ProxyCategory
import com.example.domain.model.ProxyProfileModel
import com.example.domain.model.TunnelNetworkConfig
import com.example.domain.model.TunnelState
import com.example.domain.repository.ProxyRepositoryContract
import com.example.domain.repository.SettingsRepositoryContract
import com.example.domain.util.ProxyConfigCodec
import com.example.domain.util.SingBoxConfigBuilder
import com.example.monitoring.ConduitLogger
import io.nekohasekai.libbox.Libbox
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext

/**
 * Operational Phase 5 embedded tunnel engine backed by net.clever-vpn:libbox-android:2.1.6
 * (sing-box core, GNU GPLv3) running inside ConduitVpnService.
 */
class SingBoxTunnelEngine(
  private val context: Context,
  private val proxyRepository: ProxyRepositoryContract,
  private val settingsRepository: SettingsRepositoryContract,
  private val secretCipher: SecretCipher,
  private val logger: ConduitLogger? = null
) : TunnelEngine {

  private val libboxVersion: String = runCatching { Libbox.version() }.getOrDefault("2.1.6")

  private val _readiness = MutableStateFlow(
    EngineReadiness(
      name = "Embedded Tunnel Engine (libbox)",
      phaseLabel = "Phase 5 Active",
      isOperational = true,
      summary = "Bundled libbox $libboxVersion (16 KB aligned) supporting VLESS, VMess, Shadowsocks, Trojan, Hysteria2, TUIC, and WireGuard via per-app VpnService.",
      licenseNote = "GNU GPLv3 copyleft (net.clever-vpn:libbox-android:2.1.6)"
    )
  )
  override val readiness: StateFlow<EngineReadiness> = _readiness.asStateFlow()

  override val tunnelState: StateFlow<TunnelState> = TunnelRuntimeBus.state

  /**
   * Returns an Intent if Android VPN consent is required before starting, or null if already granted.
   */
  fun prepareVpnIntent(): Intent? = runCatching { VpnService.prepare(context) }.getOrNull()

  fun decodeProfileConfig(profile: ProxyProfileModel): Result<ParsedProxyConfig> {
    val encryptedConfig = profile.configEncrypted
    if (!encryptedConfig.isNullOrBlank()) {
      return secretCipher.decrypt(encryptedConfig).mapCatching { json ->
        ProxyConfigCodec.fromEncryptedJson(json).getOrThrow()
      }
    }
    val decryptedSecret = profile.secretEncrypted?.let { secretCipher.decrypt(it).getOrNull() }.orEmpty()
    if (decryptedSecret.contains("://")) {
      return ProxyConfigCodec.parseShareLink(decryptedSecret, profile.sourceType).map {
        it.copy(label = profile.label, groupName = profile.groupName)
      }
    }
    return Result.success(
      ParsedProxyConfig(
        label = profile.label,
        protocol = profile.protocol,
        host = profile.host,
        port = profile.port,
        username = profile.username,
        password = decryptedSecret,
        secret = decryptedSecret,
        groupName = profile.groupName,
        sourceType = profile.sourceType
      )
    )
  }

  fun validateTunnelConfig(
    profile: ProxyProfileModel,
    network: TunnelNetworkConfig
  ): Result<String> {
    val parsed = decodeProfileConfig(profile).getOrElse { return Result.failure(it) }
    val json = SingBoxConfigBuilder.buildConfigJson(parsed, network).getOrElse { return Result.failure(it) }
    // Verify with native libbox when running on Android; gracefully skip JNI check on JVM unit tests.
    runCatching { Libbox.checkConfig(json) }.onFailure { err ->
      if (err !is UnsatisfiedLinkError && err !is NoClassDefFoundError) {
        return Result.failure(IllegalArgumentException("sing-box rejected config: ${err.message ?: err.javaClass.simpleName}"))
      }
    }
    return Result.success(json)
  }

  override suspend fun startTunnel(profile: ProxyProfileModel): Result<Unit> = withContext(Dispatchers.IO) {
    if (profile.category != ProxyCategory.TUNNEL) {
      return@withContext Result.failure(IllegalArgumentException("Select a tunnel profile (VLESS, VMess, Shadowsocks, Trojan, Hysteria2, TUIC, or WireGuard)."))
    }
    val consentIntent = prepareVpnIntent()
    if (consentIntent != null) {
      TunnelRuntimeBus.update(TunnelState.PreparingPermission)
      return@withContext Result.failure(IllegalStateException("VPN permission is required before starting the tunnel."))
    }

    val settings = settingsRepository.settings.first()
    val netConfig = TunnelNetworkConfig(
      ipv6Enabled = settings.tunnelIpv6Enabled,
      primaryDns = settings.tunnelPrimaryDns,
      fallbackDns = settings.tunnelFallbackDns,
      mtu = settings.tunnelMtu,
      routeAllApps = false
    )

    val configJson = validateTunnelConfig(profile, netConfig).getOrElse { err ->
      TunnelRuntimeBus.update(TunnelState.Error(err.message ?: "Invalid tunnel config", profile.id))
      return@withContext Result.failure(err)
    }

    val intent = Intent(context, ConduitVpnService::class.java).apply {
      action = ConduitVpnService.ACTION_START
      putExtra(ConduitVpnService.EXTRA_PROFILE_ID, profile.id)
      putExtra(ConduitVpnService.EXTRA_LABEL, profile.label)
      putExtra(ConduitVpnService.EXTRA_SERVER, "${profile.host}:${profile.port}")
      putExtra(ConduitVpnService.EXTRA_PROTOCOL, profile.protocol.name)
      putExtra(ConduitVpnService.EXTRA_CONFIG_JSON, configJson)
      putExtra(ConduitVpnService.EXTRA_IPV6, netConfig.ipv6Enabled)
      putExtra(ConduitVpnService.EXTRA_PRIMARY_DNS, netConfig.primaryDns)
      putExtra(ConduitVpnService.EXTRA_FALLBACK_DNS, netConfig.fallbackDns)
      putExtra(ConduitVpnService.EXTRA_MTU, netConfig.mtu)
    }

    return@withContext runCatching {
      ContextCompat.startForegroundService(context, intent)
      proxyRepository.setActiveTunnel(profile.id)
      settingsRepository.update(settings.copy(lastActiveTunnelId = profile.id))
      logger?.info(LogTag.PROXY, "Requested tunnel start: ${profile.protocol.label} (${profile.label}), IPv6=${netConfig.ipv6Enabled}.")
      Unit
    }.onFailure { err ->
      TunnelRuntimeBus.update(TunnelState.Error("Unable to launch VPN service: ${err.javaClass.simpleName}", profile.id))
      logger?.error(LogTag.PROXY, "Failed launching ConduitVpnService: ${err.javaClass.simpleName}")
    }
  }

  override suspend fun stopTunnel(): Result<Unit> = withContext(Dispatchers.IO) {
    val intent = Intent(context, ConduitVpnService::class.java).apply {
      action = ConduitVpnService.ACTION_STOP
    }
    runCatching { context.startService(intent) }
    TunnelRuntimeBus.update(TunnelState.Stopped)
    proxyRepository.clearAllActiveTunnels()
    val settings = settingsRepository.settings.first()
    if (settings.lastActiveTunnelId != null) {
      settingsRepository.update(settings.copy(lastActiveTunnelId = null))
    }
    logger?.info(LogTag.PROXY, "Stopped embedded tunnel service.")
    Result.success(Unit)
  }

  override suspend fun reconcileAfterRestart() = withContext(Dispatchers.IO) {
    // Never leave stale "Active Tunnel" badges persisted after a process crash or device reboot.
    if (!TunnelRuntimeBus.isActive()) {
      proxyRepository.clearAllActiveTunnels()
      val settings = settingsRepository.settings.first()
      if (settings.lastActiveTunnelId != null) {
        settingsRepository.update(settings.copy(lastActiveTunnelId = null))
      }
      logger?.info(LogTag.PROXY, "Reconciled tunnel state after restart: Stopped.")
    }
  }
}
