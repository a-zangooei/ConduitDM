package com.example.engine.download

import com.example.domain.model.DownloadChunkModel
import com.example.domain.model.IntegrityVerificationResult
import com.example.domain.util.ChunkPlanner
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest

/**
 * Outcome of finalizing a single-copy TDLib file into `Download/ConduitDM/`.
 * Exposes canonical paths so the caller only invokes TDLib `DeleteFile` after confirming
 * the destination exists with the expected size and is a distinct path from the TDLib source.
 */
data class SingleCopyFinalizationResult(
  val verification: IntegrityVerificationResult,
  val sourceCanonicalPath: String? = null,
  val destinationCanonicalPath: String,
  val usedCopyFallback: Boolean = false,
  val recoveredFromDestination: Boolean = false
) {
  val canSafelyDeleteTdlibRecord: Boolean
    get() = verification is IntegrityVerificationResult.Verified &&
      sourceCanonicalPath != null &&
      sourceCanonicalPath != destinationCanonicalPath
}

/**
 * Performs bounded-memory verification (chunk range continuity, exact file size,
 * streaming local SHA-256) and same-volume rename directly from TDLib's `local.path`
 * into the flat public `Download/ConduitDM/` directory.
 *
 * Copy fallback is attempted ONLY when filesystem rename fails, requires sufficient
 * free space, verifies destination size and SHA-256, and preserves the source on failure.
 */
object FileFinalizer {
  const val LOCAL_HASH_NOTE = "Size & range verified · Single-copy local SHA-256 (no source hash provided by Telegram)"
  const val COPY_FALLBACK_NOTE = "Size & range verified · Verified copy fallback · Local SHA-256 (no source hash provided by Telegram)"

  suspend fun verifyAndFinalize(
    partFile: File,
    destinationFile: File,
    expectedTotalBytes: Long,
    chunks: List<DownloadChunkModel>
  ): IntegrityVerificationResult =
    finalizeFromTdlibSource(
      sourceFile = partFile,
      destinationFile = destinationFile,
      expectedTotalBytes = expectedTotalBytes,
      chunks = chunks,
      availableBytesProvider = { Long.MAX_VALUE },
      safetyHeadroomBytes = 0L,
      renameOperation = ::defaultRename
    ).verification

