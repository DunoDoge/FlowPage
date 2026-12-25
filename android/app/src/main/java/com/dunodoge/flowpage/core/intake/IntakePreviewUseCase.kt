package com.dunodoge.flowpage.core.intake

import com.dunodoge.flowpage.core.contracts.AppError
import com.dunodoge.flowpage.core.contracts.AppResult
import com.dunodoge.flowpage.core.contracts.DraftStore
import com.dunodoge.flowpage.core.contracts.ExistingBookmarkLocation
import com.dunodoge.flowpage.core.contracts.IntakeDraft
import com.dunodoge.flowpage.core.contracts.IntakeValidation
import com.dunodoge.flowpage.core.contracts.LibraryRepository
import com.dunodoge.flowpage.core.model.AppErrorCode
import com.dunodoge.flowpage.core.model.DraftId
import com.dunodoge.flowpage.core.model.NormalizedUrl

/**
 * Preview-side duplicate detection (design D04 / task 4.3).
 *
 * Given a prepared draft, annotates every OK item with the CURRENT location of an already-existing
 * bookmark for its normalized URL — the folder path, or the recycle bin ([inTrash]). This is strictly
 * read-only: it never writes a Bookmark/outbox, and the annotation is a PREVIEW only.
 *
 * Confirmation deliberately does NOT trust this annotation: [ConfirmIntakeUseCase] re-reads Room through
 * `LibraryRepository.saveBookmark` at commit time, so if the already-existing target is deleted before
 * the user confirms, the link is re-evaluated against the latest facts (it can become NEW) and the
 * stale preview location is never used to open a deleted detail (spec: "收笺期间已有目标消失后重新判定").
 *
 * Failure path (§12.2): duplicate detection is now a single batched lookup. If that lookup FAILS, the
 * whole preview returns the failure instead of silently treating un-located items as NEW. This is an
 * intentional, safer change from the previous per-item loop (which mapped a per-item failure to a null
 * location = NEW): a preview must not under-report duplicates. The happy path is unchanged.
 */
class IntakePreviewUseCase(
    private val draftStore: DraftStore,
    private val repository: LibraryRepository,
) {

    suspend fun preview(draftId: DraftId): AppResult<IntakeDraft> {
        val draft = when (val loaded = draftStore.load(draftId)) {
            is AppResult.Success -> loaded.value ?: return failed()
            is AppResult.Failure -> return loaded
        }
        // Resolve every OK item's current location in ONE batched lookup instead of one query per item
        // (§12.2 I17 perf). Happy path is identical to the previous per-item loop; the failure path is
        // intentionally stricter (a failed batch aborts the preview rather than marking items NEW).
        val okItems = draft.items.filter { it.validation == IntakeValidation.OK && it.normalizedUrl != null }
        val located: Map<NormalizedUrl, ExistingBookmarkLocation> = if (okItems.isEmpty()) {
            emptyMap()
        } else {
            when (val result = repository.locateBookmarks(okItems.map { it.normalizedUrl!! })) {
                is AppResult.Success -> result.value
                is AppResult.Failure -> return result
            }
        }
        val annotated = draft.copy(
            items = draft.items.map { item ->
                if (item.validation != IntakeValidation.OK || item.normalizedUrl == null) {
                    item
                } else {
                    val location = located[item.normalizedUrl]
                    item.copy(existingBookmarkId = location?.bookmarkId, existingLocation = location)
                }
            },
        )
        return AppResult.Success(annotated)
    }

    private fun <T> failed(): AppResult<T> =
        AppResult.Failure(AppError(AppErrorCode.LOCAL_WRITE_FAILED))
}