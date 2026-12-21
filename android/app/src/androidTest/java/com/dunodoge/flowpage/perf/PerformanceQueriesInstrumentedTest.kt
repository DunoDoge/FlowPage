package com.dunodoge.flowpage.perf

import android.content.Context
import android.util.Log
import androidx.room.Room
import androidx.room.withTransaction
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.dunodoge.flowpage.core.contracts.AppResult
import com.dunodoge.flowpage.core.contracts.BookmarkDraft
import com.dunodoge.flowpage.core.contracts.LibraryFilter
import com.dunodoge.flowpage.core.contracts.LibraryQuery
import com.dunodoge.flowpage.core.contracts.SaveBookmarkOutcome
import com.dunodoge.flowpage.core.database.BookmarkEntity
import com.dunodoge.flowpage.core.database.BookmarkTagEntity
import com.dunodoge.flowpage.core.database.FlowPageDatabase
import com.dunodoge.flowpage.core.database.FolderEntity
import com.dunodoge.flowpage.core.database.ROOT_PARENT_KEY
import com.dunodoge.flowpage.core.database.TagEntity
import com.dunodoge.flowpage.core.library.LibraryWriteCoordinator
import com.dunodoge.flowpage.core.library.RoomLibraryRepository
import com.dunodoge.flowpage.core.model.OperationId
import com.dunodoge.flowpage.core.model.SortOrder
import com.dunodoge.flowpage.core.model.WriterId
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * 14.2 device query performance on real Room/SQLite with the shared 1000-bookmark dataset
 * ([PerformanceDataset]). Measures the common list/filter queries, records `EXPLAIN QUERY PLAN` for
 * the hot queries, and measures save→visible latency at the data layer. Each common query must be
 * ≤ 1000ms (task 14.2) and save→visible ≤ 500ms (task 14.3, data-layer proxy).
 *
 * Result lines are emitted to logcat with tags `PERF_QUERY` / `PERF_PLAN`; the connected-test runner
 * captures per-test logcat under `app/build/outputs/androidTest-results/`.
 */
@RunWith(AndroidJUnit4::class)
class PerformanceQueriesInstrumentedTest {

    private lateinit var database: FlowPageDatabase
    private lateinit var repository: RoomLibraryRepository
    private var seq = 0

    @Before
    fun setUp() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        database = Room.inMemoryDatabaseBuilder(context, FlowPageDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        seedDataset()
        val coordinator = LibraryWriteCoordinator(
            database = database,
            writerId = WriterId(PerformanceDataset.WRITER_ID),
            clock = { PerformanceDataset.BASE_MODIFIED_AT + 1_000_000L },
            idGenerator = { "perf-${seq++}" },
        )
        repository = RoomLibraryRepository(database, coordinator)
    }

    @After
    fun tearDown() {
        database.close()
    }

    private suspend fun seedDataset() {
        val folders = PerformanceDataset.folders()
        val tags = PerformanceDataset.tags()
        val bookmarks = PerformanceDataset.allBookmarks()
        database.withTransaction {
            for (f in folders) {
                database.folderDao().insert(
                    FolderEntity(
                        id = f.id, parentKey = ROOT_PARENT_KEY, name = f.name, nameKey = f.nameKey,
                        rev = 1L, modifiedAt = PerformanceDataset.BASE_MODIFIED_AT, writerId = PerformanceDataset.WRITER_ID,
                        deletedAt = null, purgeAfter = null,
                    ),
                )
            }
            for (t in tags) {
                database.tagDao().insert(
                    TagEntity(
                        id = t.id, name = t.name, nameKey = t.nameKey, rev = 1L,
                        modifiedAt = PerformanceDataset.BASE_MODIFIED_AT, writerId = PerformanceDataset.WRITER_ID,
                    ),
                )
            }
            for (b in bookmarks) {
                database.bookmarkDao().insert(
                    BookmarkEntity(
                        id = b.id, url = b.url, title = b.title, folderId = b.folderId, rev = b.rev,
                        modifiedAt = b.modifiedAt, writerId = PerformanceDataset.WRITER_ID,
                        deletedAt = b.deletedAt, purgeAfter = b.purgeAfter,
                    ),
                )
            }
            database.bookmarkTagDao().insertAll(
                bookmarks.flatMap { b -> b.tagIds.map { BookmarkTagEntity(b.id, it) } },
            )
        }
    }

    private suspend fun measure(name: String, block: suspend () -> Unit) {
        val start = System.nanoTime()
        block()
        val ms = (System.nanoTime() - start) / 1_000_000
        Log.i(TAG, "PERF_QUERY $name ${ms}ms")
        assertTrue("$name took ${ms}ms (>1000ms)", ms <= 1000L)
    }

    private fun explain(label: String, sql: String) {
        database.openHelper.readableDatabase.query("EXPLAIN QUERY PLAN $sql").use { cursor ->
            val detail = cursor.getColumnIndexOrThrow("detail")
            while (cursor.moveToNext()) {
                Log.i(PLAN_TAG, "PERF_PLAN $label: ${cursor.getString(detail)}")
            }
        }
    }

    @Test
    fun queryPerformanceAndPlans() = runBlocking {
        val counts = repository.observeCounts().first()
        assertEquals(PerformanceDataset.ACTIVE_BOOKMARKS, counts.bookmarkCount)
        assertEquals(PerformanceDataset.TRASHED_BOOKMARKS, counts.trashedCount)
        assertEquals(PerformanceDataset.FOLDERS, counts.folderCount)
        assertEquals(PerformanceDataset.TAGS, counts.tagCount)

        explain("activeList", "SELECT * FROM bookmarks WHERE deletedAt IS NULL ORDER BY modifiedAt DESC, id ASC")
        explain("trashList", "SELECT * FROM bookmarks WHERE deletedAt IS NOT NULL ORDER BY modifiedAt DESC, id ASC")
        explain("activePage", "SELECT * FROM bookmarks WHERE deletedAt IS NULL ORDER BY modifiedAt DESC, id ASC LIMIT 50 OFFSET 0")

        measure("activeList") { repository.observeBookmarks(LibraryQuery()).first() }
        measure("trashList") { repository.observeBookmarks(LibraryQuery(filter = LibraryFilter.TRASH)).first() }
        measure("search") { repository.observeBookmarks(LibraryQuery(search = "Bookmark 05")).first() }
        measure("titleSort") { repository.observeBookmarks(LibraryQuery(sort = SortOrder.TITLE)).first() }
        measure("activePage50") { database.bookmarkDao().activePage(50, 0) }
        measure("findByUrl") { repository.findExistingBookmark("https://example.com/bm/0500") }
        measure("counts") { repository.observeCounts().first() }
        measure("tagCounts") { repository.observeTagCounts().first() }
        measure("folderTree") { repository.observeFolders().first() }

        val start = System.nanoTime()
        val saved = repository.saveBookmark(BookmarkDraft("https://example.com/new-perf", "NewPerf"), OperationId("op-new-perf"))
        val created = (saved as AppResult.Success).value as SaveBookmarkOutcome.Created
        val visible = repository.observeBookmarks(LibraryQuery()).first().any { it.id == created.bookmark.id }
        val saveMs = (System.nanoTime() - start) / 1_000_000
        Log.i(TAG, "PERF_QUERY saveToVisible ${saveMs}ms visible=$visible")
        assertTrue("saved bookmark must be visible", visible)
        assertTrue("saveToVisible took ${saveMs}ms (>500ms)", saveMs <= 500L)
    }

    private companion object {
        const val TAG = "PERF_QUERY"
        const val PLAN_TAG = "PERF_PLAN"
    }
}