package com.dunodoge.flowpage.feature.intake

import com.dunodoge.flowpage.core.contracts.AppError
import com.dunodoge.flowpage.core.contracts.Connectivity
import com.dunodoge.flowpage.core.contracts.IntakeDraft
import com.dunodoge.flowpage.core.contracts.IntakeDraftStatus
import com.dunodoge.flowpage.core.contracts.IntakeItem
import com.dunodoge.flowpage.core.contracts.IntakeItemOutcome
import com.dunodoge.flowpage.core.contracts.IntakeOperationIds
import com.dunodoge.flowpage.core.contracts.IntakeProgress
import com.dunodoge.flowpage.core.contracts.IntakeSource
import com.dunodoge.flowpage.core.contracts.IntakeValidation
import com.dunodoge.flowpage.core.model.AppErrorCode
import com.dunodoge.flowpage.core.model.BatchId
import com.dunodoge.flowpage.core.model.BookmarkId
import com.dunodoge.flowpage.core.model.DraftId
import com.dunodoge.flowpage.core.model.IntakeItemId
import com.dunodoge.flowpage.core.model.NormalizedUrl
import com.dunodoge.flowpage.core.model.VersionStamp
import com.dunodoge.flowpage.core.model.WriterId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Pure tests for the intake reducer + confirmation accumulator (task 4.10). No dispatcher, repository or
 * coroutine is involved: the whole legal state space of the orthogonal dimensions is exercised directly.
 */
class IntakeReducerTest {

    private val writer = WriterId("w")
    private val version = VersionStamp(1, 1, writer)

    private fun item(id: String, url: String) = IntakeItem(
        itemId = IntakeItemId(id),
        rawText = url,
        candidateUrl = url,
        normalizedUrl = NormalizedUrl.requireValid(url),
        selected = true,
        validation = IntakeValidation.OK,
    )

    private fun draft(vararg items: IntakeItem) = IntakeDraft(
        draftId = DraftId("d1"),
        source = IntakeSource.MANUAL,
        privatePath = null,
        items = items.toList(),
        createdAt = 0L,
        status = IntakeDraftStatus.READY,
    )

    private fun progress(
        itemId: IntakeItemId,
        outcome: IntakeItemOutcome,
        processed: Int, total: Int, done: Boolean,
        bookmarkId: BookmarkId? = null,
        bookmarkVersion: VersionStamp? = null,
    ): IntakeProgress {
        val batch = BatchId("b1")
        return IntakeProgress(
            draftId = DraftId("d1"),
            batchId = batch,
            itemId = itemId,
            operationId = IntakeOperationIds.forItem(batch, itemId),
            outcome = outcome,
            processed = processed,
            total = total,
            done = done,
            bookmarkId = bookmarkId,
            bookmarkVersion = bookmarkVersion,
        )
    }

    @Test
    fun connectivityIsPreservedAcrossEveryPhase() {
        var state: IntakeUiState = IntakeUiState.Editing(rawInput = "")
        state = IntakeStateReducer.reduce(state, IntakeEvent.ConnectivityChanged(Connectivity.OFFLINE))
        assertEquals(Connectivity.OFFLINE, state.connectivity)

        state = IntakeStateReducer.reduce(state, IntakeEvent.PreviewReady(draft(item("item-0", "https://a.example.com/x"))))
        assertEquals(Connectivity.OFFLINE, state.connectivity)

        val initial = IntakeProgressSnapshot(0, 1, 0, 0, 0, 0)
        state = IntakeStateReducer.reduce(state, IntakeEvent.ConfirmStarted(draft(item("item-0", "https://a.example.com/x")), initial))
        assertTrue(state is IntakeUiState.Confirming)
        assertEquals(Connectivity.OFFLINE, state.connectivity)

        val result = IntakeResult(1, 1, 0, 0, 0, emptyList())
        state = IntakeStateReducer.reduce(state, IntakeEvent.ConfirmCompleted(result))
        assertTrue(state is IntakeUiState.Result)
        assertEquals(Connectivity.OFFLINE, state.connectivity)
    }

