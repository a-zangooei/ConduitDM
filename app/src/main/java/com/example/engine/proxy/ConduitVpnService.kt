package com.example.engine.proxy

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.VpnService
import android.os.Build
import android.os.ParcelFileDescriptor
import android.util.Log
import androidx.core.app.NotificationCompat
import com.example.MainActivity
import com.example.domain.model.ProxyProtocol
import com.example.domain.model.TunnelNetworkConfig
import com.example.domain.model.TunnelState
import com.example.security.LogRedactor
import io.nekohasekai.libbox.CommandServer
import io.nekohasekai.libbox.CommandServerHandler
import io.nekohasekai.libbox.ConnectionOwner
import io.nekohasekai.libbox.InterfaceUpdateListener
import io.nekohasekai.libbox.Libbox
import io.nekohasekai.libbox.LocalDNSTransport
import io.nekohasekai.libbox.NetworkInterfaceIterator
import io.nekohasekai.libbox.Notification as LibboxNotification
import io.nekohasekai.libbox.OverrideOptions
import io.nekohasekai.libbox.PlatformInterface
import io.nekohasekai.libbox.SetupOptions
import io.nekohasekai.libbox.StringIterator
import io.nekohasekai.libbox.SystemProxyStatus
import io.nekohasekai.libbox.TunOptions
import io.nekohasekai.libbox.WIFIState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.io.File

/**
 * Shared in-process state bus updated by ConduitVpnService so UI and ViewModels
 * reflect actual service lifecycle transitions immediately.
 */
object TunnelRuntimeBus {
  private val _state = MutableStateFlow<TunnelState>(TunnelState.Stopped)
  val state: StateFlow<TunnelState> = _state.asStateFlow()

  fun update(next: TunnelState) {
    _state.value = next
  }

  fun isActive(): Boolean = when (_state.value) {
    is TunnelState.Starting, is TunnelState.Connected, is TunnelState.Stopping -> true
    else -> false
  }
}

/**
 * Embedded Android VpnService hosting the bundled libbox (sing-box) native tunnel engine.
 * - Routes ONLY Conduit DM traffic by default via addAllowedApplication(packageName).
 * - Dual-stack IPv4/IPv6 + user-configurable DNS.
 * - Protects outbound tunnel sockets with VpnService.protect(fd) to prevent routing loops.
 * - Never exposes sensitive credentials in notifications or logs.
 */
class ConduitVpnService : VpnService(), CommandServerHandler, PlatformInterface {

  private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
  private var commandServer: CommandServer? = null
  private var tunFd: ParcelFileDescriptor? = null
  private var activeNetworkConfig: TunnelNetworkConfig = TunnelNetworkConfig()
  private var activeLabel: String = "Conduit DM Tunnel"

  override fun onCreate() {
    super.onCreate()
    ensureNotificationChannel(this)
    initLibboxOnce()
  }

