package com.dunodoge.flowpage.core.library

import android.content.Context
import androidx.paging.PagingSource
import androidx.room.Room
import androidx.room.withTransaction
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.dunodoge.flowpage.core.contracts.BookmarkSummary
import com.dunodoge.flowpage.core.contracts.LibraryQuery
import com.dunodoge.flowpage.core.contracts.SortCursor
import com.dunodoge.flowpage.core.database.BookmarkBodyIndexEntity
import com.dunodoge.flowpage.core.database.BookmarkEntity
import com.dunodoge.flowpage.core.database.BodyIndexState
import com.dunodoge.flowpage.core.database.FlowPageDatabase
import com.dunodoge.flowpage.core.database.ReadState
import com.dunodoge.flowpage.core.library.paging.KeysetLibraryPagingSource
import com.dunodoge.flowpage.core.library.paging.LibraryPagingSql
import com.dunodoge.flowpage.core.library.paging.RoomKeysetPageStore
import com.dunodoge.flowpage.core.library.paging.TitleSection
import com.dunodoge.flowpage.core.model.SortOrder
import com.dunodoge.flowpage.core.text.BookmarkSortKeys
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Real Room/SQLite device verification for keyset pagination (task 5.4, L13/L30).
 *
 * - 1000 bookmarks: continuous scrolling over every sort returns every row exactly once in total order
 *   (no duplicates/omissions) — the SQL keyset matches the in-memory total order.
 * - Body substring search is pushed down but keeps the cursor order intact.
 * - `EXPLAIN QUERY PLAN` for each sort's page SQL uses an index and is never a bare `SCAN bookmarks`
 *   (full table scan).
 */
@RunWith(AndroidJUnit4::class)
class LibraryPagingInstrumentedTest {

    private lateinit var database: FlowPageDatabase
    private lateinit var store: RoomKeysetPageStore
    private val all = ArrayList<BookmarkEntity>()

    @Before
    fun setUp() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        database = Room.inMemoryDatabaseBuilder(context, FlowPageDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        seed()
        store = RoomKeysetPageStore(database)
    }

    @After
    fun tearDown() {
        database.close()
    }

    private suspend fun seed() = database.withTransaction {
        val domains = listOf("a.com", "b.com", "c.com", "d.com")
        for (i in 0 until 1000) {
            val title = when {
                i % 11 == 0 -> "${i} boring"
                i % 7 == 0 -> "!symbol $i"
                else -> "Title ${i.toString().padStart(4, '0')}"
            }
            val url = "https://${domains[i % domains.size]}/$i"
            val keys = BookmarkSortKeys.of(title, url)
            val entity = BookmarkEntity(
                id = "b${i.toString().padStart(4, '0')}",
                url = url,
                title = title,
                folderId = if (i % 3 == 0) "f1" else null,
                rev = 1,
                modifiedAt = i.toLong(),
                writerId = "w",
                deletedAt = if (i % 50 == 0) 900L else null,
                purgeAfter = null,
                readState = if (i % 2 == 0) ReadState.UNREAD else ReadState.READ,
                starred = i % 5 == 0,
                archived = i % 25 == 0,
                titleInitial = keys.titleInitial,
                titleSortKey = keys.titleSortKey,
                domainSortKey = keys.domainSortKey,
                // Force 3-way createdAt ties so the id tie-break cursor is exercised.
                createdAt = (i / 3).toLong(),
            )
            database.bookmarkDao().insert(entity)
            all += entity
        }
        // Index a body term on a subset so body pushdown has real hits.
        for (i in 0 until 1000 step 10) {
            database.bookmarkBodyIndexDao().upsert(
                BookmarkBodyIndexEntity(
                    bookmarkId = "b${i.toString().padStart(4, '0')}",
                    bodyText = "the hidden needle number $i",
                    searchText = "the hidden needle number $i",
                    snapshotHash = "h$i",
                    indexState = BodyIndexState.READY,
                ),
            )
        }
    }

    @Suppress("UNCHECKED_CAST")
    private suspend fun drain(query: LibraryQuery, pageSize: Int): List<String> {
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

    private fun expected(query: LibraryQuery): List<String> =
        sortBookmarks(LibraryQueryEngine.select(all, emptyMap(), query), query.sort).map { it.id }

    @Test
    fun everySortPagesThousandRowsWithNoDuplicatesOrOmissions() = runBlocking {
        for (sort in SortOrder.entries) {
            val query = LibraryQuery(sort = sort)
            val ids = drain(query, pageSize = 50)
            val snapshot = expected(query)
            assertEquals("sort=$sort size", snapshot.size, ids.size)
            assertEquals("sort=$sort no duplicates", ids.size, ids.distinct().size)
            assertEquals("sort=$sort total order", snapshot, ids)
        }
    }

    @Test
    fun bodySubstringSearchIsPushedDownAndKeepsOrder() = runBlocking {
        val query = LibraryQuery(search = "needle", sort = SortOrder.TITLE)
        val ids = drain(query, pageSize = 20)
        val snapshot = expectedBodyAware(query)
        assertEquals(snapshot, ids)
        assertEquals(ids.size, ids.distinct().size)
        assertTrue("expected body-only hits", ids.isNotEmpty())
    }

    /** Expected ids for a body keyword: metadata has no "needle", so only the indexed body rows match. */
    private fun expectedBodyAware(query: LibraryQuery): List<String> {
        val keyword = query.search!!.trim()
        val bodyHits = all.filter { it.id.removePrefix("b").toInt() % 10 == 0 }.map { it.id }.toSet()
        return sortBookmarks(LibraryQueryEngine.select(all, emptyMap(), query, bodyHits), query.sort).map { it.id }
    }

    @Test
    fun everySortPageQueryUsesAnIndexNotAFullTableScan() {
        val plans = LinkedHashMap<String, List<String>>()
        for (sort in SortOrder.entries) {
            val part = LibraryPagingSql.page(LibraryQuery(sort = sort), null, 50)
            plans["$sort"] = explain(part.sql, part.args)
        }
        // TITLE is two index sections; prove both are index-driven.
        val az = LibraryPagingSql.page(LibraryQuery(sort = SortOrder.TITLE), null, 50, false, TitleSection.AZ)
        val hash = LibraryPagingSql.page(LibraryQuery(sort = SortOrder.TITLE), null, 50, false, TitleSection.HASH)
        plans["TITLE_AZ"] = explain(az.sql, az.args)
        plans["TITLE_HASH"] = explain(hash.sql, hash.args)

        for ((label, details) in plans) {
            assertTrue("$label must use an index: $details", details.any { it.contains("USING INDEX") })
            assertTrue(
                "$label must not full-scan the table: $details",
                details.none { it.trim() == "SCAN bookmarks" },
            )
        }
    }

    private fun explain(sql: String, args: List<Any>): List<String> {
        val details = mutableListOf<String>()
        database.openHelper.readableDatabase.query("EXPLAIN QUERY PLAN $sql", args.toTypedArray()).use { cursor ->
            val idx = cursor.getColumnIndexOrThrow("detail")
            while (cursor.moveToNext()) details += cursor.getString(idx)
        }
        return details
    }
}