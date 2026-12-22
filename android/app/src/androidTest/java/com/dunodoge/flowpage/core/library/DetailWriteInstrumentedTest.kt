package com.dunodoge.flowpage.core.library

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.dunodoge.flowpage.core.contracts.AppResult
import com.dunodoge.flowpage.core.contracts.CreateFolderCommand
import com.dunodoge.flowpage.core.contracts.DetailEdit
import com.dunodoge.flowpage.core.contracts.getOrNull
import com.dunodoge.flowpage.core.database.BookmarkEntity
import com.dunodoge.flowpage.core.database.BookmarkTagEntity
import com.dunodoge.flowpage.core.database.FlowPageDatabase
import com.dunodoge.flowpage.core.database.ReadState as DbReadState
import com.dunodoge.flowpage.core.database.TagEntity
import com.dunodoge.flowpage.core.model.AppErrorCode
import com.dunodoge.flowpage.core.model.BookmarkId
import com.dunodoge.flowpage.core.model.ConnectionId
import com.dunodoge.flowpage.core.model.NameKey
import com.dunodoge.flowpage.core.model.OperationId
import com.dunodoge.flowpage.core.model.SyncEntityType
import com.dunodoge.flowpage.core.model.WriterId
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.atomic.AtomicInteger

/**
 * Real Room/SQLite integration for the detail write domain (task 6.5 / L21 / L22 / L23 / L26).
 * Seeds rows directly through the DAOs so the assertions isolate the coordinator behaviour from the
 * intake-save path.
 */
@RunWith(AndroidJUnit4::class)
class DetailWriteInstrumentedTest {

    private lateinit var database: FlowPageDatabase
    private lateinit var repository: RoomLibraryRepository
    private var now = 1_000L
    private val seq = AtomicInteger(0)

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        database = Room.inMemoryDatabaseBuilder(context, FlowPageDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        repository = RoomLibraryRepository(database, coordinator(authorized = false))
    }

    @After
    fun tearDown() {
        database.close()
    }

    private fun coordinator(authorized: Boolean): LibraryWriteCoordinator = LibraryWriteCoordinator(
        database = database,
        writerId = WriterId("w"),
        clock = { now },
        idGenerator = { "id-${seq.incrementAndGet()}" },
        authorizedConnections = if (authorized) {
            { listOf(ConnectionId("c1")) }
        } else {
            { emptyList() }
        },
    )

    private fun nextOp(): OperationId = OperationId("op-${seq.incrementAndGet()}")

    private suspend fun ensureTagId(name: String): String {
        val nameKey = NameKey.of(name)
        database.tagDao().findByNameKey(nameKey)?.let { return it.id }
        val id = "tag-${seq.incrementAndGet()}"
        database.tagDao().insert(TagEntity(id, name.trim(), nameKey, 1L, now, "w"))
        return id
    }

    private suspend fun seedBookmark(
        url: String,
        title: String,
        note: String? = null,
        tags: List<String> = emptyList(),
    ): String {
        val id = "bm-${seq.incrementAndGet()}"
        database.bookmarkDao().insert(
            BookmarkEntity(
                id = id,
                url = url,
                title = title,
                folderId = null,
                rev = 1L,
                modifiedAt = now,
                writerId = "w",
                deletedAt = null,
                purgeAfter = null,
                note = note,
            ),
        )
        if (tags.isNotEmpty()) {
            database.bookmarkTagDao().insertAll(tags.map { BookmarkTagEntity(id, ensureTagId(it)) })
        }
        return id
    }

    private suspend fun revOf(id: String): Long = database.bookmarkDao().findById(id)!!.rev

    private suspend fun outboxSize(): Int = database.outboxDao().all().size

    @Test
    fun updateDetailCommitsTitleNoteFolderAndTagsTogether() = runBlocking {
        val folder = repository.createFolder(CreateFolderCommand("F", null), nextOp()).getOrNull()!!
        val id = seedBookmark("https://example.com/a", "Old")

        val edit = DetailEdit(title = "New", note = "note body", folderId = folder.id, tagNames = listOf("Alpha", "Beta"))
        val updated = repository.updateDetail(BookmarkId(id), edit, nextOp()).getOrNull()!!

        val bookmark = repository.observeBookmark(BookmarkId(id)).first()!!
        assertEquals("New", bookmark.title)
        assertEquals("note body", bookmark.note)
        assertEquals(folder.id, bookmark.folderId)
        assertEquals(2L, bookmark.rev)
        assertEquals(2, database.bookmarkTagDao().tagIdsOf(id).size)
        // Title change reindexes the derived sort key so list ordering follows the new title.
        assertEquals("N", database.bookmarkDao().findById(id)!!.titleInitial)
        // M2: the returned object carries the NEW sort keys (read back after the write), not stale values.
        assertEquals("N", updated.titleInitial)
        assertTrue(updated.titleSortKey.isNotEmpty())
        assertEquals(database.bookmarkDao().findById(id)!!.titleSortKey, updated.titleSortKey)
    }

