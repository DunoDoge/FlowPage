package com.dunodoge.flowpage.core.library

import com.dunodoge.flowpage.core.contracts.AppResult
import com.dunodoge.flowpage.core.contracts.BatchAction
import com.dunodoge.flowpage.core.contracts.BatchBookmarkCommand
import com.dunodoge.flowpage.core.contracts.BatchItemStatus
import com.dunodoge.flowpage.core.contracts.BatchOperationReport
import com.dunodoge.flowpage.core.model.AppErrorCode
import com.dunodoge.flowpage.core.model.BatchId
import com.dunodoge.flowpage.core.model.BookmarkId
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

private fun <T> AppResult<T>.success(): T = (this as AppResult.Success<T>).value

private fun command(
    ids: Set<BookmarkId>,
    action: BatchAction,
    batch: String = "batch-1",
) = BatchBookmarkCommand(
    batchId = BatchId(batch),
    selectedIds = ids,
    action = action,
)

private fun BatchOperationReport.statusOf(id: String): BatchItemStatus =
    items.first { it.bookmarkId?.value == id }.status

/**
 * Unit tests for the batch partial-success semantics (task 6.1 / L14 / L15) driven through the
 * [BatchItemExecutor] seam with an in-memory fake that models each item running in its OWN independent
 * top-level transaction: a failing item rolls back alone while the rest commit and never cascade. The
 * real per-item Room adapter is covered by the instrumented suite; here we pin the orchestration's
 * conservation / independent-transaction decisions.
 */
class BatchWriteCoordinatorTest {

    // ---- Conservation across mixed results -------------------------------------------------------

    @Test
    fun mixedApplySkipFailConservesAndAppliesTheRest() = runTest {
        val executor = FakeBatchExecutor().apply {
            rows["a"] = FakeRow("a")
            rows["b"] = FakeRow("b")
            failAfterMutate += "b"
        }
        val report = BatchWriteCoordinator(executor)
            .execute(command(linkedSetOf(BookmarkId("a"), BookmarkId("b"), BookmarkId("missing")), BatchAction.STAR))
            .success()

        assertEquals(3, report.items.size)
        assertTrue(report.conserves(3))
        assertEquals(BatchItemStatus.APPLIED, report.statusOf("a"))
        assertEquals(BatchItemStatus.FAILED, report.statusOf("b"))
        assertEquals(BatchItemStatus.SKIPPED, report.statusOf("missing"))
        // The applied item is committed; the failed item's own transaction rolled it back.
        assertTrue(executor.rows.getValue("a").starred)
        assertFalse(executor.rows.getValue("b").starred)
        // One independent top-level transaction per selected item.
        assertEquals(3, executor.itemTransactionCount)
    }

    @Test
    fun vanishedItemsAreAllSkipped() = runTest {
        val executor = FakeBatchExecutor()
        val report = BatchWriteCoordinator(executor)
            .execute(command(linkedSetOf(BookmarkId("x"), BookmarkId("y")), BatchAction.ARCHIVE))
            .success()

        assertEquals(2, report.items.size)
        assertTrue(report.conserves(2))
        assertEquals(0, report.applied)
        assertEquals(2, report.skipped)
        assertEquals(2, executor.itemTransactionCount)
    }

    // ---- Per-item isolation: a failure never rolls back the others -------------------------------

    @Test
    fun singleItemFailureRollsBackOnlyThatItem() = runTest {
        val executor = FakeBatchExecutor().apply {
            rows["a"] = FakeRow("a")
            rows["b"] = FakeRow("b")
            rows["c"] = FakeRow("c")
            failAfterMutate += "b"
        }
        val report = BatchWriteCoordinator(executor)
            .execute(command(linkedSetOf(BookmarkId("a"), BookmarkId("b"), BookmarkId("c")), BatchAction.MARK_READ))
            .success()

        assertEquals(BatchItemStatus.APPLIED, report.statusOf("a"))
        assertEquals(BatchItemStatus.FAILED, report.statusOf("b"))
        assertEquals(BatchItemStatus.APPLIED, report.statusOf("c"))
        assertEquals("READ", executor.rows.getValue("a").readState)
        assertEquals("UNREAD", executor.rows.getValue("b").readState)
        assertEquals("READ", executor.rows.getValue("c").readState)
        assertEquals(2, report.applied)
        assertEquals(1, report.failed)
        assertEquals(3, executor.itemTransactionCount)
    }

