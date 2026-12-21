package com.example.service

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.example.ConduitApplication
import com.example.domain.model.LogTag
import kotlinx.coroutines.flow.first

/**
 * WorkManager recovery worker reconciling interrupted download tasks safely across
 * process death, network drops, and device restarts without violating Android 15+ FGS limits.
 */
class DownloadRecoveryWorker(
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
          "DownloadRecoveryWorker skipped dispatch: storage permission is required for Download/ConduitDM."
        )
        runCatching { container.downloadEngine.onStorageAccessRevoked() }
        return Result.success()
      }
      container.reconcileStartupSequential(trigger = "recovery_worker", enqueueRecoveryWorker = false)
      val settings = runCatching { container.settingsRepository.settings.first() }.getOrNull()
      val hasPending = container.downloadRepository.getPendingOrActiveTasks().any { it.hasTelegramSource }
      if (hasPending) {
        container.logger.info(
          LogTag.SCHEDULER,
          "DownloadRecoveryWorker checked pending queue (requireWifi=${settings?.requireWifiDefault ?: false})."
        )
      }
      Result.success()
    } catch (e: Exception) {
      container.logger.warn(LogTag.SCHEDULER, "Recovery worker retry scheduled: ${e.javaClass.simpleName}")
      Result.retry()
    }
  }

  companion object {
    const val UNIQUE_WORK_NAME = "conduit_download_recovery"

    fun enqueue(context: Context, requireUnmetered: Boolean = false) {
      runCatching {
        val constraints = Constraints.Builder()
          .setRequiredNetworkType(if (requireUnmetered) NetworkType.UNMETERED else NetworkType.CONNECTED)
          .setRequiresStorageNotLow(true)
          .build()
        val request = OneTimeWorkRequestBuilder<DownloadRecoveryWorker>()
          .setConstraints(constraints)
          .build()
        WorkManager.getInstance(context).enqueueUniqueWork(
          UNIQUE_WORK_NAME,
          ExistingWorkPolicy.KEEP,
          request
        )
      }
    }
  }
}
