package com.example.service

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.example.MainActivity
import com.example.domain.model.AppSettings
import com.example.domain.model.LogCategory
import com.example.domain.model.NotificationEventType
import com.example.domain.util.Formatters
import com.example.monitoring.ConduitLogger
import com.example.security.LogRedactor
import java.util.concurrent.ConcurrentHashMap

data class ConduitNotificationPayload(
  val id: Int,
  val eventType: NotificationEventType,
  val title: String,
  val body: String,
  val dedupeKey: String
)

fun interface NotificationDispatcher {
  fun dispatch(payload: ConduitNotificationPayload): Boolean
}

class AndroidNotificationDispatcher(private val context: Context) : NotificationDispatcher {
  init {
    ensureChannels(context)
  }

  override fun dispatch(payload: ConduitNotificationPayload): Boolean {
    if (!hasNotificationPermission(context)) return false
    ensureChannels(context)
    val openIntent = PendingIntent.getActivity(
      context,
      payload.id,
      Intent(context, MainActivity::class.java).apply {
        flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        putExtra(EXTRA_NOTIFICATION_EVENT, payload.eventType.name)
      },
      PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
    )

    val iconRes = when (payload.eventType) {
      NotificationEventType.DOWNLOAD_STARTED -> android.R.drawable.stat_sys_download
      NotificationEventType.DOWNLOAD_COMPLETED,
      NotificationEventType.QUEUE_COMPLETED -> android.R.drawable.stat_sys_download_done
      NotificationEventType.DOWNLOAD_FAILED,
      NotificationEventType.PROXY_DISCONNECTED -> android.R.drawable.stat_notify_error
      NotificationEventType.PROXY_SWITCHED -> android.R.drawable.stat_notify_sync
      NotificationEventType.SCHEDULED_DOWNLOAD_STARTED -> android.R.drawable.ic_lock_idle_alarm
    }

    val notification = NotificationCompat.Builder(context, payload.eventType.channelId)
      .setSmallIcon(iconRes)
      .setContentTitle(payload.title)
      .setContentText(payload.body)
      .setStyle(NotificationCompat.BigTextStyle().bigText(payload.body))
      .setAutoCancel(true)
      .setContentIntent(openIntent)
      .setPriority(
        when (payload.eventType) {
          NotificationEventType.DOWNLOAD_FAILED,
          NotificationEventType.PROXY_DISCONNECTED -> NotificationCompat.PRIORITY_DEFAULT
          NotificationEventType.SCHEDULED_DOWNLOAD_STARTED -> NotificationCompat.PRIORITY_LOW
          else -> NotificationCompat.PRIORITY_DEFAULT
        }
      )
      .build()

    return runCatching {
      NotificationManagerCompat.from(context).notify(payload.id, notification)
      true
    }.getOrDefault(false)
  }

  companion object {
    const val EXTRA_NOTIFICATION_EVENT = "conduit_notification_event"
    const val CHANNEL_DOWNLOAD_EVENTS = "conduit_events_downloads"
    const val CHANNEL_PROXY_EVENTS = "conduit_events_proxy"
    const val CHANNEL_SCHEDULER_EVENTS = "conduit_events_scheduler"

    fun hasNotificationPermission(context: Context): Boolean {
      return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        ContextCompat.checkSelfPermission(
          context,
          Manifest.permission.POST_NOTIFICATIONS
        ) == PackageManager.PERMISSION_GRANTED
      } else {
        NotificationManagerCompat.from(context).areNotificationsEnabled()
      }
    }

    fun ensureChannels(context: Context) {
      val manager = context.getSystemService(NotificationManager::class.java) ?: return
      val channels = listOf(
        NotificationChannel(
          CHANNEL_DOWNLOAD_EVENTS,
          "Download Events",
          NotificationManager.IMPORTANCE_DEFAULT
        ).apply {
          description = "Alerts when downloads start, finish, fail, or complete the queue."
        },
        NotificationChannel(
          CHANNEL_PROXY_EVENTS,
          "Proxy Alerts",
          NotificationManager.IMPORTANCE_DEFAULT
        ).apply {
          description = "Alerts when the active proxy disconnects or fails over to a backup."
        },
        NotificationChannel(
          CHANNEL_SCHEDULER_EVENTS,
          "Scheduler Alerts",
          NotificationManager.IMPORTANCE_LOW
        ).apply {
          description = "Alerts when a scheduled download window starts queued transfers."
        }
      )
      channels.forEach { manager.createNotificationChannel(it) }
    }
  }
}

/**
 * Coordinates all 7 user-configurable event notifications with preference gating,
 * secret redaction, and throttling to prevent duplicate spam during retries.
 */
