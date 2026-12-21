package com.dunodoge.flowpage.core.library.paging

import com.dunodoge.flowpage.core.model.SortOrder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * JVM coverage for [SortCursorCodec] (task 5.4): the keyset cursor round-trips the full tie-break per
 * sort and the boundary comparison matches each sort's total order (including the descending LATEST and
 * the trailing `#` TITLE bucket).
 */
class SortCursorCodecTest {

    private fun entity(id: String, createdAt: Long, title: String = "apple", domain: String = "a.com") =
        PagingTestSupport.bookmark(id = id, title = title, createdAt = createdAt, domain = domain)

    @Test
    fun latestCursorCarriesCreatedAtAndIdAndDecodesToCreatedAtBoundary() {
        val cursor = SortCursorCodec.of(SortOrder.LATEST, entity("b", createdAt = 42), generation = 7)
        assertEquals("42", cursor.primaryKey)
        assertEquals("b", cursor.bookmarkId.value)
        assertEquals(7L, cursor.queryGeneration)
        assertTrue(cursor.descending)
        val boundary = SortCursorCodec.boundary(cursor) as SortBoundary.CreatedAt
        assertEquals(42L, boundary.createdAt)
        assertEquals("b", boundary.id)
    }

    @Test
    fun titleCursorRoundTripsInitialAndSortKeyAndSection() {
        val az = SortCursorCodec.of(SortOrder.TITLE, entity("m", createdAt = 1, title = "Monkey"), 0)
        assertEquals("M\u0001monkey", az.primaryKey)
        val azBoundary = SortCursorCodec.boundary(az) as SortBoundary.Title
        assertEquals(TitleSection.AZ, azBoundary.section)
        assertEquals("M", azBoundary.titleInitial)
        assertEquals("monkey", azBoundary.titleSortKey)

        val hash = SortCursorCodec.of(
            SortOrder.TITLE,
            PagingTestSupport.bookmark("h", "123 abc", 1),
            0,
        )
        assertEquals(TitleSection.HASH, (SortCursorCodec.boundary(hash) as SortBoundary.Title).section)
    }

    @Test
    fun latestIsAfterUsesDescendingCreatedAtThenIdAscending() {
        val cursor = SortCursorCodec.of(SortOrder.LATEST, entity("b", createdAt = 10), 0)
        // Newer-stamp row is before; older-stamp row is after in LATEST (descending).
        assertTrue(SortCursorCodec.isAfter(SortOrder.LATEST, entity("z", createdAt = 5), cursor, false))
        assertFalse(SortCursorCodec.isAfter(SortOrder.LATEST, entity("z", createdAt = 20), cursor, false))
        // Same createdAt -> id ascending tie-break: 'c' > 'b' is after, 'a' < 'b' is before.
        assertTrue(SortCursorCodec.isAfter(SortOrder.LATEST, entity("c", createdAt = 10), cursor, false))
        assertFalse(SortCursorCodec.isAfter(SortOrder.LATEST, entity("a", createdAt = 10), cursor, false))
    }

    @Test
    fun earliestIsAfterUsesAscendingCreatedAt() {
        val cursor = SortCursorCodec.of(SortOrder.EARLIEST, entity("b", createdAt = 10), 0)
        assertTrue(SortCursorCodec.isAfter(SortOrder.EARLIEST, entity("z", createdAt = 11), cursor, false))
        assertFalse(SortCursorCodec.isAfter(SortOrder.EARLIEST, entity("z", createdAt = 9), cursor, false))
        assertTrue(SortCursorCodec.isAfter(SortOrder.EARLIEST, entity("c", createdAt = 10), cursor, false))
    }

    @Test
    fun titleIsAfterPutsHashBucketLastAndOrdersByKeyThenId() {
        val azCursor = SortCursorCodec.of(SortOrder.TITLE, entity("m", 1, "Monkey"), 0)
        // Any `#` row sorts after any A–Z row.
        assertTrue(
            SortCursorCodec.isAfter(
                SortOrder.TITLE,
                PagingTestSupport.bookmark("h", "123", 1),
                azCursor,
                false,
            ),
        )
        // A–Z: 'n' key after 'm' key.
        assertTrue(SortCursorCodec.isAfter(SortOrder.TITLE, entity("a", 1, "Noodle"), azCursor, false))
        assertFalse(SortCursorCodec.isAfter(SortOrder.TITLE, entity("a", 1, "Avocado"), azCursor, false))
    }

    @Test
    fun domainIsAfterUsesSortKeyThenId() {
        val cursor = SortCursorCodec.of(SortOrder.DOMAIN, entity("b", 1, domain = "b.com"), 0)
        assertTrue(SortCursorCodec.isAfter(SortOrder.DOMAIN, entity("z", 1, domain = "c.com"), cursor, false))
        assertFalse(SortCursorCodec.isAfter(SortOrder.DOMAIN, entity("z", 1, domain = "a.com"), cursor, false))
        assertTrue(SortCursorCodec.isAfter(SortOrder.DOMAIN, entity("c", 1, domain = "b.com"), cursor, false))
    }

    @Test
    fun inclusiveStartIncludesTheBoundaryRowItself() {
        val cursor = SortCursorCodec.of(SortOrder.TITLE, entity("m", 1, "Monkey"), 0)
        val same = PagingTestSupport.bookmark("m", "Monkey", 1)
        assertTrue(SortCursorCodec.isAfter(SortOrder.TITLE, same, cursor, inclusive = true))
        assertFalse(SortCursorCodec.isAfter(SortOrder.TITLE, same, cursor, inclusive = false))
    }
}