package com.example.storage

import android.content.ContentValues
import android.content.Context
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import com.example.domain.util.ChunkPlanner
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileInputStream

sealed interface ExportOutcome {
  data class Exported(val displayPath: String) : ExportOutcome
  data object RequiresDocumentPicker : ExportOutcome
  data class Failed(val reason: String) : ExportOutcome
}

/**
 * Exports finalized app-scoped downloads to the public `Downloads/ConduitDM/` folder
 * using zero-permission MediaStore (API 29+). Falls back cleanly to SAF document picker on API 26–28.
 */
object DownloadsExporter {
  suspend fun exportToPublicDownloads(
    context: Context,
    sourceFile: File,
    mimeType: String = "application/octet-stream"
  ): ExportOutcome = withContext(Dispatchers.IO) {
    if (!sourceFile.exists() || !sourceFile.isFile) {
      return@withContext ExportOutcome.Failed("File does not exist on disk.")
    }
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
      return@withContext ExportOutcome.RequiresDocumentPicker
    }

    val safeName = ChunkPlanner.sanitizeFileName(sourceFile.name)
    val resolver = context.contentResolver
    val values = ContentValues().apply {
      put(MediaStore.Downloads.DISPLAY_NAME, safeName)
      put(MediaStore.Downloads.MIME_TYPE, mimeType.ifBlank { "application/octet-stream" })
      put(MediaStore.Downloads.RELATIVE_PATH, "${Environment.DIRECTORY_DOWNLOADS}/ConduitDM")
      put(MediaStore.Downloads.IS_PENDING, 1)
    }

    val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
      ?: return@withContext ExportOutcome.Failed("MediaStore could not create Downloads entry.")

    try {
      resolver.openOutputStream(uri)?.use { out ->
        val buffer = ByteArray(ChunkPlanner.READ_BUFFER_BYTES)
        FileInputStream(sourceFile).use { input ->
          while (true) {
            val read = input.read(buffer)
            if (read <= 0) break
            out.write(buffer, 0, read)
          }
          out.flush()
        }
      } ?: error("Unable to open output stream for export.")

      values.clear()
      values.put(MediaStore.Downloads.IS_PENDING, 0)
      resolver.update(uri, values, null, null)
      ExportOutcome.Exported("Downloads/ConduitDM/$safeName")
    } catch (e: Exception) {
      runCatching { resolver.delete(uri, null, null) }
      ExportOutcome.Failed(e.message ?: "Export failed (${e.javaClass.simpleName})")
    }
  }
}
