package com.dunodoge.flowpage.core.library

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.dunodoge.flowpage.core.contracts.BookmarkDraft
import com.dunodoge.flowpage.core.contracts.LibraryCounts
import com.dunodoge.flowpage.core.contracts.LibraryFilter
import com.dunodoge.flowpage.core.contracts.LibraryQuery
import com.dunodoge.flowpage.core.contracts.LibraryViewCounts
import com.dunodoge.flowpage.core.contracts.getOrNull
import com.dunodoge.flowpage.core.database.BookmarkEntity
import com.dunodoge.flowpage.core.database.BookmarkTagEntity
import com.dunodoge.flowpage.core.database.FlowPageDatabase
import com.dunodoge.flowpage.core.database.ReadState
import com.dunodoge.flowpage.core.database.TagEntity
import com.dunodoge.flowpage.core.model.FolderId
import com.dunodoge.flowpage.core.model.NameKey
import com.dunodoge.flowpage.core.model.OperationId
import com.dunodoge.flowpage.core.model.SortOrder
import com.dunodoge.flowpage.core.model.TagId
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
 * Real Room/SQLite integration for the collection query (task 5.1, L01/L02/L05/L06). Seeds rows with
 * business state directly through the DAOs (the foundation save API does not expose read/star/archive),
 * then asserts the production [RoomLibraryRepository] returns exactly the smart-view / folder / tag /
 * keyword results and real per-view counts. Also proves pending sync (outbox) rows never leak into the
 * list. Runs on-device/emulator (instrumented); requires an Android target.
 */
@RunWith(AndroidJUnit4::class)
class LibraryQueryDaoInstrumentedTest {

    private lateinit var database: FlowPageDatabase
    private lateinit var repository: RoomLibraryRepository

    private val f1 = FolderId("f1")
    private val f2 = FolderId("f2")
    private val workTag = TagId("t-work")
    private val homeTag = TagId("t-home")

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        database = Room.inMemoryDatabaseBuilder(context, FlowPageDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        val coordinator = LibraryWriteCoordinator(
            database = database,
            writerId = WriterId("w"),
            clock = { 1_000L },
            idGenerator = { "gen-${System.nanoTime()}" },
        )
        repository = RoomLibraryRepository(database, coordinator)
    }

    @After
    fun tearDown() {
        database.close()
    }

    private fun entity(
        id: String,
        title: String,
        url: String,
        folder: FolderId?,
        readState: ReadState,
        starred: Boolean,
        archived: Boolean,
        deleted: Boolean,
        summary: String? = null,
        note: String? = null,
        modifiedAt: Long = 0,
    ): BookmarkEntity = BookmarkEntity(
        id = id,
        url = url,
        title = title,
        folderId = folder?.value,
        rev = 1,
        modifiedAt = modifiedAt,
        writerId = "w",
        deletedAt = if (deleted) 900L else null,
        purgeAfter = null,
        summary = summary,
        note = note,
        readState = readState,
        starred = starred,
        archived = archived,
        // First-collected stamp doubles as the ordering key for LATEST/EARLIEST (task 5.4 fix); the
        // fixtures below express order through `modifiedAt`, so pin createdAt to it (no sort-time fallback).
        createdAt = modifiedAt,
    )

    private fun seedBookmarksAndTags() = runBlocking {
        database.bookmarkDao().insert(
            entity(
                "b1", "Alpha", "https://a.example/1", f1, ReadState.UNREAD, starred = false,
                archived = false, deleted = false, summary = "project alpha overview", modifiedAt = 100,
            ),
        )
        database.bookmarkDao().insert(
            entity(
                "b2", "Beta", "https://b.example/2", f1, ReadState.READ, starred = true,
                archived = false, deleted = false, note = "important note", modifiedAt = 200,
            ),
        )
        database.bookmarkDao().insert(
            entity(
                "b3", "Gamma", "https://c.example/3", f2, ReadState.UNREAD, starred = false,
                archived = true, deleted = false, summary = "archived note", modifiedAt = 300,
            ),
        )
        database.bookmarkDao().insert(
            entity(
                "b4", "Delta", "https://d.example/4", null, ReadState.READ, starred = false,
                archived = false, deleted = true, modifiedAt = 400,
            ),
        )
        database.tagDao().insert(TagEntity(workTag.value, "work", NameKey.of("work"), 1, 1, "w"))
        database.tagDao().insert(TagEntity(homeTag.value, "home", NameKey.of("home"), 1, 1, "w"))
        database.bookmarkTagDao().insertAll(
            listOf(
                BookmarkTagEntity("b1", workTag.value),
                BookmarkTagEntity("b2", homeTag.value),
                BookmarkTagEntity("b3", workTag.value),
            ),
        )
    }

