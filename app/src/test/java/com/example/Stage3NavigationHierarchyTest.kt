package com.example

import com.example.domain.model.AccountAuthState
import com.example.domain.model.DownloadPriority
import com.example.domain.model.DownloadStatus
import com.example.domain.model.DownloadTaskModel
import com.example.domain.model.ProxyFailoverPhase
import com.example.domain.model.ProxyFailoverState
import com.example.domain.model.ProxyProtocol
import com.example.domain.model.SchedulerRuntimeState
import com.example.domain.model.StorageSnapshot
import com.example.domain.model.TelegramAccountModel
import com.example.domain.model.TelegramConnectionState
import com.example.domain.model.TunnelState
import com.example.domain.model.TunnelVerificationStatus
import com.example.domain.util.AttentionSeverity
import com.example.domain.util.HomeSummaryBuilder
import com.example.domain.util.HomeTargetSection
import com.example.domain.util.QueueFilterHelper
import com.example.ui.navigation.ConduitDestination
import com.example.ui.navigation.ConduitRoutes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class Stage3NavigationHierarchyTest {

  private fun authorizedAccount(
    id: Long = 1L,
    label: String = "Primary",
    authState: AccountAuthState = AccountAuthState.AUTHORIZED
  ) = TelegramAccountModel(
    id = id,
    label = label,
    maskedPhone = "+1***0000",
    credentialProfileId = 1L,
    authState = authState,
    isActive = true,
    sessionDirName = "session_$id"
  )

  private fun task(
    id: Long,
    status: DownloadStatus,
    priority: DownloadPriority = DownloadPriority.NORMAL,
    queueOrder: Int = id.toInt()
  ) = DownloadTaskModel(
    id = id,
    fileName = "file_$id.bin",
    status = status,
    priority = priority,
    queueOrder = queueOrder
  )

  @Test
  fun navigationLabelsAndShortLabelsAlignAcrossAllDestinations() {
    ConduitDestination.entries.forEach { dest ->
      assertEquals(
        "Destination ${dest.name} should match shortLabel and header label",
        dest.label,
        dest.shortLabel
      )
      assertTrue(dest.subtitle.isNotBlank())
    }

    assertEquals(
      listOf("Home", "Downloads", "Accounts", "Proxies"),
      ConduitDestination.primaryDestinations.map { it.label }
    )
    assertEquals(
      listOf("Scheduler", "Files", "Statistics", "Logs", "Settings"),
      ConduitDestination.secondaryDestinations.map { it.label }
    )
  }

  @Test
  fun secondaryDestinationsPreserveBackStackWhilePrimaryTabsPopToRoot() {
    ConduitDestination.primaryDestinations.forEach { primary ->
      assertTrue(ConduitDestination.shouldPopToRootOnNavigate(primary))
    }
    ConduitDestination.secondaryDestinations.forEach { secondary ->
      assertFalse(ConduitDestination.shouldPopToRootOnNavigate(secondary))
    }

    assertEquals(ConduitDestination.DOWNLOADS, ConduitDestination.fromRoute(ConduitRoutes.ROUTE_DOWNLOADS))
    assertEquals(ConduitDestination.FILE_MANAGER, ConduitDestination.fromRoute(ConduitRoutes.ROUTE_FILE_MANAGER))
    assertEquals(ConduitDestination.DASHBOARD, ConduitDestination.fromRoute(null))
  }

  @Test
  fun homeHeadlinePrioritizesActiveTransfersThenQueueState() {
    val active = HomeSummaryBuilder.buildHeadline(
      activeCount = 2,
      queuedCount = 3,
      pausedCount = 1,
      completedCount = 10,
      aggregateSpeedBps = 4L * 1024L * 1024L,
      totalTransferredBytes = 500_000_000L,
      isQueuePaused = false
    )
    assertEquals("ACTIVE", active.badge)
    assertEquals("Downloading 2 files", active.headline)
    assertTrue(active.supportingText.contains("3 queued"))

    val pausedQueue = HomeSummaryBuilder.buildHeadline(
      activeCount = 0,
      queuedCount = 2,
      pausedCount = 1,
      completedCount = 5,
      aggregateSpeedBps = 0L,
      totalTransferredBytes = 0L,
      isQueuePaused = true
    )
    assertEquals("PAUSED", pausedQueue.badge)
    assertEquals("Queue paused", pausedQueue.headline)
    assertTrue(pausedQueue.supportingText.contains("3 downloads"))

    val queued = HomeSummaryBuilder.buildHeadline(
      activeCount = 0,
      queuedCount = 1,
      pausedCount = 0,
      completedCount = 0,
      aggregateSpeedBps = 0L,
      totalTransferredBytes = 0L,
      isQueuePaused = false
    )
    assertEquals("QUEUED", queued.badge)
    assertEquals("1 download queued", queued.headline)

    val idle = HomeSummaryBuilder.buildHeadline(
      activeCount = 0,
      queuedCount = 0,
      pausedCount = 0,
      completedCount = 4,
      aggregateSpeedBps = 0L,
      totalTransferredBytes = 1024L * 1024L,
      isQueuePaused = false
    )
    assertEquals("IDLE", idle.badge)
    assertEquals("No active transfers", idle.headline)
    assertTrue(idle.supportingText.contains("4 completed"))
  }

  @Test
  fun highlightTasksPreferActiveWorkBeforeQueuedByPriorityAndOrder() {
    val list = listOf(
      task(1L, DownloadStatus.COMPLETED, DownloadPriority.CRITICAL, queueOrder = 1),
      task(2L, DownloadStatus.QUEUED, DownloadPriority.CRITICAL, queueOrder = 2),
      task(3L, DownloadStatus.ACTIVE, DownloadPriority.NORMAL, queueOrder = 5),
      task(4L, DownloadStatus.VERIFYING, DownloadPriority.LOW, queueOrder = 4),
      task(5L, DownloadStatus.QUEUED, DownloadPriority.LOW, queueOrder = 1),
      task(6L, DownloadStatus.PAUSED, DownloadPriority.HIGH, queueOrder = 1)
    )

    val highlighted = HomeSummaryBuilder.selectHighlightTasks(list, limit = 3)
    assertEquals(listOf(3L, 4L, 2L), highlighted.map { it.id })
  }

  @Test
  fun attentionItemsAreEmptyWhenHealthyAndSurfaceRealActionableProblems() {
    val healthy = HomeSummaryBuilder.collectAttentionItems(
      failedCount = 0,
      queuedCount = 0,
      pausedCount = 0,
      isQueuePaused = false,
      activeAccount = authorizedAccount(),
      activeConnection = TelegramConnectionState.CONNECTED,
      storage = StorageSnapshot(
        directoryPath = "/storage/emulated/0/Download/ConduitDM",
        totalBytes = 10_000_000_000L,
        availableBytes = 4_000_000_000L
      ),
      proxyFailoverState = ProxyFailoverState(phase = ProxyFailoverPhase.IDLE),
      tunnelState = TunnelState.Stopped,
      schedulerState = SchedulerRuntimeState()
    )
    assertTrue(healthy.isEmpty())

    val troubled = HomeSummaryBuilder.collectAttentionItems(
      failedCount = 2,
      queuedCount = 1,
      pausedCount = 0,
      isQueuePaused = true,
      activeAccount = authorizedAccount(authState = AccountAuthState.CODE_REQUIRED),
      activeConnection = TelegramConnectionState.DISCONNECTED,
      storage = StorageSnapshot(
        directoryPath = "/storage/emulated/0/Download/ConduitDM",
        totalBytes = 10_000_000_000L,
        availableBytes = 200L * 1024L * 1024L
      ),
      proxyFailoverState = ProxyFailoverState(
        phase = ProxyFailoverPhase.ACTIVE_VERIFIED,
        verificationStatus = TunnelVerificationStatus.TELEGRAM_UNREACHABLE,
        lastError = "Telegram probe timed out"
      ),
      tunnelState = TunnelState.Connected(
        profileId = 7L,
        label = "Edge Tunnel",
        server = "1.2.3.4",
        protocol = ProxyProtocol.VLESS,
        dualStack = true,
        dnsSummary = "1.1.1.1"
      ),
      schedulerState = SchedulerRuntimeState(activeHoldReason = "Waiting for Wi-Fi")
    )

    assertEquals(
      listOf(
        "failed_downloads",
        "queue_paused",
        "account_sign_in",
        "proxy_issue",
        "low_storage",
        "scheduler_hold"
      ),
      troubled.map { it.id }
    )
    assertEquals(AttentionSeverity.DANGER, troubled.first { it.id == "failed_downloads" }.severity)
    assertEquals(HomeTargetSection.DOWNLOADS, troubled.first { it.id == "failed_downloads" }.target)
    assertEquals(HomeTargetSection.ACCOUNTS, troubled.first { it.id == "account_sign_in" }.target)
    assertEquals(HomeTargetSection.PROXIES, troubled.first { it.id == "proxy_issue" }.target)
    assertEquals(HomeTargetSection.FILE_MANAGER, troubled.first { it.id == "low_storage" }.target)
    assertEquals(HomeTargetSection.SCHEDULER, troubled.first { it.id == "scheduler_hold" }.target)
  }

  @Test
  fun queueFilterHelperDescribesOnlyActiveFiltersAndTrimsQuery() {
    assertNull(QueueFilterHelper.describeActiveFilters(null, null, ""))
    assertNull(QueueFilterHelper.describeActiveFilters("", "  ", "   "))

    val single = QueueFilterHelper.describeActiveFilters("Active", null, "")
    assertEquals("No tasks match status 'Active'.", single)

    val combined = QueueFilterHelper.describeActiveFilters("Failed", "Video", "  ubuntu.iso  ")
    assertEquals(
      "No tasks match status 'Failed' · type 'Video' · query 'ubuntu.iso'.",
      combined
    )
  }
}
