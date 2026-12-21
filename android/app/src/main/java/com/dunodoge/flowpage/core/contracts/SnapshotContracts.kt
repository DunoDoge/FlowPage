package com.dunodoge.flowpage.core.contracts

import com.dunodoge.flowpage.core.model.ArticleSnapshotMeta
import com.dunodoge.flowpage.core.model.BookmarkId

/**
 * Article snapshot storage contract (design 2.2 / D09). Snapshots live in private files; failure or
 * corruption degrades gracefully and MUST NOT delete the bookmark.
 *
 * Postconditions:
 * - [write] writes to a temp file in the same directory, verifies, atomically renames, then commits
 *   metadata; success means the metadata row is committed. A snapshot failure never rolls back
 *   bookmark metadata.
 * - [open] returns a handle only for a readable snapshot; a missing/corrupt snapshot returns a
 *   failure ([com.dunodoge.flowpage.core.model.AppErrorCode.SNAPSHOT_MISSING] /
 *   [com.dunodoge.flowpage.core.model.AppErrorCode.SNAPSHOT_CORRUPT]) and never mutates the bookmark.
 * - [markUnreadable] marks the snapshot missing/corrupt for later re-fetch; it does not delete data
 *   that belongs to the bookmark.
 */
interface SnapshotStore {

    suspend fun open(bookmarkId: BookmarkId): AppResult<SnapshotHandle>

    suspend fun write(snapshot: SnapshotWrite): AppResult<ArticleSnapshotMeta>

    suspend fun markUnreadable(bookmarkId: BookmarkId, error: SnapshotError): AppResult<Unit>

    suspend fun remove(bookmarkId: BookmarkId): AppResult<Unit>

    /** Removes snapshot files without a matching committed metadata row. */
    suspend fun reconcileOrphans(): AppResult<Unit>
}

/** Read handle for a readable snapshot. */
data class SnapshotHandle(
    val bookmarkId: BookmarkId,
    val relativePath: String,
    val formatVersion: Int,
    val contentHash: String,
    val byteCount: Long,
)

/** Request to persist a snapshot body. [contentHash] is computed/verified by the store. */
data class SnapshotWrite(
    val bookmarkId: BookmarkId,
    val formatVersion: Int,
    val content: ByteArray,
)

/** Reason a snapshot is unreadable; mapped to SNAPSHOT_MISSING/SNAPSHOT_CORRUPT. */
enum class SnapshotError {
    MISSING,
    CORRUPT,
    WRITE_FAILED,
}