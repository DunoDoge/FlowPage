package com.dunodoge.flowpage.core.media

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Real-viewport gate for reader images (task 8.1 / R12): only intersecting blocks count. */
class ReaderVisibilityTrackerTest {

    @Test
    fun fullyAndPartiallyVisibleBlocksAreIncluded() {
        val blocks = listOf(
            ReaderVisibilityTracker.VisibleBlock("above", offset = -300, size = 200), // ends at -100 → out
            ReaderVisibilityTracker.VisibleBlock("partialTop", offset = -50, size = 100), // [-50,50)
            ReaderVisibilityTracker.VisibleBlock("middle", offset = 200, size = 300),
            ReaderVisibilityTracker.VisibleBlock("partialBottom", offset = 950, size = 100), // [950,1050)
            ReaderVisibilityTracker.VisibleBlock("below", offset = 1100, size = 200), // out
        )

        val visible = ReaderVisibilityTracker.visibleKeys(viewportStart = 0, viewportEnd = 1000, blocks = blocks)

        assertEquals(setOf("partialTop", "middle", "partialBottom"), visible)
    }

    @Test
    fun zeroSizedAndBlankKeysAreIgnored() {
        val blocks = listOf(
            ReaderVisibilityTracker.VisibleBlock("", offset = 10, size = 10),
            ReaderVisibilityTracker.VisibleBlock("zero", offset = 20, size = 0),
        )

        assertTrue(ReaderVisibilityTracker.visibleKeys(0, 1000, blocks).isEmpty())
    }

    @Test
    fun offScreenBlocksAreExcludedSoNoPreloadHappens() {
        val blocks = listOf(
            ReaderVisibilityTracker.VisibleBlock("firstScreen", offset = 0, size = 800),
            ReaderVisibilityTracker.VisibleBlock("later", offset = 5_000, size = 800),
        )

        val visible = ReaderVisibilityTracker.visibleKeys(0, 1_000, blocks)

        assertEquals(setOf("firstScreen"), visible)
    }
}