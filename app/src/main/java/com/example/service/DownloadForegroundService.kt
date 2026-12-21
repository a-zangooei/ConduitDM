package com.example.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.example.ConduitApplication
import com.example.MainActivity
import com.example.domain.util.Formatters
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * Android 14+ compliant `dataSync` foreground service displaying live aggregate
 * download speed, active file count, and Pause All / Open controls.
 */
class DownloadForegroundService : Service() {

  private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

  override fun onCreate() {
    super.onCreate()
    ensureChannel()
  }

  override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
    val app = application as? ConduitApplication ?: run {
      stopSelf()
      return START_NOT_STICKY
    }

    when (intent?.action) {
      ACTION_PAUSE_ALL -> {
        serviceScope.launch {
          app.container.downloadEngine.pauseAll()
          stopServiceGracefully()
        }
        return START_NOT_STICKY
      }
      ACTION_STOP -> {
        stopServiceGracefully()
        return START_NOT_STICKY
      }
      else -> {
        if (app.container.storageMonitor.checkReadyOrError().isFailure) {
          app.container.logger.warn(
            com.example.domain.model.LogTag.STORAGE,
            "DownloadForegroundService stopped: storage permission required for Download/ConduitDM."
          )
          stopServiceGracefully()
          return START_NOT_STICKY
        }
        startAsForeground(buildNotification(activeCount = 1, bytesPerSec = 0L, progressPct = 0))
        observeProgress(app)
      }
    }
    return START_STICKY
  }

  private fun observeProgress(app: ConduitApplication) {
    serviceScope.launch {
      val manager = getSystemService(NotificationManager::class.java)
      while (isActive) {
        val active = app.container.downloadEngine.hasActiveDownloads.value
        val metrics = app.container.downloadEngine.liveMetrics.value
        val totalSpeed = metrics.values.sumOf { it.bytesPerSecond }
        val activeCount = metrics.values.count { it.activeChunkWorkers > 0 }.coerceAtLeast(if (active) 1 else 0)
        val totalChunks = metrics.values.sumOf { it.chunksTotal }
        val doneChunks = metrics.values.sumOf { it.chunksCompleted }
        val pct = if (totalChunks > 0) ((doneChunks * 100) / totalChunks).coerceIn(0, 100) else 0

        if (!active) {
          val pending = runCatching { app.container.downloadRepository.getPendingOrActiveTasks() }.getOrDefault(emptyList())
          if (pending.none { it.hasTelegramSource && it.status.name == "ACTIVE" }) {
            stopServiceGracefully()
            return@launch
          }
        }

        manager?.notify(NOTIFICATION_ID, buildNotification(activeCount, totalSpeed, pct))
        delay(600L)
      }
    }
  }

  private fun startAsForeground(notification: Notification) {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
      startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
    } else {
      startForeground(NOTIFICATION_ID, notification)
    }
  }

  private fun stopServiceGracefully() {
    stopForeground(STOP_FOREGROUND_REMOVE)
    stopSelf()
  }

  private fun buildNotification(activeCount: Int, bytesPerSec: Long, progressPct: Int): Notification {
    val openIntent = PendingIntent.getActivity(
      this,
      0,
      Intent(this, MainActivity::class.java).apply {
        flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
      },
      PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
    )
    val pauseIntent = PendingIntent.getService(
      this,
      1,
      Intent(this, DownloadForegroundService::class.java).apply { action = ACTION_PAUSE_ALL },
      PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
    )

    val speedLabel = if (bytesPerSec > 0L) "${Formatters.formatBytes(bytesPerSec)}/s" else "Preparing…"
    return NotificationCompat.Builder(this, CHANNEL_ID)
      .setSmallIcon(android.R.drawable.stat_sys_download)
      .setContentTitle("Conduit DM · $activeCount active download${if (activeCount == 1) "" else "s"}")
      .setContentText("$speedLabel · $progressPct%")
      .setProgress(100, progressPct, progressPct == 0)
      .setOngoing(true)
      .setOnlyAlertOnce(true)
      .setContentIntent(openIntent)
      .addAction(android.R.drawable.ic_media_pause, "Pause All", pauseIntent)
      .build()
  }

  private fun ensureChannel() {
    val manager = getSystemService(NotificationManager::class.java) ?: return
    val channel = NotificationChannel(
      CHANNEL_ID,
      "Active Telegram Downloads",
      NotificationManager.IMPORTANCE_LOW
    ).apply {
      description = "Shows real-time speed, chunk progress, and pause controls for active transfers."
    }
    manager.createNotificationChannel(channel)
  }

  override fun onDestroy() {
    serviceScope.cancel()
    super.onDestroy()
  }

  override fun onBind(intent: Intent?): IBinder? = null

  companion object {
    const val CHANNEL_ID = "conduit_downloads"
    const val NOTIFICATION_ID = 3042
    const val ACTION_START = "com.example.action.START_DOWNLOAD_SERVICE"
    const val ACTION_PAUSE_ALL = "com.example.action.PAUSE_ALL_DOWNLOADS"
    const val ACTION_STOP = "com.example.action.STOP_DOWNLOAD_SERVICE"

    fun startSafely(context: Context) {
      runCatching {
        val intent = Intent(context, DownloadForegroundService::class.java).apply {
          action = ACTION_START
        }
        ContextCompat.startForegroundService(context, intent)
      }
    }

    fun stopSafely(context: Context) {
      runCatching {
        context.stopService(Intent(context, DownloadForegroundService::class.java))
      }
    }
  }
}
