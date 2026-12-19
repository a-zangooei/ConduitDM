package com.example.domain.model

enum class DownloadCategory(val label: String, val folderName: String) {
  VIDEO("Video", "Video"),
  AUDIO("Audio", "Audio"),
  DOCUMENTS("Documents", "Documents"),
  ARCHIVES("Archives", "Archives"),
  IMAGES("Images", "Images"),
  OTHER("Other", "Other")
}

enum class DuplicatePolicy(val label: String, val description: String) {
  WARN("Warn & Prompt", "Ask whether to skip or keep matching downloads"),
  AUTO_SKIP("Auto-Skip", "Automatically skip exact duplicate files"),
  ALLOW_WITH_SUFFIX("Keep Both", "Always save duplicates with a numbered suffix"),
  OFF("Off", "Disable duplicate checks when queueing")
}

enum class DuplicateMatchType(val label: String) {
  UNIQUE_FILE_ID("Telegram Unique ID Match"),
  LOCAL_SHA256("Content SHA-256 Match"),
  SIZE_AND_MIME("Metadata Match (Size + MIME)")
}

data class DuplicateMatch(
  val existingTask: DownloadTaskModel,
  val matchType: DuplicateMatchType,
  val detail: String
)

enum class QueueReorderDirection {
  UP,
  DOWN,
  TOP
}

sealed interface EnqueueOutcome {
  data class Enqueued(val taskId: Long) : EnqueueOutcome
  data class SkippedDuplicate(val match: DuplicateMatch) : EnqueueOutcome
  data class DuplicateFound(val match: DuplicateMatch) : EnqueueOutcome
}
