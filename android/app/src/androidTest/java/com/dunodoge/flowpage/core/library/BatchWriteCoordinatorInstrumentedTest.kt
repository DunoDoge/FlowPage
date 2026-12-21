package com.dunodoge.flowpage.core.library

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.dunodoge.flowpage.core.contracts.AppResult
import com.dunodoge.flowpage.core.contracts.BatchAction
import com.dunodoge.flowpage.core.contracts.BatchBookmarkCommand
import com.dunodoge.flowpage.core.contracts.BatchItemStatus
import com.dunodoge.flowpage.core.contracts.BatchOperationReport
import com.dunodoge.flowpage.core.contracts.BookmarkDraft
import com.dunodoge.flowpage.core.contracts.CreateFolderCommand
import com.dunodoge.flowpage.core.contracts.SaveBookmarkOutcome
import com.dunodoge.flowpage.core.database.FlowPageDatabase
import com.dunodoge.flowpage.core.database.OutboxEntity
import com.dunodoge.flowpage.core.model.BatchId
import com.dunodoge.flowpage.core.model.BookmarkId
import com.dunodoge.flowpage.core.model.ConnectionId
import com.dunodoge.flowpage.core.model.OperationId
import com.dunodoge.flowpage.core.model.WriterId
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.atomic.AtomicInteger

private fun <T> AppResult<T>.success(): T = (this as AppResult.Success<T>).value

/**
 * Real Room/SQLite integration for [BatchWriteCoordinator] via [RoomLibraryRepository.executeBatch]
 * (task 6.1 / L14 / L15). Verifies the actual per-item transaction isolation, gone-item skipping,
 * version bump + outbox enqueue for synced actions, and that a rollback of one item leaves the others
 * committed.
 *
 * Note: [seed] goes through the real save path, which enqueues an UPSERT outbox intent per authorized
 * connection. Assertions therefore compare against a pre-batch BASELINE (or inspect the exact post-batch
 * intent) instead of an absolute zero — this never weakens the "business state is local-only" contract,
 * it only discounts the intents the setup legitimately produced.
 */
@RunWith(AndroidJUnit4::class)
class BatchWriteCoordinatorInstrumentedTest {

    private lateinit var database: FlowPageDatabase
    private lateinit var repository: RoomLibraryRepository
    private var now = 1_000L
    private val seq = AtomicInteger(0)

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        database = Room.inMemoryDatabaseBuilder(context, FlowPageDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        val coordinator = LibraryWriteCoordinator(
            database = database,
            writerId = WriterId("w"),
            clock = { now },
            idGenerator = { "id-${seq.incrementAndGet()}" },
            authorizedConnections = { listOf(ConnectionId("c1")) },
        )
        repository = RoomLibraryRepository(database, coordinator)
    }

    @After
    fun tearDown() {
        database.close()
    }

    private fun nextOp(): OperationId = OperationId("op-${seq.incrementAndGet()}")

    private suspend fun seed(url: String): BookmarkId {
        val created = repository.saveBookmark(BookmarkDraft(url, "T-$url"), nextOp()).success()
        return (created as SaveBookmarkOutcome.Created).bookmark.id
    }

    private suspend fun outboxCount(): Int = database.outboxDao().all().size

    private fun statusOf(report: BatchOperationReport, id: BookmarkId): BatchItemStatus =
        report.items.first { it.bookmarkId == id }.status

    private suspend fun batchOutbox(batch: BatchId, id: BookmarkId, action: BatchAction) =
        database.outboxDao().findByOperation("batch:${batch.value}:${id.value}:${action.name}", "c1")

    @Test
    fun mixedApplyAndVanishedConserveInput() = runBlocking {
        val a = seed("https://example.com/a")
        val b = seed("https://example.com/b")
        val missing = BookmarkId("missing")
        // Seeding created outbox intents; take a baseline so we only measure what the batch adds.
        val baseline = outboxCount()
        val report = repository.executeBatch(
            BatchBookmarkCommand(BatchId("b-mixed"), linkedSetOf(a, b, missing), BatchAction.STAR),
        ).success()

        assertEquals(3, report.items.size)
        assertTrue(report.conserves(3))
        assertEquals(BatchItemStatus.APPLIED, statusOf(report, a))
        assertEquals(BatchItemStatus.APPLIED, statusOf(report, b))
        assertEquals(BatchItemStatus.SKIPPED, statusOf(report, missing))
        // Business state is local-only: rows updated but the batch adds no outbox intent.
        assertEquals(baseline, outboxCount())
    }

