package com.dunodoge.flowpage.core.library

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.dunodoge.flowpage.core.contracts.AppResult
import com.dunodoge.flowpage.core.contracts.BookmarkDraft
import com.dunodoge.flowpage.core.model.OperationId
import com.dunodoge.flowpage.core.contracts.SaveBookmarkOutcome
import com.dunodoge.flowpage.core.contracts.SnapshotWrite
import com.dunodoge.flowpage.core.contracts.getOrNull
import com.dunodoge.flowpage.core.database.FlowPageDatabase
import com.dunodoge.flowpage.core.database.PurgeJournalEntity
import com.dunodoge.flowpage.core.database.TombstoneEntity
import com.dunodoge.flowpage.core.files.RoomSnapshotStore
import com.dunodoge.flowpage.core.model.BookmarkId
import com.dunodoge.flowpage.core.model.LocatorType
import com.dunodoge.flowpage.core.model.WriterId
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger

/** Fault-matrix device tests for reading positions + cache/purge lifecycle (tasks 8.2 / 8.4). */
@RunWith(AndroidJUnit4::class)
class LocalDataMaintenanceInstrumentedTest {

    private lateinit var database: FlowPageDatabase
    private lateinit var store: RoomSnapshotStore
    private lateinit var repository: RoomLibraryRepository
    private lateinit var reading: ReadingPositionRepository
    private lateinit var maintenance: LocalDataMaintenance
    private lateinit var root: File
    private var now = 1_000L
    private val seq = AtomicInteger(0)

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        database = Room.inMemoryDatabaseBuilder(context, FlowPageDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        root = File(context.cacheDir, "lifecycle-test-${UUID.randomUUID()}")
        root.mkdirs()
        store = RoomSnapshotStore(database.articleSnapshotMetaDao(), root, { now++ })
        val coordinator = LibraryWriteCoordinator(
            database = database,
            writerId = WriterId("w"),
            clock = { now++ },
            idGenerator = { "id-${seq.incrementAndGet()}" },
            snapshotStore = store,
        )
        repository = RoomLibraryRepository(database, coordinator)
        reading = ReadingPositionRepository(database.readingPositionDao(), { now++ })
        maintenance = LocalDataMaintenance(database, store, root)
    }

    @After
    fun tearDown() {
        database.close()
        root.deleteRecursively()
    }

    private fun snapshotFile(id: String): File = File(root, "snapshots/$id.txt")

    private suspend fun saveBookmark(url: String): String =
        (repository.saveBookmark(BookmarkDraft(url, "T"), OperationId("op-${seq.incrementAndGet()}"))
            .getOrNull() as SaveBookmarkOutcome.Created).bookmark.id.value

    @Test
    fun readingPositionPersistsAndInvalidFallsBack() = runBlocking {
        val id = BookmarkId(saveBookmark("https://example.com/a"))
        assertTrue(reading.save(id, LocatorType.UNSPECIFIED, "0.42") is AppResult.Success)
        assertEquals("0.42", reading.get(id)?.locatorValue)
        assertEquals("0.42", reading.observe(id).first()?.locatorValue)

        assertTrue(reading.save(id, LocatorType.UNSPECIFIED, "   ") is AppResult.Success)
        assertNull(reading.get(id))
    }

    @Test
    fun clearCacheRemovesOnlyMediaAndTempPreservingUserData() = runBlocking {
        val rawId = saveBookmark("https://example.com/a")
        val bookmarkId = BookmarkId(rawId)
        store.write(SnapshotWrite(bookmarkId, 4, "body".toByteArray()))
        reading.save(bookmarkId, LocatorType.UNSPECIFIED, "0.5")
        database.tombstoneDao().insert(
            TombstoneEntity("BOOKMARK", "tomb-1", 1, 1, "w", now),
        )
        // Rebuildable media cache under the maintenance cacheDir (== root in this test).
        val nested = File(root, "reader_images/sub").apply { mkdirs() }
        val image1 = File(root, "reader_images/a.img").apply { writeText("img") }
        val image2 = File(nested, "b.img").apply { writeText("img") }
        // Rebuildable export temp directly under the cache dir.
        val exportTemp = File.createTempFile("flowpage-export-", ".html", root)
        // Snapshot bodies (*.txt) are never cache: a valid body and even an orphan .txt must survive.
        File(root, "snapshots").mkdirs()
        val orphan = File(root, "snapshots/orphan.txt").apply { writeText("orphan") }
        // Leftover intermediate snapshot temp file: safe to reclaim, unlike a committed <id>.txt body.
        val snapshotTemp = File(root, "snapshots/interrupted.tmp-123").apply { writeText("temp") }

        val result = maintenance.clearCache().getOrNull()!!

        assertTrue(result.removedImages >= 2)
        assertTrue(result.removedTempFiles >= 2)
        assertFalse(image1.exists())
        assertFalse(image2.exists())
        assertFalse(exportTemp.exists())
        assertFalse("snapshot temp file must be reclaimed", snapshotTemp.exists())
        assertTrue(snapshotFile(rawId).exists())
        assertTrue("snapshot body must never be treated as cache", orphan.exists())
        assertNotNull(database.bookmarkDao().findById(rawId))
        assertNotNull(database.articleSnapshotMetaDao().findById(rawId))
        assertNotNull(database.readingPositionDao().findById(rawId))
        assertEquals(1, database.tombstoneDao().countOf("BOOKMARK", "tomb-1"))
    }

    @Test
    fun purgeDeletesSnapshotFilePositionAndMetaWithJournalDone() = runBlocking {
        val rawId = saveBookmark("https://example.com/a")
        val bookmarkId = BookmarkId(rawId)
        store.write(SnapshotWrite(bookmarkId, 4, "body".toByteArray()))
        reading.save(bookmarkId, LocatorType.UNSPECIFIED, "0.9")

        repository.softDeleteBookmark(bookmarkId, OperationId("op-${seq.incrementAndGet()}"))
        repository.purgeBookmark(bookmarkId, OperationId("op-${seq.incrementAndGet()}"))

        assertNull(database.bookmarkDao().findById(rawId))
        assertNull(database.articleSnapshotMetaDao().findById(rawId))
        assertNull(database.readingPositionDao().findById(rawId))
        assertFalse(snapshotFile(rawId).exists())
        assertEquals(1, database.tombstoneDao().countOf("BOOKMARK", rawId))
        assertEquals(1, database.purgeJournalDao().countByStatus("DONE"))
        assertEquals(0, database.purgeJournalDao().countByStatus("PENDING"))
    }

    @Test
    fun purgeJournalCompensationCleansLeftoverFile() = runBlocking {
        File(root, "snapshots").mkdirs()
        val leftover = File(root, "snapshots/interrupted.txt").apply { writeText("leftover") }
        database.purgeJournalDao().insert(
            PurgeJournalEntity("j-1", "BOOKMARK", "interrupted", "PENDING", now),
        )

        val reconciled = maintenance.reconcilePurgeJournal().getOrNull()!!

        assertEquals(1, reconciled)
        assertFalse(leftover.exists())
        assertEquals(0, database.purgeJournalDao().countByStatus("PENDING"))
        assertEquals(1, database.purgeJournalDao().countByStatus("DONE"))
    }
}
