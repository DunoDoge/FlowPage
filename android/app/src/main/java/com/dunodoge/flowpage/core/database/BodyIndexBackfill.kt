package com.dunodoge.flowpage.core.database

import androidx.room.withTransaction
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import java.util.Locale

/**
 * Supplies the text-block-only body for a bookmark's snapshot at a specific hash. Implemented above the
 * database by the reader/snapshot stack (tasks 5.3 / 7.1); media, URL, alt-text, cover, title and
 * duration MUST be excluded by the provider — only text blocks are indexed (design D09 / D13).
 */
fun interface BodyTextProvider {
    suspend fun bodyText(bookmarkId: String, snapshotHash: String): String?
}

/** Result of one [BodyIndexBackfill.runOnce] pass; [stale] counts rows skipped by the snapshot-hash guard. */
data class BodyIndexBackfillReport(
    val indexed: Int,
    val failed: Int,
    val stale: Int,
)

/**
 * Pure per-candidate indexing decision (design D09 / task 5.3), extracted so the "one item failing must
 * not stop the others, and a stale snapshot must never be overwritten" rules are unit-tested on the JVM
 * without a database:
 * - a body the provider could not produce (null — including a thrown-and-caught extraction error) is
 *   [Outcome.FAILED]; the row stays a candidate for a later retry and is never falsely reported as indexed;
 * - a body produced for an outdated snapshot hash is [Outcome.STALE] (old must not clobber new);
 * - otherwise the body is written as [Outcome.INDEXED].
 */
internal object BodyIndexDecision {

    enum class Outcome { INDEXED, FAILED, STALE }

    fun decide(body: String?, snapshotHashMatches: Boolean): Outcome = when {
        body == null -> Outcome.FAILED
        !snapshotHashMatches -> Outcome.STALE
        else -> Outcome.INDEXED
    }
}

/**
 * Idempotent, batched front-fill of [BookmarkBodyIndexEntity] (design D09 / task 3.2).
 *
 * - Reads bodies OUTSIDE the database transaction (file/parse work never occupies a transaction); the
 *   snapshot-hash guard and the write happen INSIDE one transaction per batch, so an older snapshot can
 *   never clobber a newer index row.
 * - Re-running is safe: candidates already matching the current snapshot are excluded by the query and
 *   rows that failed stay candidates for a later retry.
 * - [schedule] is fire-and-forget: the caller launches it from a background scope after first paint so it
 *   never blocks the first screen. Metadata search stays available while the body index fills in.
 */
internal class BodyIndexBackfill(
    private val database: FlowPageDatabase,
    private val provider: BodyTextProvider,
    private val batchSize: Int = 100,
) {

    suspend fun runOnce(): BodyIndexBackfillReport {
        var indexed = 0
        var failed = 0
        var stale = 0

        for (batch in database.bookmarkBodyIndexDao().findAllBackfillCandidates().chunked(batchSize)) {
            val prepared = batch.map { candidate ->
                PreparedCandidate(candidate, resolveBody(candidate))
            }
            val outcomes = database.withTransaction {
                prepared.map { item -> writeCandidate(item) }
            }
            indexed += outcomes.count { it == BodyIndexDecision.Outcome.INDEXED }
            failed += outcomes.count { it == BodyIndexDecision.Outcome.FAILED }
            stale += outcomes.count { it == BodyIndexDecision.Outcome.STALE }
        }
        return BodyIndexBackfillReport(indexed = indexed, failed = failed, stale = stale)
    }

    /** Launch a single backfill pass on [scope] without suspending the caller (fire-and-forget). */
    fun schedule(scope: CoroutineScope) {
        scope.launch { runOnce() }
    }

    private suspend fun resolveBody(candidate: BodyIndexCandidate): String? = try {
        provider.bodyText(candidate.bookmarkId, candidate.snapshotHash)
    } catch (failure: Exception) {
        null
    }

    /** Runs inside a transaction: re-checks the current snapshot hash, then writes the guarded row. */
    private suspend fun writeCandidate(item: PreparedCandidate): BodyIndexDecision.Outcome {
        val currentHash = database.articleSnapshotMetaDao().findById(item.candidate.bookmarkId)?.contentHash
        val decision = BodyIndexDecision.decide(
            body = item.body,
            snapshotHashMatches = currentHash == item.candidate.snapshotHash,
        )
        if (decision != BodyIndexDecision.Outcome.INDEXED) return decision
        val body = item.body!!
        database.bookmarkBodyIndexDao().upsert(
            BookmarkBodyIndexEntity(
                bookmarkId = item.candidate.bookmarkId,
                bodyText = body,
                searchText = body.lowercase(Locale.ROOT),
                snapshotHash = item.candidate.snapshotHash,
                indexState = BodyIndexState.READY,
            ),
        )
        return BodyIndexDecision.Outcome.INDEXED
    }

    private class PreparedCandidate(val candidate: BodyIndexCandidate, val body: String?)
}