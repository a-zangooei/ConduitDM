package com.example.storage

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.StatFs
import android.provider.Settings
import androidx.core.content.ContextCompat
import com.example.domain.contracts.StorageAccessState
import com.example.domain.contracts.StorageErrorKind
import com.example.domain.contracts.StorageProvider
import com.example.domain.model.DownloadCategory
import com.example.domain.model.ManagedFileInfo
import com.example.domain.model.StorageSnapshot
import com.example.domain.util.DownloadCategoryResolver
import com.example.domain.util.PathConfinement
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID

/**
 * Manages Conduit DM's direct public storage root (`Download/ConduitDM`) and hidden TDLib media
 * directory (`Download/ConduitDM/.tdlib`).
 *
 * Strictly enforces All Files Access (Android 11+) or verified legacy write access (Android 8-10)
 * with zero silent fallback to app-private `filesDir` or `getExternalFilesDir`.
 */
class StorageMonitor(
  context: Context,
  private val customRootOverride: File? = null,
  private val permissionCheckOverride: (() -> Boolean)? = null
) : StorageProvider {
  private val appContext = context.applicationContext

  private val _accessState = MutableStateFlow<StorageAccessState>(
    StorageAccessState.PermissionRequired(
      apiLevel = Build.VERSION.SDK_INT,
      reason = "Checking storage permission…",
      requiresAllFilesSettings = Build.VERSION.SDK_INT >= Build.VERSION_CODES.R,
      requiresRuntimeLegacyWrite = Build.VERSION.SDK_INT < Build.VERSION_CODES.R
    )
  )
  val accessState: StateFlow<StorageAccessState> = _accessState.asStateFlow()

  @Volatile
  var onAccessTransition: ((isReady: Boolean) -> Unit)? = null

  /**
   * Canonical public flat storage root: `Download/ConduitDM`.
   * Does NOT silently fall back to `filesDir` or `getExternalFilesDir`.
   */
  val downloadRoot: File
    get() = customRootOverride
      ?: File(
        Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS),
        PUBLIC_ROOT_FOLDER_NAME
      )

  /**
   * Hidden TDLib `filesDirectory` parent located on the same volume as [downloadRoot] so completed
   * downloads can be finalized by rename without copying bytes.
   */
  val tdlibFilesRoot: File
    get() = File(downloadRoot, TDLIB_HIDDEN_DIR_NAME)

  /**
   * Returns the per-account TDLib `filesDirectory` inside `Download/ConduitDM/.tdlib/<accountDir>`.
   */
  fun tdlibAccountFilesDir(sessionDirName: String): File {
    val safeName = sanitizeDirName(sessionDirName)
    return File(tdlibFilesRoot, safeName)
  }

  /**
   * Legacy app-scoped roots retained strictly read-only so previously finalized files stay
   * openable and shareable after migration.
   */
  fun legacyDownloadRoots(): List<File> = buildList {
    appContext.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS)?.let { dir ->
      add(File(dir, PUBLIC_ROOT_FOLDER_NAME))
    }
    add(File(appContext.filesDir, "downloads/$PUBLIC_ROOT_FOLDER_NAME"))
    add(File(appContext.filesDir, "downloads"))
  }.filter { it.absolutePath != downloadRoot.absolutePath }

  fun hasStoragePermission(): Boolean {
    permissionCheckOverride?.let { return it() }
    return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
      runCatching { Environment.isExternalStorageManager() }.getOrDefault(false)
    } else {
      ContextCompat.checkSelfPermission(
        appContext,
        Manifest.permission.WRITE_EXTERNAL_STORAGE
      ) == PackageManager.PERMISSION_GRANTED
    }
  }

  fun isReady(): Boolean = _accessState.value is StorageAccessState.Ready

  /**
   * Evaluates live OS permission and performs a real directory/write probe against [downloadRoot].
   * Publishes updated [StorageAccessState] and notifies [onAccessTransition] if readiness changed.
   */
  fun refreshAccessState(): StorageAccessState {
    val wasReady = _accessState.value is StorageAccessState.Ready
    val next = evaluateAccessStateNow()
    _accessState.value = next
    val nowReady = next is StorageAccessState.Ready
    if (wasReady != nowReady) {
      onAccessTransition?.invoke(nowReady)
    }
    return next
  }

  fun checkReadyOrError(): Result<File> {
    val state = refreshAccessState()
    return when (state) {
      is StorageAccessState.Ready -> Result.success(downloadRoot)
      is StorageAccessState.PermissionRequired -> Result.failure(StorageAccessDeniedException(state.reason))
      is StorageAccessState.Error -> Result.failure(StorageAccessDeniedException(state.message))
    }
  }

  /**
   * Ensures `Download/ConduitDM/.tdlib/.nomedia` exists when storage is writable.
   */
  fun ensureTdlibDirectoryLayout(sessionDirName: String? = null): Result<File> =
    checkReadyOrError().mapCatching { root ->
      val tdRoot = File(root, TDLIB_HIDDEN_DIR_NAME)
      if (!tdRoot.exists() && !tdRoot.mkdirs()) {
        throw IllegalStateException("Unable to create hidden TDLib folder at ${tdRoot.absolutePath}.")
      }
      val nomedia = File(tdRoot, NOMEDIA_FILE_NAME)
      if (!nomedia.exists()) {
        runCatching { nomedia.createNewFile() }
      }
      if (!sessionDirName.isNullOrBlank()) {
        val accountDir = File(tdRoot, sanitizeDirName(sessionDirName))
        if (!accountDir.exists() && !accountDir.mkdirs()) {
          throw IllegalStateException("Unable to create account media folder at ${accountDir.absolutePath}.")
        }
        accountDir
      } else {
        tdRoot
      }
    }

  private fun evaluateAccessStateNow(): StorageAccessState {
    val apiLevel = Build.VERSION.SDK_INT
    val root = downloadRoot

    if (!hasStoragePermission()) {
      return if (apiLevel >= Build.VERSION_CODES.R) {
        StorageAccessState.PermissionRequired(
          apiLevel = apiLevel,
          reason = "All Files Access is required so TDLib can store and finalize single-copy downloads directly in Download/ConduitDM.",
          requiresAllFilesSettings = true,
          requiresRuntimeLegacyWrite = false
        )
      } else {
        StorageAccessState.PermissionRequired(
          apiLevel = apiLevel,
          reason = "Storage write permission is required to save downloads directly in Download/ConduitDM.",
          requiresAllFilesSettings = false,
          requiresRuntimeLegacyWrite = true
        )
      }
    }

    return runCatching {
      val state = if (customRootOverride == null) {
        val mediaState = Environment.getExternalStorageState()
        if (mediaState != Environment.MEDIA_MOUNTED) {
          return StorageAccessState.Error(
            message = "Shared storage is not mounted (state=$mediaState).",
            rootPath = root.absolutePath,
            errorKind = StorageErrorKind.VOLUME_UNAVAILABLE
          )
        }
        Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
      } else null

      if (state != null && !state.exists()) {
        state.mkdirs()
      }
      if (!root.isDirectory && !root.mkdirs()) {
        return StorageAccessState.Error(
          message = if (apiLevel == Build.VERSION_CODES.Q) {
            "Android 10 Scoped Storage blocked creating Download/ConduitDM. Ensure legacy external storage access is granted."
          } else {
            "Unable to create Download/ConduitDM directory."
          },
          rootPath = root.absolutePath,
          errorKind = StorageErrorKind.DIRECTORY_ACCESS_FAILED
        )
      }

      val tdRoot = File(root, TDLIB_HIDDEN_DIR_NAME)
      if (!tdRoot.isDirectory && !tdRoot.mkdirs()) {
        return StorageAccessState.Error(
          message = "Unable to create hidden .tdlib cache folder inside Download/ConduitDM.",
          rootPath = tdRoot.absolutePath,
          errorKind = StorageErrorKind.DIRECTORY_ACCESS_FAILED
        )
      }
      val nomedia = File(tdRoot, NOMEDIA_FILE_NAME)
      if (!nomedia.exists()) {
        nomedia.createNewFile()
      }

      // Real writability probe (never assume WRITE_EXTERNAL_STORAGE guarantees access on API 29+).
      val probe = File(root, ".conduit_probe_${UUID.randomUUID()}.tmp")
      probe.writeBytes(byteArrayOf(0x43, 0x44))
      val probeOk = probe.exists() && probe.length() == 2L
      probe.delete()
      if (!probeOk) {
        return StorageAccessState.Error(
          message = "Write probe failed for Download/ConduitDM.",
          rootPath = root.absolutePath,
          errorKind = StorageErrorKind.WRITE_PROBE_FAILED
        )
      }

      val stat = runCatching { StatFs(root.absolutePath) }.getOrNull()
      StorageAccessState.Ready(
        rootPath = root.absolutePath,
        totalBytes = stat?.totalBytes ?: 0L,
        availableBytes = stat?.availableBytes ?: 0L,
        isLegacyApi29Path = apiLevel == Build.VERSION_CODES.Q
      )
    }.getOrElse { err ->
      val detail = err.message ?: err.javaClass.simpleName
      val kind = if (err is java.io.IOException) {
        StorageErrorKind.WRITE_PROBE_FAILED
      } else {
        StorageErrorKind.UNKNOWN
      }
      StorageAccessState.Error(
        message = if (apiLevel == Build.VERSION_CODES.Q) {
          "Android 10 denied direct write access to Download/ConduitDM ($detail). No private fallback is used."
        } else {
          "Cannot access Download/ConduitDM ($detail)."
        },
        rootPath = root.absolutePath,
        errorKind = kind
      )
    }
  }

  /**
   * Resolves a relative task path first inside public `Download/ConduitDM`, then falls back
   * read-only to legacy app-scoped locations so older completed downloads remain accessible.
   */
  fun resolveExistingFile(relativePath: String): File? {
    if (relativePath.isBlank()) return null
    PathConfinement.resolveSafeChild(downloadRoot, relativePath).getOrNull()?.let { f ->
      if (f.exists() && f.isFile) return f
    }
    for (legacyRoot in legacyDownloadRoots()) {
      if (!legacyRoot.exists()) continue
      PathConfinement.resolveSafeChild(legacyRoot, relativePath).getOrNull()?.let { f ->
        if (f.exists() && f.isFile) return f
      }
    }
    return null
  }

  /**
   * Checks whether [file] lies inside a safe Conduit DM root (public root or legacy root)
   * and NOT inside `.tdlib/`.
   */
  fun isUserFacingManagedFile(file: File): Boolean {
    val canonical = runCatching { file.canonicalPath }.getOrElse { return false }
    val tdlibPrefix = runCatching {
      tdlibFilesRoot.canonicalPath.trimEnd(File.separatorChar) + File.separatorChar
    }.getOrDefault("")
    if (tdlibPrefix.isNotEmpty() && canonical.startsWith(tdlibPrefix)) return false
    val roots = listOf(downloadRoot) + legacyDownloadRoots()
    return roots.any { root ->
      val prefix = runCatching { root.canonicalPath.trimEnd(File.separatorChar) + File.separatorChar }.getOrNull()
        ?: return@any false
      canonical.startsWith(prefix)
    }
  }

  override suspend fun readSnapshot(): StorageSnapshot = withContext(Dispatchers.IO) {
    val state = refreshAccessState()
    val root = downloadRoot
    val stat = if (state is StorageAccessState.Ready) {
      runCatching { StatFs(root.absolutePath) }.getOrNull()
    } else null
    val files = if (root.exists() && root.canRead()) {
      collectUserFacingFiles(root)
    } else emptyList()
    StorageSnapshot(
      directoryPath = root.absolutePath,
      totalBytes = stat?.totalBytes ?: 0L,
      availableBytes = stat?.availableBytes ?: 0L,
      usedByAppBytes = files.sumOf { it.length() },
      fileCount = files.size
    )
  }

  override suspend fun listManagedFiles(): List<ManagedFileInfo> = withContext(Dispatchers.IO) {
    val results = mutableListOf<ManagedFileInfo>()
    val seenCanonical = mutableSetOf<String>()

    fun collectFrom(root: File) {
      if (!root.exists() || !root.canRead()) return
      val rootPrefix = runCatching { root.canonicalPath.trimEnd(File.separatorChar) + File.separatorChar }.getOrNull()
        ?: return
      collectUserFacingFiles(root).forEach { file ->
        val canon = runCatching { file.canonicalPath }.getOrElse { return@forEach }
        if (!seenCanonical.add(canon)) return@forEach
        val relative = canon.removePrefix(rootPrefix).replace('\\', '/')
        val ext = file.extension.lowercase()
        val isPartial = ext == "part"
        val effectiveName = if (isPartial) file.name.removeSuffix(".part") else file.name
        val category = DownloadCategoryResolver.resolveFromRelativePath(
          if (isPartial) relative.removeSuffix(".part") else relative
        )
        results += ManagedFileInfo(
          name = file.name,
          relativePath = relative,
          sizeBytes = file.length(),
          lastModifiedMillis = file.lastModified(),
          extension = if (isPartial) effectiveName.substringAfterLast('.', "part").lowercase() else ext,
          category = category,
          isPartial = isPartial
        )
      }
    }

    collectFrom(downloadRoot)
    legacyDownloadRoots().forEach { collectFrom(it) }
    results.sortedByDescending { it.lastModifiedMillis }
  }

  override suspend fun deleteManagedFile(relativePath: String): Result<Unit> = withContext(Dispatchers.IO) {
    val existing = resolveExistingFile(relativePath)
      ?: return@withContext Result.failure(IllegalStateException("File no longer exists."))
    runCatching {
      if (!isUserFacingManagedFile(existing)) {
        throw SecurityException("Refusing to delete file outside Conduit DM roots.")
      }
      if (!existing.delete()) {
        throw IllegalStateException("Unable to delete file.")
      }
    }
  }

  /**
   * Deletes only legacy `.part` files whose relative path is NOT referenced by any non-terminal task.
   * Never touches TDLib's hidden `.tdlib/` cache directory.
   */
  suspend fun deleteOrphanedPartialFiles(protectedTempPaths: Set<String>): Int = withContext(Dispatchers.IO) {
    val normalizedProtected = protectedTempPaths.map { it.replace('\\', '/') }.toSet()
    var removed = 0
    val rootsToCheck = listOf(downloadRoot) + legacyDownloadRoots()
    for (root in rootsToCheck) {
      if (!root.exists() || !root.canRead()) continue
      val rootPrefix = runCatching { root.canonicalPath.trimEnd(File.separatorChar) + File.separatorChar }.getOrNull()
        ?: continue
      collectUserFacingFiles(root)
        .filter { it.extension.equals("part", ignoreCase = true) }
        .forEach { file ->
          val relative = file.canonicalPath.removePrefix(rootPrefix).replace('\\', '/')
          if (relative !in normalizedProtected && file.delete()) {
            removed++
          }
        }
    }
    removed
  }

  private fun collectUserFacingFiles(root: File): List<File> {
    val tdlibDir = File(root, TDLIB_HIDDEN_DIR_NAME)
    return root.walkTopDown()
      .onEnter { dir ->
        dir.canonicalPath != runCatching { tdlibDir.canonicalPath }.getOrNull() &&
          dir.name != TDLIB_HIDDEN_DIR_NAME
      }
      .filter { it.isFile && it.name != NOMEDIA_FILE_NAME && !it.name.startsWith(".conduit_probe_") }
      .toList()
  }

  class StorageAccessDeniedException(message: String) : IllegalStateException(message)

  companion object {
    const val PUBLIC_ROOT_FOLDER_NAME = "ConduitDM"
    const val TDLIB_HIDDEN_DIR_NAME = ".tdlib"
    const val NOMEDIA_FILE_NAME = ".nomedia"

    fun sanitizeDirName(raw: String): String =
      raw.replace(Regex("[^a-zA-Z0-9._-]"), "_").ifBlank { "default" }

    fun buildManageAllFilesIntent(context: Context): Intent {
      return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
        Intent(
          Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
          Uri.parse("package:${context.packageName}")
        ).apply {
          addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
      } else {
        Intent(
          Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
          Uri.parse("package:${context.packageName}")
        ).apply {
          addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
      }
    }

    fun buildFallbackManageAllFilesIntent(): Intent =
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
        Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION).apply {
          addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
      } else {
        Intent(Settings.ACTION_SETTINGS).apply {
          addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
      }
  }
}
