package com.example.ui.screens.dashboard

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.AccountCircle
import androidx.compose.material.icons.filled.BarChart
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Lan
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.R
import com.example.domain.model.AccountAuthState
import com.example.domain.model.DownloadStatus
import com.example.domain.model.DownloadTaskModel
import com.example.domain.model.ProxyCategory
import com.example.domain.model.ProxyFailoverPhase
import com.example.domain.model.TelegramConnectionState
import com.example.domain.model.TransferMetrics
import com.example.domain.model.TunnelState
import com.example.domain.util.AttentionSeverity
import com.example.domain.util.DownloadProgressCalculator
import com.example.domain.util.Formatters
import com.example.domain.util.HomeAttentionItem
import com.example.domain.util.HomeSummaryBuilder
import com.example.domain.util.HomeTargetSection
import com.example.domain.util.ScheduleCalculator
import com.example.domain.util.ScheduleEvaluator
import com.example.domain.util.StatisticsAggregator
import com.example.ui.components.PillTone
import com.example.ui.components.SectionHeader
import com.example.ui.components.StatusPill
import com.example.ui.components.TelemetryCard
import com.example.ui.navigation.ConduitDestination
import com.example.ui.theme.ConduitThemeExtras
import com.example.ui.theme.MonoDataStyle
import com.example.ui.viewmodel.DashboardViewModel

