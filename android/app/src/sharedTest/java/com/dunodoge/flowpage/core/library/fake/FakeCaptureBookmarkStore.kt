package com.dunodoge.flowpage.core.library.fake

import com.dunodoge.flowpage.core.contracts.AppError
import com.dunodoge.flowpage.core.contracts.AppResult
import com.dunodoge.flowpage.core.contracts.CaptureRejection
import com.dunodoge.flowpage.core.contracts.SnapshotWrite
import com.dunodoge.flowpage.core.library.CaptureApplyOutcome
import com.dunodoge.flowpage.core.library.CaptureBookmarkSnapshot
import com.dunodoge.flowpage.core.library.CaptureBookmarkStore
import com.dunodoge.flowpage.core.model.BookmarkId
import com.dunodoge.flowpage.core.model.VersionStamp

/**
 * In-memory [CaptureBookmarkStore] fake honouring the same D06 guard as production: a write only applies
 * while the current version still equals `expectedVersion` and the bookmark is not deleted, otherwise it
 * returns [CaptureApplyOutcome.Rejected] and mutates nothing. Tests use [editTitle]/[delete] from inside a
 * fetch callback to model the user-edit / delete race between fetch and writeback.
 */
class FakeCaptureBookmarkStore : CaptureBookmarkStore {

    private val bookmarks = LinkedHashMap<BookmarkId, CaptureBookmarkSnapshot>()

    /** Set to make the next operation return this failure. */
    var failNext: AppError? = null

    var snapshotWrites: Int = 0
        private set

    /** Raw snapshot payloads captured from every applied article write (for structured-wire assertions). */
    val snapshotPayloads = ArrayList<SnapshotWrite>()

    val bodyTexts = ArrayList<Pair<BookmarkId, String>>()
    val appliedTitles = ArrayList<Pair<BookmarkId, String?>>()
    var lastAppliedSummary: String? = null
        private set

    fun seed(snapshot: CaptureBookmarkSnapshot) {
        bookmarks[snapshot.id] = snapshot
    }

    fun peek(id: BookmarkId): CaptureBookmarkSnapshot? = bookmarks[id]

    /** Simulates a user title edit (bumps the version) between commit and the late capture result. */
    fun editTitle(id: BookmarkId, newTitle: String) {
        val current = bookmarks[id] ?: return
        bookmarks[id] = current.copy(title = newTitle, version = bump(current.version))
    }

    /** Simulates the bookmark being deleted between commit and the late capture result. */
    fun delete(id: BookmarkId) {
        val current = bookmarks[id] ?: return
        bookmarks[id] = current.copy(deleted = true, version = bump(current.version))
    }

    private fun consumeFailure(): AppError? {
        val failure = failNext
        failNext = null
        return failure
    }

    override suspend fun current(bookmarkId: BookmarkId): AppResult<CaptureBookmarkSnapshot?> {
        consumeFailure()?.let { return AppResult.Failure(it) }
        return AppResult.Success(bookmarks[bookmarkId])
    }

    override suspend fun applyMetadata(
        bookmarkId: BookmarkId,
        expectedVersion: VersionStamp,
        title: String?,
        summary: String?,
    ): AppResult<CaptureApplyOutcome> {
        consumeFailure()?.let { return AppResult.Failure(it) }
        val current = bookmarks[bookmarkId]
            ?: return AppResult.Success(CaptureApplyOutcome.Rejected(CaptureRejection.BOOKMARK_GONE))
        if (current.deleted) {
            return AppResult.Success(CaptureApplyOutcome.Rejected(CaptureRejection.BOOKMARK_GONE))
        }
        if (current.version != expectedVersion) {
            return AppResult.Success(CaptureApplyOutcome.Rejected(CaptureRejection.VERSION_MISMATCH))
        }
        val titleChanged = title != null && title != current.title
        val summaryChanged = summary != null && summary != current.summary
        if (!titleChanged && !summaryChanged) {
            return AppResult.Success(CaptureApplyOutcome.Applied(current.version))
        }
        if (summaryChanged) lastAppliedSummary = summary
        appliedTitles.add(bookmarkId to title)
        val updated = current.copy(
            title = title ?: current.title,
            summary = summary ?: current.summary,
            version = if (titleChanged) bump(current.version) else current.version,
        )
        bookmarks[bookmarkId] = updated
        return AppResult.Success(CaptureApplyOutcome.Applied(updated.version))
    }

    override suspend fun applyArticle(
        bookmarkId: BookmarkId,
        expectedVersion: VersionStamp,
        snapshot: SnapshotWrite,
        bodyText: String,
        title: String?,
    ): AppResult<CaptureApplyOutcome> {
        consumeFailure()?.let { return AppResult.Failure(it) }
        val current = bookmarks[bookmarkId]
            ?: return AppResult.Success(CaptureApplyOutcome.Rejected(CaptureRejection.BOOKMARK_GONE))
        if (current.deleted) {
            return AppResult.Success(CaptureApplyOutcome.Rejected(CaptureRejection.BOOKMARK_GONE))
        }
        if (current.version != expectedVersion) {
            return AppResult.Success(CaptureApplyOutcome.Rejected(CaptureRejection.VERSION_MISMATCH))
        }
        snapshotWrites += 1
        snapshotPayloads.add(snapshot)
        bodyTexts.add(bookmarkId to bodyText)
        val titleChanged = title != null && title != current.title
        val updated = current.copy(
            title = title ?: current.title,
            version = if (titleChanged) bump(current.version) else current.version,
        )
        bookmarks[bookmarkId] = updated
        return AppResult.Success(CaptureApplyOutcome.Applied(updated.version))
    }

    private fun bump(version: VersionStamp): VersionStamp =
        VersionStamp(modifiedAt = version.modifiedAt + 1, rev = version.rev + 1, writerId = version.writerId)
}