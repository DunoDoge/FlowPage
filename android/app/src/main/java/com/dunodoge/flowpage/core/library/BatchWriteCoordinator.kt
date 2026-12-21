package com.dunodoge.flowpage.core.library

import androidx.room.withTransaction
import com.dunodoge.flowpage.core.contracts.AppResult
import com.dunodoge.flowpage.core.contracts.BatchAction
import com.dunodoge.flowpage.core.contracts.BatchBookmarkCommand
import com.dunodoge.flowpage.core.contracts.BatchItemResult
import com.dunodoge.flowpage.core.contracts.BatchItemStatus
import com.dunodoge.flowpage.core.contracts.BatchOperationReport
import com.dunodoge.flowpage.core.database.BookmarkEntity
import com.dunodoge.flowpage.core.database.FlowPageDatabase
import com.dunodoge.flowpage.core.database.ReadState as DbReadState
import com.dunodoge.flowpage.core.model.AppErrorCode
import com.dunodoge.flowpage.core.model.BookmarkId
import com.dunodoge.flowpage.core.model.OperationId
import kotlinx.coroutines.CancellationException

/**
 * Batch management write coordinator (design D10 / task 6.1 / L14 / L15).
 *
 * One [execute] call applies a batch of MOVE / MARK_READ / MARK_UNREAD / STAR / UNSTAR / ARCHIVE /
 * UNARCHIVE / DELETE actions with these binding postconditions:
 *
 * - **Latest-fact classification**: each selected id is re-read from the committed rows inside the
 *   transaction. A vanished id, or a trashed id for any non-DELETE action, is reported SKIPPED and is
 *   left completely untouched — a stale selection object can never be written.
 * - **Per-item SAVEPOINT**: every item is applied inside its own SAVEPOINT within ONE outer Room
 *   transaction. A single item's validation/constraint failure rolls back only that item and records
 *   FAILED; the rest continue. Every item's row, relations, version bump and outbox intent live inside
 *   that item's SAVEPOINT, so a failure can never leave a half-applied item behind.
 * - **Unified outer commit**: the whole batch is committed (or rolled back) exactly once, so Room's
 *   invalidation tracker emits a single coalesced refresh — never one refresh per item.
 * - **True conservation**: the returned [BatchOperationReport] always carries exactly one result per
 *   input id (`APPLIED` + `FAILED` + `SKIPPED` = input). If a database-level failure forces the outer
 *   transaction to roll back, every tentatively-applied (uncommitted) item is reported FAILED and none
 *   is reported success; the unprocessed tail is filled with FAILED so the count still conserves.
 *
 * The orchestration (this class) is decoupled from Room behind [BatchTransactionRunner] / [BatchTransaction]
 * so the partial-success/conservation semantics are unit-tested on the JVM without a device; the single
 * production adapter [RoomBatchTransactionRunner] owns the real transaction + SAVEPOINT + outbox wiring.
 */
