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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import java.io.File

/** A bookmark whose snapshot is missing or corrupt, for the settings re-fetch entry. */
data class SnapshotProblem(
    val bookmarkId: BookmarkId,
    val status: SnapshotStatus,
    val title: String,
    val url: String,
)

/**
 * Result of an allowlist cache cleanup (task 11.3 / T25). The two counts are reported separately so the
 * UI can honestly say how much rebuildable media was dropped and that it must be re-fetched online.
 */
data class ClearCacheResult(
    val removedImages: Int,
    val removedTempFiles: Int,
)

/**
 * Allowlist for cache cleanup (task 11.3 / T25). Only rebuildable media inside the reader-image cache
 * directory and rebuildable export/fetch temp files directly under the cache dir are ever matched.
 * Snapshot bodies (`*.txt` under `filesDir/snapshots`), the database, DataStore settings and reading
 * positions are never inside these paths, so cleanup can never touch committed or synced data.
 */
object CacheCleanupPolicy {

    /** Subdirectory of the app cache holding re-downloadable reader images (`core/media`). */
    const val IMAGES_CACHE_DIR: String = "reader_images"

    /** Prefix of the streaming export temp file created under the app cache dir by the transfer use case. */
    const val EXPORT_TEMP_PREFIX: String = "flowpage-export-"

    fun imagesCacheDir(cacheDir: File): File = File(cacheDir, IMAGES_CACHE_DIR)

    /** True only for a file inside the rebuildable reader-image cache directory. */
    fun isCachedMedia(cacheDir: File, file: File): Boolean = isUnder(imagesCacheDir(cacheDir), file)

    /** True only for an export/fetch temp file directly under [cacheDir] (never a nested/support file). */
    fun isCacheTempFile(cacheDir: File, file: File): Boolean =
        file.isFile &&
            file.parentFile?.absolutePath == cacheDir.absolutePath &&
            file.name.startsWith(EXPORT_TEMP_PREFIX)

    private fun isUnder(base: File, file: File): Boolean {
        val basePath = base.absolutePath.trimEnd(File.separatorChar)
        val path = file.absolutePath
        return path == basePath || path.startsWith(basePath + File.separator)
    }
}

/**
 * Pure, file-system-only cleaner used by [LocalDataMaintenance.clearCache]. It deletes ONLY what
 * [CacheCleanupPolicy] allowlists and reports the real counts; it never touches the database, settings
 * or snapshot bodies. Kept dependency-free so the allowlist behaviour is unit-testable on the JVM.
 */
object CacheCleaner {

    fun clear(cacheDir: File): ClearCacheResult {
        val removedImages = deleteMedia(CacheCleanupPolicy.imagesCacheDir(cacheDir), cacheDir)
        val removedTemp = deleteTempFiles(cacheDir)
        return ClearCacheResult(removedImages = removedImages, removedTempFiles = removedTemp)
    }

    private fun deleteMedia(imagesDir: File, cacheDir: File): Int {
        if (!imagesDir.exists()) return 0
        var deleted = 0
        imagesDir.listFiles()?.forEach { child ->
            if (child.isDirectory) {
                deleted += deleteMedia(child, cacheDir)
                child.delete() // prune the now-empty media sub-directory (not counted)
            } else if (CacheCleanupPolicy.isCachedMedia(cacheDir, child) && child.delete()) {
                deleted++
            }
        }
        return deleted
    }

    private fun deleteTempFiles(cacheDir: File): Int {
        val files = cacheDir.listFiles() ?: return 0
        var deleted = 0
        for (file in files) {
            if (CacheCleanupPolicy.isCacheTempFile(cacheDir, file) && file.delete()) deleted++
        }
        return deleted
    }
}

/**
 * Local data lifecycle maintenance (task 8.1/8.2/8.4/11.3):
 * - [observeSnapshotProblems] surfaces snapshots that are missing/corrupt (graceful, no bookmark loss).
 * - [recheckSnapshot] re-opens a snapshot, updating its status (available/missing/corrupt).
 * - [clearCache] runs the T25 allowlist cleanup: ONLY the rebuildable reader-image cache and export/fetch
 *   temp files under [cacheDir] are removed. Bookmarks, folders, tags, snapshot bodies, reading positions,
 *   settings, outbox and tombstones are never touched, so offline reading keeps working with the existing
 *   `.txt` bodies; only the dropped images need to be re-fetched online. This is NOT the full wipe (§11.4).
 * - [reconcilePurgeJournal] compensates interrupted permanent purges (deletes leftover snapshot file,
 *   marks the journal row DONE).
 */
class LocalDataMaintenance(
    private val database: FlowPageDatabase,
    private val snapshotStore: RoomSnapshotStore,
    private val cacheDir: File,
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
        // All deletion is file-system IO: run it off the main thread so the settings action never blocks.
        withContext(Dispatchers.IO) {
            val cache = CacheCleaner.clear(cacheDir)
            // Also reclaim leftover snapshot temp files (never a committed `<id>.txt` body).
            val tempTotal = cache.removedTempFiles + snapshotStore.removeTempFiles()
            AppResult.Success(cache.copy(removedTempFiles = tempTotal))
        }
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