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
import androidx.compose.material.icons.filled.Lan
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.domain.model.DownloadStatus
import com.example.domain.model.ProxyCategory
import com.example.domain.model.ProxyHealthStatus
import com.example.domain.util.Formatters
import com.example.ui.components.EmptyStatePanel
import com.example.ui.components.MetricTile
import com.example.ui.components.SectionHeader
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

  val semantic = ConduitThemeExtras.colors
  val totalDownloadedBytes = downloads.sumOf { it.downloadedBytes } +
    downloadHistory.sumOf { it.totalBytes } +
    dailyStats.sumOf { it.bytesDownloaded }
  val completedCount = downloads.count { it.status == DownloadStatus.COMPLETED } +
    downloadHistory.count { it.finalStatus == DownloadStatus.COMPLETED }
  val failedCount = downloads.count { it.status == DownloadStatus.FAILED } +
    downloadHistory.count { it.finalStatus == DownloadStatus.FAILED }
  val reachableProxies = proxies.filter {
    it.category == ProxyCategory.TELEGRAM_PROXY &&
      it.healthStatus == ProxyHealthStatus.REACHABLE &&
      it.lastLatencyMs != null
  }
  val avgLatency = reachableProxies.mapNotNull { it.lastLatencyMs }.takeIf { it.isNotEmpty() }?.average()?.toLong()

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
            label = "Avg TCP RTT",
            value = if (avgLatency != null) "$avgLatency ms" else "—",
            subtitle = "${reachableProxies.size} probed endpoint${if (reachableProxies.size == 1) "" else "s"}",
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
      }
    }

    item {
      SectionHeader(title = "Measured Proxy Latency (TCP RTT)")
      Spacer(modifier = Modifier.height(6.dp))
      if (reachableProxies.isEmpty()) {
        EmptyStatePanel(
          icon = Icons.Filled.Lan,
          title = "No latency probes recorded yet",
          description = "Run a real TCP Test from the Proxies screen to populate measured round-trip latency bars here. No synthetic history is fabricated."
        )
      } else {
        val maxLatency = (reachableProxies.maxOfOrNull { it.lastLatencyMs ?: 0L } ?: 1L).coerceAtLeast(1L)
        val barColor = MaterialTheme.colorScheme.primary
        val trackColor = MaterialTheme.colorScheme.surface
        TelemetryCard {
          Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            reachableProxies.take(8).forEach { proxy ->
              val latency = proxy.lastLatencyMs ?: 0L
              val ratio = (latency.toFloat() / maxLatency.toFloat()).coerceIn(0.05f, 1f)
              Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(
                  modifier = Modifier.fillMaxWidth(),
                  horizontalArrangement = Arrangement.SpaceBetween
                ) {
                  Text(proxy.label, style = MaterialTheme.typography.bodyMedium)
                  Text("$latency ms", style = MonoDataStyle, color = MaterialTheme.colorScheme.primary)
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
                    color = barColor,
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
      SectionHeader(title = "Download History")
      Spacer(modifier = Modifier.height(6.dp))
      if (downloadHistory.isEmpty()) {
        EmptyStatePanel(
          icon = Icons.Filled.CheckCircle,
          title = "No completed download history",
          description = "History records will persist automatically once real TDLib transfers complete in Phase 2."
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
