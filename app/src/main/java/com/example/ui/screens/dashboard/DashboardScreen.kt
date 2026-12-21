package com.example.ui.screens.dashboard

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AccountCircle
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Lan
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.Storage
import androidx.compose.material.icons.filled.Wifi
import androidx.compose.material.icons.filled.WifiOff
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.domain.model.AccountAuthState
import com.example.domain.model.DownloadStatus
import com.example.domain.model.EngineReadiness
import com.example.domain.model.ProxyCategory
import com.example.domain.model.ProxyFailoverPhase
import com.example.domain.model.ProxyHealthStatus
import com.example.domain.model.TelegramConnectionState
import com.example.domain.model.TunnelState
import com.example.domain.model.TunnelVerificationStatus
import com.example.domain.util.Formatters
import com.example.domain.util.ScheduleEvaluator
import com.example.domain.util.StatisticsAggregator
import com.example.ui.components.MetricTile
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
  val vaultHealth by viewModel.vaultHealth.collectAsStateWithLifecycle()
  val tgEngine by viewModel.telegramEngineReadiness.collectAsStateWithLifecycle()
  val dlEngine by viewModel.downloadEngineReadiness.collectAsStateWithLifecycle()
  val tunnelEngine by viewModel.tunnelEngineReadiness.collectAsStateWithLifecycle()

  val accounts by viewModel.accounts.collectAsStateWithLifecycle()
  val telegramSessions by viewModel.telegramSessions.collectAsStateWithLifecycle()
  val apiProfiles by viewModel.apiProfiles.collectAsStateWithLifecycle()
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
  val stats = androidx.compose.runtime.remember(downloads, downloadHistory, dailyStats, liveMetrics, proxies) {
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

  LazyColumn(
    modifier = modifier.fillMaxSize(),
    contentPadding = PaddingValues(16.dp),
    verticalArrangement = Arrangement.spacedBy(14.dp)
  ) {
    // Hero status card with subtle geometric conduit motif
    item {
      val primary = MaterialTheme.colorScheme.primary
      val surfaceVar = MaterialTheme.colorScheme.surfaceVariant
      Box(
        modifier = Modifier
          .fillMaxWidth()
          .clip(MaterialTheme.shapes.large)
          .background(
            Brush.linearGradient(
              colors = listOf(
                MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f),
                surfaceVar
              )
            )
          )
      ) {
        Canvas(modifier = Modifier.matchParentSize()) {
          val lineColor = primary.copy(alpha = 0.08f)
          drawLine(lineColor, Offset(size.width * 0.72f, 0f), Offset(size.width, size.height * 0.55f), strokeWidth = 2f)
          drawLine(lineColor, Offset(size.width * 0.80f, 0f), Offset(size.width, size.height * 0.35f), strokeWidth = 1.5f)
        }
        Column(modifier = Modifier.padding(18.dp)) {
          Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
          ) {
            Row(
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
              StatusPill(
                text = "LIVE · MONITORING",
                tone = PillTone.PRIMARY,
                showDot = true
              )
              StatusPill(
                text = network.transportLabel.uppercase(),
                tone = if (network.isConnected) PillTone.SUCCESS else PillTone.DANGER,
                showDot = true
              )
            }
            IconButton(
              onClick = viewModel::refreshSystemTelemetry,
              modifier = Modifier.testTag("dashboard_refresh_button")
            ) {
              Icon(
                imageVector = Icons.Filled.Refresh,
                contentDescription = "Refresh system status",
                tint = MaterialTheme.colorScheme.onSurface
              )
            }
          }
          Spacer(modifier = Modifier.height(10.dp))
          Text(
            text = "Conduit Control Center",
            style = MaterialTheme.typography.headlineMedium,
            color = MaterialTheme.colorScheme.onSurface
          )
          Spacer(modifier = Modifier.height(4.dp))
          Text(
            text = "Live state from TDLib 1.8.72, libbox 2.1.6, scheduler automation, structured Room DB v10 logging, and event notifications.",
            style = MaterialTheme.typography.bodyMedium,
            color = semantic.mutedText
          )
          Spacer(modifier = Modifier.height(12.dp))
          Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
          ) {
            Icon(
              imageVector = if (network.isConnected) Icons.Filled.Wifi else Icons.Filled.WifiOff,
              contentDescription = null,
              modifier = Modifier.size(16.dp),
              tint = if (network.isConnected) semantic.success else semantic.danger
            )
            Text(
              text = when {
                !network.isConnected -> "No active internet connection"
                network.isMetered -> "Connected · Metered network"
                else -> "Connected · Unmetered network"
              },
              style = MaterialTheme.typography.labelMedium,
              color = MaterialTheme.colorScheme.onSurface
            )
          }
        }
      }
    }

    // Real-time Telemetry Grid (Active, Queued, Completed, Failed, Speed, Total Data, Proxy, Schedules)
    item {
      Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
          MetricTile(
            label = "Active",
            value = "$activeDownloads",
            subtitle = if (isQueuePaused) "Queue paused" else "$pausedCount paused",
            icon = Icons.Filled.Download,
            accent = when {
              isQueuePaused -> semantic.warning
              activeDownloads > 0 -> semantic.success
              else -> MaterialTheme.colorScheme.primary
            },
            modifier = Modifier.weight(1f)
          )
          MetricTile(
            label = "Queued",
            value = "$queuedCount",
            subtitle = "$completedCount completed · $failedCount failed",
            icon = Icons.Filled.Schedule,
            accent = if (failedCount > 0) semantic.danger else MaterialTheme.colorScheme.primary,
            modifier = Modifier.weight(1f)
          )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
          MetricTile(
            label = "Live Speed",
            value = if (aggregateSpeedBps > 0L) Formatters.formatBytesPerSecond(aggregateSpeedBps) else "0 B/s",
            subtitle = if (stats.peakSpeedBps > 0L) "Peak ${Formatters.formatBytesPerSecond(stats.peakSpeedBps)}" else "Idle",
            icon = Icons.Filled.Refresh,
            accent = if (aggregateSpeedBps > 0L) semantic.success else semantic.mutedText,
            modifier = Modifier.weight(1f)
          )
          MetricTile(
            label = "Total Data",
            value = Formatters.formatBytes(stats.totalTransferredBytes),
            subtitle = "Today ${Formatters.formatBytes(stats.todayBytes)}",
            icon = Icons.Filled.Storage,
            accent = MaterialTheme.colorScheme.primary,
            modifier = Modifier.weight(1f)
          )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
          val proxyTileValue = when {
            proxyFailoverState.phase == ProxyFailoverPhase.HOLDING_TRANSFERS ||
              proxyFailoverState.phase == ProxyFailoverPhase.SWITCHING ||
              proxyFailoverState.phase == ProxyFailoverPhase.VERIFYING_TELEGRAM -> "SWITCH"
            proxyFailoverState.phase == ProxyFailoverPhase.EXHAUSTED -> "ALERT"
            tunnelState is TunnelState.Connected -> when (proxyFailoverState.verificationStatus) {
              TunnelVerificationStatus.VERIFIED -> "TUN OK"
              TunnelVerificationStatus.TUNNEL_CONNECTED_VERIFYING -> "TUN CHK"
              TunnelVerificationStatus.TELEGRAM_UNREACHABLE,
              TunnelVerificationStatus.TIMED_OUT,
              TunnelVerificationStatus.FAILED -> "TUN ERR"
              else -> "TUN"
            }
            proxyFailoverState.telegramVerified -> "TG OK"
            else -> "$reachableProxies/$tgProxies"
          }
          val proxyTileSubtitle = when {
            proxyFailoverState.phase == ProxyFailoverPhase.EXHAUSTED ->
              proxyFailoverState.lastError ?: "No healthy proxy"
            proxyFailoverState.isHoldingDownloads ||
              proxyFailoverState.phase == ProxyFailoverPhase.SWITCHING ||
              proxyFailoverState.phase == ProxyFailoverPhase.VERIFYING_TELEGRAM ->
              proxyFailoverState.phase.label
            tunnelState is TunnelState.Connected ->
              "${(tunnelState as TunnelState.Connected).protocol.label} · ${proxyFailoverState.verificationStatus.label}"
            !proxyFailoverState.activeProxyLabel.isNullOrBlank() ->
              buildString {
                append(proxyFailoverState.activeProxyLabel)
                proxyFailoverState.smoothedLatencyMs?.let { append(" · ${it}ms") }
              }
            tgProxies == 0 -> "Direct mode"
            else -> "Verified / total"
          }
          val proxyTileAccent = when {
            proxyFailoverState.phase == ProxyFailoverPhase.EXHAUSTED -> semantic.danger
            tunnelState is TunnelState.Connected -> when (proxyFailoverState.verificationStatus) {
              TunnelVerificationStatus.VERIFIED -> semantic.success
              TunnelVerificationStatus.TELEGRAM_UNREACHABLE,
              TunnelVerificationStatus.TIMED_OUT,
              TunnelVerificationStatus.FAILED -> semantic.danger
              else -> semantic.warning
            }
            proxyFailoverState.isHoldingDownloads ||
              proxyFailoverState.phase == ProxyFailoverPhase.SWITCHING ||
              proxyFailoverState.phase == ProxyFailoverPhase.VERIFYING_TELEGRAM -> semantic.warning
            proxyFailoverState.telegramVerified || reachableProxies > 0 -> semantic.success
            else -> MaterialTheme.colorScheme.primary
          }
          MetricTile(
            label = "Active Proxy",
            value = proxyTileValue,
            subtitle = proxyTileSubtitle,
            icon = Icons.Filled.Lan,
            accent = proxyTileAccent,
            modifier = Modifier.weight(1f)
          )
          val nextRun = schedulerState.nextRun
          val scheduleSubtitle = when {
            schedulerState.activeHoldReason != null -> schedulerState.activeHoldReason!!
            activeScheduleNow -> "Window active now"
            nextRun != null -> "${nextRun.label} · ${com.example.domain.util.ScheduleCalculator.formatApproximateEta(nextRun.triggerAtMillis, System.currentTimeMillis())}"
            else -> "No upcoming window"
          }
          MetricTile(
            label = "Schedules",
            value = "${schedules.count { it.isEnabled }}",
            subtitle = scheduleSubtitle,
            icon = Icons.Filled.Schedule,
            accent = when {
              schedulerState.activeHoldReason != null -> semantic.warning
              activeScheduleNow -> semantic.success
              else -> semantic.mutedText
            },
            modifier = Modifier.weight(1f)
          )
        }
      }
    }

    // Active Telegram Account Status
    item {
      SectionHeader(
        title = "Active Telegram Account",
        actionLabel = "Accounts",
        onActionClick = { onNavigate(ConduitDestination.ACCOUNTS) }
      )
      Spacer(modifier = Modifier.height(6.dp))
      TelemetryCard {
        if (activeAccount == null) {
          Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
          ) {
            Column(modifier = Modifier.weight(1f)) {
              Text("No account configured", style = MaterialTheme.typography.titleSmall)
              Text(
                "Add your API credentials and sign in with Phone or QR code.",
                style = MaterialTheme.typography.bodySmall,
                color = semantic.mutedText
              )
            }
            StatusPill(text = "DISCONNECTED", tone = PillTone.NEUTRAL)
          }
        } else {
          val conn = activeConnection ?: TelegramConnectionState.DISCONNECTED
          val connTone = when (conn) {
            TelegramConnectionState.CONNECTED -> PillTone.SUCCESS
            TelegramConnectionState.INITIALIZING,
            TelegramConnectionState.CONNECTING,
            TelegramConnectionState.RECONNECTING -> PillTone.PRIMARY
            TelegramConnectionState.WAITING_FOR_AUTH -> PillTone.WARNING
            TelegramConnectionState.DISCONNECTED -> PillTone.NEUTRAL
            TelegramConnectionState.FAILED -> PillTone.DANGER
          }
          Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
          ) {
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
              Text(activeAccount.label, style = MaterialTheme.typography.titleSmall)
              Text(
                text = if (activeAccount.authState == AccountAuthState.AUTHORIZED && !activeAccount.displayName.isNullOrBlank()) {
                  buildString {
                    append(activeAccount.displayName)
                    if (!activeAccount.username.isNullOrBlank()) append(" (@${activeAccount.username})")
                  }
                } else {
                  "Not signed in · ${if (activeAccount.useTestDc) "Test DC" else "Prod DC"}"
                },
                style = MaterialTheme.typography.bodySmall,
                color = semantic.mutedText,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
              )
            }
            Spacer(modifier = Modifier.width(8.dp))
            StatusPill(text = conn.label.uppercase(), tone = connTone, showDot = true)
          }
        }
      }
    }

    // Storage Card
    item {
      SectionHeader(
        title = "Managed Storage",
        actionLabel = "Files",
        onActionClick = { onNavigate(ConduitDestination.FILE_MANAGER) }
      )
      Spacer(modifier = Modifier.height(6.dp))
      TelemetryCard {
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.SpaceBetween,
          verticalAlignment = Alignment.CenterVertically
        ) {
          Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Icon(
              imageVector = Icons.Filled.Storage,
              contentDescription = null,
              tint = if (storage.isLowSpace) semantic.warning else MaterialTheme.colorScheme.primary,
              modifier = Modifier.size(18.dp)
            )
            Text(
              text = "${Formatters.formatBytes(storage.availableBytes)} free",
              style = MonoDataStyle,
              color = MaterialTheme.colorScheme.onSurface
            )
          }
          StatusPill(
            text = if (storage.isLowSpace) "LOW SPACE" else "${storage.fileCount} FILES",
            tone = if (storage.isLowSpace) PillTone.WARNING else PillTone.NEUTRAL
          )
        }
        Spacer(modifier = Modifier.height(10.dp))
        LinearProgressIndicator(
          progress = { storage.usedFraction },
          modifier = Modifier
            .fillMaxWidth()
            .height(6.dp)
            .clip(RoundedCornerShape(999.dp)),
          color = if (storage.isLowSpace) semantic.warning else MaterialTheme.colorScheme.primary,
          trackColor = MaterialTheme.colorScheme.surface,
          strokeCap = StrokeCap.Round
        )
        Spacer(modifier = Modifier.height(8.dp))
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.SpaceBetween
        ) {
          Text(
            text = "Device total: ${Formatters.formatBytes(storage.totalBytes)}",
            style = MaterialTheme.typography.bodySmall,
            color = semantic.mutedText
          )
          Text(
            text = "App data: ${Formatters.formatBytes(storage.usedByAppBytes)}",
            style = MaterialTheme.typography.bodySmall,
            color = semantic.mutedText
          )
        }
      }
    }

    // Security Vault status
    item {
      TelemetryCard {
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.SpaceBetween,
          verticalAlignment = Alignment.CenterVertically
        ) {
          Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            modifier = Modifier.weight(1f)
          ) {
            Icon(
              imageVector = Icons.Filled.Security,
              contentDescription = null,
              tint = if (vaultHealth.isHealthy) semantic.success else semantic.danger,
              modifier = Modifier.size(20.dp)
            )
            Column {
              Text(
                text = "Credential Vault",
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurface
              )
              Text(
                text = vaultHealth.detail,
                style = MaterialTheme.typography.bodySmall,
                color = semantic.mutedText,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
              )
            }
          }
          StatusPill(
            text = if (vaultHealth.isHealthy) "VERIFIED" else "CHECK",
            tone = if (vaultHealth.isHealthy) PillTone.SUCCESS else PillTone.DANGER,
            showDot = true
          )
        }
      }
    }

    // Quick Actions
    item {
      SectionHeader(title = "Quick Actions")
      Spacer(modifier = Modifier.height(6.dp))
      Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
          OutlinedButton(
            onClick = { onNavigate(ConduitDestination.DOWNLOADS) },
            modifier = Modifier
              .weight(1f)
              .testTag("quick_action_downloads")
          ) {
            Icon(Icons.Filled.Download, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(6.dp))
            Text("Downloads", maxLines = 1)
          }
          OutlinedButton(
            onClick = { onNavigate(ConduitDestination.PROXIES) },
            modifier = Modifier
              .weight(1f)
              .testTag("quick_action_proxies")
          ) {
            Icon(Icons.Filled.Lan, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(6.dp))
            Text("Proxies", maxLines = 1)
          }
        }
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
          OutlinedButton(
            onClick = { onNavigate(ConduitDestination.STATISTICS) },
            modifier = Modifier
              .weight(1f)
              .testTag("quick_action_statistics")
          ) {
            Text("Statistics", maxLines = 1)
          }
          OutlinedButton(
            onClick = { onNavigate(ConduitDestination.LOGS) },
            modifier = Modifier
              .weight(1f)
              .testTag("quick_action_logs")
          ) {
            Text("Logs", maxLines = 1)
          }
        }
      }
    }

    // Engine Readiness Cards
    item {
      SectionHeader(
        title = "Engine Readiness",
        actionLabel = "Settings",
        onActionClick = { onNavigate(ConduitDestination.SETTINGS) }
      )
      Spacer(modifier = Modifier.height(6.dp))
      Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        EngineStatusRow(tgEngine)
        EngineStatusRow(dlEngine)
        EngineStatusRow(tunnelEngine)
      }
    }

    item { Spacer(modifier = Modifier.height(8.dp)) }
  }
}

@Composable
private fun EngineStatusRow(engine: EngineReadiness) {
  TelemetryCard {
    Row(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.SpaceBetween,
      verticalAlignment = Alignment.CenterVertically
    ) {
      Text(
        text = engine.name,
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.onSurface,
        modifier = Modifier.weight(1f)
      )
      Spacer(modifier = Modifier.width(8.dp))
      StatusPill(
        text = engine.phaseLabel.uppercase(),
        tone = if (engine.isOperational) PillTone.SUCCESS else PillTone.WARNING
      )
    }
    Spacer(modifier = Modifier.height(6.dp))
    Text(
      text = engine.summary,
      style = MaterialTheme.typography.bodySmall,
      color = ConduitThemeExtras.colors.mutedText
    )
    Spacer(modifier = Modifier.height(4.dp))
    Text(
      text = "License: ${engine.licenseNote}",
      style = MaterialTheme.typography.labelSmall,
      color = MaterialTheme.colorScheme.primary
    )
  }
}
