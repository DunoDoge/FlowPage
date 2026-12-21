package com.dunodoge.flowpage.core.database

import androidx.room.withTransaction
import com.dunodoge.flowpage.core.text.BookmarkSortKeys
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/**
 * Idempotent, batched front-fill of the derived ordering keys ([BookmarkEntity.titleInitial],
 * [BookmarkEntity.titleSortKey], [BookmarkEntity.domainSortKey]) for the deterministic sorts (task 5.2).
 *
 * - Candidates are rows whose keys are still empty (freshly migrated v2 data or rows imported before
 *   the keys existed); rows already keyed are excluded, so re-running after a successful pass yields
 *   nothing. Trashed rows are included so the TRASH view also sorts correctly.
 * - Keys are computed OUTSIDE the transaction (pure CPU here) and written per batch inside one
 *   transaction; the write never bumps `rev`/`modifiedAt` or enqueues sync (derived data, not an edit).
 * - [schedule] is fire-and-forget: the caller launches it from a background scope after first paint so
 *   it never blocks the first screen. Sorting stays available (with a value fallback) while it fills in.
 */
internal class BookmarkSortKeyBackfill(
    private val database: FlowPageDatabase,
    private val batchSize: Int = 100,
) {

    suspend fun runOnce(): Int {
        var updated = 0
        val candidates = database.bookmarkDao().findSortKeyBackfillCandidates()
        for (batch in candidates.chunked(batchSize)) {
            val prepared = batch.map { candidate ->
                candidate to BookmarkSortKeys.of(candidate.title, candidate.url)
            }
            database.withTransaction {
                for ((candidate, keys) in prepared) {
                    database.bookmarkDao().updateSortKeys(
                        id = candidate.id,
                        titleInitial = keys.titleInitial,
                        titleSortKey = keys.titleSortKey,
                        domainSortKey = keys.domainSortKey,
                    )
                    updated++
                }
            }
        }
        return updated
    }

    /** Launch a single backfill pass on [scope] without suspending the caller (fire-and-forget). */
    fun schedule(scope: CoroutineScope) {
        scope.launch { runOnce() }
    }
}