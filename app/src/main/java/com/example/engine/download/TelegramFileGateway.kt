package com.example.engine.download

import com.example.domain.model.ResolvedTelegramFile
import com.example.domain.model.SavedMediaItem

/**
 * Narrow TDLib file transfer boundary used by [ConduitDownloadEngine].
 * Backed by [com.example.engine.TdlibEngineManager] in production and by
 * deterministic disk-backed fakes in JVM/Robolectric tests.
 */
interface TelegramFileGateway {
  suspend fun resolveMessageLink(accountId: Long, link: String): Result<ResolvedTelegramFile>
  suspend fun listSavedMedia(accountId: Long, fromMessageId: Long = 0L, limit: Int = 30): Result<List<SavedMediaItem>>
  suspend fun resolveRemoteFile(accountId: Long, remoteFileId: String): Result<Int>
  suspend fun acquireFileDownloadLease(
    accountId: Long,
    fileId: Int,
    ownerId: String,
    priority: Int,
    initialStreamOffset: Long = 0L
  ): Result<Unit> = Result.success(Unit)
  suspend fun downloadRange(accountId: Long, fileId: Int, priority: Int, offset: Long, limit: Long): Result<Unit>
  suspend fun downloadRange(
    accountId: Long,
    fileId: Int,
    priority: Int,
    offset: Long,
    limit: Long,
    ownerId: String
  ): Result<Unit> = downloadRange(accountId, fileId, priority, offset, limit)
  suspend fun getFileSnapshot(accountId: Long, fileId: Int): Result<com.example.engine.TdFileSnapshot> =
    Result.failure(UnsupportedOperationException("File snapshot query not supported by this gateway."))
  suspend fun downloadChunk(
    accountId: Long,
    fileId: Int,
    priority: Int,
    offset: Long,
    limit: Long,
    ownerId: String
  ): Result<com.example.engine.TdFileSnapshot> =
    downloadRange(accountId, fileId, priority, offset, limit, ownerId).map {
      getFileSnapshot(accountId, fileId).getOrElse {
        com.example.engine.TdFileSnapshot(
          fileId = fileId,
          totalSize = 0L,
          isDownloadingCompleted = true,
          downloadOffset = offset,
          downloadedPrefixSize = limit,
          downloadedSize = limit
        )
      }
    }
  suspend fun readRangePart(accountId: Long, fileId: Int, offset: Long, count: Int): Result<ByteArray>
  suspend fun cancelFileDownload(accountId: Long, fileId: Int): Result<Unit>
  suspend fun deleteCachedFile(accountId: Long, fileId: Int): Result<Unit>
  suspend fun releaseFileDownloadLease(
    accountId: Long,
    fileId: Int,
    ownerId: String,
    deleteCachedIfIdle: Boolean = false
  ): Result<Unit> = if (deleteCachedIfIdle) deleteCachedFile(accountId, fileId) else cancelFileDownload(accountId, fileId)
}
