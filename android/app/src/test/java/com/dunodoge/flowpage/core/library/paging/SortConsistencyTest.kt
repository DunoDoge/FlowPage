package com.dunodoge.flowpage.core.library.paging

import androidx.paging.PagingSource
import com.dunodoge.flowpage.core.contracts.BookmarkSummary
import com.dunodoge.flowpage.core.contracts.LibraryQuery
import com.dunodoge.flowpage.core.contracts.SortCursor
import com.dunodoge.flowpage.core.database.BookmarkEntity
import com.dunodoge.flowpage.core.library.sortBookmarks
import com.dunodoge.flowpage.core.model.SortOrder
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Cross-engine total-order parity (task 5.4 fix, L13). The in-memory [sortBookmarks] and the SQL keyset
 * (`LibraryPagingSql.orderBy` + boundary, mirrored here by [sqlOrder]) MUST produce exactly the same
 * sequence under fixed ties — including the `createdAt == 0` boundary that broke the device test. The
 * reference comparator [sqlOrder] encodes the SQL `ORDER BY` columns directly (raw `createdAt`, never a
 * `modifiedAt` fallback), so this test fails if either side ever re-introduces the divergence.
 */
class SortConsistencyTest {

    private fun bookmark(
        id: String,
        title: String,
        createdAt: Long,
        modifiedAt: Long = createdAt,
        domain: String = "a.com",
    ): BookmarkEntity {
        val first = title.trim().firstOrNull()?.lowercaseChar()
        val initial = if (first != null && first in 'a'..'z') first.uppercase().toString() else "#"
        return BookmarkEntity(
            id = id,
            url = "https://$domain/$id",
            title = title,
            folderId = null,
            rev = 1,
            modifiedAt = modifiedAt,
            writerId = "w",
            deletedAt = null,
            purgeAfter = null,
            titleInitial = initial,
            titleSortKey = title.trim().lowercase(),
            domainSortKey = domain,
            createdAt = createdAt,
        )
    }

    /** Reference model of the SQL `ORDER BY` per sort (raw `createdAt`; no modifiedAt fallback). */
    private fun sqlOrder(sort: SortOrder): Comparator<BookmarkEntity> = when (sort) {
        SortOrder.LATEST -> compareByDescending<BookmarkEntity> { it.createdAt }.thenBy { it.id }
        SortOrder.EARLIEST -> compareBy<BookmarkEntity> { it.createdAt }.thenBy { it.id }
        SortOrder.TITLE -> compareBy<BookmarkEntity> { if (it.titleInitial == "#") 1 else 0 }
            .thenBy { it.titleInitial }
            .thenBy { it.titleSortKey }
            .thenBy { it.id }
        SortOrder.DOMAIN -> compareBy<BookmarkEntity> { it.domainSortKey }.thenBy { it.id }
    }

    @Suppress("UNCHECKED_CAST")
    private suspend fun drain(rows: List<BookmarkEntity>, sort: SortOrder, pageSize: Int): List<String> {
        val source = KeysetLibraryPagingSource(InMemoryKeysetPageStore(rowsProvider = { rows }), LibraryQuery(sort = sort))
        val out = ArrayList<String>()
        var result = source.load(PagingSource.LoadParams.Refresh<SortCursor>(null, pageSize, false))
        var page = result as PagingSource.LoadResult.Page<SortCursor, BookmarkSummary>
        out += page.data.map { it.id.value }
        var next = page.nextKey
        while (next != null) {
            result = source.load(PagingSource.LoadParams.Append(next, pageSize, false))
            page = result as PagingSource.LoadResult.Page<SortCursor, BookmarkSummary>
            out += page.data.map { it.id.value }
            next = page.nextKey
        }
        return out
    }

    private val tiedRows = listOf(
        bookmark("a1", "Apple", createdAt = 10, domain = "a.com"),
        bookmark("a2", "Apple", createdAt = 10, domain = "b.com"),
        bookmark("m1", "Mango", createdAt = 10, domain = "b.com"),
        bookmark("b1", "Banana", createdAt = 0, modifiedAt = 100, domain = "a.com"),
        bookmark("b2", "Avocado", createdAt = 0, modifiedAt = 50, domain = "c.com"),
        bookmark("z1", "Zebra", createdAt = 20, domain = "a.com"),
        bookmark("h1", "123 abc", createdAt = 5, domain = "c.com"),
        bookmark("h2", "999 xyz", createdAt = 5, domain = "c.com"),
        bookmark("h3", "!bang", createdAt = 5, domain = "c.com"),
    )

    @Test
    fun inMemoryAndSqlTotalOrderAgreeUnderFixedTiesForAllSorts() = runTest {
        for (sort in SortOrder.entries) {
            val reference = tiedRows.sortedWith(sqlOrder(sort)).map { it.id }

            // In-memory list order == SQL ORDER BY model.
            assertEquals("sort=$sort memory==sql", reference, sortBookmarks(tiedRows, sort).map { it.id })

            // Keyset paging emitted in the same total order (small pages exercise the boundary).
            val paged = drain(tiedRows, sort, pageSize = 2)
            assertEquals("sort=$sort paged==sql", reference, paged)
            assertEquals("sort=$sort no duplicates", paged.size, paged.distinct().size)
            assertEquals("sort=$sort no omissions", tiedRows.size, paged.size)
        }
    }

    @Test
    fun zeroCreatedAtBoundaryKeepsMemoryAndSqlInLockStep() = runTest {
        // All-zero-createdAt group with different modifiedAt: neither engine may fall back to modifiedAt.
        val rows = listOf(
            bookmark("p", "Pear", createdAt = 0, modifiedAt = 900, domain = "a.com"),
            bookmark("q", "Quince", createdAt = 0, modifiedAt = 100, domain = "b.com"),
            bookmark("r", "Raspberry", createdAt = 3, modifiedAt = 1, domain = "a.com"),
        )
        for (sort in listOf(SortOrder.LATEST, SortOrder.EARLIEST)) {
            val reference = rows.sortedWith(sqlOrder(sort)).map { it.id }
            assertEquals("sort=$sort memory==sql at 0", reference, sortBookmarks(rows, sort).map { it.id })
            assertEquals("sort=$sort paged==sql at 0", reference, drain(rows, sort, pageSize = 1))
        }
        // LATEST: r(3) first, p/q tie at 0 -> id asc => p,q (a modifiedAt fallback would give q,p).
        assertEquals(listOf("r", "p", "q"), sortBookmarks(rows, SortOrder.LATEST).map { it.id })
    }
}