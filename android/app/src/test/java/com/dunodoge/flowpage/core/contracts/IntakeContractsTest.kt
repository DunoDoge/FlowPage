package com.dunodoge.flowpage.core.contracts

import com.dunodoge.flowpage.core.contracts.fake.FakeCaptureUseCase
import com.dunodoge.flowpage.core.contracts.fake.FakeDraftStore
import com.dunodoge.flowpage.core.contracts.fake.FakeExtractionProvider
import com.dunodoge.flowpage.core.contracts.fake.FakeIntakeUseCases
import com.dunodoge.flowpage.core.contracts.fake.FakeLibraryRepository
import com.dunodoge.flowpage.core.contracts.fake.FakeLinkExtractor
import com.dunodoge.flowpage.core.model.BatchId
import com.dunodoge.flowpage.core.model.IntakeItemId
import com.dunodoge.flowpage.core.model.OperationId
import com.dunodoge.flowpage.core.text.LinkNormalizer
import com.dunodoge.flowpage.core.testing.Fixtures
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

@Suppress("UNCHECKED_CAST")
private fun <T> AppResult<T>.requireSuccess(): T = (this as AppResult.Success<T>).value

/**
 * Consumer-expectation + implementation (fake) contract tests for the intake contracts (task 3.3):
 * the six sources are a closed enum, preparing commits no bookmarks/outbox, confirm maps per-item
 * outcomes conservation-correctly under stable operationIds, and cancel clears only the draft.
 */
class IntakeContractsTest {

    @Test
    @Suppress("USELESS_IS_CHECK")
    fun everyIntakeFakeIsSubstitutableForItsContract() {
        assertTrue(FakeIntakeUseCases(FakeLibraryRepository()) is IntakeUseCases)
        assertTrue(FakeDraftStore() is DraftStore)
        assertTrue(FakeLinkExtractor() is LinkExtractor)
        assertTrue(FakeCaptureUseCase(FakeLibraryRepository()) is CaptureUseCase)
        assertTrue(FakeExtractionProvider() is ExtractionProvider)
    }

    @Test
    fun intakeSourceIsClosedSixValueEnum() {
        val expected = setOf(
            IntakeSource.MANUAL,
            IntakeSource.BATCH,
            IntakeSource.SHARE,
            IntakeSource.PASTE,
            IntakeSource.EXTERNAL,
            IntakeSource.DRAG,
        )
        assertEquals(expected, IntakeSource.values().toSet())
    }

    @Test
    fun prepareCommitsNoBookmarkAndNoOutbox() = runTest {
        val repo = FakeLibraryRepository()
        val intake = FakeIntakeUseCases(repo)

        val draft = intake.prepare(PrepareIntakeRequest(IntakeSource.MANUAL, listOf("https://example.com/a")))
            .requireSuccess()

        assertEquals(0, repo.committedBookmarkCount())
        assertEquals(0, repo.outboxWrites)
        assertEquals(1, draft.items.size)
        assertEquals(IntakeValidation.OK, draft.items.single().validation)
    }

    @Test
    fun confirmMapsConservedOutcomesWithStableOperationIds() = runTest {
        val repo = FakeLibraryRepository()
        repo.saveBookmark(BookmarkDraft("https://example.com/existing", "existing"), OperationId("seed"))
        val intake = FakeIntakeUseCases(repo)
        val inputs = listOf(
            "https://example.com/new1",
            "https://example.com/new2",
            "not a link",
            "https://example.com/existing",
        )
        val draft = intake.prepare(PrepareIntakeRequest(IntakeSource.BATCH, inputs)).requireSuccess()
        // Item order matches input order; fail the second valid item deterministically.
        intake.failNextItem = IntakeItemId("item-1")

        val batchId = BatchId("batch-1")
        val progress = intake.confirm(draft.draftId, batchId).toList()

        val outcomes = progress.map { it.outcome }
        assertEquals(setOf(IntakeItemOutcome.NEW, IntakeItemOutcome.FAILED, IntakeItemOutcome.INVALID, IntakeItemOutcome.EXISTING), outcomes.toSet())
        assertEquals(4, progress.size)
        assertEquals(4, progress.last().total)
        assertTrue(progress.last().done)
        // New1 committed; new2 failed; invalid never written; existing deduped.
        assertEquals(2, repo.committedBookmarkCount())
        // OperationId is a pure function of (batchId, itemId).
        progress.forEach {
            assertEquals(IntakeOperationIds.forItem(batchId, it.itemId), it.operationId)
        }
        assertEquals(
            IntakeOperationIds.forItem(batchId, IntakeItemId("item-0")),
            IntakeOperationIds.forItem(batchId, IntakeItemId("item-0")),
        )
    }

    @Test
    fun removeItemAndCancelDoNotWrite() = runTest {
        val repo = FakeLibraryRepository()
        val store = FakeDraftStore()
        val intake = FakeIntakeUseCases(repo, draftStore = store)
        val draft = intake.prepare(
            PrepareIntakeRequest(IntakeSource.PASTE, listOf("https://example.com/a", "https://example.com/b")),
        ).requireSuccess()

        val removed = intake.removeItem(draft.draftId, draft.items.first().itemId).requireSuccess()
        assertEquals(1, removed.items.size)

        intake.cancel(draft.draftId).requireSuccess()
        assertEquals(0, store.size())
        assertEquals(0, repo.committedBookmarkCount())
    }

    @Test
    fun urlFixturesDriveExtractionAndNormalization() {
        val json = Fixtures.parseJsonObject("json/intake_urls_v1.json")
        val extractor = FakeLinkExtractor()

        json.getValue("extractionCases").jsonArray.forEach { element ->
            val case = element.jsonObject
            val input = case.getValue("input").jsonPrimitive.content
            val expected = case.getValue("expectedCandidates").jsonArray.map { it.jsonPrimitive.content }
            assertEquals("extraction: ${case.getValue("id")}", expected, extractor.extract(input).map { it.raw })
        }

        json.getValue("normalizationCases").jsonArray.forEach { element ->
            val case = element.jsonObject
            val input = case.getValue("input").jsonPrimitive.content
            val expected = case.getValue("expected").jsonPrimitive.content
            val normalized = LinkNormalizer.normalize(input).requireSuccess()
            assertEquals("normalization: ${case.getValue("id")}", expected, normalized.value)
        }
    }
}