  suspend fun finalizeFromTdlibSource(
    sourceFile: File?,
    destinationFile: File,
    expectedTotalBytes: Long,
    chunks: List<DownloadChunkModel>,
    availableBytesProvider: () -> Long,
    safetyHeadroomBytes: Long,
    renameOperation: (File, File) -> Boolean = ::defaultRename,
    copyOnly: Boolean = false
  ): SingleCopyFinalizationResult = withContext(Dispatchers.IO) {
    val destCanonical = runCatching { destinationFile.canonicalPath }.getOrElse { destinationFile.absolutePath }

    // Crash-recovery check: if the source was already moved into destination before a crash.
    val sourceUsable = sourceFile != null && sourceFile.exists() && sourceFile.isFile &&
      (expectedTotalBytes <= 0L || sourceFile.length() == expectedTotalBytes)
    if (!sourceUsable && destinationFile.exists() && destinationFile.isFile &&
      (expectedTotalBytes <= 0L || destinationFile.length() == expectedTotalBytes)
    ) {
      val rangeCheck = ChunkPlanner.verifyContiguousCoverage(chunks, expectedTotalBytes)
      if (rangeCheck.isSuccess) {
        val recoveredHash = runCatching { computeLocalSha256(destinationFile) }.getOrNull()
        if (recoveredHash != null) {
          return@withContext SingleCopyFinalizationResult(
            verification = IntegrityVerificationResult.Verified(
              finalSizeBytes = destinationFile.length(),
              localSha256Hex = recoveredHash,
              note = LOCAL_HASH_NOTE
            ),
            sourceCanonicalPath = sourceFile?.let { runCatching { it.canonicalPath }.getOrNull() },
            destinationCanonicalPath = destCanonical,
            usedCopyFallback = false,
            recoveredFromDestination = true
          )
        }
      }
    }

    if (sourceFile == null || !sourceFile.exists() || !sourceFile.isFile) {
      return@withContext SingleCopyFinalizationResult(
        verification = IntegrityVerificationResult.Failed("TDLib downloaded file is missing on disk."),
        sourceCanonicalPath = null,
        destinationCanonicalPath = destCanonical
      )
    }

    val rangeCheck = ChunkPlanner.verifyContiguousCoverage(chunks, expectedTotalBytes)
    if (rangeCheck.isFailure) {
      return@withContext SingleCopyFinalizationResult(
        verification = IntegrityVerificationResult.Failed(
          rangeCheck.exceptionOrNull()?.message ?: "Chunk range continuity check failed."
        ),
        sourceCanonicalPath = runCatching { sourceFile.canonicalPath }.getOrNull(),
        destinationCanonicalPath = destCanonical
      )
    }

    val actualSize = sourceFile.length()
    if (expectedTotalBytes > 0L && actualSize != expectedTotalBytes) {
      return@withContext SingleCopyFinalizationResult(
        verification = IntegrityVerificationResult.Failed(
          "File size mismatch: expected $expectedTotalBytes bytes, got $actualSize bytes."
        ),
        sourceCanonicalPath = runCatching { sourceFile.canonicalPath }.getOrNull(),
        destinationCanonicalPath = destCanonical
      )
    }

    val sourceSha256 = runCatching { computeLocalSha256(sourceFile) }.getOrElse { err ->
      return@withContext SingleCopyFinalizationResult(
        verification = IntegrityVerificationResult.Failed(
          "Local checksum calculation failed: ${err.javaClass.simpleName}"
        ),
        sourceCanonicalPath = runCatching { sourceFile.canonicalPath }.getOrNull(),
        destinationCanonicalPath = destCanonical
      )
    }

    val srcCanonical = runCatching { sourceFile.canonicalPath }.getOrElse { sourceFile.absolutePath }
    if (srcCanonical == destCanonical) {
      return@withContext SingleCopyFinalizationResult(
        verification = IntegrityVerificationResult.Verified(
          finalSizeBytes = sourceFile.length(),
          localSha256Hex = sourceSha256,
          note = LOCAL_HASH_NOTE
        ),
        sourceCanonicalPath = srcCanonical,
        destinationCanonicalPath = destCanonical,
        usedCopyFallback = false
      )
    }

    destinationFile.parentFile?.mkdirs()

    // 1. Primary single-copy path: same-volume rename (ATOMIC_MOVE -> REPLACE_EXISTING -> renameTo).
    val renamed = if (copyOnly) {
      false
    } else {
      runCatching { renameOperation(sourceFile, destinationFile) }.getOrDefault(false)
    }
    if (renamed && destinationFile.exists() && (expectedTotalBytes <= 0L || destinationFile.length() == actualSize)) {
      return@withContext SingleCopyFinalizationResult(
        verification = IntegrityVerificationResult.Verified(
          finalSizeBytes = destinationFile.length(),
          localSha256Hex = sourceSha256,
          note = LOCAL_HASH_NOTE
        ),
        sourceCanonicalPath = srcCanonical,
        destinationCanonicalPath = destCanonical,
        usedCopyFallback = false
      )
    }

    // 2. Guarded fallback ONLY if rename failed (or sibling copyOnly): require free space, fsync copy, verify size & SHA-256.
    val freeBytes = availableBytesProvider()
    if (freeBytes > 0L && actualSize + safetyHeadroomBytes > freeBytes) {
      return@withContext SingleCopyFinalizationResult(
        verification = IntegrityVerificationResult.Failed(
          "Rename failed and insufficient free space for safe copy fallback (need ${actualSize + safetyHeadroomBytes} B, free $freeBytes B)."
        ),
        sourceCanonicalPath = srcCanonical,
        destinationCanonicalPath = destCanonical
      )
    }

    val tempDest = File(destinationFile.parentFile, ".${destinationFile.name}.conduit_tmp")
    val copyVerified = runCatching {
      copyFileWithFsync(sourceFile, tempDest)
      if (!tempDest.exists() || tempDest.length() != actualSize) {
        tempDest.delete()
        return@runCatching false
      }
      val copiedHash = computeLocalSha256(tempDest)
      if (copiedHash != sourceSha256) {
        tempDest.delete()
        return@runCatching false
      }
      if (!defaultRename(tempDest, destinationFile)) {
        tempDest.delete()
        return@runCatching false
      }
      destinationFile.exists() && destinationFile.length() == actualSize
    }.getOrElse {
      tempDest.delete()
      false
    }

    if (!copyVerified) {
      // Preserve source file untouched on any copy/verification failure.
      return@withContext SingleCopyFinalizationResult(
        verification = IntegrityVerificationResult.Failed(
          "Unable to move or safely copy TDLib file into Download/ConduitDM; source cache preserved."
        ),
        sourceCanonicalPath = srcCanonical,
        destinationCanonicalPath = destCanonical
      )
    }

    // Only delete source after verified destination commit when not preserving a sibling finalized file.
    if (!copyOnly) {
      runCatching { sourceFile.delete() }
    }

    SingleCopyFinalizationResult(
      verification = IntegrityVerificationResult.Verified(
        finalSizeBytes = destinationFile.length(),
        localSha256Hex = sourceSha256,
        note = COPY_FALLBACK_NOTE
      ),
      sourceCanonicalPath = srcCanonical,
      destinationCanonicalPath = destCanonical,
      usedCopyFallback = true
    )
  }

  internal fun defaultRename(source: File, destination: File): Boolean {
    return runCatching {
      try {
        Files.move(
          source.toPath(),
          destination.toPath(),
          StandardCopyOption.ATOMIC_MOVE,
          StandardCopyOption.REPLACE_EXISTING
        )
      } catch (_: AtomicMoveNotSupportedException) {
        Files.move(
          source.toPath(),
          destination.toPath(),
          StandardCopyOption.REPLACE_EXISTING
        )
      }
      true
    }.getOrElse {
      if (destination.exists()) {
        destination.delete()
      }
      source.renameTo(destination)
    }
  }

  private fun copyFileWithFsync(source: File, target: File) {
    FileInputStream(source).use { input ->
      FileOutputStream(target).use { output ->
        val inChannel = input.channel
        val outChannel = output.channel
        var transferred = 0L
        val total = inChannel.size()
        while (transferred < total) {
          val moved = inChannel.transferTo(transferred, total - transferred, outChannel)
          if (moved <= 0L) break
          transferred += moved
        }
        output.fd.sync()
      }
    }
  }

  /**
   * Computes SHA-256 using a fixed 128 KiB buffer — safe for multi-gigabyte files.
   */
  fun computeLocalSha256(file: File): String {
    val digest = MessageDigest.getInstance("SHA-256")
    val buffer = ByteArray(ChunkPlanner.READ_BUFFER_BYTES)
    FileInputStream(file).use { input ->
      while (true) {
        val read = input.read(buffer)
        if (read <= 0) break
        digest.update(buffer, 0, read)
      }
    }
    val hash = digest.digest()
    val sb = StringBuilder(hash.size * 2)
    for (b in hash) {
      val v = b.toInt() and 0xFF
      sb.append("0123456789abcdef"[v ushr 4])
      sb.append("0123456789abcdef"[v and 0x0F])
    }
    return sb.toString()
  }
}