    /**
     * The exact regression the device caught: an unrecoverable failure on one item must NOT suppress
     * the commit of the others (previously the whole batch rolled back and a later item was silently
     * lost). With independent top-level transactions, [b]'s failure leaves [a]/[c] committed.
     */
    @Test
    fun unrecoverableItemFailureDoesNotRollBackOthers() = runTest {
        val executor = FakeBatchExecutor().apply {
            rows["a"] = FakeRow("a")
            rows["b"] = FakeRow("b")
            rows["c"] = FakeRow("c")
            fatalThrow += "b"
        }
        val report = BatchWriteCoordinator(executor)
            .execute(command(linkedSetOf(BookmarkId("a"), BookmarkId("b"), BookmarkId("c")), BatchAction.STAR))
            .success()

        assertEquals(3, report.items.size)
        assertTrue(report.conserves(3))
        assertEquals(BatchItemStatus.APPLIED, report.statusOf("a"))
        assertEquals(BatchItemStatus.FAILED, report.statusOf("b"))
        assertEquals(BatchItemStatus.APPLIED, report.statusOf("c"))
        assertTrue(executor.rows.getValue("a").starred)
        assertFalse(executor.rows.getValue("b").starred)
        assertTrue(executor.rows.getValue("c").starred)
        assertEquals(3, executor.itemTransactionCount)
    }

    // ---- Database-wide failure: no item reports success, count still conserves -------------------

    @Test
    fun databaseWideFailureReportsNoSuccessAndConserves() = runTest {
        val executor = FakeBatchExecutor().apply {
            rows["a"] = FakeRow("a")
            rows["b"] = FakeRow("b")
            // Every item's own transaction fails/rolls back (e.g. the database became unusable).
            failAfterMutate += "a"
            failAfterMutate += "b"
        }
        val report = BatchWriteCoordinator(executor)
            .execute(command(linkedSetOf(BookmarkId("a"), BookmarkId("b")), BatchAction.STAR))
            .success()

        assertEquals(2, report.items.size)
        assertTrue(report.conserves(2))
        assertEquals(0, report.applied)
        assertEquals(2, report.failed)
        assertFalse(executor.rows.getValue("a").starred)
        assertFalse(executor.rows.getValue("b").starred)
        assertEquals(2, executor.itemTransactionCount)
    }

    // ---- Selection convergence & empty input -----------------------------------------------------

    @Test
    fun vanishedItemsLeaveTheSelection() = runTest {
        val executor = FakeBatchExecutor().apply { rows["a"] = FakeRow("a") }
        val survived = BookmarkId("a")
        val gone = BookmarkId("gone")
        val other = BookmarkId("other")
        val report = BatchWriteCoordinator(executor)
            .execute(command(linkedSetOf(survived, gone), BatchAction.STAR))
            .success()

        assertEquals(setOf(survived), report.appliedIds)
        assertEquals(setOf(gone), report.vanishedIds)
        assertEquals(setOf(survived), report.convergeSelection(setOf(survived, gone)))
        // Unrelated selected ids are preserved by convergence.
        assertEquals(setOf(survived, other), report.convergeSelection(setOf(survived, gone, other)))
    }

    @Test
    fun emptySelectionRunsNoTransactions() = runTest {
        val executor = FakeBatchExecutor()
        val report = BatchWriteCoordinator(executor).execute(command(emptySet(), BatchAction.STAR)).success()

        assertTrue(report.items.isEmpty())
        assertTrue(report.conserves(0))
        assertEquals(0, executor.itemTransactionCount)
    }

    // ---- Trashed rows: DELETE applies, everything else skips -------------------------------------

    @Test
    fun trashedRowIsSkippedForNonDeleteAndAppliedForDelete() = runTest {
        val executor = FakeBatchExecutor().apply { rows["t"] = FakeRow("t", deleted = true) }
        val coordinator = BatchWriteCoordinator(executor)

        val star = coordinator.execute(command(linkedSetOf(BookmarkId("t")), BatchAction.STAR, "b-star")).success()
        assertEquals(BatchItemStatus.SKIPPED, star.statusOf("t"))

        val delete = coordinator.execute(command(linkedSetOf(BookmarkId("t")), BatchAction.DELETE, "b-del")).success()
        assertEquals(BatchItemStatus.APPLIED, delete.statusOf("t"))
        assertTrue(executor.rows.getValue("t").deleted)
    }

