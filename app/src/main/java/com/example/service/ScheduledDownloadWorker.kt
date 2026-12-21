package com.example.service

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.example.ConduitApplication
import com.example.domain.model.LogTag
import java.util.concurrent.TimeUnit

/**
 * Deferrable WorkManager worker that reconciles active schedules, automation rules,
 * daily transfer limits, and system conditions. Respects Android Doze and background
 * execution restrictions; never promises exact alarm timing.
 */
class ScheduledDownloadWorker(
  appContext: Context,
  params: WorkerParameters
) : CoroutineWorker(appContext, params) {

  override suspend fun doWork(): Result {
    val app = applicationContext as? ConduitApplication ?: return Result.failure()
    val container = app.container
    return try {
      if (container.storageMonitor.checkReadyOrError().isFailure) {
        container.logger.warn(
          LogTag.STORAGE,
          "ScheduledDownloadWorker skipped execution: storage permission is required for Download/ConduitDM."
        )
        runCatching { container.downloadEngine.onStorageAccessRevoked() }
        return Result.success()
      }
      val mode = inputData.getString(KEY_MODE) ?: MODE_EVALUATE
      when (mode) {
        MODE_REBOOT -> container.automationCoordinator.onDeviceReboot()
        MODE_TIMEZONE -> container.automationCoordinator.onTimezoneChanged()
        else -> container.automationCoordinator.evaluateNow("workmanager_$mode")
      }
      Result.success()
    } catch (e: Exception) {
      container.logger.warn(LogTag.SCHEDULER, "ScheduledDownloadWorker retry scheduled: ${e.javaClass.simpleName}")
      Result.retry()
    }
  }

  companion object {
    const val UNIQUE_PERIODIC_WORK_NAME = "conduit_schedule_periodic_reconcile"
    const val UNIQUE_NEXT_WINDOW_WORK_NAME = "conduit_schedule_next_window"
    const val UNIQUE_EVENT_WORK_NAME = "conduit_schedule_system_event"
    const val KEY_MODE = "mode"
    const val MODE_EVALUATE = "evaluate"
    const val MODE_REBOOT = "reboot"
    const val MODE_TIMEZONE = "timezone"

    fun ensurePeriodic(context: Context) {
      runCatching {
        val request = PeriodicWorkRequestBuilder<ScheduledDownloadWorker>(15, TimeUnit.MINUTES)
          .setConstraints(
            Constraints.Builder()
              .setRequiredNetworkType(NetworkType.NOT_REQUIRED)
              .build()
          )
          .build()
        WorkManager.getInstance(context).enqueueUniquePeriodicWork(
          UNIQUE_PERIODIC_WORK_NAME,
          ExistingPeriodicWorkPolicy.KEEP,
          request
        )
      }
    }

    fun scheduleNextEvaluation(context: Context, nextTriggerAtMillis: Long?) {
      runCatching {
        val wm = WorkManager.getInstance(context)
        if (nextTriggerAtMillis == null) {
          wm.cancelUniqueWork(UNIQUE_NEXT_WINDOW_WORK_NAME)
          return
        }
        val delayMs = (nextTriggerAtMillis - System.currentTimeMillis()).coerceAtLeast(15_000L)
        val request = OneTimeWorkRequestBuilder<ScheduledDownloadWorker>()
          .setInitialDelay(delayMs, TimeUnit.MILLISECONDS)
          .build()
        wm.enqueueUniqueWork(
          UNIQUE_NEXT_WINDOW_WORK_NAME,
          ExistingWorkPolicy.REPLACE,
          request
        )
      }
    }

    fun enqueueSystemEvent(context: Context, mode: String) {
      runCatching {
        val data = androidx.work.workDataOf(KEY_MODE to mode)
        val request = OneTimeWorkRequestBuilder<ScheduledDownloadWorker>()
          .setInputData(data)
          .build()
        WorkManager.getInstance(context).enqueueUniqueWork(
          UNIQUE_EVENT_WORK_NAME,
          ExistingWorkPolicy.REPLACE,
          request
        )
      }
    }
  }
}
