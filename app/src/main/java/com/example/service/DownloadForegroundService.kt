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
import com.example.R
import com.example.domain.util.AggregateDownloadProgress
import com.example.domain.util.DownloadProgressCalculator
import com.example.domain.util.Formatters
import com.example.ui.navigation.ConduitRoutes
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * Android 14+ compliant `dataSync` foreground service displaying live aggregate
 * byte-based download progress, speed, and Pause All / Open Downloads controls.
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
          val state = app.container.storageMonitor.accessState.value
          app.container.logger.warn(
            com.example.domain.model.LogTag.STORAGE,
            "DownloadForegroundService stopped: storage unavailable for Download/ConduitDM."
          )
          app.container.notificationCoordinator.notifyStorageAccessLost(state, hadActiveDownloads = true)
          serviceScope.launch {
            runCatching { app.container.downloadEngine.onStorageAccessRevoked() }
          }
          stopServiceGracefully()
          return START_NOT_STICKY
        }
        val initialAggregate = DownloadProgressCalculator.computeAggregate(
          metricsList = app.container.downloadEngine.liveMetrics.value.values,
          hasActiveFallback = true
        )
        startAsForeground(buildNotification(initialAggregate))
        observeProgress(app)
      }
    }
    return START_STICKY
  }

  private fun observeProgress(app: ConduitApplication) {
    serviceScope.launch {
      val manager = getSystemService(NotificationManager::class.java)
      while (isActive) {
        if (app.container.storageMonitor.checkReadyOrError().isFailure) {
          val state = app.container.storageMonitor.accessState.value
          app.container.logger.warn(
            com.example.domain.model.LogTag.STORAGE,
            "DownloadForegroundService stopped mid-transfer: storage unavailable for Download/ConduitDM."
          )
          app.container.notificationCoordinator.notifyStorageAccessLost(state, hadActiveDownloads = true)
          runCatching { app.container.downloadEngine.onStorageAccessRevoked() }
          stopServiceGracefully()
          return@launch
        }

        val active = app.container.downloadEngine.hasActiveDownloads.value
        val metrics = app.container.downloadEngine.liveMetrics.value
        val aggregate = DownloadProgressCalculator.computeAggregate(
          metricsList = metrics.values,
          hasActiveFallback = active
        )

        if (!active) {
          val pending = runCatching { app.container.downloadRepository.getPendingOrActiveTasks() }.getOrDefault(emptyList())
          if (pending.none { it.hasTelegramSource && it.status.name == "ACTIVE" }) {
            stopServiceGracefully()
            return@launch
          }
        }

        manager?.notify(NOTIFICATION_ID, buildNotification(aggregate))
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

  private fun buildNotification(aggregate: AggregateDownloadProgress): Notification {
    val openIntent = PendingIntent.getActivity(
      this,
      NOTIFICATION_ID,
      Intent(this, MainActivity::class.java).apply {
        flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        putExtra(AndroidNotificationDispatcher.EXTRA_NOTIFICATION_ROUTE, ConduitRoutes.ROUTE_DOWNLOADS)
        putExtra(AndroidNotificationDispatcher.EXTRA_NOTIFICATION_TOKEN, "fg_downloads_${System.currentTimeMillis()}")
      },
      PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
    )
    val pauseIntent = PendingIntent.getService(
      this,
      1,
      Intent(this, DownloadForegroundService::class.java).apply { action = ACTION_PAUSE_ALL },
      PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
    )

    val title = resources.getQuantityString(
      R.plurals.active_downloads_title,
      aggregate.activeCount,
      aggregate.activeCount
    )
    val speedLabel = if (aggregate.bytesPerSecond > 0L) {
      getString(R.string.notif_foreground_speed_bps, Formatters.formatBytes(aggregate.bytesPerSecond))
    } else {
      getString(R.string.notif_preparing)
    }
    val downloadedText = Formatters.formatBytes(aggregate.downloadedBytes)
    val body = if (aggregate.isIndeterminate || aggregate.totalBytes == null || aggregate.percent == null) {
      if (aggregate.downloadedBytes > 0L) {
        getString(R.string.notif_downloaded_bytes, speedLabel, downloadedText)
      } else {
        speedLabel
      }
    } else {
      getString(
        R.string.notif_progress_percent,
        speedLabel,
        aggregate.percent,
        downloadedText,
        Formatters.formatBytes(aggregate.totalBytes)
      )
    }

    return NotificationCompat.Builder(this, CHANNEL_ID)
      .setSmallIcon(R.drawable.ic_stat_conduit_download)
      .setContentTitle(title)
      .setContentText(body)
      .setProgress(100, aggregate.percent ?: 0, aggregate.isIndeterminate)
      .setOngoing(true)
      .setOnlyAlertOnce(true)
      .setContentIntent(openIntent)
      .addAction(android.R.drawable.ic_media_pause, getString(R.string.notif_pause_all), pauseIntent)
      .build()
  }

  private fun ensureChannel() {
    val manager = getSystemService(NotificationManager::class.java) ?: return
    val channel = NotificationChannel(
      CHANNEL_ID,
      getString(R.string.notif_channel_downloads_name),
      NotificationManager.IMPORTANCE_LOW
    ).apply {
      description = getString(R.string.notif_channel_downloads_desc)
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