    // ---- Outbox modelling (would expose a business-state-writes-outbox regression) ----------------

    @Test
    fun businessStateActionsDoNotEnqueueOutbox() = runTest {
        val executor = FakeBatchExecutor().apply {
            rows["a"] = FakeRow("a")
            rows["b"] = FakeRow("b")
        }
        val coordinator = BatchWriteCoordinator(executor)
        coordinator.execute(command(linkedSetOf(BookmarkId("a"), BookmarkId("b")), BatchAction.STAR, "b-star"))
            .success()
        coordinator.execute(command(linkedSetOf(BookmarkId("a")), BatchAction.ARCHIVE, "b-arch")).success()

        assertTrue(executor.outbox.isEmpty())
    }

    @Test
    fun syncedActionEnqueuesOutboxForAppliedItemsOnly() = runTest {
        val executor = FakeBatchExecutor().apply {
            rows["a"] = FakeRow("a")
            rows["b"] = FakeRow("b")
            failAfterMutate += "b"
        }
        val report = BatchWriteCoordinator(executor)
            .execute(command(linkedSetOf(BookmarkId("a"), BookmarkId("b")), BatchAction.DELETE))
            .success()

        assertEquals(BatchItemStatus.APPLIED, report.statusOf("a"))
        assertEquals(BatchItemStatus.FAILED, report.statusOf("b"))
        // Only the applied synced item enqueued an intent; the failed one enqueued nothing.
        assertEquals(listOf("a:DELETE"), executor.outbox)
    }

    // ---- Fake per-item executor ------------------------------------------------------------------

    private data class FakeRow(
        val id: String,
        var readState: String = "UNREAD",
        var starred: Boolean = false,
        var archived: Boolean = false,
        var deleted: Boolean = false,
        var folderId: String? = null,
    )

    /**
     * Models the production [RoomBatchItemExecutor]: `apply` is ONE independent top-level transaction
     * per item. A simulated item failure restores that item's row (its transaction rolled back) and
     * reports FAILED; an item marked [fatalThrow] throws so the coordinator catches it and reports FAILED.
     * Either way the other items are untouched.
     */
    private class FakeBatchExecutor : BatchItemExecutor {
        val rows = LinkedHashMap<String, FakeRow>()
        val failAfterMutate = mutableSetOf<String>()
        val fatalThrow = mutableSetOf<String>()
        var itemTransactionCount = 0
        /** Models the sync outbox: only synced actions (MOVE/DELETE) enqueue an intent, one per applied item. */
        val outbox = mutableListOf<String>()

        override suspend fun apply(id: BookmarkId, command: BatchBookmarkCommand): ItemOutcome {
            itemTransactionCount++
            if (fatalThrow.remove(id.value)) throw IllegalStateException("simulated db failure")
            val row = rows[id.value] ?: return ItemOutcome(BatchItemStatus.SKIPPED)
            if (row.deleted && command.action != BatchAction.DELETE) {
                return ItemOutcome(BatchItemStatus.SKIPPED)
            }
            val snapshot = row.copy()
            mutate(row, command.action)
            if (failAfterMutate.remove(id.value)) {
                // Roll back this item only (its own transaction).
                row.readState = snapshot.readState
                row.starred = snapshot.starred
                row.archived = snapshot.archived
                row.deleted = snapshot.deleted
                row.folderId = snapshot.folderId
                return ItemOutcome(BatchItemStatus.FAILED, AppErrorCode.LOCAL_WRITE_FAILED)
            }
            if (command.action == BatchAction.MOVE || command.action == BatchAction.DELETE) {
                outbox += "${id.value}:${command.action.name}"
            }
            return ItemOutcome(BatchItemStatus.APPLIED)
        }

        private fun mutate(row: FakeRow, action: BatchAction) {
            when (action) {
                BatchAction.MOVE -> row.folderId = null
                BatchAction.DELETE -> row.deleted = true
                BatchAction.MARK_READ -> row.readState = "READ"
                BatchAction.MARK_UNREAD -> row.readState = "UNREAD"
                BatchAction.STAR -> row.starred = true
                BatchAction.UNSTAR -> row.starred = false
                BatchAction.ARCHIVE -> row.archived = true
                BatchAction.UNARCHIVE -> row.archived = false
            }
        }
    }
}