@Composable
fun DashboardScreen(
  viewModel: DashboardViewModel,
  onNavigate: (ConduitDestination) -> Unit,
  modifier: Modifier = Modifier
) {
  val network by viewModel.network.collectAsStateWithLifecycle()
  val storage by viewModel.storage.collectAsStateWithLifecycle()

  val accounts by viewModel.accounts.collectAsStateWithLifecycle()
  val telegramSessions by viewModel.telegramSessions.collectAsStateWithLifecycle()
  val activeAccount = accounts.firstOrNull { it.isActive } ?: accounts.firstOrNull()
  val activeConnection = activeAccount?.let { telegramSessions[it.id]?.connectionState ?: it.lastConnectionState }
  val downloads by viewModel.downloads.collectAsStateWithLifecycle()
  val downloadHistory by viewModel.downloadHistory.collectAsStateWithLifecycle()
  val dailyStats by viewModel.dailyStats.collectAsStateWithLifecycle()
  val liveMetrics by viewModel.downloadLiveMetrics.collectAsStateWithLifecycle()
  val isQueuePaused by viewModel.isQueuePaused.collectAsStateWithLifecycle()
  val proxies by viewModel.proxies.collectAsStateWithLifecycle()
  val schedules by viewModel.schedules.collectAsStateWithLifecycle()

  val tunnelState by viewModel.tunnelState.collectAsStateWithLifecycle()
  val proxyFailoverState by viewModel.proxyFailoverState.collectAsStateWithLifecycle()
  val schedulerState by viewModel.schedulerRuntimeState.collectAsStateWithLifecycle()

  val semantic = ConduitThemeExtras.colors
  val stats = remember(downloads, downloadHistory, dailyStats, liveMetrics, proxies) {
    StatisticsAggregator.aggregate(
      downloads = downloads,
      history = downloadHistory,
      dailyStats = dailyStats,
      liveMetrics = liveMetrics,
      proxies = proxies
    )
  }

  val activeDownloads = stats.activeCount
  val queuedCount = stats.queuedCount
  val pausedCount = stats.pausedCount
  val completedCount = stats.totalCompletedCount
  val failedCount = stats.currentFailedCount
  val aggregateSpeedBps = stats.aggregateLiveSpeedBps
  val reachableProxies = stats.proxySummary.reachableCount
  val tgProxies = proxies.count { it.category == ProxyCategory.TELEGRAM_PROXY }
  val activeScheduleNow = schedules.any {
    it.isEnabled && ScheduleEvaluator.isWindowActiveNow(it.startMinuteOfDay, it.endMinuteOfDay, it.daysOfWeekMask)
  }

  val headline = remember(
    activeDownloads,
    queuedCount,
    pausedCount,
    completedCount,
    aggregateSpeedBps,
    stats.totalTransferredBytes,
    isQueuePaused
  ) {
    HomeSummaryBuilder.buildHeadline(
      activeCount = activeDownloads,
      queuedCount = queuedCount,
      pausedCount = pausedCount,
      completedCount = completedCount,
      aggregateSpeedBps = aggregateSpeedBps,
      totalTransferredBytes = stats.totalTransferredBytes,
      isQueuePaused = isQueuePaused
    )
  }

  val highlightTasks = remember(downloads) {
    HomeSummaryBuilder.selectHighlightTasks(downloads, limit = 3)
  }

  val attentionItems = remember(
    failedCount,
    queuedCount,
    pausedCount,
    isQueuePaused,
    activeAccount,
    activeConnection,
    storage,
    proxyFailoverState,
    tunnelState,
    schedulerState
  ) {
    HomeSummaryBuilder.collectAttentionItems(
      failedCount = failedCount,
      queuedCount = queuedCount,
      pausedCount = pausedCount,
      isQueuePaused = isQueuePaused,
      activeAccount = activeAccount,
      activeConnection = activeConnection,
      storage = storage,
      proxyFailoverState = proxyFailoverState,
      tunnelState = tunnelState,
      schedulerState = schedulerState
    )
  }

  LazyColumn(
    modifier = modifier.fillMaxSize(),
    contentPadding = PaddingValues(16.dp),
    verticalArrangement = Arrangement.spacedBy(16.dp)
  ) {
    // 1. What is happening & what can I do next
    item {
      val heroTone = when (headline.badge) {
        "ACTIVE" -> PillTone.SUCCESS
        "PAUSED" -> PillTone.WARNING
        "QUEUED" -> PillTone.PRIMARY
        else -> PillTone.NEUTRAL
      }
      val heroBadgeLabel = when (headline.badge) {
        "ACTIVE" -> stringResource(R.string.status_active)
        "PAUSED" -> stringResource(R.string.status_paused)
        "QUEUED" -> stringResource(R.string.status_queued)
        else -> stringResource(R.string.status_idle)
      }
      val localizedHeadline = when {
        activeDownloads > 0 -> pluralStringResource(R.plurals.home_downloading_files, activeDownloads, activeDownloads)
        isQueuePaused && (queuedCount + pausedCount > 0) -> stringResource(R.string.home_headline_queue_paused)
        queuedCount > 0 -> pluralStringResource(R.plurals.home_queued_downloads, queuedCount, queuedCount)
        pausedCount > 0 -> pluralStringResource(R.plurals.home_paused_downloads, pausedCount, pausedCount)
        else -> stringResource(R.string.home_headline_idle)
      }
      val localizedBaseSupport = when {
        activeDownloads > 0 -> {
          val speedText = if (aggregateSpeedBps > 0L) {
            Formatters.formatBytesPerSecond(aggregateSpeedBps)
          } else {
            stringResource(R.string.home_starting_ellipsis)
          }
          if (queuedCount > 0) {
            "$speedText · ${pluralStringResource(R.plurals.home_queued_downloads, queuedCount, queuedCount)}"
          } else {
            speedText
          }
        }
        isQueuePaused && (queuedCount + pausedCount > 0) -> {
          val totalWaiting = queuedCount + pausedCount
          pluralStringResource(R.plurals.home_waiting_downloads, totalWaiting, totalWaiting)
        }
        queuedCount > 0 || pausedCount > 0 -> {
          val waiting = queuedCount + pausedCount
          pluralStringResource(R.plurals.home_waiting_tasks, waiting, waiting)
        }
        else -> {
          val totalText = if (stats.totalTransferredBytes > 0L) {
            stringResource(R.string.home_total_suffix, Formatters.formatBytes(stats.totalTransferredBytes))
          } else {
            ""
          }
          "$completedCount ${stringResource(R.string.home_stat_completed).lowercase()}$totalText"
        }
      }

      Surface(
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surfaceVariant,
        tonalElevation = 2.dp,
        modifier = Modifier
          .fillMaxWidth()
          .testTag("home_transfer_hero")
      ) {
        Column(
          modifier = Modifier.padding(18.dp),
          verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
          Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
          ) {
            Row(
              horizontalArrangement = Arrangement.spacedBy(8.dp),
              verticalAlignment = Alignment.CenterVertically
            ) {
              StatusPill(text = heroBadgeLabel, tone = heroTone, showDot = activeDownloads > 0)
              StatusPill(
                text = network.transportLabel,
                tone = if (network.isConnected) PillTone.PRIMARY else PillTone.DANGER
              )
            }
            IconButton(
              onClick = viewModel::refreshSystemTelemetry,
              modifier = Modifier.testTag("dashboard_refresh_button")
            ) {
              Icon(
                imageVector = Icons.Filled.Refresh,
                contentDescription = stringResource(R.string.cd_refresh),
                tint = MaterialTheme.colorScheme.onSurface
              )
            }
          }

          Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(
              text = localizedHeadline,
              style = MaterialTheme.typography.headlineSmall,
              color = MaterialTheme.colorScheme.onSurface
            )
            val offlineSuffix = stringResource(R.string.home_offline_suffix)
            val meteredSuffix = stringResource(R.string.home_metered_suffix)
            Text(
              text = buildString {
                append(localizedBaseSupport)
                if (!network.isConnected) append(offlineSuffix)
                else if (network.isMetered) append(meteredSuffix)
              },
              style = MaterialTheme.typography.bodyMedium,
              color = semantic.mutedText
            )
          }

          Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
          ) {
            Button(
              onClick = { onNavigate(ConduitDestination.DOWNLOADS) },
              modifier = Modifier
                .weight(1f)
                .heightIn(min = 48.dp)
                .testTag("quick_action_downloads")
            ) {
              Icon(Icons.Filled.Download, contentDescription = null, modifier = Modifier.size(18.dp))
              Spacer(Modifier.width(6.dp))
              Text(stringResource(R.string.home_open_downloads), maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            val secondaryDest = if (activeAccount == null || activeAccount.authState != AccountAuthState.AUTHORIZED) {
              ConduitDestination.ACCOUNTS
            } else {
              ConduitDestination.FILE_MANAGER
            }
            val secondaryLabel = stringResource(secondaryDest.labelRes)
            val secondaryIcon = if (secondaryDest == ConduitDestination.ACCOUNTS) Icons.Filled.AccountCircle else Icons.Filled.Folder
            OutlinedButton(
              onClick = { onNavigate(secondaryDest) },
              modifier = Modifier
                .heightIn(min = 48.dp)
                .testTag("home_secondary_action_button")
            ) {
              Icon(secondaryIcon, contentDescription = null, modifier = Modifier.size(18.dp))
              Spacer(Modifier.width(6.dp))
              Text(secondaryLabel, maxLines = 1)
            }
          }
        }
      }
    }

    // 2. Needs Attention (rendered only when actionable)
    if (attentionItems.isNotEmpty()) {
      item {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
          SectionHeader(title = stringResource(R.string.home_needs_attention))
          TelemetryCard(modifier = Modifier.testTag("home_attention_card")) {
            attentionItems.forEachIndexed { index, item ->
              AttentionRow(
                item = item,
                onClick = { onNavigate(mapTarget(item.target)) }
              )
              if (index < attentionItems.lastIndex) {
                HorizontalDivider(
                  modifier = Modifier.padding(vertical = 8.dp),
                  color = ConduitThemeExtras.colors.cardBorder
                )
              }
            }
          }
        }
      }
    }

    // 3. Active & Next Transfers
    if (highlightTasks.isNotEmpty()) {
      item {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
          SectionHeader(
            title = if (activeDownloads > 0) {
              stringResource(R.string.home_active_transfers)
            } else {
              stringResource(R.string.home_up_next)
            },
            actionLabel = stringResource(R.string.home_view_all),
            onActionClick = { onNavigate(ConduitDestination.DOWNLOADS) }
          )
          TelemetryCard(modifier = Modifier.testTag("home_active_transfers_card")) {
            highlightTasks.forEachIndexed { index, task ->
              HighlightTaskRow(
                task = task,
                metrics = liveMetrics[task.id],
                onClick = { onNavigate(ConduitDestination.DOWNLOADS) }
              )
              if (index < highlightTasks.lastIndex) {
                HorizontalDivider(
                  modifier = Modifier.padding(vertical = 10.dp),
                  color = ConduitThemeExtras.colors.cardBorder
                )
              }
            }
          }
        }
      }
    }

    // 4. Compact Queue & System Overview
    item {
      Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        SectionHeader(
          title = stringResource(R.string.home_queue_overview),
          actionLabel = stringResource(R.string.nav_statistics),
          onActionClick = { onNavigate(ConduitDestination.STATISTICS) }
        )
        TelemetryCard {
          Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween
          ) {
            OverviewStatColumn(
              label = stringResource(R.string.home_stat_queued),
              value = "$queuedCount",
              modifier = Modifier.weight(1f)
            )
            OverviewStatColumn(
              label = stringResource(R.string.home_stat_completed),
              value = "$completedCount",
              modifier = Modifier.weight(1f)
            )
            OverviewStatColumn(
              label = stringResource(R.string.home_stat_today),
              value = Formatters.formatBytes(stats.todayBytes),
              modifier = Modifier.weight(1f)
            )
          }

          HorizontalDivider(
            modifier = Modifier.padding(vertical = 12.dp),
            color = semantic.cardBorder
          )

          val accountValue = when {
            activeAccount == null -> stringResource(R.string.home_account_not_configured)
            activeAccount.authState == AccountAuthState.AUTHORIZED -> {
              activeAccount.displayName?.takeIf { it.isNotBlank() } ?: activeAccount.label
            }
            else -> stringResource(R.string.home_account_sign_in_short, activeAccount.label)
          }
          val accountTone = when (activeConnection) {
            TelegramConnectionState.CONNECTED -> PillTone.SUCCESS
            TelegramConnectionState.FAILED -> PillTone.DANGER
            TelegramConnectionState.WAITING_FOR_AUTH -> PillTone.WARNING
            else -> PillTone.NEUTRAL
          }
          OverviewNavRow(
            icon = Icons.Filled.AccountCircle,
            title = stringResource(R.string.home_row_account),
            subtitle = accountValue,
            badgeText = (activeConnection ?: TelegramConnectionState.DISCONNECTED).label,
            badgeTone = accountTone,
            onClick = { onNavigate(ConduitDestination.ACCOUNTS) }
          )

          HorizontalDivider(
            modifier = Modifier.padding(vertical = 8.dp),
            color = semantic.cardBorder
          )

          OverviewNavRow(
            icon = Icons.Filled.Folder,
            title = stringResource(R.string.home_row_storage),
            subtitle = pluralStringResource(
              R.plurals.home_storage_summary,
              storage.fileCount,
              Formatters.formatBytes(storage.availableBytes),
              storage.fileCount
            ),
            badgeText = if (storage.isLowSpace) {
              stringResource(R.string.status_low)
            } else {
              stringResource(R.string.status_ready)
            },
            badgeTone = if (storage.isLowSpace) PillTone.WARNING else PillTone.NEUTRAL,
            onClick = { onNavigate(ConduitDestination.FILE_MANAGER) }
          )

          HorizontalDivider(
            modifier = Modifier.padding(vertical = 8.dp),
            color = semantic.cardBorder
          )

          val proxySubtitle = when {
            tunnelState is TunnelState.Connected ->
              "${(tunnelState as TunnelState.Connected).protocol.label} · ${proxyFailoverState.verificationStatus.label}"
            !proxyFailoverState.activeProxyLabel.isNullOrBlank() -> proxyFailoverState.activeProxyLabel!!
            tgProxies == 0 -> stringResource(R.string.home_direct_connection)
            else -> stringResource(R.string.home_proxies_reachable, reachableProxies, tgProxies)
          }
          val proxyBadge = when {
            proxyFailoverState.phase == ProxyFailoverPhase.EXHAUSTED -> stringResource(R.string.status_alert)
            tunnelState is TunnelState.Connected -> stringResource(R.string.status_tunnel)
            proxyFailoverState.telegramVerified -> stringResource(R.string.status_verified)
            else -> stringResource(R.string.home_proxy_count_badge, reachableProxies, tgProxies)
          }
          val proxyTone = when {
            proxyFailoverState.phase == ProxyFailoverPhase.EXHAUSTED -> PillTone.DANGER
            tunnelState is TunnelState.Connected || proxyFailoverState.telegramVerified -> PillTone.SUCCESS
            else -> PillTone.NEUTRAL
          }
          OverviewNavRow(
            icon = Icons.Filled.Lan,
            title = stringResource(R.string.home_row_proxies),
            subtitle = proxySubtitle,
            badgeText = proxyBadge,
            badgeTone = proxyTone,
            onClick = { onNavigate(ConduitDestination.PROXIES) },
            modifier = Modifier.testTag("quick_action_proxies")
          )

          HorizontalDivider(
            modifier = Modifier.padding(vertical = 8.dp),
            color = semantic.cardBorder
          )

          val nextRun = schedulerState.nextRun
          val scheduleSubtitle = when {
            schedulerState.activeHoldReason != null -> schedulerState.activeHoldReason!!
            activeScheduleNow -> stringResource(R.string.home_schedule_active_now)
            nextRun != null -> "${nextRun.label} · ${ScheduleCalculator.formatApproximateEta(nextRun.triggerAtMillis, System.currentTimeMillis())}"
            else -> stringResource(R.string.home_schedule_none)
          }
          OverviewNavRow(
            icon = Icons.Filled.Schedule,
            title = stringResource(R.string.home_row_scheduler),
            subtitle = scheduleSubtitle,
            badgeText = stringResource(R.string.home_schedule_enabled_badge, schedules.count { it.isEnabled }),
            badgeTone = if (activeScheduleNow) PillTone.SUCCESS else PillTone.NEUTRAL,
            onClick = { onNavigate(ConduitDestination.SCHEDULER) }
          )
        }
      }
    }

    // 5. Quiet Tools & Diagnostics Shortcuts (Technical engine/version details live in Settings)
    item {
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(10.dp)
      ) {
        OutlinedButton(
          onClick = { onNavigate(ConduitDestination.LOGS) },
          modifier = Modifier
            .weight(1f)
            .heightIn(min = 48.dp)
            .testTag("quick_action_logs")
        ) {
          Icon(Icons.Filled.Terminal, contentDescription = null, modifier = Modifier.size(18.dp))
          Spacer(Modifier.width(6.dp))
          Text(stringResource(R.string.nav_logs), maxLines = 1)
        }
        OutlinedButton(
          onClick = { onNavigate(ConduitDestination.SETTINGS) },
          modifier = Modifier
            .weight(1f)
            .heightIn(min = 48.dp)
            .testTag("home_settings_diagnostics_button")
        ) {
          Icon(Icons.Filled.Settings, contentDescription = null, modifier = Modifier.size(18.dp))
          Spacer(Modifier.width(6.dp))
          Text(stringResource(R.string.home_settings_diagnostics), maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
      }
    }

    item { Spacer(modifier = Modifier.height(8.dp)) }
  }
}

