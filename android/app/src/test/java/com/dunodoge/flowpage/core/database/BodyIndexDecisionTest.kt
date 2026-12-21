package com.dunodoge.flowpage.core.database

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * JVM coverage for the pure [BodyIndexDecision] used by [BodyIndexBackfill] (task 5.3 / L12).
 *
 * Proves the batching rules without a database: an item whose body could not be produced (a null, which
 * is also what a thrown-and-caught extraction/parse error becomes) is FAILED and stays a retry
 * candidate; a body for an outdated snapshot is STALE and never overwrites the newer index; and one
 * failing item does not change the outcome of the others in the same batch.
 */
class BodyIndexDecisionTest {

    @Test
    fun missingBodyIsFailedAndRetryable() {
        assertEquals(BodyIndexDecision.Outcome.FAILED, BodyIndexDecision.decide(body = null, snapshotHashMatches = true))
        assertEquals(BodyIndexDecision.Outcome.FAILED, BodyIndexDecision.decide(body = null, snapshotHashMatches = false))
    }

    @Test
    fun outdatedSnapshotIsStaleAndNotWritten() {
        assertEquals(BodyIndexDecision.Outcome.STALE, BodyIndexDecision.decide(body = "text", snapshotHashMatches = false))
    }

    @Test
    fun freshBodyForCurrentSnapshotIsIndexed() {
        assertEquals(BodyIndexDecision.Outcome.INDEXED, BodyIndexDecision.decide(body = "text", snapshotHashMatches = true))
    }

    @Test
    fun oneFailedItemDoesNotStopTheOthersInABatch() {
        // A batch of three candidates where the middle one's provider failed: the other two still index.
        val batch = listOf(
            "alpha" to true,
            null to true,
            "gamma" to true,
        )
        val outcomes = batch.map { (body, matches) -> BodyIndexDecision.decide(body, matches) }
        assertEquals(
            listOf(
                BodyIndexDecision.Outcome.INDEXED,
                BodyIndexDecision.Outcome.FAILED,
                BodyIndexDecision.Outcome.INDEXED,
            ),
            outcomes,
        )
    }
}