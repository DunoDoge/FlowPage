package com.dunodoge.flowpage.core.contracts.fake

import com.dunodoge.flowpage.core.contracts.AppError
import com.dunodoge.flowpage.core.contracts.AppResult
import com.dunodoge.flowpage.core.contracts.CaptureKind
import com.dunodoge.flowpage.core.contracts.CaptureOutcome
import com.dunodoge.flowpage.core.contracts.CaptureRejection
import com.dunodoge.flowpage.core.contracts.CaptureUseCase
import com.dunodoge.flowpage.core.model.AppErrorCode
import com.dunodoge.flowpage.core.model.BookmarkId
import com.dunodoge.flowpage.core.model.VersionStamp

/**
 * Production-semantics [CaptureUseCase] fake. It honours the D06 version guard: a capture only writes
 * when the current bookmark version still equals [expectedVersion]; a late result after a user edit or
 * a delete is rejected and never overwrites. The bookmark is always kept.
 */
class FakeCaptureUseCase(
    private val repository: FakeLibraryRepository,
) : CaptureUseCase {

    /** When true, a matching-version capture reports Pending (offline/paused) without writing. */
    var offline: Boolean = false

    /** When false, a matching-version capture reports Unsupported (no registered provider). */
    var providerRegistered: Boolean = true

    /** Title written on a successful capture. */
    var capturedTitle: String = "Captured title"

    override suspend fun capture(
        bookmarkId: BookmarkId,
        expectedVersion: VersionStamp,
        kind: CaptureKind,
    ): AppResult<CaptureOutcome> {
        val current = repository.peekBookmark(bookmarkId)
            ?: return AppResult.Success(CaptureOutcome.Rejected(CaptureRejection.BOOKMARK_GONE))
        if (current.version != expectedVersion) {
            return AppResult.Success(CaptureOutcome.Rejected(CaptureRejection.VERSION_MISMATCH))
        }
        if (!providerRegistered) {
            return AppResult.Success(CaptureOutcome.Unsupported(AppErrorCode.SNAPSHOT_MISSING))
        }
        if (offline) {
            return AppResult.Success(CaptureOutcome.Pending)
        }
        val updated = repository.applyGuardedTitle(bookmarkId, capturedTitle, expectedVersion)
            ?: return AppResult.Failure(AppError(AppErrorCode.CONDITION_CONFLICT))
        return AppResult.Success(CaptureOutcome.Captured(kind, updated.version))
    }
}