private fun mapTarget(target: HomeTargetSection): ConduitDestination = when (target) {
  HomeTargetSection.DOWNLOADS -> ConduitDestination.DOWNLOADS
  HomeTargetSection.ACCOUNTS -> ConduitDestination.ACCOUNTS
  HomeTargetSection.PROXIES -> ConduitDestination.PROXIES
  HomeTargetSection.FILE_MANAGER -> ConduitDestination.FILE_MANAGER
  HomeTargetSection.SCHEDULER -> ConduitDestination.SCHEDULER
}

@Composable
private fun AttentionRow(
  item: HomeAttentionItem,
  onClick: () -> Unit
) {
  val semantic = ConduitThemeExtras.colors
  val isDanger = item.severity == AttentionSeverity.DANGER
  Row(
    modifier = Modifier
      .fillMaxWidth()
      .heightIn(min = 48.dp)
      .clickable(onClick = onClick)
      .testTag("attention_item_${item.id}"),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(10.dp)
  ) {
    Icon(
      imageVector = if (isDanger) Icons.Filled.ErrorOutline else Icons.Filled.Warning,
      contentDescription = null,
      tint = if (isDanger) semantic.danger else semantic.warning,
      modifier = Modifier.size(20.dp)
    )
    Column(modifier = Modifier.weight(1f)) {
      Text(
        text = item.title,
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.onSurface
      )
      Text(
        text = item.detail,
        style = MaterialTheme.typography.bodySmall,
        color = semantic.mutedText,
        maxLines = 2,
        overflow = TextOverflow.Ellipsis
      )
    }
    TextButton(onClick = onClick) {
      Text(item.actionLabel)
    }
  }
}

