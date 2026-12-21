package com.example.domain.contracts

import com.example.domain.model.ManagedFileInfo
import com.example.domain.model.StorageSnapshot

/**
 * Real-time readiness state for Conduit DM's direct public Download/ConduitDM storage root.
 * No silent fallback to app-private filesDir/getExternalFilesDir is permitted.
 */
enum class StorageErrorKind {
  VOLUME_UNAVAILABLE,
  DIRECTORY_ACCESS_FAILED,
  WRITE_PROBE_FAILED,
  UNKNOWN
}

sealed interface StorageAccessState {
  data class Ready(
    val rootPath: String,
    val totalBytes: Long = 0L,
    val availableBytes: Long = 0L,
    val isLegacyApi29Path: Boolean = false
  ) : StorageAccessState

  data class PermissionRequired(
    val apiLevel: Int,
    val reason: String,
    val requiresAllFilesSettings: Boolean,
    val requiresRuntimeLegacyWrite: Boolean
  ) : StorageAccessState

  data class Error(
    val message: String,
    val rootPath: String = "",
    val errorKind: StorageErrorKind = StorageErrorKind.UNKNOWN
  ) : StorageAccessState
}

/**
 * Abstraction over public Download/ConduitDM filesystem operations and StatFs capacity queries.
 */
interface StorageProvider {
  suspend fun readSnapshot(): StorageSnapshot
  suspend fun listManagedFiles(): List<ManagedFileInfo>
  suspend fun deleteManagedFile(relativePath: String): Result<Unit>
}

/**
 * Abstraction over sensitive credential encryption (backed by Android Keystore in production).
 */
interface SecretCipher {
  data class VaultHealth(val isHealthy: Boolean, val detail: String)

  fun encrypt(plaintext: String): Result<String>
  fun decrypt(encoded: String): Result<String>
  fun checkHealth(): VaultHealth
}

/**
 * Centralized immutable application configuration.
 */
data class AppConfig(
  val databaseName: String = "conduit_dm.db",
  val managedDirectoryName: String = "ConduitDM",
  val defaultProxyProbeTimeoutMs: Int = 4500,
  val minConcurrentDownloads: Int = 1,
  val maxConcurrentDownloads: Int = 8,
  val minChunkCeiling: Int = 1,
  val maxChunkCeiling: Int = 16,
  val minLogRetention: Int = 100,
  val maxLogRetention: Int = 2000,
  val telegramEngineLinked: Boolean = true,
  val tunnelEngineLinked: Boolean = false
)
