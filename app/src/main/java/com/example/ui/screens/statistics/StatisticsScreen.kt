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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.BarChart
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Lan
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.R
import com.example.domain.model.ProxyFailureKind
import com.example.domain.model.ProxyHealthStatus
import com.example.domain.model.StatsRange
import com.example.domain.util.Formatters
import com.example.domain.util.StatisticsAggregator
import com.example.domain.util.TransferChartPoint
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
  val liveMetrics by viewModel.downloadLiveMetrics.collectAsStateWithLifecycle()
  val failoverState by viewModel.failoverState.collectAsStateWithLifecycle()

  var selectedRangeName by rememberSaveable { mutableStateOf(StatsRange.DAILY.name) }
  val selectedRange = StatsRange.entries.firstOrNull { it.name == selectedRangeName } ?: StatsRange.DAILY

  val semantic = ConduitThemeExtras.colors
  val dash = stringResource(R.string.stats_dash)
  val stats = remember(downloads, downloadHistory, dailyStats, liveMetrics, proxies) {
    StatisticsAggregator.aggregate(
      downloads = downloads,
      history = downloadHistory,
      dailyStats = dailyStats,
      liveMetrics = liveMetrics,
      proxies = proxies
    )
  }
  val chartPoints = remember(selectedRange, dailyStats) {
    StatisticsAggregator.buildChartPoints(selectedRange, dailyStats)
  }
  val measuredProxies = remember(proxies) {
    proxies.filter {
      (it.healthStatus == ProxyHealthStatus.REACHABLE || it.healthStatus == ProxyHealthStatus.TELEGRAM_VERIFIED) &&
        (it.averageLatencyMs ?: it.lastLatencyMs) != null
    }
  }

  LazyColumn(
    modifier = modifier.fillMaxSize(),
    contentPadding = PaddingValues(16.dp),
    verticalArrangement = Arrangement.spacedBy(14.dp)
  ) {
    // KPI Grid — Deduplicated Real Metrics
    item {
      Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
          MetricTile(
            label = stringResource(R.string.stats_total_transferred),
            value = Formatters.formatBytes(stats.totalTransferredBytes),
            subtitle = stringResource(R.string.stats_dedup_subtitle),
            icon = Icons.Filled.BarChart,
            modifier = Modifier.weight(1f)
          )
          MetricTile(
            label = stringResource(R.string.stats_today_7d),
            value = Formatters.formatBytes(stats.todayBytes),
            subtitle = stringResource(
              R.string.stats_today_7d_sub,
              Formatters.formatBytes(stats.last7DaysBytes),
              Formatters.formatBytes(stats.last30DaysBytes)
            ),
            icon = Icons.Filled.BarChart,
            accent = MaterialTheme.colorScheme.primary,
            modifier = Modifier.weight(1f)
          )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
          MetricTile(
            label = stringResource(R.string.stats_average_speed),
            value = if (stats.averageSpeedBps > 0L) Formatters.formatBytesPerSecond(stats.averageSpeedBps) else dash,
            subtitle = if (stats.aggregateLiveSpeedBps > 0L) {
              stringResource(R.string.stats_live_speed_sub, Formatters.formatBytesPerSecond(stats.aggregateLiveSpeedBps))
            } else {
              stringResource(R.string.stats_hist_mean_sub)
            },
            icon = Icons.Filled.Speed,
            accent = semantic.success,
            modifier = Modifier.weight(1f)
          )
          MetricTile(
            label = stringResource(R.string.stats_peak_speed),
            value = if (stats.peakSpeedBps > 0L) Formatters.formatBytesPerSecond(stats.peakSpeedBps) else dash,
            subtitle = stringResource(R.string.stats_peak_sub),
            icon = Icons.Filled.Speed,
            accent = MaterialTheme.colorScheme.primary,
            modifier = Modifier.weight(1f)
          )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
          MetricTile(
            label = stringResource(R.string.stats_successful),
            value = "${stats.totalCompletedCount}",
            subtitle = pluralStringResource(R.plurals.stats_history_records, downloadHistory.size, downloadHistory.size),
            icon = Icons.Filled.CheckCircle,
            accent = semantic.success,
            modifier = Modifier.weight(1f)
          )
          MetricTile(
            label = stringResource(R.string.stats_failed),
            value = "${stats.totalFailedCount}",
            subtitle = pluralStringResource(R.plurals.stats_active_failures, stats.currentFailedCount, stats.currentFailedCount),
            icon = Icons.Filled.ErrorOutline,
            accent = if (stats.totalFailedCount > 0) semantic.danger else semantic.mutedText,
            modifier = Modifier.weight(1f)
          )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
          val rotationsText = pluralStringResource(R.plurals.stats_rotations, failoverState.rotationCount, failoverState.rotationCount)
          MetricTile(
            label = stringResource(R.string.stats_proxy_reliability),
            value = if (stats.proxySummary.totalAttempts > 0) "${stats.proxySummary.successRatePercent}%" else dash,
            subtitle = stringResource(
              R.string.stats_proxy_rel_sub,
              stats.proxySummary.successfulAttempts,
              stats.proxySummary.totalAttempts,
              rotationsText
            ),
            icon = Icons.Filled.SwapHoriz,
            accent = if (stats.proxySummary.totalAttempts > 0 && stats.proxySummary.successRatePercent >= 80) {
              semantic.success
            } else {
              MaterialTheme.colorScheme.primary
            },
            modifier = Modifier.weight(1f)
          )
          MetricTile(
            label = stringResource(R.string.stats_proxied_data),
            value = Formatters.formatBytes(stats.proxySummary.totalProxiedBytes),
            subtitle = stringResource(
              R.string.stats_proxied_uptime,
              Formatters.formatDurationShort(stats.proxySummary.totalUptimeMillis)
            ),
            icon = Icons.Filled.Lan,
            modifier = Modifier.weight(1f)
          )
        }
      }
    }

    // Daily / Weekly / Monthly Bar Chart
    item {
      Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        SectionHeader(title = stringResource(R.string.stats_transfer_volume))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
          StatsRange.entries.forEach { range ->
            FilterChip(
              selected = selectedRange == range,
              onClick = { selectedRangeName = range.name },
              label = { Text(range.label) },
              modifier = Modifier.testTag("stats_range_${range.name.lowercase()}")
            )
          }
        }
        val hasAnyData = chartPoints.any { it.bytesDownloaded > 0L }
        if (!hasAnyData) {
          EmptyStatePanel(
            icon = Icons.Filled.BarChart,
            title = stringResource(R.string.stats_empty_chart_title, selectedRange.label.lowercase()),
            description = stringResource(R.string.stats_empty_chart_desc)
          )
        } else {
          TransferBarChartCard(points = chartPoints, range = selectedRange)
        }
      }
    }

    // Measured Proxy Latency
    item {
      SectionHeader(title = stringResource(R.string.stats_latency_title))
      Spacer(modifier = Modifier.height(6.dp))
      if (measuredProxies.isEmpty()) {
        EmptyStatePanel(
          icon = Icons.Filled.Lan,
          title = stringResource(R.string.stats_empty_latency_title),
          description = stringResource(R.string.stats_empty_latency_desc)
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
              val sampleText = pluralStringResource(
                R.plurals.proxies_latency_samples,
                proxy.latencySamplesCount,
                proxy.latencySamplesCount
              )
              val latencyCd = stringResource(R.string.stats_latency_cd, proxy.label, latency.toInt())
              Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(
                  modifier = Modifier.fillMaxWidth(),
                  horizontalArrangement = Arrangement.SpaceBetween,
                  verticalAlignment = Alignment.CenterVertically
                ) {
                  Text(
                    stringResource(
                      R.string.stats_latency_row,
                      proxy.label,
                      proxy.successRatePercent,
                      sampleText
                    ),
                    style = MaterialTheme.typography.bodyMedium.copy(fontFeatureSettings = "tnum"),
                    modifier = Modifier.weight(1f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                  )
                  Text(
                    stringResource(R.string.stats_latency_ms, latency.toInt()),
                    style = MonoDataStyle,
                    color = if (isTgOk) semantic.success else MaterialTheme.colorScheme.primary
                  )
                }
                Canvas(
                  modifier = Modifier
                    .fillMaxWidth()
                    .height(8.dp)
                    .semantics {
                      contentDescription = latencyCd
                    }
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

    // Proxy Health & Failure History
    item {
      SectionHeader(title = stringResource(R.string.stats_proxy_history_title))
      Spacer(modifier = Modifier.height(6.dp))
      if (proxyHealthEvents.isEmpty()) {
        EmptyStatePanel(
          icon = Icons.Filled.History,
          title = stringResource(R.string.stats_empty_proxy_events_title),
          description = stringResource(R.string.stats_empty_proxy_events_desc)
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
            val pillText = when {
              event.failureKind != ProxyFailureKind.NONE -> event.failureKind.label
              event.telegramOk -> stringResource(R.string.status_telegram_verified)
              else -> stringResource(R.string.status_proxy_reachable)
            }
            TelemetryCard {
              Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
              ) {
                Text(
                  stringResource(R.string.stats_proxy_event_title, event.proxyLabel, event.eventType.label),
                  style = MaterialTheme.typography.titleSmall,
                  modifier = Modifier.weight(1f),
                  maxLines = 1,
                  overflow = TextOverflow.Ellipsis
                )
                StatusPill(
                  text = pillText,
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
              val formattedDate = Formatters.formatDateTime(event.timestampMillis)
              Text(
                text = event.latencyMs?.let { latencyMs ->
                  stringResource(R.string.stats_event_time_latency, formattedDate, latencyMs.toInt())
                } ?: formattedDate,
                style = MaterialTheme.typography.labelSmall,
                color = semantic.mutedText
              )
            }
          }
        }
      }
    }

    // Download History
    item {
      SectionHeader(title = stringResource(R.string.stats_download_history_title))
      Spacer(modifier = Modifier.height(6.dp))
      if (downloadHistory.isEmpty()) {
        EmptyStatePanel(
          icon = Icons.Filled.CheckCircle,
          title = stringResource(R.string.stats_empty_history_title),
          description = stringResource(R.string.stats_empty_history_desc)
        )
      } else {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
          downloadHistory.take(10).forEach { item ->
            TelemetryCard {
              Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
              ) {
                Text(
                  item.fileName,
                  style = MaterialTheme.typography.titleSmall,
                  modifier = Modifier.weight(1f),
                  maxLines = 1,
                  overflow = TextOverflow.Ellipsis
                )
                Text(Formatters.formatBytes(item.totalBytes), style = MonoDataStyle, color = semantic.mutedText)
              }
              Spacer(modifier = Modifier.height(4.dp))
              Text(
                stringResource(
                  R.string.stats_history_meta,
                  item.finalStatus.label,
                  Formatters.formatDateTime(item.completedAtMillis)
                ),
                style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = "tnum"),
                color = semantic.mutedText
              )
            }
          }
        }
      }
    }
  }
}

