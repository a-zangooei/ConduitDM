package com.example.domain.util

import com.example.domain.model.DownloadStatus
import com.example.domain.model.DownloadTaskModel
import com.example.domain.model.TransferMetrics

/**
 * Single authoritative progress representation shared across queue cards,
 * task detail sheets, and the active download foreground notification.
 */
data class DownloadProgressState(
  val downloadedBytes: Long,
  val totalBytes: Long,
  val progressFraction: Float?,
  val percent: Int?,
  val isIndeterminate: Boolean
)

data class AggregateDownloadProgress(
  val activeCount: Int,
  val downloadedBytes: Long,
  val totalBytes: Long?,
  val bytesPerSecond: Long,
  val percent: Int?,
  val isIndeterminate: Boolean
)

/**
 * Computes strictly byte-based download progress.
 *
 * Rules:
 * - Never approximates progress from chunk counts.
 * - Treats `totalBytes <= 0` as indeterminate (`percent = null`, `progressFraction = null`)
 *   for non-completed downloads so the UI never displays a misleading `0%`.
 * - Clamps active/verifying progress to `0..99%` and reserves `100%` for `COMPLETED`.
 */
object DownloadProgressCalculator {

  fun computeTaskProgress(
    task: DownloadTaskModel,
    metrics: TransferMetrics?
  ): DownloadProgressState {
    if (task.status == DownloadStatus.COMPLETED) {
      val knownTotal = maxOf(task.totalBytes, metrics?.totalBytes ?: 0L, task.downloadedBytes).coerceAtLeast(0L)
      val doneBytes = if (knownTotal > 0L) knownTotal else maxOf(task.downloadedBytes, metrics?.downloadedBytes ?: 0L).coerceAtLeast(0L)
      return DownloadProgressState(
        downloadedBytes = doneBytes,
        totalBytes = knownTotal,
        progressFraction = 1f,
        percent = 100,
        isIndeterminate = false
      )
    }

    val downloaded = maxOf(task.downloadedBytes, metrics?.downloadedBytes ?: 0L).coerceAtLeast(0L)
    val total = maxOf(task.totalBytes, metrics?.totalBytes ?: 0L).coerceAtLeast(0L)

    if (total <= 0L) {
      return DownloadProgressState(
        downloadedBytes = downloaded,
        totalBytes = 0L,
        progressFraction = null,
        percent = null,
        isIndeterminate = true
      )
    }

    val clampedDownloaded = downloaded.coerceAtMost(total)
    val rawFraction = (clampedDownloaded.toDouble() / total.toDouble()).coerceIn(0.0, 1.0)
    // Reserve 100% strictly for COMPLETED so active/verifying tasks never appear finished prematurely.
    val rawPercent = ((rawFraction * 100.0).toInt()).coerceIn(0, 99)
    val cappedFraction = rawFraction.toFloat().coerceIn(0f, 0.99f)

    return DownloadProgressState(
      downloadedBytes = clampedDownloaded,
      totalBytes = total,
      progressFraction = cappedFraction,
      percent = rawPercent,
      isIndeterminate = false
    )
  }

  /**
   * Computes aggregate progress for active downloads displayed in the foreground notification.
   *
   * If any active transfer has an unknown total size (`totalBytes <= 0`), the aggregate result
   * becomes indeterminate with summed downloaded bytes only (never blending known + unknown sizes).
   */
  fun computeAggregate(
    metricsList: Collection<TransferMetrics>,
    hasActiveFallback: Boolean
  ): AggregateDownloadProgress {
    val activeEntries = metricsList.filter { it.activeChunkWorkers > 0 || it.isVerifying }
      .ifEmpty { if (hasActiveFallback) metricsList.toList() else emptyList() }

    val activeCount = activeEntries.size.coerceAtLeast(if (hasActiveFallback) 1 else 0)
    val totalSpeed = metricsList.sumOf { it.bytesPerSecond.coerceAtLeast(0L) }
    val downloadedSum = activeEntries.sumOf { it.downloadedBytes.coerceAtLeast(0L) }

    if (activeEntries.isEmpty() || activeEntries.any { it.totalBytes <= 0L }) {
      return AggregateDownloadProgress(
        activeCount = activeCount,
        downloadedBytes = downloadedSum,
        totalBytes = null,
        bytesPerSecond = totalSpeed,
        percent = null,
        isIndeterminate = true
      )
    }

    val totalSum = activeEntries.sumOf { it.totalBytes.coerceAtLeast(0L) }
    if (totalSum <= 0L) {
      return AggregateDownloadProgress(
        activeCount = activeCount,
        downloadedBytes = downloadedSum,
        totalBytes = null,
        bytesPerSecond = totalSpeed,
        percent = null,
        isIndeterminate = true
      )
    }

    val clampedDownloaded = downloadedSum.coerceAtMost(totalSum)
    val percent = (((clampedDownloaded.toDouble() / totalSum.toDouble()) * 100.0).toInt()).coerceIn(0, 99)

    return AggregateDownloadProgress(
      activeCount = activeCount,
      downloadedBytes = clampedDownloaded,
      totalBytes = totalSum,
      bytesPerSecond = totalSpeed,
      percent = percent,
      isIndeterminate = false
    )
  }

  fun formatProgressSummary(state: DownloadProgressState): String {
    val downloadedText = Formatters.formatBytes(state.downloadedBytes)
    return if (state.isIndeterminate || state.totalBytes <= 0L || state.percent == null) {
      "$downloadedText downloaded"
    } else {
      "${state.percent}% ($downloadedText / ${Formatters.formatBytes(state.totalBytes)})"
    }
  }
}
