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
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Abstraction for launching/stopping the VPN service so startup synchronization can be tested
 * deterministically without JNI libbox sockets.
 */
interface TunnelServiceLauncher {
  fun prepareVpnIntent(context: Context): Intent? = runCatching { VpnService.prepare(context) }.getOrNull()
  fun startVpnService(context: Context, intent: Intent) {
    ContextCompat.startForegroundService(context, intent)
  }
  fun stopVpnService(context: Context, intent: Intent) {
    context.startService(intent)
  }
}

private object SystemTunnelServiceLauncher : TunnelServiceLauncher

/**
 * Embedded tunnel engine backed by net.clever-vpn:libbox-android:2.1.6
 * (sing-box core, GNU GPLv3) running inside ConduitVpnService.
 */
class SingBoxTunnelEngine(
  private val context: Context,
  private val proxyRepository: ProxyRepositoryContract,
  private val settingsRepository: SettingsRepositoryContract,
  private val secretCipher: SecretCipher,
  private val logger: ConduitLogger? = null,
  private val serviceLauncher: TunnelServiceLauncher = SystemTunnelServiceLauncher,
  private val startTimeoutMs: Long = DEFAULT_START_TIMEOUT_MS
) : TunnelEngine {

  private val startStopMutex = Mutex()
  private val libboxVersion: String = runCatching { Libbox.version() }.getOrDefault("2.1.6")

  private val _readiness = MutableStateFlow(
    EngineReadiness(
      name = "Embedded Tunnel Engine (libbox)",
      phaseLabel = "Operational",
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
  fun prepareVpnIntent(): Intent? = serviceLauncher.prepareVpnIntent(context)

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
    startStopMutex.withLock {
      if (profile.category != ProxyCategory.TUNNEL) {
        return@withLock Result.failure(IllegalArgumentException("Select a tunnel profile (VLESS, VMess, Shadowsocks, Trojan, Hysteria2, TUIC, or WireGuard)."))
      }
      val consentIntent = prepareVpnIntent()
      if (consentIntent != null) {
        TunnelRuntimeBus.update(TunnelState.PreparingPermission)
        return@withLock Result.failure(IllegalStateException("VPN permission is required before starting the tunnel."))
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
        return@withLock Result.failure(err)
      }

      val sessionToken = TunnelRuntimeBus.allocateSessionToken()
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
        putExtra(ConduitVpnService.EXTRA_SESSION_TOKEN, sessionToken)
      }

      TunnelRuntimeBus.update(TunnelState.Starting(profile.id, profile.label, sessionToken))

      val launchResult = runCatching {
        serviceLauncher.startVpnService(context, intent)
      }
      if (launchResult.isFailure) {
        val err = launchResult.exceptionOrNull()!!
        TunnelRuntimeBus.updateIfCurrentToken(
          sessionToken,
          TunnelState.Error("Unable to launch VPN service: ${err.javaClass.simpleName}", profile.id, sessionToken)
        )
        logger?.error(LogTag.PROXY, "Failed launching ConduitVpnService: ${err.javaClass.simpleName}")
        return@withLock Result.failure(err)
      }

      logger?.info(LogTag.PROXY, "Requested tunnel start (${profile.label}), awaiting service connection…")

      val terminalState: TunnelState? = try {
        withTimeoutOrNull(startTimeoutMs) {
          TunnelRuntimeBus.state.first { state ->
            when (state) {
              is TunnelState.Connected -> state.sessionToken == sessionToken && state.profileId == profile.id
              is TunnelState.Error -> state.sessionToken == sessionToken || state.sessionToken == 0L
              TunnelState.PreparingPermission,
              TunnelState.Stopped -> true
              is TunnelState.Starting -> state.sessionToken != sessionToken
              TunnelState.Stopping -> false
            }
          }
        }
      } catch (ce: CancellationException) {
        withContext(NonCancellable) {
          abortPendingStartLocked(profile.id, sessionToken, "Tunnel startup cancelled.")
        }
        throw ce
      }

      return@withLock when (terminalState) {
        is TunnelState.Connected -> {
          if (terminalState.sessionToken == sessionToken && terminalState.profileId == profile.id) {
            proxyRepository.setActiveTunnel(profile.id)
            settingsRepository.update(settings.copy(lastActiveTunnelId = profile.id))
            logger?.info(
              LogTag.PROXY,
              "Tunnel connected: ${profile.protocol.label} (${profile.label}), IPv6=${netConfig.ipv6Enabled}."
            )
            Result.success(Unit)
          } else {
            Result.failure(IllegalStateException("Tunnel startup superseded by another session."))
          }
        }
        is TunnelState.Error -> {
          proxyRepository.clearAllActiveTunnels()
          if (settings.lastActiveTunnelId != null) {
            settingsRepository.update(settings.copy(lastActiveTunnelId = null))
          }
          Result.failure(IllegalStateException(terminalState.reason))
        }
        TunnelState.PreparingPermission -> {
          proxyRepository.clearAllActiveTunnels()
          Result.failure(IllegalStateException("VPN permission is required or was revoked."))
        }
        TunnelState.Stopped -> {
          proxyRepository.clearAllActiveTunnels()
          Result.failure(IllegalStateException("Tunnel stopped or was revoked before connecting."))
        }
        is TunnelState.Starting -> {
          Result.failure(IllegalStateException("Tunnel startup superseded by another session."))
        }
        null -> {
          abortPendingStartLocked(
            profile.id,
            sessionToken,
            "Tunnel startup timed out after ${startTimeoutMs} ms."
          )
          Result.failure(IllegalStateException("Tunnel startup timed out after ${startTimeoutMs} ms."))
        }
        TunnelState.Stopping -> {
          Result.failure(IllegalStateException("Tunnel is stopping."))
        }
      }
    }
  }

  private suspend fun abortPendingStartLocked(profileId: Long, sessionToken: Long, reason: String) {
    val stopIntent = Intent(context, ConduitVpnService::class.java).apply {
      action = ConduitVpnService.ACTION_STOP
      putExtra(ConduitVpnService.EXTRA_SESSION_TOKEN, sessionToken)
    }
    runCatching { serviceLauncher.stopVpnService(context, stopIntent) }
    TunnelRuntimeBus.updateIfCurrentToken(
      sessionToken,
      TunnelState.Error(reason, profileId, sessionToken)
    )
    proxyRepository.clearAllActiveTunnels()
    val currentSettings = runCatching { settingsRepository.settings.first() }.getOrNull()
    if (currentSettings?.lastActiveTunnelId != null) {
      runCatching { settingsRepository.update(currentSettings.copy(lastActiveTunnelId = null)) }
    }
    logger?.warn(LogTag.PROXY, reason)
  }

  override suspend fun stopTunnel(): Result<Unit> = withContext(Dispatchers.IO) {
    startStopMutex.withLock {
      val currentToken = TunnelRuntimeBus.currentSessionToken() ?: 0L
      val intent = Intent(context, ConduitVpnService::class.java).apply {
        action = ConduitVpnService.ACTION_STOP
        if (currentToken > 0L) {
          putExtra(ConduitVpnService.EXTRA_SESSION_TOKEN, currentToken)
        }
      }
      runCatching { serviceLauncher.stopVpnService(context, intent) }
      TunnelRuntimeBus.update(TunnelState.Stopped)
      proxyRepository.clearAllActiveTunnels()
      val settings = settingsRepository.settings.first()
      if (settings.lastActiveTunnelId != null) {
        settingsRepository.update(settings.copy(lastActiveTunnelId = null))
      }
      logger?.info(LogTag.PROXY, "Stopped embedded tunnel service.")
      Result.success(Unit)
    }
  }

  override suspend fun reconcileAfterRestart() = withContext(Dispatchers.IO) {
    startStopMutex.withLock {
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

  companion object {
    const val DEFAULT_START_TIMEOUT_MS = 12_000L
  }
}
