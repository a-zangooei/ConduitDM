package com.example

import android.content.Intent
import com.example.domain.contracts.StorageAccessState
import com.example.domain.contracts.StorageErrorKind
import com.example.domain.model.AppSettings
import com.example.domain.model.DownloadStatus
import com.example.domain.model.DownloadTaskModel
import com.example.domain.model.NotificationEventType
import com.example.domain.model.TransferMetrics
import com.example.domain.util.DownloadProgressCalculator
import com.example.service.AndroidNotificationDispatcher
import com.example.service.ConduitNotificationCoordinator
import com.example.service.ConduitNotificationPayload
import com.example.service.NotificationDispatcher
import com.example.storage.StorageMonitor
import com.example.ui.navigation.ConduitRoutes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class Stage1ReliabilityTest {

  @get:Rule
  val tempFolder = TemporaryFolder()

  private fun baseTask(
    id: Long = 1L,
    status: DownloadStatus = DownloadStatus.ACTIVE,
    downloadedBytes: Long = 0L,
    totalBytes: Long = 0L
  ) = DownloadTaskModel(
    id = id,
    fileName = "archive.bin",
    status = status,
    downloadedBytes = downloadedBytes,
    totalBytes = totalBytes
  )

  @Test
  fun unevenChunks_useAuthoritativeByteProgressNeverChunkRatio() {
    val mb = 1024L * 1024L
    val task = baseTask(downloadedBytes = 10 * mb, totalBytes = 100 * mb)
    // Simulate 1 of 2 uneven chunks complete (10 MB out of 100 MB)
    val metrics = TransferMetrics(
      taskId = 1L,
      downloadedBytes = 10 * mb,
      totalBytes = 100 * mb,
      bytesPerSecond = 2 * mb,
      activeChunkWorkers = 1,
      chunksCompleted = 1,
      chunksTotal = 2
    )

    val taskState = DownloadProgressCalculator.computeTaskProgress(task, metrics)
    assertFalse(taskState.isIndeterminate)
    assertEquals(10, taskState.percent)
    assertEquals(0.10f, taskState.progressFraction ?: -1f, 0.001f)

    val aggregate = DownloadProgressCalculator.computeAggregate(listOf(metrics), hasActiveFallback = true)
    assertFalse(aggregate.isIndeterminate)
    assertEquals(10, aggregate.percent)
    assertEquals(10 * mb, aggregate.downloadedBytes)
    assertEquals(100 * mb, aggregate.totalBytes)
    assertEquals(2 * mb, aggregate.bytesPerSecond)
  }

  @Test
  fun unknownTotalSize_usesIndeterminateProgressWithDownloadedBytesOnly() {
    val mb = 1024L * 1024L
    val task = baseTask(downloadedBytes = 12 * mb, totalBytes = 0L)
    val unknownMetrics = TransferMetrics(
      taskId = 1L,
      downloadedBytes = 12 * mb,
      totalBytes = 0L,
      bytesPerSecond = mb,
      activeChunkWorkers = 1
    )

    val taskState = DownloadProgressCalculator.computeTaskProgress(task, unknownMetrics)
    assertTrue(taskState.isIndeterminate)
    assertNull(taskState.progressFraction)
    assertNull(taskState.percent)
    val summary = DownloadProgressCalculator.formatProgressSummary(taskState)
    assertFalse("Must not display misleading % when size unknown: $summary", summary.contains("%"))
    assertTrue("Must show downloaded bytes: $summary", summary.contains("12"))

    // Mixed known + unknown active downloads must stay indeterminate rather than faking a percentage
    val knownMetrics = TransferMetrics(
      taskId = 2L,
      downloadedBytes = 50 * mb,
      totalBytes = 100 * mb,
      bytesPerSecond = mb,
      activeChunkWorkers = 1
    )
    val aggregate = DownloadProgressCalculator.computeAggregate(
      listOf(unknownMetrics, knownMetrics),
      hasActiveFallback = true
    )
    assertTrue(aggregate.isIndeterminate)
    assertNull(aggregate.percent)
    assertNull(aggregate.totalBytes)
    assertEquals(62 * mb, aggregate.downloadedBytes)
  }

  @Test
  fun verifyingClampsBelowHundredAndInterruptedPausePreservesDownloadedBytes() {
    val verifyingTask = baseTask(
      status = DownloadStatus.VERIFYING,
      downloadedBytes = 1000L,
      totalBytes = 1000L
    )
    val verifyingState = DownloadProgressCalculator.computeTaskProgress(verifyingTask, null)
    assertEquals(99, verifyingState.percent)
    assertEquals(0.99f, verifyingState.progressFraction ?: -1f, 0.001f)

    val pausedAfterNetworkDrop = baseTask(
      status = DownloadStatus.PAUSED,
      downloadedBytes = 420L,
      totalBytes = 1000L
    )
    val clearedMetrics = TransferMetrics(
      taskId = 1L,
      downloadedBytes = 420L,
      totalBytes = 1000L,
      bytesPerSecond = 0L,
      etaSeconds = null,
      activeChunkWorkers = 0
    )
    val pausedState = DownloadProgressCalculator.computeTaskProgress(pausedAfterNetworkDrop, clearedMetrics)
    assertEquals(42, pausedState.percent)
    assertEquals(420L, pausedState.downloadedBytes)

    val completedTask = baseTask(
      status = DownloadStatus.COMPLETED,
      downloadedBytes = 1000L,
      totalBytes = 1000L
    )
    assertEquals(100, DownloadProgressCalculator.computeTaskProgress(completedTask, null).percent)
  }

  @Test
  fun notificationIntentParsing_routesColdAndWarmEventsWithTaskIdAndUniqueTokens() {
    val sentPayloads = mutableListOf<ConduitNotificationPayload>()
    var clock = 1000L
    val coordinator = ConduitNotificationCoordinator(
      settingsProvider = {
        AppSettings(
          notifyDownloadStarted = true,
          notifyDownloadCompleted = true,
          notifyDownloadFailed = true,
          notifyQueueCompleted = true,
          notifyProxyDisconnected = true,
          notifyProxySwitched = true,
          notifyScheduledDownloadStarted = true
        )
      },
      dispatcher = NotificationDispatcher { payload ->
        sentPayloads += payload
        true
      },
      nowMillisProvider = { clock }
    )

    assertTrue(coordinator.notifyDownloadFailed(taskId = 42L, fileName = "movie.mkv", reason = "Timeout"))
    clock += 15_000L
    assertTrue(coordinator.notifyDownloadFailed(taskId = 42L, fileName = "movie.mkv", reason = "Timeout"))
    assertTrue(coordinator.notifyProxyDisconnected("EU-1", "Reset"))
    assertTrue(coordinator.notifyScheduledDownloadStarted("Nightly", 3))

    assertEquals(4, sentPayloads.size)
    assertEquals(42L, sentPayloads[0].taskId)
    assertTrue(
      "Repeated notifications must have distinct tokens so warm taps are not suppressed",
      sentPayloads[0].token != sentPayloads[1].token
    )

    val failIntent = Intent().apply {
      putExtra(AndroidNotificationDispatcher.EXTRA_NOTIFICATION_EVENT, NotificationEventType.DOWNLOAD_FAILED.name)
      putExtra(AndroidNotificationDispatcher.EXTRA_NOTIFICATION_ROUTE, AndroidNotificationDispatcher.routeFor(NotificationEventType.DOWNLOAD_FAILED))
      putExtra(AndroidNotificationDispatcher.EXTRA_NOTIFICATION_TASK_ID, 42L)
      putExtra(AndroidNotificationDispatcher.EXTRA_NOTIFICATION_TOKEN, sentPayloads[0].token)
    }
    val failTarget = AndroidNotificationDispatcher.parseNavigationTarget(failIntent)
    assertNotNull(failTarget)
    assertEquals(ConduitRoutes.ROUTE_DOWNLOADS, failTarget!!.route)
    assertEquals(42L, failTarget.taskId)
    assertEquals(sentPayloads[0].token, failTarget.token)

    val proxyIntent = Intent().apply {
      putExtra(AndroidNotificationDispatcher.EXTRA_NOTIFICATION_EVENT, NotificationEventType.PROXY_DISCONNECTED.name)
    }
    assertEquals(ConduitRoutes.ROUTE_PROXIES, AndroidNotificationDispatcher.parseNavigationTarget(proxyIntent)?.route)

    val schedIntent = Intent().apply {
      putExtra(AndroidNotificationDispatcher.EXTRA_NOTIFICATION_EVENT, NotificationEventType.SCHEDULED_DOWNLOAD_STARTED.name)
    }
    assertEquals(ConduitRoutes.ROUTE_SCHEDULER, AndroidNotificationDispatcher.parseNavigationTarget(schedIntent)?.route)

    val storageIntent = Intent().apply {
      putExtra(AndroidNotificationDispatcher.EXTRA_STORAGE_ALERT, true)
      putExtra(AndroidNotificationDispatcher.EXTRA_NOTIFICATION_TOKEN, "storage_lost_99")
    }
    val storageTarget = AndroidNotificationDispatcher.parseNavigationTarget(storageIntent)
    assertNotNull(storageTarget)
    assertEquals(ConduitRoutes.ROUTE_STORAGE_PERMISSION, storageTarget!!.route)
    assertTrue(storageTarget.isStorageAlert)
    assertNull(storageTarget.taskId)
  }

  @Test
  fun storageAccessLostAlert_postsRegardlessOfDownloadNotificationTogglesAndClearsOnRecovery() {
    var alertTitle: String? = null
    var alertBody: String? = null
    var cancelledId: Int? = null
    var clock = 1000L

    val coordinator = ConduitNotificationCoordinator(
      settingsProvider = {
        AppSettings(
          notifyDownloadStarted = false,
          notifyDownloadCompleted = false,
          notifyDownloadFailed = false,
          notifyQueueCompleted = false,
          notifyProxyDisconnected = false,
          notifyProxySwitched = false,
          notifyScheduledDownloadStarted = false
        )
      },
      dispatcher = object : NotificationDispatcher {
        override fun dispatch(payload: ConduitNotificationPayload): Boolean = true
        override fun dispatchStorageAlert(title: String, body: String, token: String): Boolean {
          alertTitle = title
          alertBody = body
          return true
        }
        override fun cancelNotification(id: Int) {
          cancelledId = id
        }
      },
      nowMillisProvider = { clock }
    )

    val permState = StorageAccessState.PermissionRequired(
      apiLevel = 34,
      reason = "All Files Access required.",
      requiresAllFilesSettings = true,
      requiresRuntimeLegacyWrite = false
    )
    assertTrue(coordinator.notifyStorageAccessLost(permState, hadActiveDownloads = true))
    assertTrue(alertTitle.orEmpty().contains("All Files Access"))
    assertTrue(alertBody.orEmpty().contains("Download/ConduitDM"))

    // Throttled duplicate within window
    assertFalse(coordinator.notifyStorageAccessLost(permState, hadActiveDownloads = true))

    // Recovery clears persistent alert and resets throttle so future drops alert again
    coordinator.clearStorageAccessLostAlert()
    assertEquals(AndroidNotificationDispatcher.NOTIFICATION_ID_STORAGE_LOST, cancelledId)

    clock += 1_000L
    val errorState = StorageAccessState.Error(
      message = "Shared storage is not mounted (state=unmounted).",
      rootPath = "/storage/emulated/0/Download/ConduitDM",
      errorKind = StorageErrorKind.VOLUME_UNAVAILABLE
    )
    assertTrue(coordinator.notifyStorageAccessLost(errorState, hadActiveDownloads = true))
    assertTrue(alertTitle.orEmpty().contains("unavailable"))
  }

  @Test
  fun storageMonitor_distinguishesPermissionRequiredDirectoryFailureAndRecovery() {
    val context = RuntimeEnvironment.getApplication()
    val testRoot = tempFolder.newFolder("conduit_stage1_root")
    var hasPerm = false

    val monitor = StorageMonitor(
      context = context,
      customRootOverride = testRoot,
      permissionCheckOverride = { hasPerm }
    )

    // 1. Missing permission
    val deniedState = monitor.refreshAccessState()
    assertTrue(deniedState is StorageAccessState.PermissionRequired)

    // 2. Permission granted, directory blocked by regular file where .tdlib folder must exist
    hasPerm = true
    val tdlibBlocker = File(testRoot, StorageMonitor.TDLIB_HIDDEN_DIR_NAME)
    tdlibBlocker.writeText("not-a-directory")
    val dirErrState = monitor.refreshAccessState()
    assertTrue(dirErrState is StorageAccessState.Error)
    assertEquals(
      StorageErrorKind.DIRECTORY_ACCESS_FAILED,
      (dirErrState as StorageAccessState.Error).errorKind
    )

    // 3. Recovery after removing blocker
    assertTrue(tdlibBlocker.delete())
    val readyState = monitor.refreshAccessState()
    assertTrue(readyState is StorageAccessState.Ready)
  }
}