internal class BatchWriteCoordinator(
    private val runner: BatchTransactionRunner,
) {

    suspend fun execute(command: BatchBookmarkCommand): AppResult<BatchOperationReport> {
        val ordered = command.selectedIds.toList()
        if (ordered.isEmpty()) {
            return AppResult.Success(BatchOperationReport(command.batchId, emptyList()))
        }
        // Insertion-ordered so the report preserves the caller's selection order deterministically.
        val results = LinkedHashMap<String, BatchItemResult>()
        try {
            runner.inTransaction {
                for (id in ordered) {
                    val outcome = applyInSavepoint(id, command)
                    results[id.value] = BatchItemResult(id.value, id, outcome.status, outcome.error)
                }
            }
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (fatal: Exception) {
            // The outer transaction rolled back → nothing was committed. Demote every tentatively-applied
            // item to FAILED, keep SKIPPED/FAILED as-is, and fill any unprocessed tail with FAILED so the
            // report still conserves the input count. No item is ever reported as success here.
            return AppResult.Success(
                BatchOperationReport(
                    batchId = command.batchId,
                    items = ordered.map { id -> demotedResult(results[id.value], id) },
                ),
            )
        }
        return AppResult.Success(
            BatchOperationReport(
                batchId = command.batchId,
                items = ordered.map { id -> results.getValue(id.value) },
            ),
        )
    }

    private fun demotedResult(prior: BatchItemResult?, id: BookmarkId): BatchItemResult = when {
        prior == null -> BatchItemResult(id.value, id, BatchItemStatus.FAILED, AppErrorCode.LOCAL_WRITE_FAILED)
        prior.status == BatchItemStatus.APPLIED ->
            prior.copy(status = BatchItemStatus.FAILED, error = AppErrorCode.LOCAL_WRITE_FAILED)
        else -> prior
    }
}

/** Outcome of applying one item inside its SAVEPOINT. [error] is only set for [BatchItemStatus.FAILED]. */
internal data class ItemOutcome(
    val status: BatchItemStatus,
    val error: AppErrorCode? = null,
)

/**
 * The transactional surface the orchestrator drives. One instance is only valid inside
 * [BatchTransactionRunner.inTransaction].
 */
internal interface BatchTransaction {
    /** Classifies+applies one item under a SAVEPOINT; never throws for an expected item failure. */
    suspend fun applyInSavepoint(id: BookmarkId, command: BatchBookmarkCommand): ItemOutcome
}

/** Runs [BatchWriteCoordinator]'s loop inside ONE outer transaction. Abstracted so it can be faked on the JVM. */
internal interface BatchTransactionRunner {
    suspend fun <R> inTransaction(block: suspend BatchTransaction.() -> R): R
}

/** An expected single-item failure carrying the stable code reported for that item (not a DB-level abort). */
private class BatchItemFailure(val code: AppErrorCode) : RuntimeException()

/**
 * Production adapter: one Room transaction for the whole batch, one SQL SAVEPOINT per item. The DAOs,
 * version bumps and outbox intents for MOVE/DELETE are delegated to [LibraryWriteCoordinator]'s
 * idempotent methods so the batch shares the exact single-write path (no parallel write semantics);
 * business-state toggles write the local-only columns directly (never a synced version bump).
 */
internal class RoomBatchTransactionRunner(
    private val database: FlowPageDatabase,
    private val coordinator: LibraryWriteCoordinator,
) : BatchTransactionRunner {

    override suspend fun <R> inTransaction(block: suspend BatchTransaction.() -> R): R =
        database.withTransaction {
            RoomBatchTransaction(database, coordinator).block()
        }
}

private class RoomBatchTransaction(
    private val database: FlowPageDatabase,
    private val coordinator: LibraryWriteCoordinator,
) : BatchTransaction {

    override suspend fun applyInSavepoint(id: BookmarkId, command: BatchBookmarkCommand): ItemOutcome {
        // SAVEPOINT/RELEASE/ROLLBACK TO are transaction-control statements Room has no API for, so they
        // are issued on the SAME SupportSQLiteDatabase the surrounding Room transaction is running on.
        // A savepoint is the only way to roll back one item's writes (row + outbox) without aborting the
        // batch; it is deliberately scoped to the transaction boundary, never to a data query.
        val db = database.openHelper.writableDatabase
        db.execSQL(SAVEPOINT_START)
        return try {
            val outcome = applyOne(id, command)
            db.execSQL(SAVEPOINT_RELEASE)
            outcome
        } catch (cancel: CancellationException) {
            runCatching { rollbackSavepoint(db) }
            throw cancel
        } catch (itemFailure: BatchItemFailure) {
            rollbackSavepoint(db)
            ItemOutcome(BatchItemStatus.FAILED, itemFailure.code)
        } catch (failure: Exception) {
            rollbackSavepoint(db)
            ItemOutcome(BatchItemStatus.FAILED, AppErrorCode.LOCAL_WRITE_FAILED)
        }
    }

    private fun rollbackSavepoint(db: androidx.sqlite.db.SupportSQLiteDatabase) {
        // If this itself throws, the transaction is no longer recoverable: let it propagate so the outer
        // transaction rolls back and the coordinator reports no item as success (design D10).
        db.execSQL(SAVEPOINT_ROLLBACK)
        db.execSQL(SAVEPOINT_RELEASE)
    }

    private suspend fun applyOne(id: BookmarkId, command: BatchBookmarkCommand): ItemOutcome {
        val current = database.bookmarkDao().findById(id.value)
            ?: return ItemOutcome(BatchItemStatus.SKIPPED)
        // A trashed bookmark is gone for every action except an explicit DELETE.
        if (current.deletedAt != null && command.action != BatchAction.DELETE) {
            return ItemOutcome(BatchItemStatus.SKIPPED)
        }
        val operationId = OperationId("batch:${command.batchId.value}:${id.value}:${command.action.name}")
        return when (command.action) {
            BatchAction.MOVE -> {
                val target = command.targetFolderId
                if (target != null) {
                    val folder = database.folderDao().findById(target.value)
                    if (folder == null || folder.deletedAt != null) {
                        throw BatchItemFailure(AppErrorCode.LOCAL_WRITE_FAILED)
                    }
                }
                when (val result = coordinator.moveBookmark(id, target, operationId)) {
                    is AppResult.Success -> ItemOutcome(BatchItemStatus.APPLIED)
                    is AppResult.Failure -> throw BatchItemFailure(result.error.code)
                }
            }

            BatchAction.DELETE -> when (val result = coordinator.softDeleteBookmark(id, operationId)) {
                is AppResult.Success -> ItemOutcome(BatchItemStatus.APPLIED)
                is AppResult.Failure -> throw BatchItemFailure(result.error.code)
            }

            else -> {
                applyBusinessState(current, command.action)
                ItemOutcome(BatchItemStatus.APPLIED)
            }
        }
    }

    private suspend fun applyBusinessState(current: BookmarkEntity, action: BatchAction) {
        val (readState, starred, archived) = when (action) {
            BatchAction.MARK_READ -> Triple(DbReadState.READ, current.starred, current.archived)
            BatchAction.MARK_UNREAD -> Triple(DbReadState.UNREAD, current.starred, current.archived)
            BatchAction.STAR -> Triple(current.readState, true, current.archived)
            BatchAction.UNSTAR -> Triple(current.readState, false, current.archived)
            BatchAction.ARCHIVE -> Triple(current.readState, current.starred, true)
            BatchAction.UNARCHIVE -> Triple(current.readState, current.starred, false)
            else -> throw BatchItemFailure(AppErrorCode.LOCAL_WRITE_FAILED)
        }
        database.bookmarkDao().updateBusinessState(current.id, readState, starred, archived)
    }

    private companion object {
        const val SAVEPOINT_START = "SAVEPOINT fp_batch_item"
        const val SAVEPOINT_RELEASE = "RELEASE SAVEPOINT fp_batch_item"
        const val SAVEPOINT_ROLLBACK = "ROLLBACK TO SAVEPOINT fp_batch_item"
    }
}