@Composable
private fun HighlightTaskRow(
  task: DownloadTaskModel,
  metrics: TransferMetrics?,
  onClick: () -> Unit
) {
  val semantic = ConduitThemeExtras.colors
  val progressState = remember(task, metrics) {
    DownloadProgressCalculator.computeTaskProgress(task, metrics)
  }
  val speedBps = metrics?.bytesPerSecond ?: task.bytesPerSecond
  val tone = when (task.status) {
    DownloadStatus.ACTIVE, DownloadStatus.VERIFYING -> PillTone.PRIMARY
    DownloadStatus.PAUSED -> PillTone.WARNING
    DownloadStatus.FAILED -> PillTone.DANGER
    DownloadStatus.COMPLETED -> PillTone.SUCCESS
    else -> PillTone.NEUTRAL
  }

  Column(
    modifier = Modifier
      .fillMaxWidth()
      .clickable(onClick = onClick)
      .testTag("home_transfer_${task.id}"),
    verticalArrangement = Arrangement.spacedBy(6.dp)
  ) {
    Row(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.SpaceBetween,
      verticalAlignment = Alignment.CenterVertically
    ) {
      Text(
        text = task.fileName,
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.onSurface,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier.weight(1f)
      )
      Spacer(Modifier.width(8.dp))
      StatusPill(text = task.status.label, tone = tone)
    }

    if (progressState.isIndeterminate || progressState.progressFraction == null) {
      LinearProgressIndicator(
        modifier = Modifier
          .fillMaxWidth()
          .height(5.dp)
          .clip(RoundedCornerShape(999.dp)),
        strokeCap = StrokeCap.Round
      )
    } else {
      LinearProgressIndicator(
        progress = { progressState.progressFraction },
        modifier = Modifier
          .fillMaxWidth()
          .height(5.dp)
          .clip(RoundedCornerShape(999.dp)),
        strokeCap = StrokeCap.Round
      )
    }

    Row(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.SpaceBetween,
      verticalAlignment = Alignment.CenterVertically
    ) {
      Text(
        text = DownloadProgressCalculator.formatProgressSummary(progressState),
        style = MonoDataStyle,
        color = MaterialTheme.colorScheme.onSurface,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier.weight(1f)
      )
      if (task.status == DownloadStatus.ACTIVE && speedBps > 0L) {
        Spacer(Modifier.width(8.dp))
        Text(
          text = stringResource(
            R.string.home_eta_format,
            Formatters.formatBytesPerSecond(speedBps),
            Formatters.formatEta(metrics?.etaSeconds)
          ),
          style = MaterialTheme.typography.labelSmall,
          color = MaterialTheme.colorScheme.primary
        )
      }
    }
  }
}

