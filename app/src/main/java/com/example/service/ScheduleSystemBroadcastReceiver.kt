package com.example.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.example.ConduitApplication

/**
 * Non-exported system receiver reconciling schedules after reboot, timezone changes,
 * system clock updates, or app updates. Defers work cleanly to WorkManager.
 */
class ScheduleSystemBroadcastReceiver : BroadcastReceiver() {

  override fun onReceive(context: Context, intent: Intent?) {
    val action = intent?.action ?: return
    when (action) {
      Intent.ACTION_BOOT_COMPLETED,
      Intent.ACTION_MY_PACKAGE_REPLACED -> {
        ScheduledDownloadWorker.ensurePeriodic(context)
        ScheduledDownloadWorker.enqueueSystemEvent(context, ScheduledDownloadWorker.MODE_REBOOT)
      }
      Intent.ACTION_TIMEZONE_CHANGED,
      Intent.ACTION_TIME_CHANGED -> {
        ScheduledDownloadWorker.ensurePeriodic(context)
        ScheduledDownloadWorker.enqueueSystemEvent(context, ScheduledDownloadWorker.MODE_TIMEZONE)
      }
    }
    // Keep lightweight best-effort direct trigger if application container is already alive
    val app = context.applicationContext as? ConduitApplication ?: return
    runCatching {
      if (action == Intent.ACTION_BOOT_COMPLETED || action == Intent.ACTION_MY_PACKAGE_REPLACED) {
        app.container.reconcileDownloadsAsync()
      }
    }
  }
}
