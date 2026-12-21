package com.dunodoge.flowpage.core.library

import com.dunodoge.flowpage.core.contracts.AppError
import com.dunodoge.flowpage.core.contracts.AppResult
import com.dunodoge.flowpage.core.contracts.OperationKind
import com.dunodoge.flowpage.core.database.FlowPageDatabase
import com.dunodoge.flowpage.core.files.RoomSnapshotStore
import com.dunodoge.flowpage.core.model.AppErrorCode
import com.dunodoge.flowpage.core.model.BookmarkId
import com.dunodoge.flowpage.core.model.SnapshotStatus
import com.dunodoge.flowpage.core.model.SyncEntityType
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

/** A bookmark whose snapshot is missing or corrupt, for the settings re-fetch entry. */
data class SnapshotProblem(
    val bookmarkId: BookmarkId,
    val status: SnapshotStatus,
    val title: String,
    val url: String,
)

/** Result of a cache cleanup: only orphan snapshot files are removed. */
data class ClearCacheResult(val removedOrphanFiles: Int)

/**
 * Local data lifecycle maintenance (task 8.1/8.2/8.4):
 * - [observeSnapshotProblems] surfaces snapshots that are missing/corrupt (graceful, no bookmark loss).
 * - [recheckSnapshot] re-opens a snapshot, updating its status (available/missing/corrupt).
 * - [clearCache] deletes ONLY orphan snapshot files + stale temp files; bookmarks, settings, snapshots
 *   with committed metadata, reading positions and tombstones are all preserved.
 * - [reconcilePurgeJournal] compensates interrupted permanent purges (deletes leftover snapshot file,
 *   marks the journal row DONE).
 */
class LocalDataMaintenance(
    private val database: FlowPageDatabase,
    private val snapshotStore: RoomSnapshotStore,
) {

    fun observeSnapshotProblems(): Flow<List<SnapshotProblem>> =
        database.articleSnapshotMetaDao().observeProblemSnapshots().map { rows ->
            rows.map { row ->
                SnapshotProblem(
                    bookmarkId = BookmarkId(row.bookmarkId),
                    status = row.status,
                    title = row.title ?: "",
                    url = row.url ?: "",
                )
            }
        }

    suspend fun recheckSnapshot(bookmarkId: BookmarkId): AppResult<Unit> =
        when (val result = snapshotStore.open(bookmarkId)) {
            is AppResult.Success -> AppResult.Success(Unit)
            is AppResult.Failure -> AppResult.Failure(result.error)
        }

    suspend fun clearCache(): AppResult<ClearCacheResult> = try {
        AppResult.Success(ClearCacheResult(removedOrphanFiles = snapshotStore.removeOrphanFiles()))
    } catch (failure: Exception) {
        AppResult.Failure(AppError(AppErrorCode.LOCAL_WRITE_FAILED, OperationKind.UNKNOWN))
    }

    suspend fun reconcilePurgeJournal(): AppResult<Int> = try {
        val pending = database.purgeJournalDao().byStatus(STATUS_PENDING)
        var completed = 0
        for (row in pending) {
            val cleared = if (row.entityType == SyncEntityType.BOOKMARK.name) {
                snapshotStore.remove(BookmarkId(row.entityId)) is AppResult.Success
            } else {
                true
            }
            if (cleared) {
                database.purgeJournalDao().updateStatus(row.id, STATUS_DONE)
                completed++
            }
        }
        AppResult.Success(completed)
    } catch (failure: Exception) {
        AppResult.Failure(AppError(AppErrorCode.LOCAL_WRITE_FAILED, OperationKind.UNKNOWN))
    }

    private companion object {
        const val STATUS_PENDING = "PENDING"
        const val STATUS_DONE = "DONE"
    }
}