    @Test
    fun deleteBatchSoftDeletesEachAndEnqueuesOutbox() = runBlocking {
        val batch = BatchId("b-del")
        val a = seed("https://example.com/a")
        val b = seed("https://example.com/b")
        val report = repository.executeBatch(
            BatchBookmarkCommand(batch, linkedSetOf(a, b), BatchAction.DELETE),
        ).success()

        assertEquals(BatchItemStatus.APPLIED, statusOf(report, a))
        assertEquals(BatchItemStatus.APPLIED, statusOf(report, b))
        assertNotNull(database.bookmarkDao().findById(a.value)?.deletedAt)
        assertNotNull(database.bookmarkDao().findById(b.value)?.deletedAt)
        // DELETE is a synced action: a fresh upsert intent targets the post-delete version for each item.
        val aIntent = batchOutbox(batch, a, BatchAction.DELETE)
        assertNotNull(aIntent)
        assertEquals(database.bookmarkDao().findById(a.value)!!.rev, aIntent!!.targetRev)
        assertNotNull(batchOutbox(batch, b, BatchAction.DELETE))
    }

    @Test
    fun moveBatchSkipsVanishedAndMovesTheRest() = runBlocking {
        val batch = BatchId("b-move")
        val folder = repository.createFolder(CreateFolderCommand("Inbox", null), nextOp()).success()
        val a = seed("https://example.com/a")
        val gone = BookmarkId("gone")
        val report = repository.executeBatch(
            BatchBookmarkCommand(batch, linkedSetOf(a, gone), BatchAction.MOVE, folder.id),
        ).success()

        assertEquals(BatchItemStatus.APPLIED, statusOf(report, a))
        assertEquals(BatchItemStatus.SKIPPED, statusOf(report, gone))
        assertEquals(folder.id.value, database.bookmarkDao().findById(a.value)?.folderId)
        // The moved item got a fresh upsert intent at its new version; the vanished one enqueued nothing.
        val aIntent = batchOutbox(batch, a, BatchAction.MOVE)
        assertNotNull(aIntent)
        assertEquals(database.bookmarkDao().findById(a.value)!!.rev, aIntent!!.targetRev)
        assertNull(batchOutbox(batch, gone, BatchAction.MOVE))
    }

    /**
     * Proves per-item isolation rolls back ONLY the failing item. Item [a]'s outbox insert is forced to
     * violate the (operationId, connectionId) primary key by a pre-existing IN_ROUND row, so its row
     * update + receipt insert are rolled back within that item's savepoint; item [b] still commits.
     */
    @Test
    fun singleItemSavepointFailureRollsBackOnlyThatItem() = runBlocking {
        val folder = repository.createFolder(CreateFolderCommand("Inbox", null), nextOp()).success()
        val a = seed("https://example.com/a")
        val b = seed("https://example.com/b")
        val batch = BatchId("b-rollback")
        // Occupy the exact outbox key a's MOVE would insert; IN_ROUND is never pre-deleted by the merge path.
        database.outboxDao().insert(
            OutboxEntity(
                operationId = "batch:${batch.value}:${a.value}:MOVE",
                connectionId = "c1",
                entityType = "BOOKMARK",
                entityId = a.value,
                kind = "UPSERT",
                targetModifiedAt = 0,
                targetRev = 0,
                targetWriterId = "w",
                baseModifiedAt = null,
                baseRev = null,
                baseWriterId = null,
                enqueuedAt = 0,
                status = "IN_ROUND",
                lastError = null,
                completedAt = null,
            ),
        )

        val report = repository.executeBatch(
            BatchBookmarkCommand(batch, linkedSetOf(a, b), BatchAction.MOVE, folder.id),
        ).success()

        assertEquals(2, report.items.size)
        assertTrue(report.conserves(2))
        assertEquals(BatchItemStatus.FAILED, statusOf(report, a))
        assertEquals(BatchItemStatus.APPLIED, statusOf(report, b))
        // a's row update was rolled back with its savepoint; b's move is committed.
        assertNull(database.bookmarkDao().findById(a.value)?.folderId)
        assertEquals(folder.id.value, database.bookmarkDao().findById(b.value)?.folderId)
    }

    @Test
    fun businessStateBatchUpdatesLocalColumnsOnly() = runBlocking {
        val a = seed("https://example.com/a")
        val b = seed("https://example.com/b")
        val baseline = outboxCount()
        repository.executeBatch(
            BatchBookmarkCommand(BatchId("b-read"), linkedSetOf(a, b), BatchAction.MARK_READ),
        ).success()
        repository.executeBatch(
            BatchBookmarkCommand(BatchId("b-archive"), linkedSetOf(a), BatchAction.ARCHIVE),
        ).success()

        val ra = database.bookmarkDao().findById(a.value)!!
        assertEquals("READ", ra.readState.name)
        assertTrue(ra.archived)
        assertEquals("READ", database.bookmarkDao().findById(b.value)!!.readState.name)
        // No outbox for local-only business state: the batch adds nothing beyond the seed baseline.
        assertEquals(baseline, outboxCount())
    }
}