    @Test
    fun confirmProgressSeedsPendingForNewAndAlreadyPresentForExisting() {
        val d = draft(item("item-0", "https://a.example.com/new"), item("item-1", "https://a.example.com/old"))
        var confirm = IntakeConfirmState(d, IntakeProgressSnapshot(0, 2, 0, 0, 0, 0))

        confirm = confirm.withProgress(
            progress(IntakeItemId("item-0"), IntakeItemOutcome.NEW, 1, 2, false, BookmarkId("bm-1"), version),
        )
        confirm = confirm.withProgress(
            progress(IntakeItemId("item-1"), IntakeItemOutcome.EXISTING, 2, 2, true, BookmarkId("bm-old")),
        )

        val saved = confirm.savedItems.associateBy { it.itemId.value }
        assertEquals(IntakeEnrichmentStatus.PENDING, saved.getValue("item-0").status)
        assertEquals(BookmarkId("bm-1"), saved.getValue("item-0").bookmarkId)
        assertEquals(IntakeEnrichmentStatus.ALREADY_PRESENT, saved.getValue("item-1").status)
        assertNull(saved.getValue("item-1").version)
    }

    @Test
    fun accumulatorConservesCountsAndCollectsFailedItemIds() {
        val d = draft(
            item("item-0", "https://a.example.com/1"),
            item("item-1", "https://a.example.com/2"),
            item("item-2", "https://a.example.com/3"),
            item("item-3", "https://a.example.com/4"),
        )
        var confirm = IntakeConfirmState(d, IntakeProgressSnapshot(0, 4, 0, 0, 0, 0))
        confirm = confirm.withProgress(progress(IntakeItemId("item-0"), IntakeItemOutcome.NEW, 1, 4, false, BookmarkId("bm-1"), version))
        confirm = confirm.withProgress(progress(IntakeItemId("item-1"), IntakeItemOutcome.INVALID, 2, 4, false))
        confirm = confirm.withProgress(progress(IntakeItemId("item-2"), IntakeItemOutcome.EXISTING, 3, 4, false, BookmarkId("bm-2")))
        confirm = confirm.withProgress(progress(IntakeItemId("item-3"), IntakeItemOutcome.FAILED, 4, 4, true))

        val result = confirm.toResult()
        assertEquals(4, result.total)
        assertEquals(result.total, result.newCount + result.existingCount + result.invalidCount + result.failedCount)
        assertEquals(listOf(IntakeItemId("item-3")), result.failedItemIds)
        assertTrue(result.hasFailed)
        // Only genuinely saved items (NEW/EXISTING) enter the enrichment dimension.
        assertEquals(2, result.savedItems.size)
    }

    @Test
    fun enrichmentMergeReplacesByItemIdWithoutDuplicating() {
        val d = draft(item("item-0", "https://a.example.com/x"))
        var confirm = IntakeConfirmState(d, IntakeProgressSnapshot(0, 1, 0, 0, 0, 0))
        confirm = confirm.withProgress(progress(IntakeItemId("item-0"), IntakeItemOutcome.NEW, 1, 1, true, BookmarkId("bm-1"), version))
        val pending = confirm.savedItems.single()

        val captured = pending.copy(status = IntakeEnrichmentStatus.CAPTURED)
        confirm = confirm.withEnrichment(captured)

        assertEquals(1, confirm.savedItems.size)
        assertEquals(IntakeEnrichmentStatus.CAPTURED, confirm.savedItems.single().status)
    }

    @Test
    fun resultReducerMergesEnrichmentByItemId() {
        val d = draft(item("item-0", "https://a.example.com/x"))
        var confirm = IntakeConfirmState(d, IntakeProgressSnapshot(0, 1, 0, 0, 0, 0))
        confirm = confirm.withProgress(progress(IntakeItemId("item-0"), IntakeItemOutcome.NEW, 1, 1, true, BookmarkId("bm-1"), version))
        val resultState = IntakeUiState.Result(confirm.toResult())
        val pending = (resultState.result).savedItems.single()

        val next = IntakeStateReducer.reduce(
            resultState,
            IntakeEvent.EnrichmentUpdated(pending.copy(status = IntakeEnrichmentStatus.FAILED, error = AppError(AppErrorCode.TIMEOUT))),
        ) as IntakeUiState.Result

        assertEquals(IntakeEnrichmentStatus.FAILED, next.result.savedItems.single().status)
        assertTrue(next.result.hasEnrichmentIssues)
    }

    @Test
    fun eventsInTheWrongPhaseAreIgnored() {
        val editing: IntakeUiState = IntakeUiState.Editing(rawInput = "keep")
        // A removal event cannot apply while editing; the state is returned unchanged (same instance).
        assertSame(editing, IntakeStateReducer.reduce(editing, IntakeEvent.RemovalStarted(IntakeItemId("item-0"))))
        // Enrichment cannot apply outside the Result phase.
        assertSame(editing, IntakeStateReducer.reduce(editing, IntakeEvent.EnrichmentUpdated(
            IntakeSavedItem(IntakeItemId("item-0"), null, null, "https://a.example.com/x", "a.example.com", IntakeEnrichmentStatus.PENDING),
        )))
    }
}