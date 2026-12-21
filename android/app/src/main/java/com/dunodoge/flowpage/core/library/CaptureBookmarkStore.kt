package com.dunodoge.flowpage.core.library

import com.dunodoge.flowpage.core.contracts.AppResult
import com.dunodoge.flowpage.core.contracts.CaptureRejection
import com.dunodoge.flowpage.core.contracts.SnapshotWrite
import com.dunodoge.flowpage.core.model.BookmarkId
import com.dunodoge.flowpage.core.model.NormalizedUrl
import com.dunodoge.flowpage.core.model.VersionStamp

/**
 * Read + guarded-write port for post-commit capture (design D06 / task 4.5). The capture use case is
 * deliberately decoupled from Room so its offline/timeout/race semantics are testable on the JVM; the
 * production implementation ([RoomCaptureBookmarkStore]) delegates every write to the single
 * [LibraryWriteCoordinator] so capture enriches the SAME saved bookmark and never becomes a second
 * write path.
 *
 * Every write method re-reads the current bookmark inside its transaction and only applies when the
 * current [CaptureBookmarkSnapshot.version] still equals the caller's `expectedVersion` and the bookmark
 * still exists. That is the D06 guard: a late result may not overwrite a newer user edit or resurrect a
 * deleted bookmark. A guarded race is a normal outcome ([CaptureApplyOutcome.Rejected]), never an error,
 * and never rolls back an already-saved bookmark.
 */

/** Minimal current-state view of a bookmark used by capture; null from [CaptureBookmarkStore.current] means gone. */
data class CaptureBookmarkSnapshot(
    val id: BookmarkId,
    val url: NormalizedUrl,
    val title: String,
    val summary: String?,
    val version: VersionStamp,
    val deleted: Boolean,
)

/** Result of a guarded capture write. Distinguishes an applied enrichment from a guarded race. */
sealed interface CaptureApplyOutcome {

    data class Applied(val updatedVersion: VersionStamp) : CaptureApplyOutcome

    data class Rejected(val reason: CaptureRejection) : CaptureApplyOutcome
}

interface CaptureBookmarkStore {

    /** Current bookmark state, or null when it does not exist (purged). Never mutates. */
    suspend fun current(bookmarkId: BookmarkId): AppResult<CaptureBookmarkSnapshot?>

    /**
     * Applies fetched metadata under the D06 version guard. [title]/[summary] are the values to write;
     * null means "no change intended" for that field. A title change bumps the version and enqueues a
     * sync intent; a summary-only change is local-only and does not change the version.
     */
    suspend fun applyMetadata(
        bookmarkId: BookmarkId,
        expectedVersion: VersionStamp,
        title: String?,
        summary: String?,
    ): AppResult<CaptureApplyOutcome>

    /**
     * Applies a fetched article snapshot under the D06 version guard: writes the snapshot body to the
     * private store and the text-only body index, optional title enrichment (null = keep). The bookmark
     * itself is never removed; a guarded race leaves it untouched.
     */
    suspend fun applyArticle(
        bookmarkId: BookmarkId,
        expectedVersion: VersionStamp,
        snapshot: SnapshotWrite,
        bodyText: String,
        title: String?,
    ): AppResult<CaptureApplyOutcome>
}