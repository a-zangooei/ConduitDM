package com.example.monitoring

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.Build
import android.os.PowerManager
import com.example.domain.model.BatterySnapshot
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Observes real Android battery charging state, level, and Battery Saver (PowerManager) mode
 * without polling or requesting any extra permissions.
 */
class BatteryStatusMonitor(context: Context) {
  private val appContext = context.applicationContext
  private val powerManager = appContext.getSystemService(Context.POWER_SERVICE) as? PowerManager
  private val batteryManager = appContext.getSystemService(Context.BATTERY_SERVICE) as? BatteryManager

  private val _snapshot = MutableStateFlow(readCurrentSnapshot())
  val snapshot: StateFlow<BatterySnapshot> = _snapshot.asStateFlow()

  private var registered = false

  private val receiver = object : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
      _snapshot.value = readCurrentSnapshot(intent)
    }
  }

  init {
    runCatching {
      val filter = IntentFilter().apply {
        addAction(Intent.ACTION_BATTERY_CHANGED)
        addAction(Intent.ACTION_POWER_CONNECTED)
        addAction(Intent.ACTION_POWER_DISCONNECTED)
        addAction(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED)
      }
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        appContext.registerReceiver(receiver, filter, Context.RECEIVER_NOT_EXPORTED)
      } else {
        @Suppress("DEPRECATION")
        appContext.registerReceiver(receiver, filter)
      }
      registered = true
    }
  }

  fun refresh(): BatterySnapshot {
    val snap = readCurrentSnapshot()
    _snapshot.value = snap
    return snap
  }

  fun close() {
    if (registered) {
      runCatching { appContext.unregisterReceiver(receiver) }
      registered = false
    }
  }

  private fun readCurrentSnapshot(stickyIntent: Intent? = null): BatterySnapshot {
    val intent = stickyIntent?.takeIf { it.action == Intent.ACTION_BATTERY_CHANGED }
      ?: runCatching {
        appContext.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
      }.getOrNull()

    val status = intent?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
    val plugged = intent?.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) ?: 0
    val isCharging = status == BatteryManager.BATTERY_STATUS_CHARGING ||
      status == BatteryManager.BATTERY_STATUS_FULL ||
      plugged != 0 ||
      (batteryManager?.isCharging == true)

    val level = intent?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
    val scale = intent?.getIntExtra(BatteryManager.EXTRA_SCALE, -1) ?: -1
    val levelPercent = if (level >= 0 && scale > 0) {
      ((level * 100f) / scale.toFloat()).toInt().coerceIn(0, 100)
    } else {
      batteryManager?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
        ?.takeIf { it in 0..100 } ?: 100
    }

    val isPowerSaveMode = powerManager?.isPowerSaveMode ?: false
    return BatterySnapshot(
      isCharging = isCharging,
      levelPercent = levelPercent,
      isPowerSaveMode = isPowerSaveMode
    )
  }
}
