package com.example.ui.screens.statistics

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.BarChart
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Lan
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.domain.model.DownloadStatus
import com.example.domain.model.ProxyFailureKind
import com.example.domain.model.ProxyHealthStatus
import com.example.domain.util.Formatters
import com.example.ui.components.EmptyStatePanel
import com.example.ui.components.MetricTile
import com.example.ui.components.PillTone
import com.example.ui.components.SectionHeader
import com.example.ui.components.StatusPill
import com.example.ui.components.TelemetryCard
import com.example.ui.theme.ConduitThemeExtras
import com.example.ui.theme.MonoDataStyle
import com.example.ui.viewmodel.StatisticsViewModel

@Composable
fun StatisticsScreen(
  viewModel: StatisticsViewModel,
  modifier: Modifier = Modifier
) {
  val downloads by viewModel.downloads.collectAsStateWithLifecycle()
  val downloadHistory by viewModel.downloadHistory.collectAsStateWithLifecycle()
  val proxies by viewModel.proxies.collectAsStateWithLifecycle()
  val dailyStats by viewModel.dailyStats.collectAsStateWithLifecycle()
  val proxyHealthEvents by viewModel.proxyHealthEvents.collectAsStateWithLifecycle()
  val failoverState by viewModel.failoverState.collectAsStateWithLifecycle()

  val semantic = ConduitThemeExtras.colors
  val totalDownloadedBytes = downloads.sumOf { it.downloadedBytes } +
    downloadHistory.sumOf { it.totalBytes } +
    dailyStats.sumOf { it.bytesDownloaded }
  val completedCount = downloads.count { it.status == DownloadStatus.COMPLETED } +
    downloadHistory.count { it.finalStatus == DownloadStatus.COMPLETED }
  val failedCount = downloads.count { it.status == DownloadStatus.FAILED } +
    downloadHistory.count { it.finalStatus == DownloadStatus.FAILED }
  val measuredProxies = proxies.filter {
    (it.healthStatus == ProxyHealthStatus.REACHABLE || it.healthStatus == ProxyHealthStatus.TELEGRAM_VERIFIED) &&
      (it.averageLatencyMs ?: it.lastLatencyMs) != null
  }
  val avgLatency = measuredProxies.mapNotNull { it.averageLatencyMs ?: it.lastLatencyMs }
    .takeIf { it.isNotEmpty() }?.average()?.toLong()

  val totalProxyConnections = proxies.sumOf { it.totalConnections }
  val totalProxySuccess = proxies.sumOf { it.successfulConnections }
  val overallSuccessRate = if (totalProxyConnections > 0) {
    ((totalProxySuccess * 100.0) / totalProxyConnections.toDouble()).toInt().coerceIn(0, 100)
  } else 0
  val totalProxiedBytes = proxies.sumOf { it.totalTransferredBytes }
  val totalProxyUptimeMillis = proxies.sumOf { it.totalUptimeMillis }

  LazyColumn(
    modifier = modifier.fillMaxSize(),
    contentPadding = PaddingValues(16.dp),
    verticalArrangement = Arrangement.spacedBy(14.dp)
  ) {
    item {
      Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
          MetricTile(
            label = "Downloaded",
            value = Formatters.formatBytes(totalDownloadedBytes),
            subtitle = "Real persisted bytes",
            icon = Icons.Filled.BarChart,
            modifier = Modifier.weight(1f)
          )
          MetricTile(
            label = "Avg Smoothed RTT",
            value = if (avgLatency != null) "$avgLatency ms" else "—",
            subtitle = "${measuredProxies.size} measured profile${if (measuredProxies.size == 1) "" else "s"}",
            icon = Icons.Filled.Speed,
            accent = semantic.success,
            modifier = Modifier.weight(1f)
          )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
          MetricTile(
            label = "Completed",
            value = "$completedCount",
            subtitle = "${downloadHistory.size} history · ${downloads.size} queue",
            icon = Icons.Filled.CheckCircle,
            accent = semantic.success,
            modifier = Modifier.weight(1f)
          )
          MetricTile(
            label = "Failed",
            value = "$failedCount",
            subtitle = "Retry-eligible",
            icon = Icons.Filled.ErrorOutline,
            accent = if (failedCount > 0) semantic.danger else semantic.mutedText,
            modifier = Modifier.weight(1f)
          )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
          MetricTile(
            label = "Proxy Success",
            value = if (totalProxyConnections > 0) "$overallSuccessRate%" else "—",
            subtitle = "$totalProxySuccess/$totalProxyConnections attempts · ${failoverState.rotationCount} rot",
            icon = Icons.Filled.SwapHoriz,
            accent = if (totalProxyConnections > 0 && overallSuccessRate >= 80) semantic.success else MaterialTheme.colorScheme.primary,
            modifier = Modifier.weight(1f)
          )
          MetricTile(
            label = "Proxied Data",
            value = Formatters.formatBytes(totalProxiedBytes),
            subtitle = "Uptime ${Formatters.formatDurationShort(totalProxyUptimeMillis)}",
            icon = Icons.Filled.Lan,
            modifier = Modifier.weight(1f)
          )
        }
      }
    }

    item {
      SectionHeader(title = "Measured Proxy Latency (Smoothed RTT)")
      Spacer(modifier = Modifier.height(6.dp))
      if (measuredProxies.isEmpty()) {
        EmptyStatePanel(
          icon = Icons.Filled.Lan,
          title = "No latency probes recorded yet",
          description = "Run a real Probe from the Proxies screen to populate smoothed round-trip latency bars here. No synthetic history is fabricated."
        )
      } else {
        val maxLatency = (measuredProxies.maxOfOrNull { it.averageLatencyMs ?: it.lastLatencyMs ?: 0L } ?: 1L).coerceAtLeast(1L)
        val barColor = MaterialTheme.colorScheme.primary
        val verifiedBarColor = semantic.success
        val trackColor = MaterialTheme.colorScheme.surface
        TelemetryCard {
          Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            measuredProxies.take(8).forEach { proxy ->
              val latency = proxy.averageLatencyMs ?: proxy.lastLatencyMs ?: 0L
              val ratio = (latency.toFloat() / maxLatency.toFloat()).coerceIn(0.05f, 1f)
              val isTgOk = proxy.healthStatus == ProxyHealthStatus.TELEGRAM_VERIFIED
              Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(
                  modifier = Modifier.fillMaxWidth(),
                  horizontalArrangement = Arrangement.SpaceBetween,
                  verticalAlignment = Alignment.CenterVertically
                ) {
                  Text(
                    "${proxy.label} (${proxy.successRatePercent}% · ${proxy.latencySamplesCount}s)",
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.weight(1f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                  )
                  Text(
                    "$latency ms",
                    style = MonoDataStyle,
                    color = if (isTgOk) semantic.success else MaterialTheme.colorScheme.primary
                  )
                }
                Canvas(
                  modifier = Modifier
                    .fillMaxWidth()
                    .height(8.dp)
                ) {
                  drawRoundRect(
                    color = trackColor,
                    cornerRadius = CornerRadius(8f, 8f)
                  )
                  drawRoundRect(
                    color = if (isTgOk) verifiedBarColor else barColor,
                    topLeft = Offset.Zero,
                    size = Size(size.width * ratio, size.height),
                    cornerRadius = CornerRadius(8f, 8f)
                  )
                }
              }
            }
          }
        }
      }
    }

    item {
      SectionHeader(title = "Proxy Health & Failure History")
      Spacer(modifier = Modifier.height(6.dp))
      if (proxyHealthEvents.isEmpty()) {
        EmptyStatePanel(
          icon = Icons.Filled.History,
          title = "No proxy health events recorded",
          description = "Probes, failover switches, and connection failures are persisted here automatically."
        )
      } else {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
          proxyHealthEvents.take(12).forEach { event ->
            val tone = when {
              event.failureKind != ProxyFailureKind.NONE -> PillTone.DANGER
              event.telegramOk -> PillTone.SUCCESS
              event.reachabilityOk -> PillTone.WARNING
              else -> PillTone.NEUTRAL
            }
            TelemetryCard {
              Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
              ) {
                Text(
                  "${event.proxyLabel} · ${event.eventType.label}",
                  style = MaterialTheme.typography.titleSmall,
                  modifier = Modifier.weight(1f),
                  maxLines = 1,
                  overflow = TextOverflow.Ellipsis
                )
                StatusPill(
                  text = if (event.failureKind != ProxyFailureKind.NONE) event.failureKind.label.uppercase() else if (event.telegramOk) "TG OK" else "PROXY OK",
                  tone = tone
                )
              }
              if (event.detail.isNotBlank()) {
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                  event.detail,
                  style = MaterialTheme.typography.bodySmall,
                  color = semantic.mutedText,
                  maxLines = 2,
                  overflow = TextOverflow.Ellipsis
                )
              }
              Spacer(modifier = Modifier.height(4.dp))
              Text(
                buildString {
                  append(Formatters.formatDateTime(event.timestampMillis))
                  event.latencyMs?.let { append(" · $it ms") }
                },
                style = MaterialTheme.typography.labelSmall,
                color = semantic.mutedText
              )
            }
          }
        }
      }
    }

    item {
      SectionHeader(title = "Download History")
      Spacer(modifier = Modifier.height(6.dp))
      if (downloadHistory.isEmpty()) {
        EmptyStatePanel(
          icon = Icons.Filled.CheckCircle,
          title = "No completed download history",
          description = "History records persist automatically once transfers complete."
        )
      } else {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
          downloadHistory.take(10).forEach { item ->
            TelemetryCard {
              Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
              ) {
                Text(item.fileName, style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                Text(Formatters.formatBytes(item.totalBytes), style = MonoDataStyle, color = semantic.mutedText)
              }
              Spacer(modifier = Modifier.height(4.dp))
              Text(
                "${item.finalStatus.label} · ${Formatters.formatDateTime(item.completedAtMillis)}",
                style = MaterialTheme.typography.bodySmall,
                color = semantic.mutedText
              )
            }
          }
        }
      }
    }
  }
}
