package com.dunodoge.flowpage.core.contracts.fake

import com.dunodoge.flowpage.core.contracts.AppError
import com.dunodoge.flowpage.core.contracts.AppResult
import com.dunodoge.flowpage.core.contracts.OperationKind
import com.dunodoge.flowpage.core.contracts.SnapshotError
import com.dunodoge.flowpage.core.contracts.SnapshotHandle
import com.dunodoge.flowpage.core.contracts.SnapshotStore
import com.dunodoge.flowpage.core.contracts.SnapshotWrite
import com.dunodoge.flowpage.core.model.AppErrorCode
import com.dunodoge.flowpage.core.model.ArticleSnapshotMeta
import com.dunodoge.flowpage.core.model.BookmarkId
import com.dunodoge.flowpage.core.model.SnapshotStatus

/**
 * In-memory [SnapshotStore] fake. Degrades gracefully: missing/corrupt snapshots surface as typed
 * failures and never remove bookmark data. Supports injected failures for the write path.
 */
class FakeSnapshotStore : SnapshotStore {

    private val metas = LinkedHashMap<BookmarkId, ArticleSnapshotMeta>()
    private val contents = LinkedHashMap<BookmarkId, ByteArray>()
    private var seq = 0L

    /** Set to make the next operation return this failure. */
    var failNext: AppError? = null

    private fun consumeFailure(): AppError? {
        val failure = failNext
        failNext = null
        return failure
    }

    override suspend fun open(bookmarkId: BookmarkId): AppResult<SnapshotHandle> {
        consumeFailure()?.let { return AppResult.Failure(it) }
        val meta = metas[bookmarkId]
            ?: return AppResult.Failure(AppError(AppErrorCode.SNAPSHOT_MISSING, OperationKind.SNAPSHOT))
        return when (meta.status) {
            SnapshotStatus.AVAILABLE -> AppResult.Success(
                SnapshotHandle(
                    bookmarkId = bookmarkId,
                    relativePath = meta.relativePath,
                    formatVersion = meta.formatVersion,
                    contentHash = meta.contentHash,
                    byteCount = meta.byteCount,
                ),
            )
            SnapshotStatus.CORRUPT -> AppResult.Failure(AppError(AppErrorCode.SNAPSHOT_CORRUPT, OperationKind.SNAPSHOT))
            SnapshotStatus.MISSING -> AppResult.Failure(AppError(AppErrorCode.SNAPSHOT_MISSING, OperationKind.SNAPSHOT))
        }
    }

    override suspend fun write(snapshot: SnapshotWrite): AppResult<ArticleSnapshotMeta> {
        consumeFailure()?.let { return AppResult.Failure(it) }
        val hash = snapshot.content.contentHashCode().toUInt().toString(16)
        val meta = ArticleSnapshotMeta(
            bookmarkId = snapshot.bookmarkId,
            relativePath = "snapshots/${snapshot.bookmarkId.value}.txt",
            formatVersion = snapshot.formatVersion,
            contentHash = hash,
            byteCount = snapshot.content.size.toLong(),
            localUpdatedAt = ++seq,
            status = SnapshotStatus.AVAILABLE,
            lastError = null,
        )
        metas[snapshot.bookmarkId] = meta
        contents[snapshot.bookmarkId] = snapshot.content
        return AppResult.Success(meta)
    }

    override suspend fun markUnreadable(bookmarkId: BookmarkId, error: SnapshotError): AppResult<Unit> {
        consumeFailure()?.let { return AppResult.Failure(it) }
        val current = metas[bookmarkId]
            ?: return AppResult.Failure(AppError(AppErrorCode.SNAPSHOT_MISSING, OperationKind.SNAPSHOT))
        val status = if (error == SnapshotError.CORRUPT) SnapshotStatus.CORRUPT else SnapshotStatus.MISSING
        val code = if (error == SnapshotError.CORRUPT) AppErrorCode.SNAPSHOT_CORRUPT else AppErrorCode.SNAPSHOT_MISSING
        metas[bookmarkId] = current.copy(status = status, lastError = code, localUpdatedAt = ++seq)
        return AppResult.Success(Unit)
    }

    override suspend fun remove(bookmarkId: BookmarkId): AppResult<Unit> {
        consumeFailure()?.let { return AppResult.Failure(it) }
        metas.remove(bookmarkId)
        contents.remove(bookmarkId)
        return AppResult.Success(Unit)
    }

    override suspend fun reconcileOrphans(): AppResult<Unit> {
        consumeFailure()?.let { return AppResult.Failure(it) }
        contents.keys.retainAll(metas.keys)
        return AppResult.Success(Unit)
    }

    /** Test helper: current metadata for a bookmark, if any. */
    fun peek(bookmarkId: BookmarkId): ArticleSnapshotMeta? = metas[bookmarkId]

    /** Test helper: whether stored content exists for a bookmark. */
    fun hasContent(bookmarkId: BookmarkId): Boolean = contents.containsKey(bookmarkId)
}