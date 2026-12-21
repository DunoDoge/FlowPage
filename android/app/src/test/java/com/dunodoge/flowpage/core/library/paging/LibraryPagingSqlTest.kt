package com.dunodoge.flowpage.core.library.paging

import com.dunodoge.flowpage.core.contracts.LibraryFilter
import com.dunodoge.flowpage.core.contracts.LibraryQuery
import com.dunodoge.flowpage.core.model.FolderId
import com.dunodoge.flowpage.core.model.SortOrder
import com.dunodoge.flowpage.core.model.TagId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * JVM coverage for [LibraryPagingSql] (task 5.4): the built statements push every filter down, use the
 * index-matching ORDER BY, and add the correct strict/inclusive keyset boundary for each sort — i.e. the
 * literal SQL that proves pagination is index-driven and never an OFFSET/full-scan.
 */
class LibraryPagingSqlTest {

    private fun cursor(sort: SortOrder, id: String = "b", createdAt: Long = 100, title: String = "Mango") =
        SortCursorCodec.of(
            sort,
            PagingTestSupport.bookmark(id, title, createdAt, domain = "z.com"),
            0,
        )

    @Test
    fun latestFirstPageHasViewFilterIndexOrderAndLimit() {
        val part = LibraryPagingSql.page(LibraryQuery(sort = SortOrder.LATEST), cursor = null, limit = 50)
        assertTrue(part.sql.contains("FROM bookmarks WHERE"))
        assertTrue(part.sql.contains("deletedAt IS NULL AND archived = 0"))
        assertTrue(part.sql.contains("ORDER BY createdAt DESC, id ASC"))
        assertTrue(part.sql.contains("LIMIT ?"))
        assertEquals(listOf<Any>(50L), part.args)
    }

    @Test
    fun everySmartViewUsesItsExactScope() {
        fun where(view: LibraryFilter): String = LibraryPagingSql.page(LibraryQuery(filter = view), null, 10).sql
        assertTrue(where(LibraryFilter.UNREAD).contains("readState = 'UNREAD'"))
        assertTrue(where(LibraryFilter.STARRED).contains("starred = 1"))
        assertTrue(where(LibraryFilter.ARCHIVED).contains("deletedAt IS NULL AND archived = 1"))
        assertTrue(where(LibraryFilter.TRASH).contains("deletedAt IS NOT NULL"))
    }

    @Test
    fun folderAndTagPushDownAsBoundParameters() {
        val folder = LibraryPagingSql.page(LibraryQuery(folderId = FolderId("f1")), null, 10)
        assertTrue(folder.sql.contains("folderId = ?"))
        assertTrue(folder.args.contains("f1"))

        val tag = LibraryPagingSql.page(LibraryQuery(tagId = TagId("t1")), null, 10)
        assertTrue(tag.sql.contains("id IN (SELECT bookmarkId FROM bookmark_tags WHERE tagId = ?)"))
        assertTrue(tag.args.contains("t1"))
    }

    @Test
    fun keywordPushesMetadataOrBodySubstringWithFiveBindArgs() {
        val part = LibraryPagingSql.page(LibraryQuery(search = "Hello"), null, 10)
        assertTrue(part.sql.contains("title LIKE ? ESCAPE '\\'"))
        assertTrue(part.sql.contains("bookmark_body_index"))
        // 4 metadata columns + 1 body index = 5 escaped substring binds (plus the trailing LIMIT).
        val stringArgs = part.args.filterIsInstance<String>()
        assertEquals(5, stringArgs.size)
        assertEquals(4, stringArgs.count { it == "%Hello%" })
        assertEquals(1, stringArgs.count { it == "%hello%" })
    }

    @Test
    fun latestKeysetBoundaryStrictAndInclusive() {
        val strict = LibraryPagingSql.page(LibraryQuery(sort = SortOrder.LATEST), cursor(SortOrder.LATEST), 50)
        assertTrue(strict.sql.contains("(createdAt < ? OR (createdAt = ? AND id > ?))"))
        assertEquals(100L, strict.args[0])
        assertEquals(100L, strict.args[1])
        assertEquals("b", strict.args[2])

        val inclusive = LibraryPagingSql.page(
            LibraryQuery(sort = SortOrder.LATEST), cursor(SortOrder.LATEST), 50, inclusive = true,
        )
        assertTrue(inclusive.sql.contains("id >= ?"))
    }

    @Test
    fun earliestKeysetUsesAscendingBoundary() {
        val part = LibraryPagingSql.page(LibraryQuery(sort = SortOrder.EARLIEST), cursor(SortOrder.EARLIEST), 50)
        assertTrue(part.sql.contains("(createdAt > ? OR (createdAt = ? AND id > ?))"))
    }

    @Test
    fun titleKeysetUsesRowValueComparison() {
        val part = LibraryPagingSql.page(LibraryQuery(sort = SortOrder.TITLE), cursor(SortOrder.TITLE), 50)
        assertTrue(part.sql.contains("(titleInitial, titleSortKey, id) > (?, ?, ?)"))
        assertEquals("M", part.args[0])
        assertEquals("mango", part.args[1])
    }

    @Test
    fun domainKeysetUsesRowValueComparison() {
        val part = LibraryPagingSql.page(LibraryQuery(sort = SortOrder.DOMAIN), cursor(SortOrder.DOMAIN), 50)
        assertTrue(part.sql.contains("(domainSortKey, id) > (?, ?)"))
        assertEquals("z.com", part.args[0])
    }

    @Test
    fun titleSectionsPartitionAzBeforeHash() {
        val az = LibraryPagingSql.page(LibraryQuery(sort = SortOrder.TITLE), null, 50, false, TitleSection.AZ)
        assertTrue(az.sql.contains("titleInitial <> '#'"))
        val hash = LibraryPagingSql.page(LibraryQuery(sort = SortOrder.TITLE), null, 50, false, TitleSection.HASH)
        assertTrue(hash.sql.contains("titleInitial = '#'"))
    }

    @Test
    fun titleGroupFirstIsLimitOneOrderedByTitleIndex() {
        val part = LibraryPagingSql.titleGroupFirst(LibraryQuery(sort = SortOrder.TITLE), "M")
        assertTrue(part.sql.contains("titleInitial = ?"))
        assertTrue(part.sql.contains("ORDER BY titleInitial ASC, titleSortKey ASC, id ASC LIMIT 1"))
        assertEquals("M", part.args.last())
    }

    @Test
    fun orderByMatchesExportedIndexes() {
        assertEquals("createdAt DESC, id ASC", LibraryPagingSql.orderBy(SortOrder.LATEST))
        assertEquals("createdAt ASC, id ASC", LibraryPagingSql.orderBy(SortOrder.EARLIEST))
        assertEquals("titleInitial ASC, titleSortKey ASC, id ASC", LibraryPagingSql.orderBy(SortOrder.TITLE))
        assertEquals("domainSortKey ASC, id ASC", LibraryPagingSql.orderBy(SortOrder.DOMAIN))
    }
}