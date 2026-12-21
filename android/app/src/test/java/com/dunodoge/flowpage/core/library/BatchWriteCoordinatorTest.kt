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
 * [BatchTransactionRunner] seam with an in-memory fake that models per-item SAVEPOINT isolation,
 * whole-transaction rollback and DB-level abort. The real Room SAVEPOINT adapter is covered separately
 * by the instrumented suite; here we pin the orchestration's conservation / rollback decisions.
 */
class BatchWriteCoordinatorTest {

    // ---- Conservation across mixed results -------------------------------------------------------

    @Test
    fun mixedApplySkipFailConservesAndAppliesTheRest() = runTest {
        val runner = FakeBatchRunner().apply {
            rows["a"] = FakeRow("a")
            rows["b"] = FakeRow("b")
            failAfterMutate += "b"
        }
        val report = BatchWriteCoordinator(runner)
            .execute(command(linkedSetOf(BookmarkId("a"), BookmarkId("b"), BookmarkId("missing")), BatchAction.STAR))
            .success()

        assertEquals(3, report.items.size)
        assertTrue(report.conserves(3))
        assertEquals(BatchItemStatus.APPLIED, report.statusOf("a"))
        assertEquals(BatchItemStatus.FAILED, report.statusOf("b"))
        assertEquals(BatchItemStatus.SKIPPED, report.statusOf("missing"))
        // The applied item is mutated; the failed item is rolled back to its pre-item state.
        assertTrue(runner.rows.getValue("a").starred)
        assertFalse(runner.rows.getValue("b").starred)
        assertEquals(1, runner.transactionCount)
    }

    @Test
    fun vanishedItemsAreAllSkipped() = runTest {
        val runner = FakeBatchRunner()
        val report = BatchWriteCoordinator(runner)
            .execute(command(linkedSetOf(BookmarkId("x"), BookmarkId("y")), BatchAction.ARCHIVE))
            .success()

        assertEquals(2, report.items.size)
        assertTrue(report.conserves(2))
        assertEquals(0, report.applied)
        assertEquals(2, report.skipped)
        assertEquals(1, runner.transactionCount)
    }

    // ---- Per-item rollback isolation -------------------------------------------------------------

    @Test
    fun singleItemFailureRollsBackOnlyThatItem() = runTest {
        val runner = FakeBatchRunner().apply {
            rows["a"] = FakeRow("a")
            rows["b"] = FakeRow("b")
            rows["c"] = FakeRow("c")
            failAfterMutate += "b"
        }
        val report = BatchWriteCoordinator(runner)
            .execute(command(linkedSetOf(BookmarkId("a"), BookmarkId("b"), BookmarkId("c")), BatchAction.MARK_READ))
            .success()

        assertEquals(BatchItemStatus.APPLIED, report.statusOf("a"))
        assertEquals(BatchItemStatus.FAILED, report.statusOf("b"))
        assertEquals(BatchItemStatus.APPLIED, report.statusOf("c"))
        assertEquals("READ", runner.rows.getValue("a").readState)
        assertEquals("UNREAD", runner.rows.getValue("b").readState)
        assertEquals("READ", runner.rows.getValue("c").readState)
        assertEquals(2, report.applied)
        assertEquals(1, report.failed)
    }

    // ---- Database-level failure: no success + still conserves -------------------------------------

    @Test
    fun databaseLevelCommitFailureReportsNoSuccessAndConserves() = runTest {
        val runner = FakeBatchRunner().apply {
            rows["a"] = FakeRow("a")
            rows["b"] = FakeRow("b")
            commitFails = true
        }
        val report = BatchWriteCoordinator(runner)
            .execute(command(linkedSetOf(BookmarkId("a"), BookmarkId("b")), BatchAction.STAR))
            .success()

        assertEquals(2, report.items.size)
        assertTrue(report.conserves(2))
        assertEquals(0, report.applied)
        assertEquals(2, report.failed)
        // Whole transaction rolled back: neither row was persisted.
        assertFalse(runner.rows.getValue("a").starred)
        assertFalse(runner.rows.getValue("b").starred)
        // Still exactly one transaction attempt → one refresh, never a partial success.
        assertEquals(1, runner.transactionCount)
    }

    @Test
    fun fatalDatabaseErrorMidLoopFailsAppliedAndUnprocessedTail() = runTest {
        val runner = FakeBatchRunner().apply {
            rows["a"] = FakeRow("a")
            rows["b"] = FakeRow("b")
            rows["c"] = FakeRow("c")
            fatalOnId = "b"
        }
        val report = BatchWriteCoordinator(runner)
            .execute(command(linkedSetOf(BookmarkId("a"), BookmarkId("b"), BookmarkId("c")), BatchAction.STAR))
            .success()

        assertEquals(3, report.items.size)
        assertTrue(report.conserves(3))
        // 'a' was applied-then-aborted → demoted; 'b' aborted; 'c' never reached → still reported FAILED.
        assertEquals(0, report.applied)
        assertEquals(3, report.failed)
        assertEquals(1, runner.transactionCount)
        assertFalse(runner.rows.getValue("a").starred)
    }

    // ---- Selection convergence & empty input -----------------------------------------------------

    @Test
    fun vanishedItemsLeaveTheSelection() = runTest {
        val runner = FakeBatchRunner().apply { rows["a"] = FakeRow("a") }
        val survived = BookmarkId("a")
        val gone = BookmarkId("gone")
        val other = BookmarkId("other")
        val report = BatchWriteCoordinator(runner)
            .execute(command(linkedSetOf(survived, gone), BatchAction.STAR))
            .success()

        assertEquals(setOf(survived), report.appliedIds)
        assertEquals(setOf(gone), report.vanishedIds)
        assertEquals(setOf(survived), report.convergeSelection(setOf(survived, gone)))
        // Unrelated selected ids are preserved by convergence.
        assertEquals(setOf(survived, other), report.convergeSelection(setOf(survived, gone, other)))
    }

