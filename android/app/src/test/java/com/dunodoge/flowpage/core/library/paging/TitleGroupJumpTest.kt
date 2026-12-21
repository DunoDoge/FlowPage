package com.dunodoge.flowpage.core.library.paging

import androidx.paging.PagingSource
import com.dunodoge.flowpage.core.contracts.BookmarkSummary
import com.dunodoge.flowpage.core.contracts.LibraryQuery
import com.dunodoge.flowpage.core.contracts.SortCursor
import com.dunodoge.flowpage.core.database.BookmarkEntity
import com.dunodoge.flowpage.core.model.SortOrder
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

/**
 * JVM coverage for title A–Z/`#` group jumps (task 5.4 / L13): a jump positions a fresh Pager *at* the
 * group's first row via a keyset cursor — no scanning past earlier groups and no full load.
 */
class TitleGroupJumpTest {

    private val rows: List<BookmarkEntity> = listOf(
        PagingTestSupport.bookmark("a1", "Apple", 1),
        PagingTestSupport.bookmark("a2", "Avocado", 2),
        PagingTestSupport.bookmark("b1", "Banana", 3),
        PagingTestSupport.bookmark("m1", "Mango", 4),
        PagingTestSupport.bookmark("m2", "Monkey", 5),
        PagingTestSupport.bookmark("z1", "Zebra", 6),
        PagingTestSupport.bookmark("h1", "123 abc", 7),
        PagingTestSupport.bookmark("h2", "999 xyz", 8),
    )

    private fun store() = InMemoryKeysetPageStore(rowsProvider = { rows })
    private val query = LibraryQuery(sort = SortOrder.TITLE)

    @Suppress("UNCHECKED_CAST")
    private suspend fun firstPage(seed: SortCursor, size: Int): List<String> {
        val source = KeysetLibraryPagingSource(store(), query, seed, initialInclusive = true)
        val page = source.load(PagingSource.LoadParams.Refresh<SortCursor>(null, size, false))
            as PagingSource.LoadResult.Page<SortCursor, BookmarkSummary>
        return page.data.map { it.id.value }
    }

    @Test
    fun jumpToLetterGroupStartsAtGroupFirstRow() = runTest {
        val mCursor = store().firstCursorOfTitleGroup(query, "M")!!
        val page = firstPage(mCursor, size = 2)
        assertEquals(listOf("m1", "m2"), page)
        assertFalse(page.contains("a1"))
    }

    @Test
    fun jumpToHashGroupStartsAtFirstHashRow() = runTest {
        val hashCursor = store().firstCursorOfTitleGroup(query, "#")!!
        val page = firstPage(hashCursor, size = 1)
        assertEquals(listOf("h1"), page)
    }

    @Test
    fun emptyGroupYieldsNoCursor() = runTest {
        val cursor = store().firstCursorOfTitleGroup(query, "Q")
        assertEquals(null, cursor)
    }
}