  override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
    when (intent?.action) {
      ACTION_STOP -> {
        stopTunnelAndSelf()
        return START_NOT_STICKY
      }
      ACTION_START -> {
        val profileId = intent.getLongExtra(EXTRA_PROFILE_ID, 0L)
        val label = intent.getStringExtra(EXTRA_LABEL).orEmpty().ifBlank { "Tunnel" }
        val server = intent.getStringExtra(EXTRA_SERVER).orEmpty()
        val protocolName = intent.getStringExtra(EXTRA_PROTOCOL).orEmpty()
        val protocol = runCatching { ProxyProtocol.valueOf(protocolName) }.getOrDefault(ProxyProtocol.VLESS)
        val configJson = intent.getStringExtra(EXTRA_CONFIG_JSON).orEmpty()
        val ipv6 = intent.getBooleanExtra(EXTRA_IPV6, true)
        val primaryDns = intent.getStringExtra(EXTRA_PRIMARY_DNS).orEmpty().ifBlank { "1.1.1.1" }
        val fallbackDns = intent.getStringExtra(EXTRA_FALLBACK_DNS).orEmpty().ifBlank { "8.8.8.8" }
        val mtu = intent.getIntExtra(EXTRA_MTU, 1420).coerceIn(1280, 1500)

        if (configJson.isBlank()) {
          TunnelRuntimeBus.update(TunnelState.Error("Tunnel configuration payload is missing.", profileId))
          stopSelf()
          return START_NOT_STICKY
        }

        activeLabel = label
        activeNetworkConfig = TunnelNetworkConfig(
          ipv6Enabled = ipv6,
          primaryDns = primaryDns,
          fallbackDns = fallbackDns,
          mtu = mtu,
          routeAllApps = false
        )

        startForeground(NOTIFICATION_ID, buildNotification("Starting $label…", activeNetworkConfig))
        TunnelRuntimeBus.update(TunnelState.Starting(profileId, label))

        serviceScope.launch {
          startBoxService(profileId, label, server, protocol, configJson)
        }
      }
      else -> {
        // Reconcile unexpected restart without active config.
        stopTunnelAndSelf()
      }
    }
    return START_NOT_STICKY
  }

  private fun initLibboxOnce() {
    synchronized(libboxLock) {
      if (libboxInitialized) return
      val rootDir = File(noBackupFilesDir, "singbox").apply { mkdirs() }
      val workDir = File(rootDir, "work").apply { mkdirs() }
      val tempDir = File(cacheDir, "singbox_tmp").apply { mkdirs() }
      val options = SetupOptions().apply {
        basePath = rootDir.absolutePath
        workingPath = workDir.absolutePath
        tempPath = tempDir.absolutePath
        fixAndroidStack = true
        logMaxLines = 200
        debug = false
      }
      runCatching {
        Libbox.setup(options)
        Libbox.setMemoryLimit(true)
        libboxInitialized = true
      }.onFailure { err ->
        Log.e(TAG, "libbox setup failed: ${err.javaClass.simpleName}")
      }
    }
  }

  private fun startBoxService(
    profileId: Long,
    label: String,
    server: String,
    protocol: ProxyProtocol,
    configJson: String
  ) {
    try {
      stopBoxResources()
      initLibboxOnce()
      if (!libboxInitialized) {
        throw IllegalStateException("Native libbox engine could not be initialized on this device.")
      }
      val serverHandle = Libbox.newCommandServer(this, this)
      serverHandle.checkConfig(configJson)
      serverHandle.start()
      val overrideOptions = OverrideOptions().apply {
        autoRedirect = false
      }
      serverHandle.startOrReloadService(configJson, overrideOptions)
      commandServer = serverHandle

      val connectedState = TunnelState.Connected(
        profileId = profileId,
        label = label,
        server = server,
        protocol = protocol,
        dualStack = activeNetworkConfig.ipv6Enabled,
        dnsSummary = activeNetworkConfig.dnsSummary(),
        connectedSinceMillis = System.currentTimeMillis()
      )
      TunnelRuntimeBus.update(connectedState)
      val nm = getSystemService(NotificationManager::class.java)
      nm?.notify(NOTIFICATION_ID, buildNotification("Connected: $label", activeNetworkConfig))
    } catch (e: Throwable) {
      val rawMsg = e.message?.ifBlank { e.javaClass.simpleName } ?: e.javaClass.simpleName
      val safeMsg = LogRedactor.redact(rawMsg).take(160)
      TunnelRuntimeBus.update(TunnelState.Error("Tunnel failed: $safeMsg", profileId))
      stopBoxResources()
      stopForegroundCompat()
      stopSelf()
    }
  }

  private fun stopTunnelAndSelf() {
    TunnelRuntimeBus.update(TunnelState.Stopping)
    stopBoxResources()
    TunnelRuntimeBus.update(TunnelState.Stopped)
    stopForegroundCompat()
    stopSelf()
  }

  private fun stopBoxResources() {
    runCatching { commandServer?.closeService() }
    runCatching { commandServer?.close() }
    commandServer = null
    runCatching { tunFd?.close() }
    tunFd = null
  }

  override fun onRevoke() {
    stopTunnelAndSelf()
    super.onRevoke()
  }

  override fun onDestroy() {
    stopBoxResources()
    if (TunnelRuntimeBus.isActive()) {
      TunnelRuntimeBus.update(TunnelState.Stopped)
    }
    serviceScope.cancel()
    super.onDestroy()
  }

  // ---- PlatformInterface ----

  override fun openTun(options: TunOptions): Int {
    val builder = Builder()
    val effectiveMtu = if (options.mtu in 1280..1500) options.mtu else activeNetworkConfig.mtu
    val plan = VpnBuilderConfigurator.createPlan(
      packageName = packageName,
      network = activeNetworkConfig.copy(mtu = effectiveMtu),
      label = activeLabel
    )
    VpnBuilderConfigurator.applyToBuilder(builder, plan)
    val pfd = builder.establish()
      ?: throw IllegalStateException("Android VpnService.Builder.establish() returned null.")
    tunFd?.let { runCatching { it.close() } }
    tunFd = pfd
    return pfd.fd
  }

  override fun autoDetectInterfaceControl(fd: Int) {
    // Critical: exclude outbound tunnel sockets from TUN capture to avoid routing loops.
    protect(fd)
  }

  override fun usePlatformAutoDetectInterfaceControl(): Boolean = true
  override fun includeAllNetworks(): Boolean = false
  override fun underNetworkExtension(): Boolean = false
  override fun useProcFS(): Boolean = Build.VERSION.SDK_INT < Build.VERSION_CODES.Q
  override fun clearDNSCache() = Unit
  override fun localDNSTransport(): LocalDNSTransport? = null
  override fun readWIFIState(): WIFIState? = null
  override fun systemCertificates(): StringIterator? = null
  override fun sendNotification(notification: LibboxNotification) = Unit
  override fun startDefaultInterfaceMonitor(listener: InterfaceUpdateListener) = Unit
  override fun closeDefaultInterfaceMonitor(listener: InterfaceUpdateListener) = Unit
  override fun getInterfaces(): NetworkInterfaceIterator? = null

  override fun findConnectionOwner(
    ipProtocol: Int,
    sourceAddress: String,
    sourcePort: Int,
    destinationAddress: String,
    destinationPort: Int
  ): ConnectionOwner {
    return ConnectionOwner().apply {
      userId = android.os.Process.myUid()
      androidPackageName = packageName
    }
  }

  // ---- CommandServerHandler ----

  override fun getSystemProxyStatus(): SystemProxyStatus =
    SystemProxyStatus().apply {
      available = false
      enabled = false
    }

  override fun serviceReload() = Unit

  override fun serviceStop() {
    stopTunnelAndSelf()
  }

  override fun setSystemProxyEnabled(isEnabled: Boolean) = Unit

  override fun writeDebugMessage(message: String) {
    // Suppress raw debug lines that might reference endpoint metadata.
  }

  private fun buildNotification(statusText: String, net: TunnelNetworkConfig): Notification {
    val openIntent = Intent(this, MainActivity::class.java).apply {
      flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
    }
    val contentPending = PendingIntent.getActivity(
      this,
      10,
      openIntent,
      PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
    )
    val stopIntent = Intent(this, ConduitVpnService::class.java).apply { action = ACTION_STOP }
    val stopPending = PendingIntent.getService(
      this,
      11,
      stopIntent,
      PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
    )
    val stackLabel = if (net.ipv6Enabled) "IPv4+IPv6" else "IPv4"
    return NotificationCompat.Builder(this, CHANNEL_ID)
      .setSmallIcon(android.R.drawable.ic_lock_lock)
      .setContentTitle("Conduit DM Tunnel")
      .setContentText("$statusText · $stackLabel · DNS ${net.dnsSummary()}")
      .setSubText("Conduit DM traffic only")
      .setOngoing(true)
      .setOnlyAlertOnce(true)
      .setContentIntent(contentPending)
      .addAction(android.R.drawable.ic_menu_close_clear_cancel, "Stop", stopPending)
      .build()
  }

  private fun stopForegroundCompat() {
    stopForeground(STOP_FOREGROUND_REMOVE)
  }

  companion object {
    private const val TAG = "ConduitVpnService"
    private const val CHANNEL_ID = "conduit_vpn_tunnel"
    private const val NOTIFICATION_ID = 5042

    const val ACTION_START = "com.example.action.VPN_START"
    const val ACTION_STOP = "com.example.action.VPN_STOP"

    const val EXTRA_PROFILE_ID = "profile_id"
    const val EXTRA_LABEL = "label"
    const val EXTRA_SERVER = "server"
    const val EXTRA_PROTOCOL = "protocol"
    const val EXTRA_CONFIG_JSON = "config_json"
    const val EXTRA_IPV6 = "ipv6"
    const val EXTRA_PRIMARY_DNS = "primary_dns"
    const val EXTRA_FALLBACK_DNS = "fallback_dns"
    const val EXTRA_MTU = "mtu"

    private val libboxLock = Any()
    @Volatile
    private var libboxInitialized = false

    fun ensureNotificationChannel(context: Context) {
      val manager = context.getSystemService(NotificationManager::class.java) ?: return
      if (manager.getNotificationChannel(CHANNEL_ID) == null) {
        val channel = NotificationChannel(
          CHANNEL_ID,
          "Embedded Tunnel",
          NotificationManager.IMPORTANCE_LOW
        ).apply {
          description = "Shows status of Conduit DM's per-app encrypted proxy tunnel."
        }
        manager.createNotificationChannel(channel)
      }
    }
  }
}
