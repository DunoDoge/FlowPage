package com.dunodoge.flowpage.core.library.paging

import androidx.paging.PagingSource
import com.dunodoge.flowpage.core.contracts.LibraryQuery
import com.dunodoge.flowpage.core.contracts.SortCursor
import com.dunodoge.flowpage.core.database.BookmarkEntity
import com.dunodoge.flowpage.core.library.sortBookmarks
import com.dunodoge.flowpage.core.model.SortOrder
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * JVM coverage for [KeysetLibraryPagingSource] (task 5.4, L13/L27): continuous scrolling covers every
 * row exactly once in total order, and a stale cursor/page generation yields `LoadResult.Invalid` so old
 * results never get appended to a new condition set.
 */
class KeysetLibraryPagingSourceTest {

    private val rows: List<BookmarkEntity> = (0 until 125).map { i ->
        PagingTestSupport.bookmark(
            id = "b${i.toString().padStart(3, '0')}",
            title = "Title ${i.toString().padStart(3, '0')}",
            createdAt = if (i % 2 == 0) (i.toLong() * 7) else (5000L - i),
            domain = "h${i % 5}.com",
        )
    }

    private fun store(reportGeneration: Long = 0): InMemoryKeysetPageStore =
        InMemoryKeysetPageStore(rowsProvider = { rows }, reportGeneration = reportGeneration)

    private fun source(query: LibraryQuery, store: KeysetPageStore = store()): KeysetLibraryPagingSource =
        KeysetLibraryPagingSource(store, query)

    @Suppress("UNCHECKED_CAST")
    private suspend fun drain(source: KeysetLibraryPagingSource, pageSize: Int): List<String> {
        val out = ArrayList<String>()
        var result = source.load(PagingSource.LoadParams.Refresh<SortCursor>(null, pageSize, false))
        var page = result as PagingSource.LoadResult.Page<SortCursor, com.dunodoge.flowpage.core.contracts.BookmarkSummary>
        out += page.data.map { it.id.value }
        var next = page.nextKey
        while (next != null) {
            result = source.load(PagingSource.LoadParams.Append(next, pageSize, false))
            page = result as PagingSource.LoadResult.Page<SortCursor, com.dunodoge.flowpage.core.contracts.BookmarkSummary>
            out += page.data.map { it.id.value }
            next = page.nextKey
        }
        return out
    }

    @Test
    fun everySortScrollsEveryRowOnceInTotalOrder() = runTest {
        for (sort in SortOrder.entries) {
            val query = LibraryQuery(sort = sort)
            val ids = drain(source(query), pageSize = 17)
            val expected = sortBookmarks(rows, sort).map { it.id }
            assertEquals("sort=$sort", expected, ids)
            assertEquals("sort=$sort must not duplicate", ids.size, ids.distinct().size)
            assertEquals("sort=$sort must not miss", rows.size, ids.size)
        }
    }

    @Test
    fun refreshThenAppendNeverOverlaps() = runTest {
        val src = source(LibraryQuery(sort = SortOrder.LATEST))
        val first = src.load(PagingSource.LoadParams.Refresh<SortCursor>(null, 50, false))
            as PagingSource.LoadResult.Page<SortCursor, com.dunodoge.flowpage.core.contracts.BookmarkSummary>
        val next = first.nextKey!!
        val second = src.load(PagingSource.LoadParams.Append(next, 50, false))
            as PagingSource.LoadResult.Page<SortCursor, com.dunodoge.flowpage.core.contracts.BookmarkSummary>
        assertTrue(first.data.map { it.id }.intersect(second.data.map { it.id }.toSet()).isEmpty())
    }

    @Test
    fun staleCursorGenerationReturnsInvalid() = runTest {
        val query = LibraryQuery(sort = SortOrder.LATEST, queryGeneration = 3)
        val staleKey = SortCursorCodec.of(SortOrder.LATEST, rows.first(), generation = 2)
        val result = source(query).load(PagingSource.LoadParams.Append(staleKey, 20, false))
        assertTrue(result is PagingSource.LoadResult.Invalid<*, *>)
    }

    @Test
    fun stalePageGenerationReturnsInvalid() = runTest {
        val query = LibraryQuery(sort = SortOrder.LATEST, queryGeneration = 3)
        // Store that reports an older generation than the captured query.
        val staleStore = InMemoryKeysetPageStore(rowsProvider = { rows }, reportGeneration = 2)
        val result = source(query, staleStore).load(PagingSource.LoadParams.Refresh<SortCursor>(null, 20, false))
        assertTrue(result is PagingSource.LoadResult.Invalid<*, *>)
    }

    @Test
    fun storeFailureSurfacesAsErrorNotNullAsEmpty() = runTest {
        val throwing = object : KeysetPageStore {
            override suspend fun loadPage(query: LibraryQuery, cursor: SortCursor?, limit: Int, inclusive: Boolean) =
                throw IllegalStateException("boom")

            override suspend fun firstCursorOfTitleGroup(query: LibraryQuery, initial: String): SortCursor? = null
        }
        val result = source(LibraryQuery(), throwing).load(PagingSource.LoadParams.Refresh<SortCursor>(null, 20, false))
        assertTrue(result is PagingSource.LoadResult.Error<*, *>)
    }

    @Test
    fun emptyResultIsEmptyPageWithNoNextKey() = runTest {
        val emptyStore = InMemoryKeysetPageStore(rowsProvider = { emptyList() })
        val result = source(LibraryQuery(), emptyStore).load(PagingSource.LoadParams.Refresh<SortCursor>(null, 20, false))
            as PagingSource.LoadResult.Page<SortCursor, com.dunodoge.flowpage.core.contracts.BookmarkSummary>
        assertTrue(result.data.isEmpty())
        assertEquals(null, result.nextKey)
    }
}