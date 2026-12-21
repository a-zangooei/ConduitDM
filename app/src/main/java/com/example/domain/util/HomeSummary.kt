package com.example.domain.util

import com.example.domain.model.AccountAuthState
import com.example.domain.model.DownloadStatus
import com.example.domain.model.DownloadTaskModel
import com.example.domain.model.ProxyFailoverPhase
import com.example.domain.model.ProxyFailoverState
import com.example.domain.model.SchedulerRuntimeState
import com.example.domain.model.StorageSnapshot
import com.example.domain.model.TelegramAccountModel
import com.example.domain.model.TelegramConnectionState
import com.example.domain.model.TunnelState
import com.example.domain.model.TunnelVerificationStatus

enum class AttentionSeverity { WARNING, DANGER }

enum class HomeTargetSection {
  DOWNLOADS,
  ACCOUNTS,
  PROXIES,
  FILE_MANAGER,
  SCHEDULER
}

data class HomeAttentionItem(
  val id: String,
  val title: String,
  val detail: String,
  val actionLabel: String,
  val target: HomeTargetSection,
  val severity: AttentionSeverity
)

data class HomeTransferHeadline(
  val badge: String,
  val headline: String,
  val supportingText: String
)

object HomeSummaryBuilder {
  fun buildHeadline(
    activeCount: Int,
    queuedCount: Int,
    pausedCount: Int,
    completedCount: Int,
    aggregateSpeedBps: Long,
    totalTransferredBytes: Long,
    isQueuePaused: Boolean
  ): HomeTransferHeadline {
    return when {
      activeCount > 0 -> {
        val speedPart = if (aggregateSpeedBps > 0L) Formatters.formatBytesPerSecond(aggregateSpeedBps) else "starting…"
        val waitingPart = if (queuedCount > 0) " · $queuedCount queued" else ""
        HomeTransferHeadline(
          badge = "ACTIVE",
          headline = "Downloading $activeCount ${if (activeCount == 1) "file" else "files"}",
          supportingText = "$speedPart$waitingPart"
        )
      }
      isQueuePaused && (queuedCount + pausedCount > 0) -> {
        val waiting = queuedCount + pausedCount
        HomeTransferHeadline(
          badge = "PAUSED",
          headline = "Queue paused",
          supportingText = "$waiting download${if (waiting == 1) "" else "s"} waiting for resume"
        )
      }
      queuedCount > 0 -> {
        HomeTransferHeadline(
          badge = "QUEUED",
          headline = "$queuedCount download${if (queuedCount == 1) "" else "s"} queued",
          supportingText = if (pausedCount > 0) "$pausedCount paused · ready in Downloads" else "Waiting for active transfer slot"
        )
      }
      pausedCount > 0 -> {
        HomeTransferHeadline(
          badge = "PAUSED",
          headline = "$pausedCount paused download${if (pausedCount == 1) "" else "s"}",
          supportingText = "Open Downloads to resume or manage queue"
        )
      }
      else -> {
        val totalText = if (totalTransferredBytes > 0L) {
          " · ${Formatters.formatBytes(totalTransferredBytes)} total"
        } else ""
        HomeTransferHeadline(
          badge = "IDLE",
          headline = "No active transfers",
          supportingText = "$completedCount completed$totalText"
        )
      }
    }
  }

  fun selectHighlightTasks(tasks: List<DownloadTaskModel>, limit: Int = 3): List<DownloadTaskModel> {
    if (tasks.isEmpty() || limit <= 0) return emptyList()
    val transferring = tasks
      .filter {
        it.status == DownloadStatus.ACTIVE ||
          it.status == DownloadStatus.VERIFYING ||
          it.status == DownloadStatus.PREPARING
      }
      .sortedWith(compareByDescending<DownloadTaskModel> { it.priority.weight }.thenBy { it.queueOrder })

    if (transferring.size >= limit) return transferring.take(limit)

    val queued = tasks
      .filter { it.status == DownloadStatus.QUEUED }
      .sortedWith(compareByDescending<DownloadTaskModel> { it.priority.weight }.thenBy { it.queueOrder })

    return (transferring + queued).take(limit)
  }

