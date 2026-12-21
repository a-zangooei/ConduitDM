package com.example.service

import android.Manifest
import android.annotation.SuppressLint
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
import com.example.R
import com.example.domain.contracts.StorageAccessState
import com.example.domain.contracts.StorageErrorKind
import com.example.domain.model.AppSettings
import com.example.domain.model.LogCategory
import com.example.domain.model.NotificationEventType
import com.example.domain.util.Formatters
import com.example.monitoring.ConduitLogger
import com.example.security.LogRedactor
import com.example.ui.navigation.ConduitRoutes
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

data class NotificationNavigationTarget(
  val route: String,
  val taskId: Long? = null,
  val token: String,
  val eventType: NotificationEventType? = null,
  val isStorageAlert: Boolean = false
)

data class ConduitNotificationPayload(
  val id: Int,
  val eventType: NotificationEventType,
  val title: String,
  val body: String,
  val dedupeKey: String,
  val taskId: Long? = null,
  val token: String = UUID.randomUUID().toString()
)

fun interface NotificationDispatcher {
  fun dispatch(payload: ConduitNotificationPayload): Boolean
  fun dispatchStorageAlert(title: String, body: String, token: String): Boolean = false
  fun cancelNotification(id: Int) {}
}

class AndroidNotificationDispatcher(private val context: Context) : NotificationDispatcher {
  init {
    ensureChannels(context)
  }

