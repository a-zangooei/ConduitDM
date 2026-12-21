package com.example.storage

import android.content.Context
import android.content.Intent
import android.media.MediaScannerConnection
import android.net.Uri
import android.webkit.MimeTypeMap
import androidx.core.content.FileProvider
import java.io.File
import java.util.Locale

/**
 * Safe Android file open/share helper backed strictly by FileProvider content URIs
 * and MediaScannerConnection indexing for finalized public `Download/ConduitDM/` files.
 */
object FileActionsHelper {
  fun authority(context: Context): String = "${context.packageName}.fileprovider"

  fun resolveContentUri(context: Context, file: File): Result<Uri> = runCatching {
    require(file.exists() && file.isFile) { "File no longer exists on disk." }
    FileProvider.getUriForFile(context, authority(context), file)
  }

  fun inferMimeType(fileName: String, fallback: String = "*/*"): String {
    val ext = fileName.substringAfterLast('.', "").lowercase(Locale.US)
    if (ext.isEmpty()) return fallback
    return MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext) ?: fallback
  }

  fun openFile(context: Context, file: File, mimeType: String? = null): Result<Unit> = runCatching {
    val uri = resolveContentUri(context, file).getOrThrow()
    val resolvedMime = mimeType?.takeIf { it.isNotBlank() && it != "application/octet-stream" }
      ?: inferMimeType(file.name, "*/*")
    val intent = Intent(Intent.ACTION_VIEW).apply {
      setDataAndType(uri, resolvedMime)
      addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
      addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
    if (intent.resolveActivity(context.packageManager) == null) {
      throw IllegalStateException("No compatible app found to open '${file.name}'.")
    }
    context.startActivity(intent)
  }

  fun shareFile(context: Context, file: File, mimeType: String? = null): Result<Unit> = runCatching {
    val uri = resolveContentUri(context, file).getOrThrow()
    val resolvedMime = mimeType?.takeIf { it.isNotBlank() }
      ?: inferMimeType(file.name, "application/octet-stream")
    val shareIntent = Intent(Intent.ACTION_SEND).apply {
      type = resolvedMime
      putExtra(Intent.EXTRA_STREAM, uri)
      addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    val chooser = Intent.createChooser(shareIntent, "Share ${file.name}").apply {
      addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
      addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    context.startActivity(chooser)
  }

  /**
   * Registers a finalized file inside `Download/ConduitDM/` with Android MediaStore/Downloads
   * indexers so it appears immediately in file managers without creating any duplicate copy.
   */
  fun scanMediaFile(context: Context, file: File, mimeType: String? = null) {
    if (!file.exists() || !file.isFile) return
    val resolvedMime = mimeType?.takeIf { it.isNotBlank() && it != "application/octet-stream" }
      ?: inferMimeType(file.name, "application/octet-stream")
    runCatching {
      MediaScannerConnection.scanFile(
        context.applicationContext,
        arrayOf(file.absolutePath),
        arrayOf(resolvedMime),
        null
      )
    }
  }
}
