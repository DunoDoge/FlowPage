package com.dunodoge.flowpage.core.library

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.dunodoge.flowpage.core.contracts.BookmarkSummary
import com.dunodoge.flowpage.core.contracts.LibraryFilter
import com.dunodoge.flowpage.core.contracts.LibraryQuery
import com.dunodoge.flowpage.core.database.BookmarkBodyIndexEntity
import com.dunodoge.flowpage.core.database.BookmarkEntity
import com.dunodoge.flowpage.core.database.BodyIndexState
import com.dunodoge.flowpage.core.database.FlowPageDatabase
import com.dunodoge.flowpage.core.database.ReadState
import com.dunodoge.flowpage.core.model.WriterId
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.util.Locale

/**
 * Real Room/SQLite integration for body search (task 5.3 / L10/L11/L12). Seeds bookmarks plus
 * `bookmark_body_index` rows directly (the snapshot→text provider arrives with 7.x) and asserts the
 * production [RoomLibraryRepository] returns body-only hits, exposes the hit marker + snippet, never
 * matches media addresses that are absent from the index, and treats LIKE metacharacters literally.
 * Runs on-device/emulator (instrumented).
 */
@RunWith(AndroidJUnit4::class)
class BookmarkBodySearchInstrumentedTest {

    private lateinit var database: FlowPageDatabase
    private lateinit var repository: RoomLibraryRepository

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

    private fun bookmark(id: String, title: String, url: String): BookmarkEntity = BookmarkEntity(
        id = id,
        url = url,
        title = title,
        folderId = null,
        rev = 1,
        modifiedAt = 0,
        writerId = "w",
        deletedAt = null,
        purgeAfter = null,
        readState = ReadState.UNREAD,
    )

    private fun insert(bookmark: BookmarkEntity) = runBlocking {
        database.bookmarkDao().insert(bookmark)
    }

    private fun index(bookmarkId: String, bodyText: String, hash: String = "h1") = runBlocking {
        database.bookmarkBodyIndexDao().upsert(
            BookmarkBodyIndexEntity(
                bookmarkId = bookmarkId,
                bodyText = bodyText,
                searchText = bodyText.lowercase(Locale.ROOT),
                snapshotHash = hash,
                indexState = BodyIndexState.READY,
            ),
        )
    }

    private fun summaries(query: LibraryQuery): List<BookmarkSummary> =
        runBlocking { repository.observeBookmarks(query).first() }

    @Test
    fun bodyOnlyKeywordHitsAndExposesSnippet() {
        insert(bookmark("b1", "Alpha", "https://a.example/1"))
        insert(bookmark("b2", "Beta", "https://b.example/2"))
        index("b1", "a guide to the Kubernetes cluster")

        val results = summaries(LibraryQuery(filter = LibraryFilter.ALL, search = "kubernetes"))
        assertEquals(listOf("b1"), results.map { it.id.value })
        assertTrue(results.single().bodyHit)
        assertTrue(results.single().bodySnippet!!.contains("Kubernetes"))
    }

    @Test
    fun mediaAddressAbsentFromIndexNeverMatches() {
        insert(bookmark("b1", "Alpha", "https://a.example/1"))
        index("b1", "text only body without media")
        assertTrue(summaries(LibraryQuery(filter = LibraryFilter.ALL, search = "cover.jpg")).isEmpty())
    }

    @Test
    fun likeMetacharactersAreLiteralInBodyAndMetadata() {
        insert(bookmark("b1", "100% organic", "https://a.example/1"))
        insert(bookmark("b2", "plain title", "https://b.example/2"))
        index("b2", "code sample: 100% pure")

        // "%" matches only the rows that literally contain a percent sign (metadata b1 + body b2),
        // never every row as an unescaped wildcard would.
        assertEquals(
            setOf("b1", "b2"),
            summaries(LibraryQuery(filter = LibraryFilter.ALL, search = "%")).map { it.id.value }.toSet(),
        )
        // Underscore is literal: no row contains one.
        assertTrue(summaries(LibraryQuery(filter = LibraryFilter.ALL, search = "_")).isEmpty())
    }

    @Test
    fun metadataSearchStillWorksWhenBodyIndexMissing() {
        insert(bookmark("b1", "Alpha guide", "https://a.example/1"))
        // No body index row at all (backfill pending): metadata keyword must still return the row, no hit.
        val results = summaries(LibraryQuery(filter = LibraryFilter.ALL, search = "alpha"))
        assertEquals(listOf("b1"), results.map { it.id.value })
        assertEquals(false, results.single().bodyHit)
        assertNull(results.single().bodySnippet)
    }
}