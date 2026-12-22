package com.dunodoge.flowpage.core.library

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.dunodoge.flowpage.core.contracts.AppResult
import com.dunodoge.flowpage.core.contracts.getOrNull
import com.dunodoge.flowpage.core.database.BookmarkEntity
import com.dunodoge.flowpage.core.database.BookmarkTagEntity
import com.dunodoge.flowpage.core.database.FlowPageDatabase
import com.dunodoge.flowpage.core.database.TagEntity
import com.dunodoge.flowpage.core.model.AppErrorCode
import com.dunodoge.flowpage.core.model.ConnectionId
import com.dunodoge.flowpage.core.model.NameKey
import com.dunodoge.flowpage.core.model.OperationId
import com.dunodoge.flowpage.core.model.SyncEntityType
import com.dunodoge.flowpage.core.model.TagId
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
 * Real Room/SQLite integration for tag management (task 6.4 / L19 / L20). Seeds tags and bookmark
 * links directly through the DAOs so the assertions isolate the merge/delete/rename behaviour rather
 * than the intake save path.
 */
@RunWith(AndroidJUnit4::class)
class TagManagementInstrumentedTest {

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
        repository = RoomLibraryRepository(database, buildCoordinator(authorized = false))
    }

    @After
    fun tearDown() {
        database.close()
    }

    private fun buildCoordinator(authorized: Boolean): LibraryWriteCoordinator = LibraryWriteCoordinator(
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

    private suspend fun seedTag(name: String): String {
        val id = "tag-${seq.incrementAndGet()}"
        database.tagDao().insert(TagEntity(id, name, NameKey.of(name), 1L, now, "w"))
        return id
    }

    private suspend fun seedBookmark(url: String, vararg tagIds: String): String {
        val id = "bm-${seq.incrementAndGet()}"
        database.bookmarkDao().insert(
            BookmarkEntity(
                id = id,
                url = url,
                title = "T",
                folderId = null,
                rev = 1L,
                modifiedAt = now,
                writerId = "w",
                deletedAt = null,
                purgeAfter = null,
            ),
        )
        if (tagIds.isNotEmpty()) {
            database.bookmarkTagDao().insertAll(tagIds.map { BookmarkTagEntity(id, it) })
        }
        return id
    }

    private suspend fun revOf(bookmarkId: String): Long = database.bookmarkDao().findById(bookmarkId)!!.rev

    @Test
    fun mergeMigratesAssociationsDedupesAndKeepsAllBookmarks() = runBlocking {
        val source = seedTag("甲")
        val target = seedTag("乙")
        val bm1 = seedBookmark("https://example.com/1", source)
        val bm2 = seedBookmark("https://example.com/2", source, target)
        val bm3 = seedBookmark("https://example.com/3", target)

        val outcome = repository.mergeTag(TagId(source), TagId(target), nextOp()).getOrNull()!!
        assertEquals(TagId(source), outcome.sourceTagId)
        assertEquals(TagId(target), outcome.targetTagId)
        // Only bm1 + bm2 carried the source tag.
        assertEquals(2, outcome.mergedBookmarkCount)
        assertNotNull(outcome.filterMigration)

        // Source tag disappears; target shows the de-duplicated union count of 3.
        val tagCounts = repository.observeTagCounts().first()
        assertEquals(1, tagCounts.size)
        assertEquals("乙", tagCounts.single().tag.name)
        assertEquals(3, tagCounts.single().count)

        // A bookmark that already had the target (bm2) does not produce a duplicate link row.
        assertEquals(3, database.bookmarkTagDao().bookmarkIdsOf(target).size)
        // No bookmark was deleted by the merge.
        assertEquals(3, repository.observeCounts().first().bookmarkCount)
        assertNotNull(database.bookmarkDao().findById(bm1))
        assertNotNull(database.bookmarkDao().findById(bm2))
        assertNotNull(database.bookmarkDao().findById(bm3))
    }

    @Test
    fun deleteTagRemovesAssociationsButKeepsBookmarks() = runBlocking {
        val tag = seedTag("X")
        val bm = seedBookmark("https://example.com/d", tag)

        assertTrue(repository.deleteTag(TagId(tag), nextOp()) is AppResult.Success)

        assertTrue(repository.observeTagCounts().first().isEmpty())
        assertTrue(database.bookmarkTagDao().tagIdsOf(bm).isEmpty())
        assertNotNull(database.bookmarkDao().findById(bm))
        assertEquals(1, repository.observeCounts().first().bookmarkCount)
    }

    @Test
    fun renameToExistingNameConflictsWithZeroChange() = runBlocking {
        val a = seedTag("A")
        val b = seedTag("B")
        val operationId = nextOp()

        val result = repository.renameTag(TagId(a), "b", operationId)
        assertTrue(result is AppResult.Failure)
        assertEquals(AppErrorCode.TAG_NAME_CONFLICT, (result as AppResult.Failure).error.code)

        // Zero change: names, revisions and tag count unchanged, and no receipt was recorded.
        val tagA = database.tagDao().findById(a)!!
        assertEquals("A", tagA.name)
        assertEquals(1L, tagA.rev)
        assertEquals("B", database.tagDao().findById(b)!!.name)
        assertEquals(2, repository.observeTagCounts().first().size)
        assertNull(database.operationReceiptDao().findById(operationId.value))
    }

    @Test
    fun renameSucceedsWhenNameIsFree() = runBlocking {
        val a = seedTag("A")
        val renamed = repository.renameTag(TagId(a), "Z", nextOp()).getOrNull()!!
        assertEquals("Z", renamed.name)
        assertEquals(2L, renamed.rev)
        assertEquals(1, repository.observeTagCounts().first().size)
    }

    @Test
    fun createTagReusesEqualNameAndReplaysSameOperation() = runBlocking {
        val operationId = nextOp()
        val first = repository.createTag("Work", operationId).getOrNull()!!
        // Equal nameKey (case-insensitive) reuses the existing tag.
        val sameName = repository.createTag("work", nextOp()).getOrNull()!!
        assertEquals(first.id, sameName.id)
        // Replaying the same operationId returns the first result without a second tag.
        val replay = repository.createTag("Work", operationId).getOrNull()!!
        assertEquals(first.id, replay.id)
        assertEquals(1, repository.observeTagCounts().first().size)

        val blank = repository.createTag("   ", nextOp())
        assertTrue(blank is AppResult.Failure)
        assertEquals(AppErrorCode.LOCAL_WRITE_FAILED, (blank as AppResult.Failure).error.code)
    }

    @Test
    fun mergeBumpsAffectedBookmarksAndEnqueuesOneOutboxPerBookmark() = runBlocking {
        repository = RoomLibraryRepository(database, buildCoordinator(authorized = true))
        val source = seedTag("A")
        val target = seedTag("B")
        val bm1 = seedBookmark("https://example.com/1", source)
        val bm2 = seedBookmark("https://example.com/2", source)
        val bm3 = seedBookmark("https://example.com/3", target)
        assertEquals(0, database.outboxDao().all().size)

        repository.mergeTag(TagId(source), TagId(target), nextOp()).getOrNull()

        assertEquals(2L, revOf(bm1))
        assertEquals(2L, revOf(bm2))
        assertEquals(1L, revOf(bm3))
        val outbox = database.outboxDao().all()
        assertEquals(2, outbox.size)
        assertTrue(outbox.all { it.entityType == SyncEntityType.BOOKMARK.name })
    }

    @Test
    fun deleteBumpsAffectedBookmarksAndEnqueuesOneOutboxPerBookmark() = runBlocking {
        repository = RoomLibraryRepository(database, buildCoordinator(authorized = true))
        val tag = seedTag("X")
        val bm1 = seedBookmark("https://example.com/1", tag)
        val bm2 = seedBookmark("https://example.com/2", tag)
        val bm3 = seedBookmark("https://example.com/3")
        assertEquals(0, database.outboxDao().all().size)

        repository.deleteTag(TagId(tag), nextOp())

        assertEquals(2L, revOf(bm1))
        assertEquals(2L, revOf(bm2))
        assertEquals(1L, revOf(bm3))
        assertEquals(2, database.outboxDao().all().size)
        assertNotNull(database.bookmarkDao().findById(bm1))
        assertNotNull(database.bookmarkDao().findById(bm2))
    }

    @Test
    fun replayingMergeDoesNotDoubleCountOrOutbox() = runBlocking {
        repository = RoomLibraryRepository(database, buildCoordinator(authorized = true))
        val source = seedTag("A")
        val target = seedTag("B")
        val bm1 = seedBookmark("https://example.com/1", source)
        val bm2 = seedBookmark("https://example.com/2", source)
        val operationId = nextOp()

        val first = repository.mergeTag(TagId(source), TagId(target), operationId).getOrNull()!!
        assertEquals(2, first.mergedBookmarkCount)
        assertEquals(2, database.outboxDao().all().size)
        assertEquals(2L, revOf(bm1))

        val replay = repository.mergeTag(TagId(source), TagId(target), operationId).getOrNull()!!
        assertEquals(2, replay.mergedBookmarkCount)
        // Replay writes nothing new: same revision, same outbox count, same link count.
        assertEquals(2L, revOf(bm1))
        assertEquals(2, database.outboxDao().all().size)
        assertEquals(2, database.bookmarkTagDao().bookmarkIdsOf(target).size)
        assertNotNull(database.bookmarkDao().findById(bm2))
    }
}