package com.example.domain.contracts

import com.example.domain.model.ManagedFileInfo
import com.example.domain.model.StorageSnapshot

/**
 * Abstraction over app-scoped filesystem operations and StatFs capacity queries.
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
  val telegramEngineLinked: Boolean = false,
  val tunnelEngineLinked: Boolean = false
)