    private fun ids(query: LibraryQuery): List<String> =
        runBlocking { repository.observeBookmarks(query).first().map { it.id.value } }

    @Test
    fun smartViewsReturnCorrectRanges() {
        seedBookmarksAndTags()
        assertEquals(listOf("b2", "b1"), ids(LibraryQuery(filter = LibraryFilter.ALL)))
        assertEquals(listOf("b1"), ids(LibraryQuery(filter = LibraryFilter.UNREAD)))
        assertEquals(listOf("b2"), ids(LibraryQuery(filter = LibraryFilter.STARRED)))
        assertEquals(listOf("b3"), ids(LibraryQuery(filter = LibraryFilter.ARCHIVED)))
        assertEquals(listOf("b4"), ids(LibraryQuery(filter = LibraryFilter.TRASH)))
    }

    @Test
    fun folderTagKeywordComposeAsIntersection() {
        seedBookmarksAndTags()
        assertEquals(listOf("b2", "b1"), ids(LibraryQuery(filter = LibraryFilter.ALL, folderId = f1)))
        assertEquals(listOf("b1"), ids(LibraryQuery(filter = LibraryFilter.ALL, tagId = workTag)))
        assertEquals(listOf("b1"), ids(LibraryQuery(filter = LibraryFilter.ALL, search = "project")))
        assertEquals(listOf("b2"), ids(LibraryQuery(filter = LibraryFilter.ALL, search = "important")))
        assertEquals(
            listOf("b2"),
            ids(LibraryQuery(filter = LibraryFilter.ALL, folderId = f1, tagId = homeTag, search = "beta")),
        )
        assertTrue(ids(LibraryQuery(filter = LibraryFilter.ALL, search = "no-such")).isEmpty())
    }

    @Test
    fun viewCountsAreRealPerViewNumbersFromRoom() {
        seedBookmarksAndTags()
        val counts = runBlocking { repository.observeViewCounts(LibraryQuery(filter = LibraryFilter.ALL)).first() }
        assertEquals(LibraryViewCounts(all = 2, unread = 1, starred = 1, archived = 1, trash = 1), counts)
    }

    @Test
    fun queryScopedCountsMatchRowsAndTotals() {
        seedBookmarksAndTags()
        val counts: LibraryCounts = runBlocking {
            repository.observeLibraryCounts(LibraryQuery(filter = LibraryFilter.ALL)).first()
        }
        assertEquals(2, counts.bookmarkCount)
        assertEquals(0, counts.trashedCount)
        assertEquals(2, counts.tagCount)

        val trashCounts = runBlocking {
            repository.observeLibraryCounts(LibraryQuery(filter = LibraryFilter.TRASH)).first()
        }
        assertEquals(0, trashCounts.bookmarkCount)
        assertEquals(1, trashCounts.trashedCount)
    }

    @Test
    fun pendingSyncRowsNeverLeakIntoTheList() = runBlocking {
        // Force outbox writes so pending (unsynced) sync intents exist alongside the committed row.
        val authorized = LibraryWriteCoordinator(
            database = database,
            writerId = WriterId("w"),
            clock = { 1_000L },
            idGenerator = { "gen-${System.nanoTime()}" },
            authorizedConnections = { listOf(com.dunodoge.flowpage.core.model.ConnectionId("c1")) },
        )
        val authorizedRepository = RoomLibraryRepository(database, authorized)
        authorizedRepository.saveBookmark(
            BookmarkDraft("https://example.com/staged", "Staged"),
            OperationId("save-1"),
        ).getOrNull()

        assertTrue(database.outboxDao().all().isNotEmpty())
        // The list is built only from committed bookmark rows; the staged outbox row adds no phantom entry.
        val listed = authorizedRepository.observeBookmarks(LibraryQuery(filter = LibraryFilter.ALL)).first()
        assertEquals(1, listed.size)
        assertEquals("https://example.com/staged", listed.single().url.value)
    }
}