@Composable
private fun TransferBarChartCard(
  points: List<TransferChartPoint>,
  range: StatsRange
) {
  val semantic = ConduitThemeExtras.colors
  val maxBytes = (points.maxOfOrNull { it.bytesDownloaded } ?: 1L).coerceAtLeast(1L)
  val totalPeriodBytes = points.sumOf { it.bytesDownloaded }
  val barColor = MaterialTheme.colorScheme.primary
  val trackColor = MaterialTheme.colorScheme.surface
  val axisColor = semantic.cardBorder

  val formattedTotal = Formatters.formatBytes(totalPeriodBytes)
  val formattedPeak = Formatters.formatBytes(maxBytes)
  val summaryDescription = stringResource(R.string.stats_chart_cd, range.label, formattedTotal, formattedPeak)

  TelemetryCard(
    modifier = Modifier
      .testTag("stats_bar_chart")
      .semantics { contentDescription = summaryDescription }
  ) {
    Row(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.SpaceBetween,
      verticalAlignment = Alignment.CenterVertically
    ) {
      Text(
        text = stringResource(R.string.stats_chart_total, range.label, formattedTotal),
        style = MaterialTheme.typography.titleSmall.copy(fontFeatureSettings = "tnum")
      )
      Text(
        text = stringResource(R.string.stats_chart_peak, formattedPeak),
        style = MonoDataStyle,
        color = semantic.mutedText
      )
    }
    Spacer(modifier = Modifier.height(14.dp))
    Canvas(
      modifier = Modifier
        .fillMaxWidth()
        .height(140.dp)
    ) {
      val count = points.size.coerceAtLeast(1)
      val slotWidth = size.width / count.toFloat()
      val barWidth = (slotWidth * 0.58f).coerceAtLeast(6f)
      val bottomY = size.height - 2f

      drawLine(
        color = axisColor,
        start = Offset(0f, bottomY),
        end = Offset(size.width, bottomY),
        strokeWidth = 2f
      )
      drawLine(
        color = axisColor.copy(alpha = 0.45f),
        start = Offset(0f, size.height * 0.5f),
        end = Offset(size.width, size.height * 0.5f),
        strokeWidth = 1f
      )

      points.forEachIndexed { index, point ->
        val ratio = (point.bytesDownloaded.toFloat() / maxBytes.toFloat()).coerceIn(0f, 1f)
        val x = index * slotWidth + (slotWidth - barWidth) / 2f
        drawRoundRect(
          color = trackColor.copy(alpha = 0.55f),
          topLeft = Offset(x, 4f),
          size = Size(barWidth, bottomY - 4f),
          cornerRadius = CornerRadius(6f, 6f)
        )
        if (point.bytesDownloaded > 0L) {
          val barHeight = ((bottomY - 4f) * ratio).coerceAtLeast(6f)
          drawRoundRect(
            color = barColor,
            topLeft = Offset(x, bottomY - barHeight),
            size = Size(barWidth, barHeight),
            cornerRadius = CornerRadius(6f, 6f)
          )
        }
      }
    }
    Spacer(modifier = Modifier.height(6.dp))
    // Keep x-axis labels clean and uncluttered
    val labelStep = if (points.size > 10) 2 else 1
    Row(
      modifier = Modifier.fillMaxWidth().padding(horizontal = 2.dp),
      horizontalArrangement = Arrangement.SpaceBetween
    ) {
      points.forEachIndexed { index, point ->
        val show = index % labelStep == 0 || index == points.lastIndex
        Text(
          text = if (show) point.label else "",
          style = MaterialTheme.typography.labelSmall,
          color = semantic.mutedText,
          textAlign = TextAlign.Center,
          maxLines = 1,
          modifier = Modifier.weight(1f)
        )
      }
    }
  }
}