  fun collectAttentionItems(
    failedCount: Int,
    queuedCount: Int,
    pausedCount: Int,
    isQueuePaused: Boolean,
    activeAccount: TelegramAccountModel?,
    activeConnection: TelegramConnectionState?,
    storage: StorageSnapshot,
    proxyFailoverState: ProxyFailoverState,
    tunnelState: TunnelState,
    schedulerState: SchedulerRuntimeState
  ): List<HomeAttentionItem> {
    val items = mutableListOf<HomeAttentionItem>()

    if (failedCount > 0) {
      items.add(
        HomeAttentionItem(
          id = "failed_downloads",
          title = "$failedCount failed download${if (failedCount == 1) "" else "s"}",
          detail = "Retry or inspect error details in Downloads.",
          actionLabel = "Downloads",
          target = HomeTargetSection.DOWNLOADS,
          severity = AttentionSeverity.DANGER
        )
      )
    }

    if (isQueuePaused && (queuedCount + pausedCount > 0)) {
      val waiting = queuedCount + pausedCount
      items.add(
        HomeAttentionItem(
          id = "queue_paused",
          title = "Queue is paused",
          detail = "$waiting waiting task${if (waiting == 1) "" else "s"} will not start until resumed.",
          actionLabel = "Resume",
          target = HomeTargetSection.DOWNLOADS,
          severity = AttentionSeverity.WARNING
        )
      )
    }

    when {
      activeAccount == null -> {
        items.add(
          HomeAttentionItem(
            id = "no_account",
            title = "No Telegram account configured",
            detail = "Add API credentials and sign in to download Telegram files.",
            actionLabel = "Accounts",
            target = HomeTargetSection.ACCOUNTS,
            severity = AttentionSeverity.WARNING
          )
        )
      }
      activeAccount.authState != AccountAuthState.AUTHORIZED -> {
        items.add(
          HomeAttentionItem(
            id = "account_sign_in",
            title = "Telegram sign-in incomplete",
            detail = "${activeAccount.label} needs authorization before transfers start.",
            actionLabel = "Sign In",
            target = HomeTargetSection.ACCOUNTS,
            severity = AttentionSeverity.WARNING
          )
        )
      }
      activeConnection == TelegramConnectionState.FAILED -> {
        items.add(
          HomeAttentionItem(
            id = "account_failed",
            title = "Telegram connection failed",
            detail = "${activeAccount.label} could not reach Telegram.",
            actionLabel = "Check",
            target = HomeTargetSection.ACCOUNTS,
            severity = AttentionSeverity.DANGER
          )
        )
      }
    }

    val tunnelProblem = tunnelState is TunnelState.Connected && (
      proxyFailoverState.verificationStatus == TunnelVerificationStatus.TELEGRAM_UNREACHABLE ||
        proxyFailoverState.verificationStatus == TunnelVerificationStatus.TIMED_OUT ||
        proxyFailoverState.verificationStatus == TunnelVerificationStatus.FAILED
      )
    if (proxyFailoverState.phase == ProxyFailoverPhase.EXHAUSTED || tunnelProblem) {
      items.add(
        HomeAttentionItem(
          id = "proxy_issue",
          title = if (proxyFailoverState.phase == ProxyFailoverPhase.EXHAUSTED) {
            "Proxy failover exhausted"
          } else {
            "Tunnel connectivity issue"
          },
          detail = proxyFailoverState.lastError ?: "Check proxy or tunnel settings to restore reachability.",
          actionLabel = "Proxies",
          target = HomeTargetSection.PROXIES,
          severity = AttentionSeverity.DANGER
        )
      )
    }

    if (storage.isLowSpace) {
      items.add(
        HomeAttentionItem(
          id = "low_storage",
          title = "Low storage space",
          detail = "Only ${Formatters.formatBytes(storage.availableBytes)} free in Download/ConduitDM/.",
          actionLabel = "Files",
          target = HomeTargetSection.FILE_MANAGER,
          severity = AttentionSeverity.WARNING
        )
      )
    }

    val holdReason = schedulerState.activeHoldReason
    if (!holdReason.isNullOrBlank()) {
      items.add(
        HomeAttentionItem(
          id = "scheduler_hold",
          title = "Scheduler hold active",
          detail = holdReason,
          actionLabel = "Scheduler",
          target = HomeTargetSection.SCHEDULER,
          severity = AttentionSeverity.WARNING
        )
      )
    }

    return items
  }
}
