package com.dunodoge.flowpage.core.reader

import com.dunodoge.flowpage.core.contracts.AppResult
import com.dunodoge.flowpage.core.contracts.CaptureKind
import com.dunodoge.flowpage.core.contracts.CaptureOutcome
import com.dunodoge.flowpage.core.contracts.CaptureRejection
import com.dunodoge.flowpage.core.contracts.CaptureUseCase
import com.dunodoge.flowpage.core.model.BookmarkId
import com.dunodoge.flowpage.core.model.VersionStamp

/**
 * Narrow read port for the version of a LIVE bookmark (task 7.3). Null means the row is missing or
 * soft-deleted, i.e. there is nothing to fetch a body for; a storage failure propagates as an exception
 * (the same contract as the other Room-backed narrow ports).
 */
fun interface BookmarkVersionSource {
    suspend fun currentVersion(bookmarkId: BookmarkId): VersionStamp?
}

/**
 * Fetches the article body of an ALREADY-SAVED bookmark into its local snapshot (task 7.3 / R02 / R03 /
 * R27).
 *
 * The version is read immediately before capture and used as the D06 `expectedVersion`, so a capture that
 * lands after a user edit or a delete is [CaptureOutcome.Rejected] instead of overwriting it. A
 * missing/deleted bookmark is never captured (no provider/network work at all) and is reported as
 * [CaptureOutcome.Rejected]`(BOOKMARK_GONE)` — a real outcome, not a fake success or an error.
 *
 * Extraction itself is NOT re-implemented here: [capture] is the same version-guarded ARTICLE capture used
 * by post-commit intake, so provider selection (verified only), the URL identity guard and the
 * Pending/Failed/Unsupported/Rejected classification stay in one place. This use case never writes the
 * bookmark directly; it only enriches it through that capture or reports what really happened.
 */
class ArticleFetchUseCase(
    private val versionSource: BookmarkVersionSource,
    private val capture: CaptureUseCase,
) {

    suspend fun fetch(bookmarkId: BookmarkId): AppResult<CaptureOutcome> {
        val version = versionSource.currentVersion(bookmarkId)
            ?: return AppResult.Success(CaptureOutcome.Rejected(CaptureRejection.BOOKMARK_GONE))
        return capture.capture(bookmarkId, version, CaptureKind.ARTICLE)
    }
}