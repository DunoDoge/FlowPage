package com.dunodoge.flowpage.core.library.paging

import androidx.paging.PagingSource
import com.dunodoge.flowpage.core.contracts.BookmarkSummary
import com.dunodoge.flowpage.core.contracts.LibraryFilter
import com.dunodoge.flowpage.core.contracts.LibraryQuery
import com.dunodoge.flowpage.core.contracts.SortCursor
import com.dunodoge.flowpage.core.database.BookmarkEntity
import com.dunodoge.flowpage.core.database.ReadState
import com.dunodoge.flowpage.core.library.LibraryQueryEngine
import com.dunodoge.flowpage.core.library.sortBookmarks
import com.dunodoge.flowpage.core.model.SortOrder
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

/**
 * Property-style JVM coverage for keyset pagination (task 5.4 / L13). For every sort we page through the
 * whole result under random inserts/deletes and compare against a freshly computed FULL ordered snapshot:
 * the concatenation must equal the snapshot exactly (no duplicates, no omissions). This is the
 * randomized "翻页与插入刷新无重复/遗漏" proof at the algorithm level.
 */
class KeysetPagingPropertyTest {

    private val titlePool = listOf("Apple", "apple", "Banana", "Mango", "Monkey", "Zebra", "123 abc", "!bang", "Cat")
    private val domainPool = listOf("a.com", "b.com", "c.com")

    private fun randomBookmark(random: Random, id: String): BookmarkEntity {
        val title = titlePool[random.nextInt(titlePool.size)]
        return PagingTestSupport.bookmark(
            id = id,
            title = title,
            // Small range forces frequent createdAt ties, exercising the id tie-break cursor.
            createdAt = random.nextLong(0, 15),
            domain = domainPool[random.nextInt(domainPool.size)],
            archived = random.nextInt(6) == 0,
            deleted = random.nextInt(12) == 0,
            readState = if (random.nextBoolean()) ReadState.READ else ReadState.UNREAD,
            starred = random.nextInt(4) == 0,
        )
    }

    @Suppress("UNCHECKED_CAST")
    private suspend fun drain(store: KeysetPageStore, query: LibraryQuery, pageSize: Int): List<String> {
        val source = KeysetLibraryPagingSource(store, query)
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

    private fun expected(rows: List<BookmarkEntity>, sort: SortOrder): List<String> =
        sortBookmarks(LibraryQueryEngine.select(rows, emptyMap(), LibraryQuery(filter = LibraryFilter.ALL)), sort)
            .map { it.id }

    @Test
    fun randomInsertDeleteAlwaysMatchesFullSnapshotForEverySort() = runTest {
        val random = Random(20240521)
        val rows = mutableListOf<BookmarkEntity>()
        var counter = 0
        repeat(40) {
            // Mutate: mostly insert, occasionally delete an existing row (a mid-list disappearance).
            if (rows.isEmpty() || random.nextInt(3) != 0) {
                rows += randomBookmark(random, "b${counter++}")
            } else {
                rows.removeAt(random.nextInt(rows.size))
            }
            val pageSize = 1 + random.nextInt(9)
            for (sort in SortOrder.entries) {
                val ids = drain(InMemoryKeysetPageStore(rowsProvider = { rows }), LibraryQuery(sort = sort), pageSize)
                val snapshot = expected(rows, sort)
                assertEquals("iter page=$pageSize sort=$sort", snapshot, ids)
                assertEquals("no duplicates sort=$sort", ids.size, ids.distinct().size)
                assertEquals("no omissions sort=$sort", snapshot.size, ids.size)
            }
        }
    }

    @Test
    fun rowInsertedAfterFirstPageStaysReachableExactlyOnce() = runTest {
        val backing = (0 until 40).map {
            PagingTestSupport.bookmark("b$it", "Title $it", createdAt = it.toLong())
        }.toMutableList()
        val store = InMemoryKeysetPageStore(rowsProvider = { backing })
        val query = LibraryQuery(sort = SortOrder.LATEST)
        val source = KeysetLibraryPagingSource(store, query)

        @Suppress("UNCHECKED_CAST")
        val first = source.load(PagingSource.LoadParams.Refresh<SortCursor>(null, 10, false))
            as PagingSource.LoadResult.Page<SortCursor, BookmarkSummary>
        val seen = first.data.map { it.id.value }.toMutableList()

        // Insert an older row (sorts after the current page in LATEST) between page loads.
        backing += PagingTestSupport.bookmark("late", "Late Arrival", createdAt = -100)

        var next = first.nextKey
        while (next != null) {
            @Suppress("UNCHECKED_CAST")
            val page = source.load(PagingSource.LoadParams.Append(next, 10, false))
                as PagingSource.LoadResult.Page<SortCursor, BookmarkSummary>
            seen += page.data.map { it.id.value }
            next = page.nextKey
        }

        assertEquals(41, seen.size)
        assertEquals(seen.size, seen.distinct().size)
        assertTrue(seen.contains("late"))
        assertEquals(expected(backing, SortOrder.LATEST), seen)
    }

    @Test
    fun titlePagingKeepsHashBucketLast() = runTest {
        val rows = listOf(
            PagingTestSupport.bookmark("a", "Apple", 1),
            PagingTestSupport.bookmark("h1", "123 abc", 2),
            PagingTestSupport.bookmark("m", "Mango", 3),
            PagingTestSupport.bookmark("h2", "!bang", 4),
            PagingTestSupport.bookmark("z", "Zebra", 5),
        )
        val ids = drain(InMemoryKeysetPageStore(rowsProvider = { rows }), LibraryQuery(sort = SortOrder.TITLE), 2)
        // A–Z first (apple < mango < zebra), then the `#` bucket ordered by sort key ("!bang" < "123 abc").
        assertEquals(listOf("a", "m", "z", "h2", "h1"), ids)
        assertFalse(ids.take(3).contains("h1"))
    }
}