    @Test
    fun tagOnlyChangeBumpsRevAndEnqueuesOneOutbox() = runBlocking {
        repository = RoomLibraryRepository(database, coordinator(authorized = true))
        val id = seedBookmark("https://example.com/tag", "Same", tags = listOf("Old"))
        assertEquals(0, outboxSize())

        // Title/folder/note unchanged; only the tag set changes.
        repository.updateDetail(
            BookmarkId(id),
            DetailEdit("Same", null, null, listOf("Alpha", "Beta")),
            nextOp(),
        ).getOrNull()

        // Tag relations are embedded in the bookmark payload (B-04): a tag-set change bumps the version
        // and enqueues exactly one BOOKMARK upsert, matching replaceTags / the 6.4 tag commands.
        assertEquals(2L, revOf(id))
        assertEquals(1, outboxSize())
        assertTrue(database.outboxDao().all().all { it.entityType == SyncEntityType.BOOKMARK.name })
        assertEquals(2, database.bookmarkTagDao().tagIdsOf(id).size)
    }

    @Test
    fun titleChangeBumpsRevAndEnqueuesOutbox() = runBlocking {
        repository = RoomLibraryRepository(database, coordinator(authorized = true))
        val id = seedBookmark("https://example.com/t", "Old")
        assertEquals(0, outboxSize())

        repository.updateDetail(BookmarkId(id), DetailEdit("Renamed", null, null, emptyList()), nextOp()).getOrNull()

        assertEquals(2L, revOf(id))
        assertEquals("R", database.bookmarkDao().findById(id)!!.titleInitial)
        assertEquals(1, outboxSize())
        assertTrue(database.outboxDao().all().all { it.entityType == SyncEntityType.BOOKMARK.name })
    }

    @Test
    fun noteOnlyChangeDoesNotBumpRevOrEnqueueOutbox() = runBlocking {
        repository = RoomLibraryRepository(database, coordinator(authorized = true))
        val id = seedBookmark("https://example.com/n", "Keep", note = null)
        assertEquals(0, outboxSize())

        val updated = repository.updateDetail(
            BookmarkId(id),
            DetailEdit("Keep", "just a note", null, emptyList()),
            nextOp(),
        ).getOrNull()!!

        assertEquals("just a note", updated.note)
        assertEquals(1L, revOf(id))
        assertEquals("just a note", database.bookmarkDao().findById(id)!!.note)
        assertEquals(0, outboxSize())
    }

    @Test
    fun singleBusinessStateChangesDoNotBumpRevOrEnqueueOutbox() = runBlocking {
        repository = RoomLibraryRepository(database, coordinator(authorized = true))
        val id = seedBookmark("https://example.com/s", "S")
        assertEquals(0, outboxSize())

        assertTrue(repository.setReadState(BookmarkId(id), true) is AppResult.Success)
        assertTrue(repository.setStarred(BookmarkId(id), true) is AppResult.Success)
        assertTrue(repository.setArchived(BookmarkId(id), true) is AppResult.Success)

        val entity = database.bookmarkDao().findById(id)!!
        assertEquals(DbReadState.READ, entity.readState)
        assertTrue(entity.starred)
        assertTrue(entity.archived)
        assertEquals(1L, entity.rev)
        assertEquals(0, outboxSize())
    }

    @Test
    fun updateDetailOnMissingObjectFailsWithoutSideEffects() = runBlocking {
        val operationId = nextOp()
        val result = repository.updateDetail(
            BookmarkId("does-not-exist"),
            DetailEdit("X", null, null, emptyList()),
            operationId,
        )
        assertTrue(result is AppResult.Failure)
        assertEquals(AppErrorCode.LOCAL_WRITE_FAILED, (result as AppResult.Failure).error.code)
        assertNull(database.operationReceiptDao().findById(operationId.value))
        assertEquals(0, repository.observeCounts().first().bookmarkCount)
    }

    @Test
    fun softDeleteThenPurgeMakeObservationUnusable() = runBlocking {
        val id = seedBookmark("https://example.com/d", "D")

        repository.softDeleteBookmark(BookmarkId(id), nextOp())
        val softDeleted = repository.observeBookmark(BookmarkId(id)).first()
        assertNotNull(softDeleted)
        // A soft-deleted row still exists but carries deletedAt; the detail VM maps this to Unavailable.
        assertNotNull(softDeleted!!.deletedAt)

        repository.purgeBookmark(BookmarkId(id), nextOp())
        assertNull(repository.observeBookmark(BookmarkId(id)).first())
    }
}