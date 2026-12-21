package com.dunodoge.flowpage.core.intake

import com.dunodoge.flowpage.core.contracts.AppResult
import com.dunodoge.flowpage.core.contracts.BookmarkDraft
import com.dunodoge.flowpage.core.contracts.DraftStore
import com.dunodoge.flowpage.core.contracts.IntakeItem
import com.dunodoge.flowpage.core.contracts.IntakeItemOutcome
import com.dunodoge.flowpage.core.contracts.IntakeOperationIds
import com.dunodoge.flowpage.core.contracts.IntakeProgress
import com.dunodoge.flowpage.core.contracts.IntakeValidation
import com.dunodoge.flowpage.core.contracts.LibraryRepository
import com.dunodoge.flowpage.core.contracts.SaveBookmarkOutcome
import com.dunodoge.flowpage.core.model.BatchId
import com.dunodoge.flowpage.core.model.BookmarkId
import com.dunodoge.flowpage.core.model.DraftId
import com.dunodoge.flowpage.core.model.OperationId
import com.dunodoge.flowpage.core.model.VersionStamp
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow

/**
 * Confirms an intake draft into collection facts (design D05 / task 4.4).
 *
 * Invariants:
 * - Only SELECTED items are processed (removed items are already gone from the draft; unselected ones
 *   are skipped), so neither is ever written.
 * - Every item is committed through the single [LibraryRepository.saveBookmark] entry point, which is
 *   one independent transaction per item — a failure in one item NEVER rolls back another, and every
 *   item re-reads Room afresh (see [com.dunodoge.flowpage.core.intake.IntakePreviewUseCase]).
 * - The per-item operationId is [IntakeOperationIds.forItem]`(batchId, itemId)` — stable across retries
 *   and process restarts, so a retried failed item writes at most one bookmark (never a duplicate).
 * - Each emitted [IntakeProgress] corresponds to a truly committed item transaction; [IntakeProgress.done]
 *   is true exactly on the final element. NEW + EXISTING + INVALID + FAILED always equals `total`.
 *
 * Invalid/unsafe items are classified [IntakeItemOutcome.INVALID] and never reach the repository.
 */
class ConfirmIntakeUseCase(
    private val draftStore: DraftStore,
    private val repository: LibraryRepository,
) {

    fun confirm(draftId: DraftId, batchId: BatchId): Flow<IntakeProgress> = flow {
        val draft = (draftStore.load(draftId) as? AppResult.Success)?.value ?: return@flow
        val selected = draft.items.filter { it.selected }
        val total = selected.size
        var processed = 0
        for (item in selected) {
            val operationId = IntakeOperationIds.forItem(batchId, item.itemId)
            val commit = commitItem(item, operationId)
            processed += 1
            emit(
                IntakeProgress(
                    draftId = draftId,
                    batchId = batchId,
                    itemId = item.itemId,
                    operationId = operationId,
                    outcome = commit.outcome,
                    processed = processed,
                    total = total,
                    done = processed == total,
                    bookmarkId = commit.bookmarkId,
                    bookmarkVersion = commit.version,
                ),
            )
        }
    }

    /** A committed item's outcome plus the saved bookmark identity needed for post-commit enrichment. */
    private data class CommitResult(
        val outcome: IntakeItemOutcome,
        val bookmarkId: BookmarkId? = null,
        val version: VersionStamp? = null,
    )

    private suspend fun commitItem(item: IntakeItem, operationId: OperationId): CommitResult {
        if (item.validation != IntakeValidation.OK || item.normalizedUrl == null) {
            return CommitResult(IntakeItemOutcome.INVALID)
        }
        val draft = BookmarkDraft(
            rawUrl = item.normalizedUrl.value,
            title = FallbackTitles.of(item.normalizedUrl.value),
        )
        return when (val result = repository.saveBookmark(draft, operationId)) {
            is AppResult.Success -> when (val outcome = result.value) {
                is SaveBookmarkOutcome.Created ->
                    CommitResult(IntakeItemOutcome.NEW, outcome.bookmark.id, outcome.bookmark.version)

                is SaveBookmarkOutcome.Existing ->
                    CommitResult(IntakeItemOutcome.EXISTING, outcome.bookmarkId, version = null)
            }

            is AppResult.Failure -> CommitResult(IntakeItemOutcome.FAILED)
        }
    }

}