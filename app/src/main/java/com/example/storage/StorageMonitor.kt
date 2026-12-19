package com.example.storage

import android.content.Context
import android.os.Environment
import android.os.StatFs
import com.example.domain.contracts.StorageProvider
import com.example.domain.model.ManagedFileInfo
import com.example.domain.model.StorageSnapshot
import com.example.domain.util.DownloadCategoryResolver
import com.example.domain.util.PathConfinement
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Manages Conduit DM's app-scoped download directory without requesting broad storage permissions.
 * Reports real StatFs capacity, category classification, and path-confined file operations.
 */
class StorageMonitor(context: Context) : StorageProvider {
  private val appContext = context.applicationContext

  val downloadRoot: File
    get() {
      val preferred = appContext.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS)
        ?: File(appContext.filesDir, "downloads")
      return File(preferred, "ConduitDM").apply {
        if (!exists()) mkdirs()
      }
    }

  override suspend fun readSnapshot(): StorageSnapshot = withContext(Dispatchers.IO) {
    val root = downloadRoot
    val stat = runCatching { StatFs(root.absolutePath) }.getOrNull()
    val files = root.walkTopDown().filter { it.isFile }.toList()
    StorageSnapshot(
      directoryPath = root.absolutePath,
      totalBytes = stat?.totalBytes ?: 0L,
      availableBytes = stat?.availableBytes ?: 0L,
      usedByAppBytes = files.sumOf { it.length() },
      fileCount = files.size
    )
  }

  override suspend fun listManagedFiles(): List<ManagedFileInfo> = withContext(Dispatchers.IO) {
    val root = downloadRoot
    val rootPrefix = root.canonicalPath.trimEnd(File.separatorChar) + File.separatorChar
    root.walkTopDown()
      .filter { it.isFile }
      .map { file ->
        val relative = file.canonicalPath.removePrefix(rootPrefix).replace('\\', '/')
        val ext = file.extension.lowercase()
        val isPartial = ext == "part"
        val effectiveName = if (isPartial) file.name.removeSuffix(".part") else file.name
        val category = DownloadCategoryResolver.resolveFromRelativePath(
          if (isPartial) relative.removeSuffix(".part") else relative
        )
        ManagedFileInfo(
          name = file.name,
          relativePath = relative,
          sizeBytes = file.length(),
          lastModifiedMillis = file.lastModified(),
          extension = if (isPartial) effectiveName.substringAfterLast('.', "part").lowercase() else ext,
          category = category,
          isPartial = isPartial
        )
      }
      .sortedByDescending { it.lastModifiedMillis }
      .toList()
  }

  override suspend fun deleteManagedFile(relativePath: String): Result<Unit> = withContext(Dispatchers.IO) {
    PathConfinement.resolveSafeChild(downloadRoot, relativePath).mapCatching { file ->
      if (!file.exists()) {
        throw IllegalStateException("File no longer exists.")
      }
      if (!file.delete()) {
        throw IllegalStateException("Unable to delete file.")
      }
    }
  }

  /**
   * Deletes only orphaned `.part` temporary files whose relative path is NOT referenced
   * by any active, preparing, verifying, queued, or paused download task.
   */
  suspend fun deleteOrphanedPartialFiles(protectedTempPaths: Set<String>): Int = withContext(Dispatchers.IO) {
    val root = downloadRoot
    val rootPrefix = root.canonicalPath.trimEnd(File.separatorChar) + File.separatorChar
    val normalizedProtected = protectedTempPaths.map { it.replace('\\', '/') }.toSet()
    var removed = 0
    root.walkTopDown()
      .filter { it.isFile && it.extension.equals("part", ignoreCase = true) }
      .forEach { file ->
        val relative = file.canonicalPath.removePrefix(rootPrefix).replace('\\', '/')
        if (relative !in normalizedProtected) {
          if (file.delete()) removed++
        }
      }
    removed
  }
}
