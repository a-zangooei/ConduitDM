package com.example.domain.util

import com.example.domain.model.DailyStatModel
import com.example.domain.model.DownloadHistoryModel
import com.example.domain.model.DownloadStatus
import com.example.domain.model.DownloadTaskModel
import com.example.domain.model.ProxyHealthStatus
import com.example.domain.model.ProxyProfileModel
import com.example.domain.model.StatsRange
import com.example.domain.model.TransferMetrics
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale
import java.util.TimeZone

data class TransferChartPoint(
  val key: String,
  val label: String,
  val bytesDownloaded: Long,
  val filesCompleted: Int,
  val filesFailed: Int
)

data class ProxyReliabilitySummary(
  val totalAttempts: Int,
  val successfulAttempts: Int,
  val failedAttempts: Int,
  val successRatePercent: Int,
  val totalProxiedBytes: Long,
  val totalUptimeMillis: Long,
  val telegramVerifiedCount: Int,
  val reachableCount: Int,
  val averageLatencyMs: Long?
)

data class AggregatedStatistics(
  val totalTransferredBytes: Long,
  val todayBytes: Long,
  val last7DaysBytes: Long,
  val last30DaysBytes: Long,
  val totalCompletedCount: Int,
  val totalFailedCount: Int,
  val currentFailedCount: Int,
  val activeCount: Int,
  val queuedCount: Int,
  val pausedCount: Int,
  val aggregateLiveSpeedBps: Long,
  val averageSpeedBps: Long,
  val peakSpeedBps: Long,
  val proxySummary: ProxyReliabilitySummary
)

