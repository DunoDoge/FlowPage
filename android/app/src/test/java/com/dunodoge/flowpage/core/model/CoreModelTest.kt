package com.dunodoge.flowpage.core.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/** Strongly typed ID invariants: equality, inequality and runtime type distinction. */
class IdentityTest {

    @Test
    fun idsWithSameValueAreEqual() {
        assertEquals(BookmarkId("bm-1"), BookmarkId("bm-1"))
        assertNotEquals(BookmarkId("bm-1"), BookmarkId("bm-2"))
    }

    @Test
    fun idTypesAreDistinctEvenWithSameUnderlyingValue() {
        // Same underlying string, different aggregate types must not collide as map keys.
        val distinct: Map<Any, Int> = mapOf(
            BookmarkId("x") to 1,
            FolderId("x") to 2,
            TagId("x") to 3,
        )
        assertEquals(3, distinct.size)
    }

    @Test
    fun blankIdsAreRejected() {
        assertThrows(IllegalArgumentException::class.java) { BookmarkId(" ") }
        assertThrows(IllegalArgumentException::class.java) { FolderId("") }
        assertThrows(IllegalArgumentException::class.java) { TagId("\t") }
        assertThrows(IllegalArgumentException::class.java) { ConnectionId("  ") }
        assertThrows(IllegalArgumentException::class.java) { OperationId("") }
        assertThrows(IllegalArgumentException::class.java) { WriterId(" ") }
        assertThrows(IllegalArgumentException::class.java) { ETag("") }
    }
}

/** VersionStamp total order: modifiedAt -> rev -> writerId (B-05). */
class VersionStampTest {

    private fun stamp(modifiedAt: Long, rev: Long, writer: String) =
        VersionStamp(modifiedAt, rev, WriterId(writer))

    @Test
    fun modifiedAtDominatesOrdering() {
        val earlier = stamp(1_000L, 9L, "zzz")
        val later = stamp(2_000L, 0L, "aaa")
        assertTrue(earlier < later)
        assertTrue(later > earlier)
    }

    @Test
    fun revBreaksTiesWhenModifiedAtEqual() {
        val lowRev = stamp(1_000L, 1L, "zzz")
        val highRev = stamp(1_000L, 2L, "aaa")
        assertTrue(lowRev < highRev)
    }

    @Test
    fun writerIdBreaksTiesWhenModifiedAtAndRevEqual() {
        val writerA = stamp(1_000L, 1L, "aaa")
        val writerZ = stamp(1_000L, 1L, "zzz")
        assertTrue(writerA < writerZ)
        assertTrue(writerZ > writerA)
    }

    @Test
    fun identicalStampsCompareEqual() {
        val a = stamp(1_000L, 3L, "writer")
        val b = stamp(1_000L, 3L, "writer")
        assertEquals(0, a.compareTo(b))
        assertEquals(a, b)
    }

    @Test
    fun sortingProducesDeterministicTotalOrder() {
        val sorted = listOf(
            stamp(1_000L, 1L, "b"),
            stamp(1_000L, 1L, "a"),
            stamp(1_000L, 2L, "a"),
            stamp(2_000L, 0L, "a"),
        ).sorted()

        assertEquals(
            listOf(
                stamp(1_000L, 1L, "a"),
                stamp(1_000L, 1L, "b"),
                stamp(1_000L, 2L, "a"),
                stamp(2_000L, 0L, "a"),
            ),
            sorted,
        )
    }

    @Test
    fun negativeComponentsAreRejected() {
        assertThrows(IllegalArgumentException::class.java) {
            VersionStamp(-1L, 0L, WriterId("w"))
        }
        assertThrows(IllegalArgumentException::class.java) {
            VersionStamp(0L, -1L, WriterId("w"))
        }
    }
}

/** NormalizedUrl boundary validation (single normalization entry point lives in LinkNormalizer). */
class NormalizedUrlTest {

    @Test
    fun acceptsAbsoluteHttpAndHttpsUrls() {
        assertEquals("https://example.com/a", NormalizedUrl.requireValid("https://example.com/a").value)
        assertEquals("http://example.com", NormalizedUrl.requireValid("http://example.com").value)
    }

    @Test
    fun acceptsUppercaseSchemeButPreservesValue() {
        assertEquals("HTTPS://Example.com/x", NormalizedUrl.requireValid("HTTPS://Example.com/x").value)
    }

    @Test
    fun rejectsEmptyAndBlank() {
        assertThrows(IllegalArgumentException::class.java) { NormalizedUrl.requireValid("") }
        assertThrows(IllegalArgumentException::class.java) { NormalizedUrl.requireValid("   ") }
    }

    @Test
    fun rejectsSurroundingWhitespace() {
        assertThrows(IllegalArgumentException::class.java) {
            NormalizedUrl.requireValid(" https://example.com")
        }
    }

    @Test
    fun rejectsMissingOrNonHttpScheme() {
        assertThrows(IllegalArgumentException::class.java) { NormalizedUrl.requireValid("example.com") }
        assertThrows(IllegalArgumentException::class.java) { NormalizedUrl.requireValid("ftp://example.com") }
    }

    @Test
    fun rejectsEmptyHostOrWhitespaceInHost() {
        assertThrows(IllegalArgumentException::class.java) { NormalizedUrl.requireValid("https://") }
        assertThrows(IllegalArgumentException::class.java) { NormalizedUrl.requireValid("https://exa mple.com") }
    }
}

/** Basic domain-model derived values and retention constant. */
class DomainModelTest {

    @Test
    fun bookmarkVersionReflectsComponents() {
        val bookmark = Bookmark(
            id = BookmarkId("bm"),
            url = NormalizedUrl.requireValid("https://example.com"),
            title = "Example",
            folderId = null,
            rev = 3L,
            modifiedAt = 1_000L,
            writerId = WriterId("writer"),
            deletedAt = null,
            purgeAfter = null,
        )
        assertEquals(VersionStamp(1_000L, 3L, WriterId("writer")), bookmark.version)
        assertNotEquals(true, bookmark.isDeleted)
    }

    @Test
    fun rootFolderHasNullParent() {
        val root = Folder(
            id = FolderId("f"),
            parentId = null,
            name = "Root",
            nameKey = "root",
            rev = 0L,
            modifiedAt = 0L,
            writerId = WriterId("w"),
            deletedAt = null,
            purgeAfter = null,
        )
        assertTrue(root.isRoot)
    }

    @Test
    fun softDeleteRetentionIsThirtyDays() {
        assertEquals(30, Retention.SOFT_DELETE_RETENTION_DAYS)
        assertEquals(30L * 24L * 60L * 60L * 1000L, Retention.SOFT_DELETE_RETENTION_MILLIS)
    }
}