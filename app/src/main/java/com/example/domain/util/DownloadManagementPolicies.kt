package com.example.domain.util

import com.example.domain.model.DownloadCategory
import com.example.domain.model.DownloadStatus
import com.example.domain.model.DownloadTaskModel
import com.example.domain.model.DuplicateMatch
import com.example.domain.model.DuplicateMatchType
import com.example.domain.model.ResolvedTelegramFile
import java.util.Locale

/**
 * Classifies files into managed categories using MIME type first, then extension.
 */
object DownloadCategoryResolver {
  private val videoExt = setOf("mp4", "mkv", "avi", "mov", "webm", "flv", "wmv", "m4v", "3gp", "ts")
  private val audioExt = setOf("mp3", "flac", "wav", "ogg", "opus", "m4a", "aac", "wma", "alac")
  private val docExt = setOf("pdf", "doc", "docx", "xls", "xlsx", "ppt", "pptx", "txt", "md", "csv", "epub", "rtf", "json", "xml")
  private val archiveExt = setOf("zip", "rar", "7z", "tar", "gz", "bz2", "xz", "zst", "iso", "apk", "aab")
  private val imageExt = setOf("jpg", "jpeg", "png", "webp", "gif", "bmp", "heic", "heif", "svg", "tiff")

  fun resolve(mimeType: String, fileName: String): DownloadCategory {
    val mime = mimeType.trim().lowercase(Locale.US)
    when {
      mime.startsWith("video/") -> return DownloadCategory.VIDEO
      mime.startsWith("audio/") -> return DownloadCategory.AUDIO
      mime.startsWith("image/") -> return DownloadCategory.IMAGES
      mime.startsWith("text/") ||
        mime == "application/pdf" ||
        mime.contains("word") ||
        mime.contains("spreadsheet") ||
        mime.contains("presentation") ||
        mime == "application/epub+zip" ||
        mime == "application/rtf" ||
        mime == "application/json" -> return DownloadCategory.DOCUMENTS
      mime == "application/zip" ||
        mime == "application/x-tar" ||
        mime == "application/gzip" ||
        mime == "application/x-7z-compressed" ||
        mime == "application/x-rar-compressed" ||
        mime == "application/vnd.android.package-archive" -> return DownloadCategory.ARCHIVES
    }

    val ext = fileName.substringAfterLast('.', "").lowercase(Locale.US)
    return when (ext) {
      in videoExt -> DownloadCategory.VIDEO
      in audioExt -> DownloadCategory.AUDIO
      in docExt -> DownloadCategory.DOCUMENTS
      in archiveExt -> DownloadCategory.ARCHIVES
      in imageExt -> DownloadCategory.IMAGES
      else -> DownloadCategory.OTHER
    }
  }

  fun resolveFromRelativePath(relativePath: String): DownloadCategory {
    val normalized = relativePath.replace('\\', '/')
    val firstSegment = normalized.substringBefore('/', "")
    val byFolder = DownloadCategory.entries.firstOrNull {
      it.folderName.equals(firstSegment, ignoreCase = true)
    }
    if (byFolder != null && normalized.contains('/')) return byFolder
    return resolve("", normalized.substringAfterLast('/'))
  }
}

/**
 * Reliable duplicate detector that never treats identical filenames alone as proof of duplication.
 * Checks Telegram uniqueFileId, optional local SHA-256 content hash, and exact size + MIME metadata.
 */
object DuplicateDetector {
  fun findMatch(
    candidate: ResolvedTelegramFile,
    existingTasks: List<DownloadTaskModel>,
    useContentHash: Boolean = true,
    candidateSha256: String? = null
  ): DuplicateMatch? {
    val activeOrCompleted = existingTasks.filter {
      it.status != DownloadStatus.CANCELLED
    }

    // 1. Strongest Telegram-side identity: persistent uniqueFileId across chats/messages
    if (candidate.uniqueFileId.isNotBlank()) {
      val byUniqueId = activeOrCompleted.firstOrNull {
        !it.uniqueFileId.isNullOrBlank() && it.uniqueFileId == candidate.uniqueFileId
      }
      if (byUniqueId != null) {
        return DuplicateMatch(
          existingTask = byUniqueId,
          matchType = DuplicateMatchType.UNIQUE_FILE_ID,
          detail = "Matches '${byUniqueId.fileName}' (${byUniqueId.status.label}) by Telegram unique file ID."
        )
      }
    }

    // 2. Optional local SHA-256 content match (when caller provides a computed hash)
    if (useContentHash && !candidateSha256.isNullOrBlank()) {
      val byHash = activeOrCompleted.firstOrNull {
        !it.sha256Checksum.isNullOrBlank() && it.sha256Checksum.equals(candidateSha256, ignoreCase = true)
      }
      if (byHash != null) {
        return DuplicateMatch(
          existingTask = byHash,
          matchType = DuplicateMatchType.LOCAL_SHA256,
          detail = "Matches '${byHash.fileName}' by identical local SHA-256 checksum."
        )
      }
    }

    // 3. Conservative metadata match: exact positive byte size + specific MIME type (never filename alone!)
    val candidateMime = candidate.mimeType.trim().lowercase(Locale.US)
    if (candidate.totalBytes > 0L && candidateMime.isNotBlank() && candidateMime != "application/octet-stream") {
      val byMetadata = activeOrCompleted.firstOrNull { existing ->
        existing.totalBytes == candidate.totalBytes &&
          existing.mimeType.trim().lowercase(Locale.US) == candidateMime &&
          existing.hasTelegramSource
      }
      if (byMetadata != null) {
        return DuplicateMatch(
          existingTask = byMetadata,
          matchType = DuplicateMatchType.SIZE_AND_MIME,
          detail = "Same size (${Formatters.formatBytes(candidate.totalBytes)}) and MIME ($candidateMime) as '${byMetadata.fileName}' — not content-verified."
        )
      }
    }

    return null
  }
}

/**
 * Age-boosted fair priority scheduler preventing starvation of lower-priority queued tasks.
 */
object FairQueueScheduler {
  private const val MAX_AGE_BOOST = 4

  fun ageBoostSteps(
    queuedAtMillis: Long,
    nowMillis: Long,
    agingStepMinutes: Int
  ): Int {
    if (agingStepMinutes <= 0) return 0
    val waitMinutes = ((nowMillis - queuedAtMillis).coerceAtLeast(0L)) / 60_000L
    val step = agingStepMinutes.toLong()
    return (waitMinutes / step).toInt().coerceIn(0, MAX_AGE_BOOST)
  }

  fun effectiveScore(
    task: DownloadTaskModel,
    nowMillis: Long,
    agingStepMinutes: Int
  ): Int = task.priority.weight + ageBoostSteps(task.queuedAtMillis, nowMillis, agingStepMinutes)

  fun isAgeBoosted(
    task: DownloadTaskModel,
    nowMillis: Long,
    agingStepMinutes: Int
  ): Boolean = ageBoostSteps(task.queuedAtMillis, nowMillis, agingStepMinutes) > 0

  fun sortForDispatch(
    tasks: List<DownloadTaskModel>,
    nowMillis: Long,
    agingStepMinutes: Int
  ): List<DownloadTaskModel> = tasks.sortedWith(
    compareByDescending<DownloadTaskModel> { effectiveScore(it, nowMillis, agingStepMinutes) }
      .thenBy { it.queueOrder }
      .thenBy { it.queuedAtMillis }
      .thenBy { it.id }
  )
}
