package com.example.domain.util

import com.example.domain.model.ChunkState
import com.example.domain.model.DownloadChunkModel
import com.example.domain.model.DownloadStatus
import com.example.domain.model.DownloadTaskModel

/**
 * Pure policy helpers for Stage 2 interaction safety, accessible chunk summaries,
 * and consistent inline authentication form validation.
 */
object DownloadActionSafety {
  /**
   * Returns true when cancelling a download would interrupt active work or discard
   * transferred/verified progress. Unstarted queued tasks cancel directly without a dialog.
   */
  fun shouldConfirmCancel(task: DownloadTaskModel): Boolean {
    if (task.status == DownloadStatus.COMPLETED || task.status == DownloadStatus.CANCELLED) {
      return false
    }
    return when {
      task.status == DownloadStatus.ACTIVE -> true
      task.status == DownloadStatus.PREPARING -> true
      task.status == DownloadStatus.VERIFYING -> true
      task.downloadedBytes > 0L -> true
      task.startedAtMillis != null -> true
      else -> false
    }
  }

  /**
   * Builds a concise confirmation message explaining what cancelling preserves or stops.
   */
  fun cancelConfirmationMessage(task: DownloadTaskModel): String {
    return if (task.downloadedBytes > 0L) {
      "Cancel '${task.fileName}'? ${Formatters.formatBytes(task.downloadedBytes)} already downloaded will stop updating and the task will be marked cancelled."
    } else {
      "Cancel '${task.fileName}'? The active transfer will be stopped and marked cancelled."
    }
  }
}

data class ClearedFinishedSnapshot(
  val tasks: List<DownloadTaskModel>,
  val chunksByTaskId: Map<Long, List<DownloadChunkModel>>
) {
  val count: Int get() = tasks.size
  val isEmpty: Boolean get() = tasks.isEmpty()
}

data class ChunkProgressSummary(
  val total: Int,
  val completed: Int,
  val active: Int,
  val failed: Int,
  val pending: Int
) {
  /**
   * Screen-reader friendly description covering every chunk state count.
   */
  val accessibilityDescription: String
    get() {
      if (total <= 0) return "No chunk segments"
      val parts = mutableListOf<String>()
      parts.add("$completed of $total chunks completed")
      if (active > 0) parts.add("$active active")
      if (failed > 0) parts.add("$failed failed")
      if (pending > 0) parts.add("$pending pending")
      return "Chunk progress: ${parts.joinToString(", ")}"
    }

  /**
   * Compact visual state legend text for non-color reading in expanded card details.
   */
  val compactBreakdown: String
    get() {
      if (total <= 0) return "No chunk segments"
      val parts = mutableListOf<String>()
      parts.add("Done $completed")
      if (active > 0) parts.add("Active $active")
      if (failed > 0) parts.add("Failed $failed")
      if (pending > 0) parts.add("Pending $pending")
      return parts.joinToString(" · ")
    }
}

fun summarizeChunks(chunkStates: List<ChunkState>): ChunkProgressSummary {
  if (chunkStates.isEmpty()) {
    return ChunkProgressSummary(total = 0, completed = 0, active = 0, failed = 0, pending = 0)
  }
  var completed = 0
  var active = 0
  var failed = 0
  var pending = 0
  for (state in chunkStates) {
    when (state) {
      ChunkState.COMPLETED -> completed++
      ChunkState.ACTIVE -> active++
      ChunkState.FAILED -> failed++
      ChunkState.PENDING -> pending++
    }
  }
  return ChunkProgressSummary(
    total = chunkStates.size,
    completed = completed,
    active = active,
    failed = failed,
    pending = pending
  )
}

object AuthFormValidator {
  fun validateOtpCode(code: String, expectedLength: Int): String? {
    val digits = code.trim()
    return when {
      digits.isEmpty() -> "Enter the verification code sent to you."
      digits.length < 4 -> "Code must be at least 4 digits (expected $expectedLength)."
      !digits.all { it.isDigit() } -> "Verification code can contain digits only."
      else -> null
    }
  }

  fun validateEmailCode(code: String, expectedLength: Int): String? {
    val clean = code.trim()
    return when {
      clean.isEmpty() -> "Enter the verification code sent to your email."
      clean.length < 4 -> "Code must be at least 4 characters (expected $expectedLength)."
      else -> null
    }
  }

  fun validatePassword(password: String): String? {
    return if (password.isEmpty()) {
      "Enter your two-step verification cloud password."
    } else {
      null
    }
  }

  fun validateEmail(rawEmail: String): String? {
    val clean = rawEmail.trim()
    return when {
      clean.isEmpty() -> "Enter an email address to receive your code."
      clean.contains(' ') -> "Email address cannot contain spaces."
      !clean.contains('@') -> "Include an '@' in the email address."
      clean.substringBefore('@').isEmpty() -> "Enter a name before '@'."
      !clean.substringAfter('@').contains('.') -> "Enter a valid domain (for example, name@example.com)."
      clean.endsWith('.') -> "Email domain cannot end with a dot."
      else -> null
    }
  }
}

object QueueFilterHelper {
  fun describeActiveFilters(
    statusLabel: String?,
    categoryLabel: String?,
    searchQuery: String
  ): String? {
    val parts = mutableListOf<String>()
    if (!statusLabel.isNullOrBlank()) parts.add("status '$statusLabel'")
    if (!categoryLabel.isNullOrBlank()) parts.add("type '$categoryLabel'")
    if (searchQuery.isNotBlank()) parts.add("query '${searchQuery.trim()}'")
    if (parts.isEmpty()) return null
    return "No tasks match ${parts.joinToString(" · ")}."
  }
}