class ConduitNotificationCoordinator(
  private val settingsProvider: () -> AppSettings,
  private val dispatcher: NotificationDispatcher,
  private val logger: ConduitLogger? = null,
  private val nowMillisProvider: () -> Long = { System.currentTimeMillis() },
  private val throttleMillis: Long = 10_000L
) {
  private val lastSentAt = ConcurrentHashMap<String, Long>()

  fun notifyDownloadStarted(taskId: Long, fileName: String): Boolean =
    emit(
      NotificationEventType.DOWNLOAD_STARTED,
      id = (4100 + (taskId % 400).toInt()),
      title = "Download started",
      body = LogRedactor.redact(fileName),
      dedupeKey = "dl_start_$taskId"
    )

  fun notifyDownloadCompleted(taskId: Long, fileName: String, totalBytes: Long): Boolean =
    emit(
      NotificationEventType.DOWNLOAD_COMPLETED,
      id = (4500 + (taskId % 400).toInt()),
      title = "Download completed",
      body = "${LogRedactor.redact(fileName)} (${Formatters.formatBytes(totalBytes)})",
      dedupeKey = "dl_done_$taskId"
    )

  fun notifyDownloadFailed(taskId: Long, fileName: String, reason: String): Boolean =
    emit(
      NotificationEventType.DOWNLOAD_FAILED,
      id = (4900 + (taskId % 400).toInt()),
      title = "Download failed",
      body = "${LogRedactor.redact(fileName)}: ${LogRedactor.redact(reason).take(140)}",
      dedupeKey = "dl_fail_$taskId"
    )

  fun notifyQueueCompleted(completedCount: Int): Boolean =
    emit(
      NotificationEventType.QUEUE_COMPLETED,
      id = 5401,
      title = "Queue completed",
      body = if (completedCount > 0) {
        "All queued transfers finished ($completedCount completed)."
      } else {
        "All queued transfers are complete."
      },
      dedupeKey = "queue_done"
    )

  fun notifyProxyDisconnected(proxyLabel: String, reason: String): Boolean =
    emit(
      NotificationEventType.PROXY_DISCONNECTED,
      id = 5501,
      title = "Proxy disconnected",
      body = "${LogRedactor.redact(proxyLabel)} lost connection: ${LogRedactor.redact(reason).take(120)}",
      dedupeKey = "proxy_disc_$proxyLabel"
    )

  fun notifyProxySwitched(fromLabel: String?, toLabel: String, reason: String): Boolean =
    emit(
      NotificationEventType.PROXY_SWITCHED,
      id = 5502,
      title = "Proxy switched",
      body = if (!fromLabel.isNullOrBlank()) {
        "Switched from ${LogRedactor.redact(fromLabel)} to ${LogRedactor.redact(toLabel)} (${LogRedactor.redact(reason).take(80)})."
      } else {
        "Connected via ${LogRedactor.redact(toLabel)} (${LogRedactor.redact(reason).take(80)})."
      },
      dedupeKey = "proxy_switch_$toLabel"
    )

  fun notifyScheduledDownloadStarted(scheduleLabel: String, pendingCount: Int): Boolean =
    emit(
      NotificationEventType.SCHEDULED_DOWNLOAD_STARTED,
      id = 5601,
      title = "Scheduled download started",
      body = if (pendingCount > 0) {
        "${LogRedactor.redact(scheduleLabel)} started $pendingCount queued download(s)."
      } else {
        "${LogRedactor.redact(scheduleLabel)} window is active."
      },
      dedupeKey = "sched_start_$scheduleLabel"
    )

  private fun emit(
    eventType: NotificationEventType,
    id: Int,
    title: String,
    body: String,
    dedupeKey: String
  ): Boolean {
    val settings = settingsProvider()
    if (!settings.isNotificationEnabled(eventType)) return false

    val now = nowMillisProvider()
    val prev = lastSentAt[dedupeKey]
    if (prev != null && (now - prev) < throttleMillis) return false

    val payload = ConduitNotificationPayload(
      id = id,
      eventType = eventType,
      title = title,
      body = LogRedactor.redact(body),
      dedupeKey = dedupeKey
    )
    val sent = runCatching { dispatcher.dispatch(payload) }.getOrDefault(false)
    if (sent) {
      lastSentAt[dedupeKey] = now
      logger?.infoStructured(
        category = LogCategory.ANDROID_SERVICES,
        component = "NotificationCoordinator",
        event = "notification_dispatched",
        message = "Posted ${eventType.label} notification.",
        diagnosticContext = "event=${eventType.name}, id=$id"
      )
    }
    return sent
  }
}
