package com.example.storage

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import android.webkit.MimeTypeMap
import androidx.core.content.FileProvider
import com.example.domain.util.ChunkPlanner
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileInputStream
import java.util.Locale

/**
 * Safe Android file open/share helper backed strictly by FileProvider content URIs
 * and post-finalize SAF tree copy helper using persisted DocumentTree permissions.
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
   * Copies a finalized file into a user-selected SAF directory tree using persisted URI permissions.
   * Returns the created document URI string on success, or null if skipped.
   */
  suspend fun copyToSafTree(
    context: Context,
    sourceFile: File,
    treeUriString: String,
    mimeType: String = "application/octet-stream"
  ): Result<String> = withContext(Dispatchers.IO) {
    runCatching {
      require(sourceFile.exists() && sourceFile.isFile) { "Source file missing." }
      val treeUri = Uri.parse(treeUriString)
      val treeDocId = DocumentsContract.getTreeDocumentId(treeUri)
      val parentDocUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, treeDocId)
      val safeName = ChunkPlanner.sanitizeFileName(sourceFile.name)
      val resolvedMime = mimeType.ifBlank { inferMimeType(safeName, "application/octet-stream") }
      val targetUri = DocumentsContract.createDocument(
        context.contentResolver,
        parentDocUri,
        resolvedMime,
        safeName
      ) ?: error("Unable to create file in selected SAF folder.")

      try {
        context.contentResolver.openOutputStream(targetUri)?.use { out ->
          val buffer = ByteArray(ChunkPlanner.READ_BUFFER_BYTES)
          FileInputStream(sourceFile).use { input ->
            while (true) {
              val read = input.read(buffer)
              if (read <= 0) break
              out.write(buffer, 0, read)
            }
            out.flush()
          }
        } ?: error("Unable to open destination SAF stream.")
        targetUri.toString()
      } catch (e: Exception) {
        runCatching { DocumentsContract.deleteDocument(context.contentResolver, targetUri) }
        throw e
      }
    }
  }
}
