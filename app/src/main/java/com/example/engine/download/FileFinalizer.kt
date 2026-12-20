package com.example.engine.download

import com.example.domain.model.DownloadChunkModel
import com.example.domain.model.IntegrityVerificationResult
import com.example.domain.util.ChunkPlanner
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileInputStream
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest

/**
 * Performs bounded-memory verification (chunk range continuity, exact file size,
 * streaming local SHA-256) and atomic `.part` -> final rename.
 *
 * Explicitly documents that Telegram does not provide a trustworthy source SHA-256 checksum.
 */
object FileFinalizer {
  const val LOCAL_HASH_NOTE = "Size & range verified · Local SHA-256 (no source hash provided by Telegram)"

  suspend fun verifyAndFinalize(
    partFile: File,
    destinationFile: File,
    expectedTotalBytes: Long,
    chunks: List<DownloadChunkModel>
  ): IntegrityVerificationResult = withContext(Dispatchers.IO) {
    if (!partFile.exists()) {
      return@withContext IntegrityVerificationResult.Failed("Temporary .part file is missing on disk.")
    }

    val rangeCheck = ChunkPlanner.verifyContiguousCoverage(chunks, expectedTotalBytes)
    if (rangeCheck.isFailure) {
      return@withContext IntegrityVerificationResult.Failed(
        rangeCheck.exceptionOrNull()?.message ?: "Chunk range continuity check failed."
      )
    }

    val actualSize = partFile.length()
    if (expectedTotalBytes > 0L && actualSize != expectedTotalBytes) {
      return@withContext IntegrityVerificationResult.Failed(
        "File size mismatch: expected $expectedTotalBytes bytes, got $actualSize bytes."
      )
    }

    val sha256Hex = runCatching { computeLocalSha256(partFile) }.getOrElse { err ->
      return@withContext IntegrityVerificationResult.Failed(
        "Local checksum calculation failed: ${err.javaClass.simpleName}"
      )
    }

    val alreadyInPlace = partFile.canonicalPath == destinationFile.canonicalPath
    val moved = if (alreadyInPlace) {
      true
    } else {
      destinationFile.parentFile?.mkdirs()
      runCatching {
        try {
          Files.move(
            partFile.toPath(),
            destinationFile.toPath(),
            StandardCopyOption.ATOMIC_MOVE,
            StandardCopyOption.REPLACE_EXISTING
          )
        } catch (_: AtomicMoveNotSupportedException) {
          Files.move(
            partFile.toPath(),
            destinationFile.toPath(),
            StandardCopyOption.REPLACE_EXISTING
          )
        }
        true
      }.getOrElse {
        partFile.renameTo(destinationFile)
      }
    }

    if (!moved || !destinationFile.exists()) {
      return@withContext IntegrityVerificationResult.Failed("Unable to finalize temporary file into destination path.")
    }

    IntegrityVerificationResult.Verified(
      finalSizeBytes = destinationFile.length(),
      localSha256Hex = sha256Hex,
      note = LOCAL_HASH_NOTE
    )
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
