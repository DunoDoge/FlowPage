package com.dunodoge.flowpage.core.contracts.fake

import com.dunodoge.flowpage.core.contracts.AppError
import com.dunodoge.flowpage.core.contracts.AppResult
import com.dunodoge.flowpage.core.contracts.BookmarkDraft
import com.dunodoge.flowpage.core.contracts.DraftStore
import com.dunodoge.flowpage.core.contracts.IntakeDraft
import com.dunodoge.flowpage.core.contracts.IntakeDraftStatus
import com.dunodoge.flowpage.core.contracts.IntakeItem

import com.dunodoge.flowpage.core.contracts.IntakeItemOutcome
import com.dunodoge.flowpage.core.contracts.IntakeOperationIds
import com.dunodoge.flowpage.core.contracts.IntakeProgress
import com.dunodoge.flowpage.core.contracts.IntakeUseCases
import com.dunodoge.flowpage.core.contracts.IntakeValidation
import com.dunodoge.flowpage.core.contracts.LinkExtractor
import com.dunodoge.flowpage.core.contracts.LibraryRepository
import com.dunodoge.flowpage.core.contracts.OperationKind
import com.dunodoge.flowpage.core.contracts.PrepareIntakeRequest
import com.dunodoge.flowpage.core.contracts.SaveBookmarkOutcome
import com.dunodoge.flowpage.core.model.AppErrorCode
import com.dunodoge.flowpage.core.model.BatchId
import com.dunodoge.flowpage.core.model.DraftId
import com.dunodoge.flowpage.core.model.IntakeItemId
import com.dunodoge.flowpage.core.model.OperationId
import com.dunodoge.flowpage.core.text.LinkNormalizer
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow

/**
 * Production-semantics [IntakeUseCases] fake. Faithful to the D03/D05 invariants:
 * - [prepare] only builds and stores a private draft; it commits zero bookmarks and zero outbox.
 * - [confirm] writes each selected item through the single [LibraryRepository.saveBookmark] entry with
 *   a stable `batchId+itemId` operationId, mapping results to NEW/EXISTING/INVALID/FAILED. Invalid
 *   items and injected failures are never written; counts across the flow sum to the input count.
 * - [cancel] deletes only the draft.
 */
class FakeIntakeUseCases(
    private val repository: LibraryRepository,
    val draftStore: DraftStore = FakeDraftStore(),
    private val extractor: LinkExtractor = FakeLinkExtractor(),
) : IntakeUseCases {

    private var seq = 0L

    /** Test hook: the next confirm for this item id reports FAILED (single-shot). */
    var failNextItem: IntakeItemId? = null

    override suspend fun prepare(request: PrepareIntakeRequest): AppResult<IntakeDraft> {
        val draftId = DraftId("draft-${++seq}")
        val items = ArrayList<IntakeItem>()
        var itemIndex = 0
        request.rawInputs.forEach { raw ->
            val candidates = extractor.extract(raw)
            if (candidates.isEmpty()) {
                items += IntakeItem(
                    itemId = IntakeItemId("item-${itemIndex++}"),
                    rawText = raw,
                    candidateUrl = null,
                    normalizedUrl = null,
                    selected = true,
                    validation = IntakeValidation.NO_SAFE_URL,
                )
            } else {
                candidates.forEach { candidate ->
                    val normalized = LinkNormalizer.normalize(candidate.raw)
                    val normalizedUrl = (normalized as? AppResult.Success)?.value
                    items += IntakeItem(
                        itemId = IntakeItemId("item-${itemIndex++}"),
                        rawText = candidate.raw,
                        candidateUrl = candidate.raw,
                        normalizedUrl = normalizedUrl,
                        selected = true,
                        validation = if (normalizedUrl != null) IntakeValidation.OK else IntakeValidation.MALFORMED,
                    )
                }
            }
        }
        val draft = IntakeDraft(
            draftId = draftId,
            source = request.source,
            privatePath = null,
            items = items,
            createdAt = System.currentTimeMillis(),
            status = IntakeDraftStatus.READY,
        )
        return when (val stored = draftStore.save(draft)) {
            is AppResult.Success -> AppResult.Success(draft)
            is AppResult.Failure -> stored
        }
    }

    override suspend fun removeItem(draftId: DraftId, itemId: IntakeItemId): AppResult<IntakeDraft> {
        val draft = draftOf(draftId)
            ?: return AppResult.Failure(AppError(AppErrorCode.LOCAL_WRITE_FAILED, OperationKind.UNKNOWN))
        val updated = draft.copy(items = draft.items.filterNot { it.itemId == itemId })
        return when (val stored = draftStore.save(updated)) {
            is AppResult.Success -> AppResult.Success(updated)
            is AppResult.Failure -> stored
        }
    }

    override fun confirm(draftId: DraftId, batchId: BatchId): Flow<IntakeProgress> = flow {
        val draft = draftOf(draftId) ?: return@flow
        val selected = draft.items.filter { it.selected }
        val total = selected.size
        var processed = 0
        for (item in selected) {
            val operationId = IntakeOperationIds.forItem(batchId, item.itemId)
            val outcome = commitItem(item, operationId)
            processed += 1
            emit(
                IntakeProgress(
                    draftId = draftId,
                    batchId = batchId,
                    itemId = item.itemId,
                    operationId = operationId,
                    outcome = outcome,
                    processed = processed,
                    total = total,
                    done = processed == total,
                ),
            )
        }
    }

    override suspend fun cancel(draftId: DraftId): AppResult<Unit> = draftStore.delete(draftId)

    private suspend fun draftOf(draftId: DraftId): IntakeDraft? =
        (draftStore.load(draftId) as? AppResult.Success)?.value

    private suspend fun commitItem(item: IntakeItem, operationId: OperationId): IntakeItemOutcome {
        if (item.validation != IntakeValidation.OK || item.normalizedUrl == null) {
            return IntakeItemOutcome.INVALID
        }
        if (item.itemId == failNextItem) {
            failNextItem = null
            return IntakeItemOutcome.FAILED
        }
        val draft = BookmarkDraft(rawUrl = item.normalizedUrl.value, title = titleFor(item.normalizedUrl.value))
        return when (val result = repository.saveBookmark(draft, operationId)) {
            is AppResult.Success -> when (result.value) {
                is SaveBookmarkOutcome.Created -> IntakeItemOutcome.NEW
                is SaveBookmarkOutcome.Existing -> IntakeItemOutcome.EXISTING
            }
            is AppResult.Failure -> IntakeItemOutcome.FAILED
        }
    }

    private fun titleFor(url: String): String =
        url.substringAfter("://").substringBefore('/').ifBlank { url }
}