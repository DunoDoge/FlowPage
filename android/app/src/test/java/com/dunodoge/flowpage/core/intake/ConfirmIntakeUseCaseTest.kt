package com.dunodoge.flowpage.core.intake

import com.dunodoge.flowpage.core.contracts.AppResult
import com.dunodoge.flowpage.core.contracts.BookmarkDraft
import com.dunodoge.flowpage.core.contracts.IntakeItemOutcome
import com.dunodoge.flowpage.core.contracts.IntakeOperationIds
import com.dunodoge.flowpage.core.contracts.IntakeSource
import com.dunodoge.flowpage.core.contracts.PrepareIntakeRequest
import com.dunodoge.flowpage.core.contracts.fake.FakeDraftStore
import com.dunodoge.flowpage.core.contracts.fake.FakeLibraryRepository
import com.dunodoge.flowpage.core.model.BatchId
import com.dunodoge.flowpage.core.model.OperationId
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

@Suppress("UNCHECKED_CAST")
private fun <T> AppResult<T>.requireSuccess(): T = (this as AppResult.Success<T>).value

/**
 * Task 4.4: ConfirmIntakeUseCase commits selected items per item in independent transactions with a
 * stable `batchId+itemId` operationId, streams real per-item progress (done only on the last), never
 * writes invalid/removed items, keeps other items committed when one fails, and always conserves the
 * NEW/EXISTING/INVALID/FAILED count against the input total. A retried failed item writes at most one.
 */
class ConfirmIntakeUseCaseTest {

    private class Harness(val repo: FakeLibraryRepository, val store: FakeDraftStore) {
        val prepare = PrepareIntakeUseCase(store, ExplicitHttpLinkExtractor())
        val confirm = ConfirmIntakeUseCase(store, repo)

        suspend fun draft(inputs: List<String>) =
            prepare.prepare(PrepareIntakeRequest(IntakeSource.BATCH, inputs)).requireSuccess()
    }

    @Test
    fun conservationAcrossMixedOutcomes() = runTest {
        val h = Harness(FakeLibraryRepository(), FakeDraftStore())
        h.repo.saveBookmark(BookmarkDraft("https://example.com/existing", "existing"), OperationId("seed"))
            .requireSuccess()
        val draft = h.draft(
            listOf(
                "https://example.com/new1",
                "just words",
                "https://example.com/existing",
                "https://example.com/fail",
            ),
        )
        h.repo.failForUrlOnce = "https://example.com/fail"

        val progress = h.confirm.confirm(draft.draftId, BatchId("batch-1")).toList()

        assertEquals(4, progress.size)
        assertEquals(4, progress.last().total)
        // done is true exactly on the last element.
        assertTrue(progress.last().done)
        assertTrue(progress.dropLast(1).none { it.done })
        val outcomes = progress.map { it.outcome }
        assertEquals(
            listOf(
                IntakeItemOutcome.NEW,
                IntakeItemOutcome.INVALID,
                IntakeItemOutcome.EXISTING,
                IntakeItemOutcome.FAILED,
            ),
            outcomes,
        )
        // Conservation: counts sum exactly to the input total.
        assertEquals(progress.last().total, outcomes.size)
        // new1 committed, existing deduped, fail not written.
        assertEquals(2, h.repo.committedBookmarkCount())
    }

    @Test
    fun singleFailureDoesNotRollBackOtherItems() = runTest {
        val h = Harness(FakeLibraryRepository(), FakeDraftStore())
        val draft = h.draft(
            listOf("https://example.com/a", "https://example.com/b", "https://example.com/c"),
        )
        h.repo.failForUrlOnce = "https://example.com/b"

        val progress = h.confirm.confirm(draft.draftId, BatchId("b")).toList()

        assertEquals(IntakeItemOutcome.NEW, progress[0].outcome)
        assertEquals(IntakeItemOutcome.FAILED, progress[1].outcome)
        assertEquals(IntakeItemOutcome.NEW, progress[2].outcome)
        // The two successes are committed; the failed one left nothing behind.
        assertEquals(2, h.repo.committedBookmarkCount())
    }

    @Test
    fun invalidAndRemovedItemsAreNeverWritten() = runTest {
        val h = Harness(FakeLibraryRepository(), FakeDraftStore())
        val draft = h.draft(listOf("https://example.com/keep", "not a link", "https://example.com/remove"))
        // Removing the third item must keep it out of the confirmation entirely.
        h.prepare.removeItem(draft.draftId, draft.items[2].itemId).requireSuccess()

        val progress = h.confirm.confirm(draft.draftId, BatchId("b")).toList()

        assertEquals(2, progress.size)
        assertEquals(IntakeItemOutcome.NEW, progress[0].outcome)
        assertEquals(IntakeItemOutcome.INVALID, progress[1].outcome)
        assertEquals(1, h.repo.committedBookmarkCount())
    }

    @Test
    fun operationIdIsStableFunctionOfBatchAndItem() = runTest {
        val h = Harness(FakeLibraryRepository(), FakeDraftStore())
        val draft = h.draft(listOf("https://example.com/a", "https://example.com/b"))
        val batchId = BatchId("batch-x")

        val progress = h.confirm.confirm(draft.draftId, batchId).toList()

        progress.forEach { event ->
            assertEquals(IntakeOperationIds.forItem(batchId, event.itemId), event.operationId)
        }
        assertEquals(
            IntakeOperationIds.forItem(batchId, draft.items[0].itemId),
            IntakeOperationIds.forItem(batchId, draft.items[0].itemId),
        )
    }

    @Test
    fun failedItemRetriesToAtMostOneBookmark() = runTest {
        val h = Harness(FakeLibraryRepository(), FakeDraftStore())
        val draft = h.draft(listOf("https://example.com/ok", "https://example.com/retry"))
        h.repo.failForUrlOnce = "https://example.com/retry"
        val batchId = BatchId("batch-r")

        val first = h.confirm.confirm(draft.draftId, batchId).toList()
        assertEquals(IntakeItemOutcome.NEW, first[0].outcome)
        assertEquals(IntakeItemOutcome.FAILED, first[1].outcome)
        assertEquals(1, h.repo.committedBookmarkCount())

        // Retry the same batch: the succeeded item replays idempotently, the failed item now commits,
        // and no duplicate is created for either.
        val second = h.confirm.confirm(draft.draftId, batchId).toList()
        assertEquals(IntakeItemOutcome.NEW, second[0].outcome)
        assertEquals(IntakeItemOutcome.NEW, second[1].outcome)
        assertEquals(2, h.repo.committedBookmarkCount())
    }

    @Test
    fun batchInternalDuplicateYieldsOneNewThenExisting() = runTest {
        val h = Harness(FakeLibraryRepository(), FakeDraftStore())
        // Two separate inputs, same normalized URL -> two items, one committed bookmark.
        val draft = h.draft(listOf("https://example.com/dup", "https://example.com/dup"))

        val progress = h.confirm.confirm(draft.draftId, BatchId("batch-d")).toList()

        assertEquals(2, progress.size)
        assertEquals(IntakeItemOutcome.NEW, progress[0].outcome)
        assertEquals(IntakeItemOutcome.EXISTING, progress[1].outcome)
        assertEquals(1, h.repo.committedBookmarkCount())
    }
}