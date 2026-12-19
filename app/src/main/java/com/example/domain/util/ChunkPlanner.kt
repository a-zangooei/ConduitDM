package com.example.domain.util

import com.example.domain.model.DownloadChunkModel
import com.example.domain.model.RetryBackoffMode
import java.io.File

/**
 * Pure planner enforcing MTProto/TDLib 4 KiB offset alignment, adaptive chunk sizing,
 * non-overlapping range verification, filename sanitization, and retry backoff math.
 */
object ChunkPlanner {
  const val MTPROTO_MIN_ALIGN_BYTES: Long = 4L * 1024L       // 4 KiB
  const val CHUNK_256_KIB: Long = 256L * 1024L
  const val CHUNK_512_KIB: Long = 512L * 1024L
  const val CHUNK_1_MIB: Long = 1024L * 1024L
  const val READ_BUFFER_BYTES: Int = 128 * 1024               // 128 KiB bounded buffer
  private const val MAX_TRACKED_CHUNKS = 1024

  /**
   * Computes an aligned chunk size respecting MTProto 4 KiB alignment while capping
   * SQLite metadata row count even on multi-gigabyte files.
   */
  fun chooseChunkSize(totalBytes: Long): Long {
    if (totalBytes <= 0L) return CHUNK_256_KIB
    val baseSize = when {
      totalBytes <= 2L * CHUNK_1_MIB -> CHUNK_256_KIB
      totalBytes <= 32L * CHUNK_1_MIB -> CHUNK_512_KIB
      else -> CHUNK_1_MIB
    }
    // Scale up in 1 MiB steps if file would exceed MAX_TRACKED_CHUNKS rows.
    val minForCap = (totalBytes + MAX_TRACKED_CHUNKS - 1) / MAX_TRACKED_CHUNKS
    if (minForCap <= baseSize) return baseSize
    val mibSteps = (minForCap + CHUNK_1_MIB - 1) / CHUNK_1_MIB
    return alignTo4KiB(mibSteps * CHUNK_1_MIB)
  }

  fun alignTo4KiB(value: Long): Long {
    if (value <= 0L) return 0L
    val rem = value % MTPROTO_MIN_ALIGN_BYTES
    return if (rem == 0L) value else value + (MTPROTO_MIN_ALIGN_BYTES - rem)
  }

  /**
   * Partitions [0, totalBytes) into strictly non-overlapping, contiguous inclusive ranges.
   */
  fun planChunks(
    taskId: Long,
    totalBytes: Long,
    preferredChunkSize: Long = chooseChunkSize(totalBytes)
  ): List<DownloadChunkModel> {
    if (totalBytes <= 0L) return emptyList()
    val safeSize = alignTo4KiB(preferredChunkSize.coerceAtLeast(MTPROTO_MIN_ALIGN_BYTES))
    val chunks = ArrayList<DownloadChunkModel>()
    var offset = 0L
    var index = 0
    while (offset < totalBytes) {
      val end = minOf(offset + safeSize - 1L, totalBytes - 1L)
      chunks.add(
        DownloadChunkModel(
          taskId = taskId,
          chunkIndex = index,
          startOffset = offset,
          endOffset = end,
          writtenBytes = 0L,
          isComplete = false,
          checksumVerified = false
        )
      )
      offset = end + 1L
      index++
    }
    return chunks
  }

  /**
   * Returns only chunks that are not yet complete or whose written byte count is short.
   */
  fun findIncomplete(chunks: List<DownloadChunkModel>): List<DownloadChunkModel> =
    chunks.filter { !it.isComplete || it.writtenBytes < it.length }

  /**
   * Verifies there are zero gaps, zero overlaps, and exact coverage of [0, totalBytes).
   */
  fun verifyContiguousCoverage(chunks: List<DownloadChunkModel>, totalBytes: Long): Result<Unit> = runCatching {
    require(totalBytes >= 0L) { "Expected size cannot be negative." }
    if (totalBytes == 0L) return@runCatching
    require(chunks.isNotEmpty()) { "Missing chunk manifest for non-empty file ($totalBytes bytes)." }

    val sorted = chunks.sortedBy { it.startOffset }
    var expectedStart = 0L
    for (chunk in sorted) {
      require(chunk.startOffset >= 0L && chunk.endOffset >= chunk.startOffset) {
        "Invalid range in chunk #${chunk.chunkIndex}: [${chunk.startOffset}, ${chunk.endOffset}]"
      }
      require(chunk.startOffset == expectedStart) {
        if (chunk.startOffset > expectedStart) {
          "Gap detected before chunk #${chunk.chunkIndex}: expected offset $expectedStart, got ${chunk.startOffset}"
        } else {
          "Overlap detected at chunk #${chunk.chunkIndex}: expected offset $expectedStart, got ${chunk.startOffset}"
        }
      }
      require(chunk.isComplete && chunk.writtenBytes == chunk.length) {
        "Incomplete chunk #${chunk.chunkIndex}: ${chunk.writtenBytes}/${chunk.length} bytes"
      }
      expectedStart = chunk.endOffset + 1L
    }
    require(expectedStart == totalBytes) {
      "File range mismatch: chunks cover $expectedStart bytes, expected $totalBytes bytes"
    }
  }

  /**
   * Produces a safe single filename free of path separators or control chars.
   */
  fun sanitizeFileName(raw: String, fallback: String = "telegram_file.bin"): String {
    val cleaned = raw
      .replace('\\', '_')
      .replace('/', '_')
      .replace(Regex("[\\u0000-\\u001F:*?\"<>|]"), "_")
      .trim()
      .trim('.')
    return when {
      cleaned.isBlank() || cleaned == "." || cleaned == ".." -> fallback
      cleaned.length > 180 -> {
        val ext = cleaned.substringAfterLast('.', "").take(12)
        if (ext.isNotEmpty() && cleaned.contains('.')) {
          cleaned.take(180 - ext.length - 1) + "." + ext
        } else {
          cleaned.take(180)
        }
      }
      else -> cleaned
    }
  }

  /**
   * Returns a non-colliding file inside [dir] without overwriting prior finalized downloads.
   */
  fun resolveUniqueFile(dir: File, preferredName: String): File {
    val safeName = sanitizeFileName(preferredName)
    var candidate = File(dir, safeName)
    if (!candidate.exists()) return candidate

    val dotIdx = safeName.lastIndexOf('.')
    val base = if (dotIdx > 0) safeName.substring(0, dotIdx) else safeName
    val ext = if (dotIdx > 0) safeName.substring(dotIdx) else ""
    var n = 1
    while (candidate.exists() && n < 10_000) {
      candidate = File(dir, "$base ($n)$ext")
      n++
    }
    return candidate
  }

  /**
   * Computes retry delay in milliseconds according to configured backoff policy.
   */
  fun computeBackoffDelayMs(
    mode: RetryBackoffMode,
    attempt: Int,
    baseMs: Long = 1000L,
    capMs: Long = 30_000L
  ): Long {
    val safeAttempt = attempt.coerceAtLeast(1)
    val raw = when (mode) {
      RetryBackoffMode.FIXED -> baseMs
      RetryBackoffMode.LINEAR -> baseMs * safeAttempt
      RetryBackoffMode.EXPONENTIAL -> {
        val shift = (safeAttempt - 1).coerceAtMost(10)
        baseMs * (1L shl shift)
      }
    }
    return raw.coerceIn(baseMs, capMs)
  }
}
