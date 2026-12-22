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
 * - **Latest-fact classification**: each selected id is re-read from the committed rows inside its own
 *   item transaction. A vanished id, or a trashed id for any non-DELETE action, is reported SKIPPED and
 *   is left completely untouched — a stale selection object can never be written.
 * - **Per-item independent transaction**: every item is applied in its OWN top-level transaction. A
 *   single item's validation/constraint failure rolls back only that item (row + version + outbox live
 *   in that item's transaction) and records FAILED; every other item commits independently. Room does
 *   NOT let an outer catch continue a batch after a nested-transaction failure, so there is deliberately
 *   NO outer batch transaction wrapping the items.
 * - **True conservation**: the returned [BatchOperationReport] always carries exactly one result per
 *   input id (`APPLIED` + `FAILED` + `SKIPPED` = input). An item that fails is reported FAILED (its own
 *   transaction already rolled back), never success; a batch-wide fatal (e.g. the database is unusable)
 *   makes the affected items fail, and none is ever reported APPLIED unless its transaction committed.
 * - **Refresh (L15, honest)**: because each item commits in its own transaction there is NOT a single
 *   transaction / single refresh. Room's [androidx.room.InvalidationTracker] coalesces change
 *   notifications and the coroutine collection flow conflates emissions, so the UI list refreshes in
 *   merged batches rather than flickering once per row — but it is a merged refresh, not a one-shot.
 *
 * The orchestration (this class) is decoupled from Room behind [BatchItemExecutor] so the partial-success
 * / conservation semantics are unit-tested on the JVM without a device; the single production adapter
 * [RoomBatchItemExecutor] owns the real per-item transaction + outbox wiring.
 */
internal class BatchWriteCoordinator(
    private val executor: BatchItemExecutor,
) {

    suspend fun execute(command: BatchBookmarkCommand): AppResult<BatchOperationReport> {
        val ordered = command.selectedIds.toList()
        if (ordered.isEmpty()) {
            return AppResult.Success(BatchOperationReport(command.batchId, emptyList()))
        }
        // One result per input id, in the caller's selection order; each item commits/rolls back alone.
        val items = ArrayList<BatchItemResult>(ordered.size)
        for (id in ordered) {
            items += try {
                val outcome = executor.apply(id, command)
                BatchItemResult(id.value, id, outcome.status, outcome.error)
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (failure: Exception) {
                // The item's own transaction failed and rolled back; report it FAILED without touching the rest.
                BatchItemResult(id.value, id, BatchItemStatus.FAILED, AppErrorCode.LOCAL_WRITE_FAILED)
            }
        }
        return AppResult.Success(BatchOperationReport(command.batchId, items))
    }
}

/** Outcome of applying one item. [error] is only set for [BatchItemStatus.FAILED]. */
internal data class ItemOutcome(
    val status: BatchItemStatus,
    val error: AppErrorCode? = null,
)

/**
 * Applies ONE batch item in its own top-level transaction. Returning normally means that item's
 * transaction committed (or it was SKIPPED with no writes); throwing means that item failed and its
 * transaction already rolled back — the caller reports that item FAILED and keeps going.
 */
internal interface BatchItemExecutor {
    suspend fun apply(id: BookmarkId, command: BatchBookmarkCommand): ItemOutcome
}

/** An expected single-item failure carrying the stable code reported for that item (not a DB-level abort). */
private class BatchItemFailure(val code: AppErrorCode) : RuntimeException()

/**
 * Production adapter: each item runs in its OWN `database.withTransaction` (a distinct top-level
 * transaction), so a failing item rolls back alone while the others commit independently. MOVE/DELETE
 * are delegated to [LibraryWriteCoordinator]'s idempotent methods (same single-write path, version bump +
 * outbox intent); business-state toggles write the local-only columns directly (never a synced bump).
 */
internal class RoomBatchItemExecutor(
    private val database: FlowPageDatabase,
    private val coordinator: LibraryWriteCoordinator,
) : BatchItemExecutor {

    override suspend fun apply(id: BookmarkId, command: BatchBookmarkCommand): ItemOutcome = try {
        database.withTransaction { applyOne(id, command) }
    } catch (cancel: CancellationException) {
        throw cancel
    } catch (itemFailure: BatchItemFailure) {
        ItemOutcome(BatchItemStatus.FAILED, itemFailure.code)
    } catch (failure: Exception) {
        ItemOutcome(BatchItemStatus.FAILED, AppErrorCode.LOCAL_WRITE_FAILED)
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
}