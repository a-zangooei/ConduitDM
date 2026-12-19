package com.example.monitoring

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import com.example.data.repository.LogRepository
import com.example.domain.model.LogEntryModel
import com.example.domain.model.LogSeverity
import com.example.domain.model.LogTag
import com.example.domain.model.NetworkSnapshot
import com.example.security.LogRedactor
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * Observes real device network state via ConnectivityManager without polling.
 */
class NetworkMonitor(context: Context) {
  private val cm = context.applicationContext.getSystemService(Context.CONNECTIVITY_SERVICE)
    as ConnectivityManager

  private val _snapshot = MutableStateFlow(readCurrentSnapshot())
  val snapshot: StateFlow<NetworkSnapshot> = _snapshot.asStateFlow()

  private val callback = object : ConnectivityManager.NetworkCallback() {
    override fun onAvailable(network: Network) {
      _snapshot.value = readCurrentSnapshot()
    }

    override fun onLost(network: Network) {
      _snapshot.value = readCurrentSnapshot()
    }

    override fun onCapabilitiesChanged(network: Network, networkCapabilities: NetworkCapabilities) {
      _snapshot.value = readCurrentSnapshot()
    }
  }

  init {
    runCatching {
      val request = NetworkRequest.Builder()
        .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
        .build()
      cm.registerNetworkCallback(request, callback)
    }
  }

  fun refresh() {
    _snapshot.value = readCurrentSnapshot()
  }

  fun close() {
    runCatching { cm.unregisterNetworkCallback(callback) }
  }

  private fun readCurrentSnapshot(): NetworkSnapshot {
    val active = cm.activeNetwork ?: return NetworkSnapshot()
    val caps = cm.getNetworkCapabilities(active) ?: return NetworkSnapshot()
    val hasInternet = caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
    val isWifi = caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)
    val isCellular = caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR)
    val isEthernet = caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)
    val isVpn = caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)
    val isMetered = !caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)

    val label = when {
      !hasInternet -> "Offline"
      isVpn && isWifi -> "VPN · Wi-Fi"
      isVpn && isCellular -> "VPN · Cellular"
      isVpn -> "VPN"
      isWifi -> "Wi-Fi"
      isEthernet -> "Ethernet"
      isCellular -> "Cellular"
      else -> "Connected"
    }
    return NetworkSnapshot(
      isConnected = hasInternet,
      transportLabel = label,
      isMetered = isMetered,
      isWifi = isWifi
    )
  }
}

/**
 * Centralized structured logger that automatically scrubs sensitive values via LogRedactor
 * before persisting entries to Room.
 */
class ConduitLogger(
  private val logRepository: com.example.domain.repository.LogRepositoryContract,
  private val retentionLimitProvider: () -> Int = { 500 }
) {
  private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

  fun log(severity: LogSeverity, tag: LogTag, message: String) {
    val safeMessage = LogRedactor.redact(message)
    scope.launch {
      runCatching {
        logRepository.insert(
          entry = LogEntryModel(
            timestampMillis = System.currentTimeMillis(),
            severity = severity,
            tag = tag,
            message = safeMessage
          ),
          retentionLimit = retentionLimitProvider()
        )
      }
    }
  }

  fun info(tag: LogTag, message: String) = log(LogSeverity.INFO, tag, message)
  fun warn(tag: LogTag, message: String) = log(LogSeverity.WARN, tag, message)
  fun error(tag: LogTag, message: String) = log(LogSeverity.ERROR, tag, message)
  fun debug(tag: LogTag, message: String) = log(LogSeverity.DEBUG, tag, message)
}