    @Test
    fun emptySelectionSkipsTheTransactionEntirely() = runTest {
        val runner = FakeBatchRunner()
        val report = BatchWriteCoordinator(runner).execute(command(emptySet(), BatchAction.STAR)).success()

        assertTrue(report.items.isEmpty())
        assertTrue(report.conserves(0))
        assertEquals(0, runner.transactionCount)
    }

    // ---- Trashed rows: DELETE applies, everything else skips -------------------------------------

    @Test
    fun trashedRowIsSkippedForNonDeleteAndAppliedForDelete() = runTest {
        val runner = FakeBatchRunner().apply { rows["t"] = FakeRow("t", deleted = true) }
        val coordinator = BatchWriteCoordinator(runner)

        val star = coordinator.execute(command(linkedSetOf(BookmarkId("t")), BatchAction.STAR, "b-star")).success()
        assertEquals(BatchItemStatus.SKIPPED, star.statusOf("t"))

        val delete = coordinator.execute(command(linkedSetOf(BookmarkId("t")), BatchAction.DELETE, "b-del")).success()
        assertEquals(BatchItemStatus.APPLIED, delete.statusOf("t"))
        assertTrue(runner.rows.getValue("t").deleted)
    }

    // ---- Outbox modelling (would expose a business-state-writes-outbox regression) ----------------

    @Test
    fun businessStateActionsDoNotEnqueueOutbox() = runTest {
        val runner = FakeBatchRunner().apply {
            rows["a"] = FakeRow("a")
            rows["b"] = FakeRow("b")
        }
        val coordinator = BatchWriteCoordinator(runner)
        coordinator.execute(command(linkedSetOf(BookmarkId("a"), BookmarkId("b")), BatchAction.STAR, "b-star"))
            .success()
        coordinator.execute(command(linkedSetOf(BookmarkId("a")), BatchAction.ARCHIVE, "b-arch")).success()

        assertTrue(runner.outbox.isEmpty())
    }

    @Test
    fun syncedActionEnqueuesOutboxForAppliedItemsOnly() = runTest {
        val runner = FakeBatchRunner().apply {
            rows["a"] = FakeRow("a")
            rows["b"] = FakeRow("b")
            failAfterMutate += "b"
        }
        val report = BatchWriteCoordinator(runner)
            .execute(command(linkedSetOf(BookmarkId("a"), BookmarkId("b")), BatchAction.DELETE))
            .success()

        assertEquals(BatchItemStatus.APPLIED, report.statusOf("a"))
        assertEquals(BatchItemStatus.FAILED, report.statusOf("b"))
        // Only the applied synced item enqueued an intent; the failed one enqueued nothing.
        assertEquals(listOf("a:DELETE"), runner.outbox)
    }

    // ---- Fake transaction seam -------------------------------------------------------------------

    private data class FakeRow(
        val id: String,
        var readState: String = "UNREAD",
        var starred: Boolean = false,
        var archived: Boolean = false,
        var deleted: Boolean = false,
        var folderId: String? = null,
    )

    private class FakeBatchRunner : BatchTransactionRunner {
        val rows = LinkedHashMap<String, FakeRow>()
        val failAfterMutate = mutableSetOf<String>()
        var commitFails = false
        var fatalOnId: String? = null
        var transactionCount = 0

        /** Models the sync outbox: only synced actions (MOVE/DELETE) enqueue an intent, one per item. */
        val outbox = mutableListOf<String>()

        override suspend fun <R> inTransaction(block: suspend BatchTransaction.() -> R): R {
            transactionCount++
            val snapshot = rows.mapValues { it.value.copy() }.toMutableMap()
            val outboxSnapshot = outbox.toList()
            return try {
                val result = FakeTx(this).block()
                if (commitFails) throw IllegalStateException("simulated commit failure")
                result
            } catch (failure: Exception) {
                // Whole-transaction rollback: restore every row and the outbox to the pre-transaction state.
                rows.clear()
                rows.putAll(snapshot)
                outbox.clear()
                outbox.addAll(outboxSnapshot)
                throw failure
            }
        }
    }

    private class FakeTx(private val runner: FakeBatchRunner) : BatchTransaction {
        override suspend fun applyInSavepoint(id: BookmarkId, command: BatchBookmarkCommand): ItemOutcome {
            if (runner.fatalOnId == id.value) throw IllegalStateException("simulated fatal db error")
            val row = runner.rows[id.value] ?: return ItemOutcome(BatchItemStatus.SKIPPED)
            if (row.deleted && command.action != BatchAction.DELETE) {
                return ItemOutcome(BatchItemStatus.SKIPPED)
            }
            val savepoint = row.copy()
            mutate(row, command.action)
            if (runner.failAfterMutate.remove(id.value)) {
                // ROLLBACK TO this item's savepoint only (row unchanged; no outbox recorded).
                row.readState = savepoint.readState
                row.starred = savepoint.starred
                row.archived = savepoint.archived
                row.deleted = savepoint.deleted
                row.folderId = savepoint.folderId
                return ItemOutcome(BatchItemStatus.FAILED, AppErrorCode.LOCAL_WRITE_FAILED)
            }
            // Only synced actions enqueue an outbox intent; local-only business state never does.
            if (command.action == BatchAction.MOVE || command.action == BatchAction.DELETE) {
                runner.outbox += "${id.value}:${command.action.name}"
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