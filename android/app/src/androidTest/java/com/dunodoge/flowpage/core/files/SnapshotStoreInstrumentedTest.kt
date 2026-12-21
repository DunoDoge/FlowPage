package com.dunodoge.flowpage.core.files

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.dunodoge.flowpage.core.contracts.AppResult
import com.dunodoge.flowpage.core.contracts.SnapshotWrite
import com.dunodoge.flowpage.core.contracts.getOrNull
import com.dunodoge.flowpage.core.database.BookmarkEntity
import com.dunodoge.flowpage.core.database.FlowPageDatabase
import com.dunodoge.flowpage.core.model.AppErrorCode
import com.dunodoge.flowpage.core.model.BookmarkId
import com.dunodoge.flowpage.core.model.SnapshotStatus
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

/** Fault-injection device tests for the private-file snapshot store (task 8.1 / 8.4). */
@RunWith(AndroidJUnit4::class)
class SnapshotStoreInstrumentedTest {

    private lateinit var database: FlowPageDatabase
    private lateinit var store: RoomSnapshotStore
    private lateinit var root: File
    private var now = 1_000L

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        database = Room.inMemoryDatabaseBuilder(context, FlowPageDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        root = File(context.cacheDir, "snapshot-test-${UUID.randomUUID()}")
        root.mkdirs()
        store = RoomSnapshotStore(database.articleSnapshotMetaDao(), root, { now++ })
    }

    @After
    fun tearDown() {
        database.close()
        root.deleteRecursively()
    }

    private suspend fun write(id: String, text: String) = run {
        insertParentIfMissing(id)
        store.write(SnapshotWrite(BookmarkId(id), formatVersion = 4, content = text.toByteArray()))
    }

    /** article_snapshot_meta has a FK to bookmarks; ensure the parent row exists before writing. */
    private suspend fun insertParentIfMissing(id: String) {
        if (database.bookmarkDao().findById(id) == null) {
            database.bookmarkDao().insert(
                BookmarkEntity(
                    id = id,
                    url = "https://example.com/$id",
                    title = id,
                    folderId = null,
                    rev = 1L,
                    modifiedAt = now,
                    writerId = "test-writer",
                    deletedAt = null,
                    purgeAfter = null,
                ),
            )
        }
    }

    private fun fileOf(id: String): File = File(root, "snapshots/$id.txt")

    @Test
    fun writeThenOpenRoundTrips() = runBlocking {
        val meta = write("bm-1", "hello body").getOrNull()!!
        assertEquals(SnapshotStatus.AVAILABLE, meta.status)
        assertTrue(fileOf("bm-1").exists())

        val handle = store.open(BookmarkId("bm-1")).getOrNull()!!
        assertEquals(meta.contentHash, handle.contentHash)
        assertEquals("hello body".toByteArray().size.toLong(), handle.byteCount)
        assertEquals(4, handle.formatVersion)
    }

    @Test
    fun missingSnapshotIsSNAPSHOT_MISSING() = runBlocking {
        val result = store.open(BookmarkId("absent"))
        assertTrue(result is AppResult.Failure)
        assertEquals(AppErrorCode.SNAPSHOT_MISSING, (result as AppResult.Failure).error.code)
    }

    @Test
    fun corruptedFileIsSNAPSHOT_CORRUPTAndDowngradesStatus() = runBlocking {
        write("bm-2", "abc")
        fileOf("bm-2").writeBytes("tampered".toByteArray())

        val result = store.open(BookmarkId("bm-2"))
        assertTrue(result is AppResult.Failure)
        assertEquals(AppErrorCode.SNAPSHOT_CORRUPT, (result as AppResult.Failure).error.code)
        assertEquals(SnapshotStatus.CORRUPT, database.articleSnapshotMetaDao().findById("bm-2")!!.status)
    }

    @Test
    fun removeDeletesFileAndMetadata() = runBlocking {
        write("bm-3", "gone")
        assertTrue(fileOf("bm-3").exists())

        store.remove(BookmarkId("bm-3"))

        assertFalse(fileOf("bm-3").exists())
        assertNull(database.articleSnapshotMetaDao().findById("bm-3"))
    }

    @Test
    fun reconcileRemovesOrphansKeepsReferenced() = runBlocking {
        write("bm-4", "kept")
        File(root, "snapshots").mkdirs()
        val orphan = File(root, "snapshots/orphan.txt").apply { writeText("orphan") }
        val temp = File(root, "snapshots/bm-4.tmp-stale").apply { writeText("temp") }

        store.reconcileOrphans()

        assertFalse(orphan.exists())
        assertFalse(temp.exists())
        assertTrue(fileOf("bm-4").exists())
    }

    @Test
    fun writeDoesNotTouchBookmarkMetadata() = runBlocking {
        database.bookmarkDao().insert(
            BookmarkEntity("bm-5", "https://example.com/a", "T", null, 1, 1, "w", null, null),
        )
        write("bm-5", "body")
        assertNotNull(database.bookmarkDao().findById("bm-5"))
    }
}