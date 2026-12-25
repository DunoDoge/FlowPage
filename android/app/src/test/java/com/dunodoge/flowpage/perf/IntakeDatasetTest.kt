package com.dunodoge.flowpage.perf

import com.dunodoge.flowpage.core.contracts.IntakeItemOutcome
import com.dunodoge.flowpage.core.contracts.IntakeValidation
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * §12.1 intake dataset contract: fixed count, deterministic regeneration, unique item ids, real
 * duplicate + invalid coverage, and materialization into the frozen [IntakeItem] contract (matrix I17).
 */
class IntakeDatasetTest {

    private val items = IntakeDataset.items()

    @Test
    fun fixedCountsMatchSpecAndConserve() {
        assertEquals(IntakeDataset.TOTAL, items.size)
        assertEquals(IntakeDataset.TOTAL, IntakeDataset.intakeItems().size)
        assertEquals(IntakeDataset.NEW_ITEMS, items.count { it.expectedOutcome == IntakeItemOutcome.NEW })
        assertEquals(IntakeDataset.EXISTING_ITEMS, items.count { it.expectedOutcome == IntakeItemOutcome.EXISTING })
        assertEquals(IntakeDataset.INVALID_ITEMS, items.count { it.expectedOutcome == IntakeItemOutcome.INVALID })
        // Conservation: NEW + EXISTING + INVALID == 1000 (no FAILED in the seeded base set).
        assertEquals(
            IntakeDataset.TOTAL,
            items.count { it.expectedOutcome == IntakeItemOutcome.NEW } +
                items.count { it.expectedOutcome == IntakeItemOutcome.EXISTING } +
                items.count { it.expectedOutcome == IntakeItemOutcome.INVALID },
        )
        assertEquals("intake-batch-1000", IntakeDataset.DATASET_ID)
        assertEquals(1, IntakeDataset.VERSION)
    }

    @Test
    fun regenerationIsDeterministic() {
        assertEquals(items, IntakeDataset.items())
        assertEquals(IntakeDataset.intakeItems(), IntakeDataset.intakeItems())
    }

    @Test
    fun itemIdsAreUnique() {
        assertEquals(items.size, items.map { it.itemId }.distinct().size)
        assertTrue(items.all { it.itemId.startsWith("IN-") })
    }

    @Test
    fun duplicateCoverageIsReal() {
        val libraryUrls = PerformanceDataset.activeBookmarks().map { it.url }.toSet()
        val newUrls = items.filter { it.expectedOutcome == IntakeItemOutcome.NEW }.mapNotNull { it.normalizedUrl }
        assertEquals(newUrls.size, newUrls.distinct().size)
        assertTrue(newUrls.none { it in libraryUrls })

        val libraryDuplicates = items.filter { it.existingBookmarkId != null }
        assertEquals(IntakeDataset.EXISTING_LIBRARY, libraryDuplicates.size)
        assertTrue(libraryDuplicates.all { it.normalizedUrl != null && it.normalizedUrl in libraryUrls })

        val inBatch = items.filter {
            it.expectedOutcome == IntakeItemOutcome.EXISTING && it.existingBookmarkId == null
        }
        assertEquals(IntakeDataset.IN_BATCH_DUPLICATE, inBatch.size)
        val newUrlSet = newUrls.toSet()
        assertTrue(inBatch.all { it.normalizedUrl != null && it.normalizedUrl in newUrlSet })
    }

    @Test
    fun invalidCoverageIsReal() {
        val invalid = items.filter { it.expectedOutcome == IntakeItemOutcome.INVALID }
        assertEquals(IntakeDataset.INVALID_ITEMS, invalid.size)
        assertEquals(IntakeDataset.NO_SAFE_URL, invalid.count { it.validation == IntakeValidation.NO_SAFE_URL })
        assertEquals(IntakeDataset.UNSAFE_SCHEME, invalid.count { it.validation == IntakeValidation.UNSAFE_SCHEME })
        assertTrue(invalid.all { it.normalizedUrl == null })

        val materializedInvalid = IntakeDataset.intakeItems().filter { it.validation != IntakeValidation.OK }
        assertTrue(materializedInvalid.all { it.normalizedUrl == null })
    }

    @Test
    fun validItemsMaterializeWithNormalizedUrls() {
        val ok = items.filter { it.validation == IntakeValidation.OK }
        assertTrue(ok.isNotEmpty())
        assertTrue(ok.all { it.candidateUrl != null && it.normalizedUrl != null })

        val materializedOk = IntakeDataset.intakeItems().filter { it.validation == IntakeValidation.OK }
        assertTrue(materializedOk.all { it.normalizedUrl != null })
        assertTrue(materializedOk.all { it.normalizedUrl!!.value.startsWith("https://example.com/") })
    }
}