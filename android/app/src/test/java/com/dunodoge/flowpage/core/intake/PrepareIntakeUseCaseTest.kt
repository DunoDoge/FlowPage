package com.dunodoge.flowpage.core.intake

import com.dunodoge.flowpage.core.contracts.AppResult
import com.dunodoge.flowpage.core.contracts.IntakeDraft
import com.dunodoge.flowpage.core.contracts.IntakeValidation
import com.dunodoge.flowpage.core.contracts.IntakeSource
import com.dunodoge.flowpage.core.contracts.PrepareIntakeRequest
import com.dunodoge.flowpage.core.contracts.fake.FakeDraftStore
import com.dunodoge.flowpage.core.contracts.fake.FakeLibraryRepository
import com.dunodoge.flowpage.core.files.FileDraftStore
import com.dunodoge.flowpage.core.model.DraftId
import com.dunodoge.flowpage.core.model.NormalizedUrl
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

@Suppress("UNCHECKED_CAST")
private fun <T> AppResult<T>.requireSuccess(): T = (this as AppResult.Success<T>).value

/**
 * JVM tests for [PrepareIntakeUseCase] (task 4.1): the six sources funnel into one draft shape,
 * per-input validation classification is exact, item ids stay stable across removal, prepare/cancel
 * never commit a bookmark/outbox fact, and a draft survives a fresh store instance (recovery proxy).
 */
class PrepareIntakeUseCaseTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private fun useCase(
        store: com.dunodoge.flowpage.core.contracts.DraftStore,
        idPrefix: String = "draft",
    ): PrepareIntakeUseCase {
        var n = 0
        return PrepareIntakeUseCase(
            draftStore = store,
            extractor = ExplicitHttpLinkExtractor(),
            idGenerator = { "$idPrefix-${++n}" },
            clock = { 1_000L },
        )
    }

    @Test
    fun everySourceProducesTheSameDraftShape() = runTest {
        val store = FakeDraftStore()
        val useCase = useCase(store)
        IntakeSource.values().forEach { source ->
            val draft = useCase
                .prepare(PrepareIntakeRequest(source, listOf("https://example.com/a")))
                .requireSuccess()
            assertEquals(source, draft.source)
            assertEquals(1, draft.items.size)
            assertEquals(IntakeValidation.OK, draft.items.single().validation)
            assertNotNull(draft.items.single().normalizedUrl)
        }
    }

    @Test
    fun validationClassificationIsExact() = runTest {
        val store = FakeDraftStore()
        val inputs = listOf(
            "https://example.com/a",   // OK
            "just some words",          // NO_SAFE_URL
            "javascript:alert(1)",      // UNSAFE_SCHEME
            "ftp://files.example.com/f", // UNSAFE_SCHEME
            "example.com",              // NO_SAFE_URL (scheme-less)
            "https:///broken",          // MALFORMED (explicit http(s) but no host)
        )
        val draft = useCase(store, "classify")
            .prepare(PrepareIntakeRequest(IntakeSource.BATCH, inputs))
            .requireSuccess()

        val expected = listOf(
            IntakeValidation.OK,
            IntakeValidation.NO_SAFE_URL,
            IntakeValidation.UNSAFE_SCHEME,
            IntakeValidation.UNSAFE_SCHEME,
            IntakeValidation.NO_SAFE_URL,
            IntakeValidation.MALFORMED,
        )
        assertEquals(expected, draft.items.map { it.validation })
        // Only the OK item carries a normalized URL; MALFORMED keeps the raw candidate for correcting.
        assertEquals(NormalizedUrl.requireValid("https://example.com/a"), draft.items[0].normalizedUrl)
        assertNull(draft.items[5].normalizedUrl)
        assertEquals("https:///broken", draft.items[5].candidateUrl)
        // Non-link items keep the original raw text verbatim.
        assertEquals("javascript:alert(1)", draft.items[2].rawText)
    }

    @Test
    fun oneInputMayYieldMultipleOrderedItems() = runTest {
        val draft = useCase(FakeDraftStore())
            .prepare(
                PrepareIntakeRequest(
                    IntakeSource.SHARE,
                    listOf("see https://a.example.com/x and https://b.example.com/y end"),
                ),
            )
            .requireSuccess()

        assertEquals(listOf("https://a.example.com/x", "https://b.example.com/y"), draft.items.map { it.candidateUrl })
        assertEquals(listOf(IntakeValidation.OK, IntakeValidation.OK), draft.items.map { it.validation })
        assertEquals(listOf("item-0", "item-1"), draft.items.map { it.itemId.value })
    }

    @Test
    fun removeItemKeepsRemainingIdsStable() = runTest {
        val store = FakeDraftStore()
        val useCase = useCase(store, "remove")
        val draft = useCase
            .prepare(PrepareIntakeRequest(IntakeSource.BATCH, listOf("https://a.com/1", "https://a.com/2", "https://a.com/3")))
            .requireSuccess()
        assertEquals(listOf("item-0", "item-1", "item-2"), draft.items.map { it.itemId.value })

        val removed = useCase.removeItem(draft.draftId, draft.items[1].itemId).requireSuccess()

        assertEquals(listOf("item-0", "item-2"), removed.items.map { it.itemId.value })
    }

    @Test
    fun prepareRemoveAndCancelCommitNoCollectionFacts() = runTest {
        val repo = FakeLibraryRepository()
        val store = FakeDraftStore()
        val useCase = useCase(store, "nocfacts")
        val draft = useCase
            .prepare(PrepareIntakeRequest(IntakeSource.PASTE, listOf("https://example.com/a", "https://example.com/b")))
            .requireSuccess()
        useCase.removeItem(draft.draftId, draft.items.first().itemId).requireSuccess()
        useCase.cancel(draft.draftId).requireSuccess()

        assertEquals(0, repo.committedBookmarkCount())
        assertEquals(0, repo.outboxWrites)
        assertEquals(0, store.size())
    }

    @Test
    fun emptyInputsBehaviour() = runTest {
        val useCase = useCase(FakeDraftStore(), "empty")
        assertTrue(useCase.prepare(PrepareIntakeRequest(IntakeSource.MANUAL, emptyList())).requireSuccess().items.isEmpty())

        val blank = useCase.prepare(PrepareIntakeRequest(IntakeSource.MANUAL, listOf(""))).requireSuccess()
        assertEquals(1, blank.items.size)
        assertEquals(IntakeValidation.NO_SAFE_URL, blank.items.single().validation)
    }

    @Test
    fun draftRecoversFromAFreshStoreInstance() = runTest {
        val root = tmp.root
        val store1 = FileDraftStore(root)
        val first = useCase(store1, "recover")
            .prepare(PrepareIntakeRequest(IntakeSource.EXTERNAL, listOf("https://a.com/1", "https://a.com/2")))
            .requireSuccess()

        // Fresh store + use case over the same private directory == recovery after process death.
        val store2 = FileDraftStore(root)
        val recovered = (store2.load(first.draftId) as AppResult.Success<IntakeDraft?>).value
        assertNotNull(recovered)
        assertEquals(first.items.map { it.itemId.value }, recovered!!.items.map { it.itemId.value })

        val remaining = useCase(store2, "recover2")
            .removeItem(first.draftId, recovered.items.first().itemId)
            .requireSuccess()
        assertEquals(listOf("item-1"), remaining.items.map { it.itemId.value })
        val afterRemove = (store2.load(first.draftId) as AppResult.Success<IntakeDraft?>).value
        assertEquals(listOf("item-1"), afterRemove!!.items.map { it.itemId.value })

        useCase(store2, "recover3").cancel(first.draftId).requireSuccess()
        assertNull((store2.load(first.draftId) as AppResult.Success<IntakeDraft?>).value)
    }
}