object StatisticsAggregator {
  fun aggregate(
    downloads: List<DownloadTaskModel>,
    history: List<DownloadHistoryModel>,
    dailyStats: List<DailyStatModel>,
    liveMetrics: Map<Long, TransferMetrics>,
    proxies: List<ProxyProfileModel>,
    nowMillis: Long = System.currentTimeMillis(),
    timeZone: TimeZone = TimeZone.getDefault()
  ): AggregatedStatistics {
    val isoFmt = SimpleDateFormat("yyyy-MM-dd", Locale.US).apply { this.timeZone = timeZone }
    val todayIso = isoFmt.format(nowMillis)
    val cutoff7Iso = isoFmt.format(nowMillis - 6L * DAY_MILLIS)
    val cutoff30Iso = isoFmt.format(nowMillis - 29L * DAY_MILLIS)

    val completedHistory = history.filter { it.finalStatus == DownloadStatus.COMPLETED }
    val failedHistory = history.filter { it.finalStatus == DownloadStatus.FAILED }
    val historyCompletedTaskIds = completedHistory.mapNotNull { it.taskId }.toSet()
    val historyFailedTaskIds = failedHistory.mapNotNull { it.taskId }.toSet()

    val completedNotInHistory = downloads.filter {
      it.status == DownloadStatus.COMPLETED && it.id !in historyCompletedTaskIds
    }
    val failedNotInHistory = downloads.filter {
      it.status == DownloadStatus.FAILED && it.id !in historyFailedTaskIds
    }

    val dailyTotalBytes = dailyStats.sumOf { it.bytesDownloaded.coerceAtLeast(0L) }
    val deduplicatedCompletedBytes =
      completedHistory.sumOf { it.totalBytes.coerceAtLeast(0L) } +
        completedNotInHistory.sumOf { maxOf(it.totalBytes, it.downloadedBytes).coerceAtLeast(0L) }
    val inFlightBytes = downloads
      .filter { it.status != DownloadStatus.COMPLETED }
      .sumOf { it.downloadedBytes.coerceAtLeast(0L) }

    val totalTransferredBytes = maxOf(dailyTotalBytes, deduplicatedCompletedBytes) + inFlightBytes

    val todayBytes = dailyStats.firstOrNull { it.dateIso == todayIso }?.bytesDownloaded?.coerceAtLeast(0L) ?: 0L
    val last7DaysBytes = dailyStats
      .filter { it.dateIso in cutoff7Iso..todayIso }
      .sumOf { it.bytesDownloaded.coerceAtLeast(0L) }
    val last30DaysBytes = dailyStats
      .filter { it.dateIso in cutoff30Iso..todayIso }
      .sumOf { it.bytesDownloaded.coerceAtLeast(0L) }

    val totalCompletedCount = maxOf(
      dailyStats.sumOf { it.filesCompleted.coerceAtLeast(0) },
      completedHistory.size + completedNotInHistory.size
    )
    val totalFailedCount = maxOf(
      dailyStats.sumOf { it.filesFailed.coerceAtLeast(0) },
      failedHistory.size + failedNotInHistory.size
    )

    val liveSpeed = liveMetrics.values.sumOf { it.bytesPerSecond.coerceAtLeast(0L) }
    val speedSamples = dailyStats.sumOf { it.avgSpeedSamples.coerceAtLeast(0) }
    val speedSum = dailyStats.sumOf { it.avgSpeedSumBps.coerceAtLeast(0L) }
    val historyTimedBytes = completedHistory.filter { it.durationMillis > 0L }.sumOf { it.totalBytes.coerceAtLeast(0L) }
    val historyDurationMs = completedHistory.filter { it.durationMillis > 0L }.sumOf { it.durationMillis }
    val averageSpeedBps = when {
      speedSamples > 0 -> speedSum / speedSamples
      historyDurationMs > 0L -> (historyTimedBytes * 1000L) / historyDurationMs
      liveSpeed > 0L -> liveSpeed
      else -> 0L
    }
    val peakSpeedBps = maxOf(
      dailyStats.maxOfOrNull { it.peakSpeedBps.coerceAtLeast(0L) } ?: 0L,
      liveSpeed,
      downloads.maxOfOrNull { it.bytesPerSecond.coerceAtLeast(0L) } ?: 0L
    )

    val totalAttempts = proxies.sumOf { it.totalConnections.coerceAtLeast(0) }
    val successfulAttempts = proxies.sumOf { it.successfulConnections.coerceAtLeast(0) }
    val failedAttempts = proxies.sumOf { it.failedConnections.coerceAtLeast(0) }
    val successRate = if (totalAttempts > 0) {
      ((successfulAttempts * 100.0) / totalAttempts.toDouble()).toInt().coerceIn(0, 100)
    } else 0
    val latencyValues = proxies.mapNotNull { it.averageLatencyMs ?: it.lastLatencyMs }.filter { it > 0L }
    val avgLatency = if (latencyValues.isNotEmpty()) latencyValues.sum() / latencyValues.size else null

    return AggregatedStatistics(
      totalTransferredBytes = totalTransferredBytes,
      todayBytes = todayBytes,
      last7DaysBytes = last7DaysBytes,
      last30DaysBytes = last30DaysBytes,
      totalCompletedCount = totalCompletedCount,
      totalFailedCount = totalFailedCount,
      currentFailedCount = downloads.count { it.status == DownloadStatus.FAILED },
      activeCount = downloads.count {
        it.status == DownloadStatus.ACTIVE ||
          it.status == DownloadStatus.PREPARING ||
          it.status == DownloadStatus.VERIFYING
      },
      queuedCount = downloads.count { it.status == DownloadStatus.QUEUED },
      pausedCount = downloads.count { it.status == DownloadStatus.PAUSED },
      aggregateLiveSpeedBps = liveSpeed,
      averageSpeedBps = averageSpeedBps,
      peakSpeedBps = peakSpeedBps,
      proxySummary = ProxyReliabilitySummary(
        totalAttempts = totalAttempts,
        successfulAttempts = successfulAttempts,
        failedAttempts = failedAttempts,
        successRatePercent = successRate,
        totalProxiedBytes = proxies.sumOf { it.totalTransferredBytes.coerceAtLeast(0L) },
        totalUptimeMillis = proxies.sumOf { it.totalUptimeMillis.coerceAtLeast(0L) },
        telegramVerifiedCount = proxies.count { it.healthStatus == ProxyHealthStatus.TELEGRAM_VERIFIED },
        reachableCount = proxies.count {
          it.healthStatus == ProxyHealthStatus.REACHABLE ||
            it.healthStatus == ProxyHealthStatus.TELEGRAM_VERIFIED
        },
        averageLatencyMs = avgLatency
      )
    )
  }