@Composable
private fun OverviewStatColumn(
  label: String,
  value: String,
  modifier: Modifier = Modifier
) {
  Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(2.dp)) {
    Text(
      text = label,
      style = MaterialTheme.typography.labelSmall,
      color = ConduitThemeExtras.colors.mutedText
    )
    Text(
      text = value,
      style = MaterialTheme.typography.titleMedium.copy(fontFeatureSettings = "tnum"),
      color = MaterialTheme.colorScheme.onSurface,
      maxLines = 1,
      overflow = TextOverflow.Ellipsis
    )
  }
}

@Composable
private fun OverviewNavRow(
  icon: ImageVector,
  title: String,
  subtitle: String,
  badgeText: String,
  badgeTone: PillTone,
  onClick: () -> Unit,
  modifier: Modifier = Modifier
) {
  val semantic = ConduitThemeExtras.colors
  Row(
    modifier = modifier
      .fillMaxWidth()
      .heightIn(min = 48.dp)
      .clickable(onClick = onClick),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(10.dp)
  ) {
    Icon(
      imageVector = icon,
      contentDescription = null,
      tint = MaterialTheme.colorScheme.primary,
      modifier = Modifier.size(20.dp)
    )
    Column(modifier = Modifier.weight(1f)) {
      Text(
        text = title,
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.onSurface
      )
      Text(
        text = subtitle,
        style = MaterialTheme.typography.bodySmall,
        color = semantic.mutedText,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis
      )
    }
    StatusPill(text = badgeText, tone = badgeTone)
    Icon(
      imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
      contentDescription = null,
      tint = semantic.mutedText,
      modifier = Modifier.size(18.dp)
    )
  }
}
