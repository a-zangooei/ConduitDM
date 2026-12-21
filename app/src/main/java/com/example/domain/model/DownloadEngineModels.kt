package com.example.domain.model

/**
 * Runtime visual state for a single aligned byte-range chunk.
 */
enum class ChunkState {
  PENDING,
  ACTIVE,
  COMPLETED,
  FAILED
}

/**
 * Persistent byte-range chunk metadata stored in Room (`download_chunks`).
 * Range is inclusive: [startOffset, endOffset], length = (endOffset - startOffset + 1).
 */
data class DownloadChunkModel(
  val taskId: Long,
  val chunkIndex: Int,
  val startOffset: Long,
  val endOffset: Long,
  val writtenBytes: Long = 0L,
  val isComplete: Boolean = false,
  val checksumVerified: Boolean = false,
  val retryCount: Int = 0,
  val lastError: String? = null,
  val updatedAtMillis: Long = 0L
) {
  val length: Long get() = (endOffset - startOffset + 1L).coerceAtLeast(0L)
}

/**
 * Real downloadable file metadata resolved from a Telegram message link or Saved Messages.
 */
data class ResolvedTelegramFile(
  val accountId: Long,
  val chatId: Long,
  val messageId: Long,
  val telegramFileId: Int,
  val remoteFileId: String,
  val uniqueFileId: String,
  val fileName: String,
  val mimeType: String,
  val totalBytes: Long,
  val sourceReference: String,
  val supportsParallelChunks: Boolean = true
)

/**
 * Entry shown inside the Saved Messages media picker.
 */
data class SavedMediaItem(
  val chatId: Long,
  val messageId: Long,
  val dateEpochSeconds: Int,
  val caption: String,
  val resolvedFile: ResolvedTelegramFile
)

/**
 * Throttled in-memory transfer telemetry for UI and Foreground Service notifications.
 */
data class TransferMetrics(
  val taskId: Long,
  val downloadedBytes: Long = 0L,
  val totalBytes: Long = 0L,
  val bytesPerSecond: Long = 0L,
  val averageBytesPerSecond: Long = 0L,
  val etaSeconds: Long? = null,
  val activeChunkWorkers: Int = 0,
  val chunksCompleted: Int = 0,
  val chunksTotal: Int = 0,
  val effectiveConcurrency: Int = 1,
  val effectivePriorityScore: Int = 0,
  val isAgeBoosted: Boolean = false,
  val isVerifying: Boolean = false,
  val chunkStates: List<ChunkState> = emptyList(),
  val updatedAtMillis: Long = System.currentTimeMillis()
)

/**
 * Result of verifying a completed `.part` file prior to atomic rename.
 */
sealed interface IntegrityVerificationResult {
  data class Verified(
    val finalSizeBytes: Long,
    val localSha256Hex: String,
    val note: String
  ) : IntegrityVerificationResult

  data class Failed(val reason: String) : IntegrityVerificationResult
}
