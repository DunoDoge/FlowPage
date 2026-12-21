package com.dunodoge.flowpage.core.intake

import com.dunodoge.flowpage.core.contracts.AppError
import com.dunodoge.flowpage.core.contracts.AppResult
import com.dunodoge.flowpage.core.contracts.DraftStore
import com.dunodoge.flowpage.core.contracts.IntakeDraft
import com.dunodoge.flowpage.core.contracts.IntakeValidation
import com.dunodoge.flowpage.core.contracts.LibraryRepository
import com.dunodoge.flowpage.core.model.AppErrorCode
import com.dunodoge.flowpage.core.model.DraftId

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
        val annotated = draft.copy(
            items = draft.items.map { item ->
                if (item.validation != IntakeValidation.OK || item.normalizedUrl == null) {
                    item
                } else {
                    val location = (repository.locateBookmark(item.normalizedUrl.value) as? AppResult.Success)?.value
                    if (location == null) {
                        item.copy(existingBookmarkId = null, existingLocation = null)
                    } else {
                        item.copy(existingBookmarkId = location.bookmarkId, existingLocation = location)
                    }
                }
            },
        )
        return AppResult.Success(annotated)
    }

    private fun <T> failed(): AppResult<T> =
        AppResult.Failure(AppError(AppErrorCode.LOCAL_WRITE_FAILED))
}