  fun buildChartPoints(
    range: StatsRange,
    dailyStats: List<DailyStatModel>,
    nowMillis: Long = System.currentTimeMillis(),
    timeZone: TimeZone = TimeZone.getDefault()
  ): List<TransferChartPoint> {
    val byDate = dailyStats.associateBy { it.dateIso }
    val isoFmt = SimpleDateFormat("yyyy-MM-dd", Locale.US).apply { this.timeZone = timeZone }

    return when (range) {
      StatsRange.DAILY -> {
        val labelFmt = SimpleDateFormat("MM/dd", Locale.US).apply { this.timeZone = timeZone }
        val cal = Calendar.getInstance(timeZone).apply {
          timeInMillis = nowMillis
          add(Calendar.DAY_OF_YEAR, -13)
        }
        (0 until 14).map {
          val dateIso = isoFmt.format(cal.time)
          val stat = byDate[dateIso]
          val point = TransferChartPoint(
            key = dateIso,
            label = labelFmt.format(cal.time),
            bytesDownloaded = stat?.bytesDownloaded?.coerceAtLeast(0L) ?: 0L,
            filesCompleted = stat?.filesCompleted?.coerceAtLeast(0) ?: 0,
            filesFailed = stat?.filesFailed?.coerceAtLeast(0) ?: 0
          )
          cal.add(Calendar.DAY_OF_YEAR, 1)
          point
        }
      }

      StatsRange.WEEKLY -> {
        val labelFmt = SimpleDateFormat("MM/dd", Locale.US).apply { this.timeZone = timeZone }
        val endCal = Calendar.getInstance(timeZone).apply {
          timeInMillis = nowMillis
          firstDayOfWeek = Calendar.MONDAY
          set(Calendar.HOUR_OF_DAY, 0)
          set(Calendar.MINUTE, 0)
          set(Calendar.SECOND, 0)
          set(Calendar.MILLISECOND, 0)
        }
        // Align to Monday of current week
        while (endCal.get(Calendar.DAY_OF_WEEK) != Calendar.MONDAY) {
          endCal.add(Calendar.DAY_OF_YEAR, -1)
        }
        endCal.add(Calendar.WEEK_OF_YEAR, -7)
        (0 until 8).map {
          val weekStartIso = isoFmt.format(endCal.time)
          val weekLabel = labelFmt.format(endCal.time)
          var bytes = 0L
          var done = 0
          var failed = 0
          val dayCal = endCal.clone() as Calendar
          repeat(7) {
            val s = byDate[isoFmt.format(dayCal.time)]
            if (s != null) {
              bytes += s.bytesDownloaded.coerceAtLeast(0L)
              done += s.filesCompleted.coerceAtLeast(0)
              failed += s.filesFailed.coerceAtLeast(0)
            }
            dayCal.add(Calendar.DAY_OF_YEAR, 1)
          }
          endCal.add(Calendar.WEEK_OF_YEAR, 1)
          TransferChartPoint(
            key = "W-$weekStartIso",
            label = weekLabel,
            bytesDownloaded = bytes,
            filesCompleted = done,
            filesFailed = failed
          )
        }
      }

      StatsRange.MONTHLY -> {
        val keyFmt = SimpleDateFormat("yyyy-MM", Locale.US).apply { this.timeZone = timeZone }
        val labelFmt = SimpleDateFormat("MMM", Locale.US).apply { this.timeZone = timeZone }
        val monthCal = Calendar.getInstance(timeZone).apply {
          timeInMillis = nowMillis
          set(Calendar.DAY_OF_MONTH, 1)
          set(Calendar.HOUR_OF_DAY, 0)
          set(Calendar.MINUTE, 0)
          set(Calendar.SECOND, 0)
          set(Calendar.MILLISECOND, 0)
          add(Calendar.MONTH, -5)
        }
        (0 until 6).map {
          val ymKey = keyFmt.format(monthCal.time)
          val label = labelFmt.format(monthCal.time)
          val matching = dailyStats.filter { it.dateIso.startsWith(ymKey) }
          val point = TransferChartPoint(
            key = ymKey,
            label = label,
            bytesDownloaded = matching.sumOf { it.bytesDownloaded.coerceAtLeast(0L) },
            filesCompleted = matching.sumOf { it.filesCompleted.coerceAtLeast(0) },
            filesFailed = matching.sumOf { it.filesFailed.coerceAtLeast(0) }
          )
          monthCal.add(Calendar.MONTH, 1)
          point
        }
      }
    }
  }

  private const val DAY_MILLIS = 24L * 60L * 60L * 1000L
}