  @SuppressLint("MissingPermission")
  override fun dispatch(payload: ConduitNotificationPayload): Boolean {
    if (!hasNotificationPermission(context)) return false
    ensureChannels(context)
    val targetRoute = routeFor(payload.eventType)
    val openIntent = PendingIntent.getActivity(
      context,
      payload.id,
      Intent(context, MainActivity::class.java).apply {
        flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        putExtra(EXTRA_NOTIFICATION_EVENT, payload.eventType.name)
        putExtra(EXTRA_NOTIFICATION_ROUTE, targetRoute)
        putExtra(EXTRA_NOTIFICATION_TOKEN, payload.token)
        if (payload.taskId != null && payload.taskId > 0L) {
          putExtra(EXTRA_NOTIFICATION_TASK_ID, payload.taskId)
        }
      },
      PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
    )

    val iconRes = when (payload.eventType) {
      NotificationEventType.DOWNLOAD_STARTED -> R.drawable.ic_stat_conduit_download
      NotificationEventType.DOWNLOAD_COMPLETED,
      NotificationEventType.QUEUE_COMPLETED -> R.drawable.ic_stat_conduit_done
      NotificationEventType.DOWNLOAD_FAILED,
      NotificationEventType.PROXY_DISCONNECTED -> R.drawable.ic_stat_conduit_alert
      NotificationEventType.PROXY_SWITCHED -> R.drawable.ic_stat_conduit_sync
      NotificationEventType.SCHEDULED_DOWNLOAD_STARTED -> R.drawable.ic_stat_conduit_schedule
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

  @SuppressLint("MissingPermission")
  override fun dispatchStorageAlert(title: String, body: String, token: String): Boolean {
    if (!hasNotificationPermission(context)) return false
    ensureChannels(context)
    val openIntent = PendingIntent.getActivity(
      context,
      NOTIFICATION_ID_STORAGE_LOST,
      Intent(context, MainActivity::class.java).apply {
        flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        putExtra(EXTRA_NOTIFICATION_ROUTE, ConduitRoutes.ROUTE_STORAGE_PERMISSION)
        putExtra(EXTRA_NOTIFICATION_TOKEN, token)
        putExtra(EXTRA_STORAGE_ALERT, true)
      },
      PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
    )

    val notification = NotificationCompat.Builder(context, CHANNEL_STORAGE_ALERTS)
      .setSmallIcon(R.drawable.ic_stat_conduit_alert)
      .setContentTitle(title)
      .setContentText(body)
      .setStyle(NotificationCompat.BigTextStyle().bigText(body))
      .setOngoing(true)
      .setAutoCancel(false)
      .setOnlyAlertOnce(true)
      .setContentIntent(openIntent)
      .setPriority(NotificationCompat.PRIORITY_HIGH)
      .setCategory(NotificationCompat.CATEGORY_ERROR)
      .build()

    return runCatching {
      NotificationManagerCompat.from(context).notify(NOTIFICATION_ID_STORAGE_LOST, notification)
      true
    }.getOrDefault(false)
  }

  override fun cancelNotification(id: Int) {
    runCatching {
      NotificationManagerCompat.from(context).cancel(id)
    }
  }

  companion object {
    const val EXTRA_NOTIFICATION_EVENT = "conduit_notification_event"
    const val EXTRA_NOTIFICATION_ROUTE = "conduit_notification_route"
    const val EXTRA_NOTIFICATION_TASK_ID = "conduit_notification_task_id"
    const val EXTRA_NOTIFICATION_TOKEN = "conduit_notification_token"
    const val EXTRA_STORAGE_ALERT = "conduit_storage_alert"

    const val NOTIFICATION_ID_STORAGE_LOST = 5701

    const val CHANNEL_DOWNLOAD_EVENTS = "conduit_events_downloads"
    const val CHANNEL_PROXY_EVENTS = "conduit_events_proxy"
    const val CHANNEL_SCHEDULER_EVENTS = "conduit_events_scheduler"
    const val CHANNEL_STORAGE_ALERTS = "conduit_events_storage"

    fun routeFor(eventType: NotificationEventType): String = when (eventType) {
      NotificationEventType.DOWNLOAD_STARTED,
      NotificationEventType.DOWNLOAD_COMPLETED,
      NotificationEventType.DOWNLOAD_FAILED,
      NotificationEventType.QUEUE_COMPLETED -> ConduitRoutes.ROUTE_DOWNLOADS
      NotificationEventType.PROXY_DISCONNECTED,
      NotificationEventType.PROXY_SWITCHED -> ConduitRoutes.ROUTE_PROXIES
      NotificationEventType.SCHEDULED_DOWNLOAD_STARTED -> ConduitRoutes.ROUTE_SCHEDULER
    }

    fun parseNavigationTarget(intent: Intent?): NotificationNavigationTarget? {
      if (intent == null) return null
      val isStorageAlert = intent.getBooleanExtra(EXTRA_STORAGE_ALERT, false)
      val eventName = intent.getStringExtra(EXTRA_NOTIFICATION_EVENT)
      val eventType = eventName?.let { name ->
        NotificationEventType.entries.firstOrNull { it.name == name }
      }
      val explicitRoute = intent.getStringExtra(EXTRA_NOTIFICATION_ROUTE)?.takeIf { it.isNotBlank() }

      val route = when {
        isStorageAlert -> ConduitRoutes.ROUTE_STORAGE_PERMISSION
        explicitRoute != null -> explicitRoute
        eventType != null -> routeFor(eventType)
        else -> return null
      }

      val rawTaskId = intent.getLongExtra(EXTRA_NOTIFICATION_TASK_ID, -1L)
      val taskId = if (rawTaskId > 0L) rawTaskId else null
      val token = intent.getStringExtra(EXTRA_NOTIFICATION_TOKEN)?.takeIf { it.isNotBlank() }
        ?: "${route}_${eventType?.name.orEmpty()}_${taskId ?: 0L}"

      return NotificationNavigationTarget(
        route = route,
        taskId = taskId,
        token = token,
        eventType = eventType,
        isStorageAlert = isStorageAlert
      )
    }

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
          context.getString(R.string.notif_channel_events_downloads_name),
          NotificationManager.IMPORTANCE_DEFAULT
        ).apply {
          description = context.getString(R.string.notif_channel_downloads_alert_desc)
        },
        NotificationChannel(
          CHANNEL_PROXY_EVENTS,
          context.getString(R.string.notif_channel_events_proxy_name),
          NotificationManager.IMPORTANCE_DEFAULT
        ).apply {
          description = context.getString(R.string.notif_channel_proxy_alert_desc)
        },
        NotificationChannel(
          CHANNEL_SCHEDULER_EVENTS,
          context.getString(R.string.notif_channel_events_scheduler_name),
          NotificationManager.IMPORTANCE_LOW
        ).apply {
          description = context.getString(R.string.notif_channel_scheduler_alert_desc)
        },
        NotificationChannel(
          CHANNEL_STORAGE_ALERTS,
          context.getString(R.string.notif_channel_events_storage_name),
          NotificationManager.IMPORTANCE_HIGH
        ).apply {
          description = context.getString(R.string.notif_channel_storage_alert_desc)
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
  private val throttleMillis: Long = 10_000L,
  private val context: Context? = null
) {
  private val lastSentAt = ConcurrentHashMap<String, Long>()

  fun notifyDownloadStarted(taskId: Long, fileName: String): Boolean =
    emit(
      NotificationEventType.DOWNLOAD_STARTED,
      id = (4100 + (taskId % 400).toInt()),
      title = context?.getString(R.string.notif_download_started) ?: "Download started",
      body = LogRedactor.redact(fileName),
      dedupeKey = "dl_start_$taskId",
      taskId = taskId
    )

  fun notifyDownloadCompleted(taskId: Long, fileName: String, totalBytes: Long): Boolean =
    emit(
      NotificationEventType.DOWNLOAD_COMPLETED,
      id = (4500 + (taskId % 400).toInt()),
      title = context?.getString(R.string.notif_download_completed) ?: "Download completed",
      body = "${LogRedactor.redact(fileName)} (${Formatters.formatBytes(totalBytes)})",
      dedupeKey = "dl_done_$taskId",
      taskId = taskId
    )

  fun notifyDownloadFailed(taskId: Long, fileName: String, reason: String): Boolean =
    emit(
      NotificationEventType.DOWNLOAD_FAILED,
      id = (4900 + (taskId % 400).toInt()),
      title = context?.getString(R.string.notif_download_failed) ?: "Download failed",
      body = "${LogRedactor.redact(fileName)}: ${LogRedactor.redact(reason).take(140)}",
      dedupeKey = "dl_fail_$taskId",
      taskId = taskId
    )

  fun notifyQueueCompleted(completedCount: Int): Boolean {
    val title = context?.getString(R.string.notif_queue_completed_title) ?: "Queue completed"
    val body = if (completedCount > 0) {
      context?.resources?.getQuantityString(
        R.plurals.notif_queue_completed_body,
        completedCount,
        completedCount
      ) ?: "All queued transfers finished ($completedCount completed)."
    } else {
      context?.getString(R.string.notif_queue_completed_idle) ?: "All queued transfers are complete."
    }
    return emit(
      NotificationEventType.QUEUE_COMPLETED,
      id = 5401,
      title = title,
      body = body,
      dedupeKey = "queue_done"
    )
  }

  fun notifyProxyDisconnected(proxyLabel: String, reason: String): Boolean {
    val cleanLabel = LogRedactor.redact(proxyLabel)
    val cleanReason = LogRedactor.redact(reason).take(120)
    return emit(
      NotificationEventType.PROXY_DISCONNECTED,
      id = 5501,
      title = context?.getString(R.string.notif_proxy_disconnected) ?: "Proxy disconnected",
      body = context?.getString(R.string.notif_proxy_disconnected_body, cleanLabel, cleanReason)
        ?: "$cleanLabel lost connection: $cleanReason",
      dedupeKey = "proxy_disc_$proxyLabel"
    )
  }

  fun notifyProxySwitched(fromLabel: String?, toLabel: String, reason: String): Boolean {
    val cleanTo = LogRedactor.redact(toLabel)
    val cleanReason = LogRedactor.redact(reason).take(80)
    val body = if (!fromLabel.isNullOrBlank()) {
      val cleanFrom = LogRedactor.redact(fromLabel)
      context?.getString(R.string.notif_proxy_switched_body, cleanFrom, cleanTo, cleanReason)
        ?: "Switched from $cleanFrom to $cleanTo ($cleanReason)."
    } else {
      context?.getString(R.string.notif_proxy_connected_body, cleanTo, cleanReason)
        ?: "Connected via $cleanTo ($cleanReason)."
    }
    return emit(
      NotificationEventType.PROXY_SWITCHED,
      id = 5502,
      title = context?.getString(R.string.notif_proxy_switched) ?: "Proxy switched",
      body = body,
      dedupeKey = "proxy_switch_$toLabel"
    )
  }

  fun notifyScheduledDownloadStarted(scheduleLabel: String, pendingCount: Int): Boolean {
    val cleanLabel = LogRedactor.redact(scheduleLabel)
    val body = if (pendingCount > 0) {
      context?.resources?.getQuantityString(
        R.plurals.notif_scheduled_started_body,
        pendingCount,
        cleanLabel,
        pendingCount
      ) ?: if (pendingCount == 1) {
        "$cleanLabel started 1 queued download."
      } else {
        "$cleanLabel started $pendingCount queued downloads."
      }
    } else {
      context?.getString(R.string.notif_scheduled_window_active, cleanLabel)
        ?: "$cleanLabel window is active."
    }
    return emit(
      NotificationEventType.SCHEDULED_DOWNLOAD_STARTED,
      id = 5601,
      title = context?.getString(R.string.notif_scheduled_started_title) ?: "Scheduled download started",
      body = body,
      dedupeKey = "sched_start_$scheduleLabel"
    )
  }

  fun notifyStorageAccessLost(state: StorageAccessState, hadActiveDownloads: Boolean): Boolean {
    val (title, body) = when (state) {
      is StorageAccessState.Ready -> return false
      is StorageAccessState.PermissionRequired -> {
        val label = if (state.requiresAllFilesSettings) {
          context?.getString(R.string.notif_storage_perm_all_files) ?: "All Files Access"
        } else {
          context?.getString(R.string.notif_storage_perm_legacy) ?: "Storage write permission"
        }
        val heading = if (hadActiveDownloads) {
          context?.getString(R.string.notif_storage_heading_active, label) ?: "Downloads paused — $label needed"
        } else {
          context?.getString(R.string.notif_storage_heading_idle, label) ?: "$label required"
        }
        val permBody = context?.getString(R.string.notif_storage_body_perm)
          ?: "Tap to restore access for Download/ConduitDM. Cached data is kept and eligible tasks resume once ready."
        heading to permBody
      }
      is StorageAccessState.Error -> {
        val heading = when (state.errorKind) {
          StorageErrorKind.VOLUME_UNAVAILABLE ->
            context?.getString(R.string.notif_storage_heading_unavailable) ?: "Downloads paused — storage unavailable"
          StorageErrorKind.DIRECTORY_ACCESS_FAILED ->
            context?.getString(R.string.notif_storage_heading_folder) ?: "Downloads paused — folder inaccessible"
          StorageErrorKind.WRITE_PROBE_FAILED ->
            context?.getString(R.string.notif_storage_heading_write) ?: "Downloads paused — write test failed"
          StorageErrorKind.UNKNOWN ->
            context?.getString(R.string.notif_storage_heading_error) ?: "Downloads paused — storage error"
        }
        val cleanReason = LogRedactor.redact(state.message).take(140)
        val errBody = context?.getString(R.string.notif_storage_body_error, cleanReason)
          ?: "$cleanReason Tap to check Storage Access."
        heading to errBody
      }
    }

    val dedupeKey = "storage_lost_${state.javaClass.simpleName}"
    val now = nowMillisProvider()
    val prev = lastSentAt[dedupeKey]
    if (prev != null && (now - prev) < throttleMillis) return false

    val sent = runCatching {
      dispatcher.dispatchStorageAlert(
        title = title,
        body = LogRedactor.redact(body),
        token = "storage_lost_$now"
      )
    }.getOrDefault(false)
    if (sent) {
      lastSentAt[dedupeKey] = now
      logger?.warnStructured(
        category = LogCategory.STORAGE,
        component = "NotificationCoordinator",
        event = "storage_alert_dispatched",
        message = "Posted persistent storage recovery alert.",
        diagnosticContext = "state=${state.javaClass.simpleName}, hadActive=$hadActiveDownloads"
      )
    }
    return sent
  }

  fun clearStorageAccessLostAlert() {
    lastSentAt.keys.removeAll { it.startsWith("storage_lost_") }
    runCatching {
      dispatcher.cancelNotification(AndroidNotificationDispatcher.NOTIFICATION_ID_STORAGE_LOST)
    }
  }

  private fun emit(
    eventType: NotificationEventType,
    id: Int,
    title: String,
    body: String,
    dedupeKey: String,
    taskId: Long? = null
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
      dedupeKey = dedupeKey,
      taskId = taskId,
      token = "${eventType.name}_${taskId ?: 0L}_$now"
    )
    val sent = runCatching { dispatcher.dispatch(payload) }.getOrDefault(false)
    if (sent) {
      lastSentAt[dedupeKey] = now
      logger?.infoStructured(
        category = LogCategory.ANDROID_SERVICES,
        component = "NotificationCoordinator",
        event = "notification_dispatched",
        message = "Posted ${eventType.label} notification.",
        diagnosticContext = "event=${eventType.name}, id=$id, taskId=${taskId ?: "none"}"
      )
    }
    return sent
  }
}
