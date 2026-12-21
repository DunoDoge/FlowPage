package com.dunodoge.flowpage.core.database

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.dunodoge.flowpage.core.model.LocatorType
import com.dunodoge.flowpage.core.model.SnapshotStatus
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Real-SQLite coverage for the collection business increment (tasks 3.1–3.2): business columns survive a
 * foundation update, body index cascades, the backfill is idempotent/guarded/fault-tolerant, the reading
 * anchor columns persist, and the wipe journal filters unfinished phases.
 */
@RunWith(AndroidJUnit4::class)
class CollectionSchemaInstrumentedTest {

    private lateinit var database: FlowPageDatabase

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        database = Room.inMemoryDatabaseBuilder(context, FlowPageDatabase::class.java)
            .allowMainThreadQueries()
            .build()
    }

    @After
    fun tearDown() {
        database.close()
    }

    private fun bookmark(id: String): BookmarkEntity = BookmarkEntity(
        id = id,
        url = "https://example.com/$id",
        title = id,
        folderId = null,
        rev = 1,
        modifiedAt = 1,
        writerId = "writer",
        deletedAt = null,
        purgeAfter = null,
    )

    private fun snapshotMeta(id: String, hash: String): ArticleSnapshotMetaEntity = ArticleSnapshotMetaEntity(
        bookmarkId = id,
        relativePath = "snapshots/$id.txt",
        formatVersion = 1,
        contentHash = hash,
        byteCount = 10,
        localUpdatedAt = 1,
        status = SnapshotStatus.AVAILABLE,
        lastError = null,
    )

    @Test
    fun foundationUpdatePreservesLocalBusinessColumns() = runBlocking {
        val dao = database.bookmarkDao()
        dao.insert(
            bookmark("b1").copy(
                summary = "S",
                note = "N",
                readState = ReadState.READ,
                starred = true,
                archived = true,
                titleInitial = "E",
                titleSortKey = "example",
                deletionGroupId = "g1",
                deletedDirectly = true,
            ),
        )
        dao.update(dao.findById("b1")!!.copy(title = "Renamed"))
        val reloaded = dao.findById("b1")!!
        assertEquals("Renamed", reloaded.title)
        assertEquals("S", reloaded.summary)
        assertEquals("N", reloaded.note)
        assertEquals(ReadState.READ, reloaded.readState)
        assertTrue(reloaded.starred)
        assertTrue(reloaded.archived)
        assertEquals("E", reloaded.titleInitial)
        assertEquals("example", reloaded.titleSortKey)
        assertEquals("g1", reloaded.deletionGroupId)
        assertTrue(reloaded.deletedDirectly)
    }

    @Test
    fun bodyIndexCascadesOnBookmarkDelete() = runBlocking {
        val dao = database.bookmarkBodyIndexDao()
        database.bookmarkDao().insert(bookmark("b1"))
        dao.upsert(BookmarkBodyIndexEntity("b1", "Hello World", "hello world", "h1", BodyIndexState.READY))
        assertEquals(1, dao.count())
        database.bookmarkDao().deleteById("b1")
        assertEquals(0, dao.count())
        assertNull(dao.findById("b1"))
    }

    @Test
    fun backfillIsIdempotentAndRebuildsWhenSnapshotAdvances() = runBlocking {
        database.bookmarkDao().insert(bookmark("b1"))
        database.bookmarkDao().insert(bookmark("b2"))
        database.articleSnapshotMetaDao().upsert(snapshotMeta("b1", "h1"))
        database.articleSnapshotMetaDao().upsert(snapshotMeta("b2", "h1"))
        var bodies = mapOf("b1" to "Alpha text", "b2" to "Beta text")
        val backfill = BodyIndexBackfill(database, BodyTextProvider { id, _ -> bodies[id] })

        val first = backfill.runOnce()
        assertEquals(2, first.indexed)
        assertEquals(0, first.failed)
        assertEquals(2, database.bookmarkBodyIndexDao().count())
        assertEquals("alpha text", database.bookmarkBodyIndexDao().findById("b1")!!.searchText)

        val second = backfill.runOnce()
        assertEquals(0, second.indexed)

        database.articleSnapshotMetaDao().upsert(snapshotMeta("b1", "h2"))
        bodies = bodies + ("b1" to "Alpha v2")
        val third = backfill.runOnce()
        assertEquals(1, third.indexed)
        val b1 = database.bookmarkBodyIndexDao().findById("b1")!!
        assertEquals("h2", b1.snapshotHash)
        assertEquals("Alpha v2", b1.bodyText)
    }

    @Test
    fun backfillFaultInjectionRetriesFailedItems() = runBlocking {
        database.bookmarkDao().insert(bookmark("b1"))
        database.bookmarkDao().insert(bookmark("b2"))
        database.articleSnapshotMetaDao().upsert(snapshotMeta("b1", "h1"))
        database.articleSnapshotMetaDao().upsert(snapshotMeta("b2", "h1"))
        var failB2 = true
        val backfill = BodyIndexBackfill(database, BodyTextProvider { id, _ ->
            if (id == "b2" && failB2) throw IllegalStateException("boom") else "Body $id"
        })

        val first = backfill.runOnce()
        assertEquals(1, first.indexed)
        assertEquals(1, first.failed)
        assertNull(database.bookmarkBodyIndexDao().findById("b2"))

        failB2 = false
        val second = backfill.runOnce()
        assertEquals(1, second.indexed)
        assertEquals(0, second.failed)
        assertNotNull(database.bookmarkBodyIndexDao().findById("b2"))
    }

    @Test
    fun backfillSkipsWriteWhenSnapshotChangesMidRun() = runBlocking {
        database.bookmarkDao().insert(bookmark("b1"))
        database.articleSnapshotMetaDao().upsert(snapshotMeta("b1", "h1"))
        val backfill = BodyIndexBackfill(database, BodyTextProvider { id, _ ->
            // A concurrent snapshot update lands after candidate selection but before the write.
            database.articleSnapshotMetaDao().upsert(snapshotMeta(id, "h2"))
            "ShouldNotPersist"
        })

        val report = backfill.runOnce()
        assertEquals(0, report.indexed)
        assertEquals(1, report.stale)
        assertNull(database.bookmarkBodyIndexDao().findById("b1"))
    }

    @Test
    fun readingPositionPersistsExtendedAnchor() = runBlocking {
        database.bookmarkDao().insert(bookmark("b1"))
        val dao = database.readingPositionDao()
        dao.upsert(
            ReadingPositionEntity(
                bookmarkId = "b1",
                locatorType = LocatorType.UNSPECIFIED,
                locatorValue = "0.3",
                updatedAt = 7,
                snapshotHash = "h1",
                blockKey = "blk-4",
                blockOrdinal = 4,
                textOffset = 120,
            ),
        )
        val reloaded = dao.findById("b1")!!
        assertEquals("h1", reloaded.snapshotHash)
        assertEquals("blk-4", reloaded.blockKey)
        assertEquals(4, reloaded.blockOrdinal)
        assertEquals(120, reloaded.textOffset)
    }

    @Test
    fun wipeJournalPersistsAndFiltersCompleted() = runBlocking {
        val dao = database.wipeJournalDao()
        dao.upsert(WipeJournalEntity("w1", WipePhase.STARTED, "room,files", null, 10, null))
        dao.upsert(WipeJournalEntity("w2", WipePhase.COMPLETED, "", null, 5, 20))
        assertEquals(1, dao.findUnfinished().size)
        assertEquals("w1", dao.findUnfinished().single().wipeId)
        assertEquals(WipePhase.COMPLETED, dao.findById("w2")!!.phase)
        dao.clearAll()
        assertNull(dao.findById("w1"))
    }

    /**
     * Sort-key backfill (task 5.2) on real SQLite: rows inserted with empty derived keys are filled once
     * (unaccented pinyin + `#`/A–Z initial + folded domain) and a second pass writes nothing (idempotent).
     */
    @Test
    fun sortKeyBackfillFillsEmptyKeysOnceAndIsIdempotent() = runBlocking {
        val dao = database.bookmarkDao()
        dao.insert(bookmark("b1").copy(title = "中文标题", url = "https://example.com/p"))
        dao.insert(bookmark("b2").copy(title = "apple", url = "https://a.com/x"))
        assertEquals("", dao.findById("b1")!!.titleSortKey)

        val backfill = BookmarkSortKeyBackfill(database)
        assertEquals(2, backfill.runOnce())

        val b1 = dao.findById("b1")!!
        assertEquals("Z", b1.titleInitial)
        assertEquals("zhong wen biao ti", b1.titleSortKey)
        assertEquals("example.com", b1.domainSortKey)
        assertEquals("A", dao.findById("b2")!!.titleInitial)

        assertEquals(0, backfill.runOnce())
    }
}