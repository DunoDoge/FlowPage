package com.dunodoge.flowpage.core.library

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.dunodoge.flowpage.core.contracts.AppResult
import com.dunodoge.flowpage.core.contracts.BookmarkDraft
import com.dunodoge.flowpage.core.contracts.BookmarkMetadataChange
import com.dunodoge.flowpage.core.contracts.CreateFolderCommand
import com.dunodoge.flowpage.core.contracts.LibraryFilter
import com.dunodoge.flowpage.core.contracts.LibraryQuery
import com.dunodoge.flowpage.core.contracts.MoveFolderCommand
import com.dunodoge.flowpage.core.contracts.SaveBookmarkOutcome
import com.dunodoge.flowpage.core.contracts.getOrNull
import com.dunodoge.flowpage.core.database.FlowPageDatabase
import com.dunodoge.flowpage.core.model.AppErrorCode
import com.dunodoge.flowpage.core.model.ConnectionId
import com.dunodoge.flowpage.core.model.FolderId
import com.dunodoge.flowpage.core.model.OperationId
import com.dunodoge.flowpage.core.model.Retention
import com.dunodoge.flowpage.core.model.SyncEntityType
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
import java.util.concurrent.atomic.AtomicInteger

/** Real Room/SQLite integration for the write coordinator + LibraryRepository (tasks 7.1–7.4). */
@RunWith(AndroidJUnit4::class)
class LibraryRepositoryInstrumentedTest {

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
        val coordinator = LibraryWriteCoordinator(
            database = database,
            writerId = WriterId("w"),
            clock = { now },
            idGenerator = { "id-${seq.incrementAndGet()}" },
        )
        repository = RoomLibraryRepository(database, coordinator)
    }

    @After
    fun tearDown() {
        database.close()
    }

    private fun nextOp(): OperationId = OperationId("op-${seq.incrementAndGet()}")

    private fun draft(
        url: String,
        title: String = "T",
        folderId: FolderId? = null,
        tags: List<String> = emptyList(),
    ): BookmarkDraft = BookmarkDraft(url, title, folderId, tags)

    private fun createdId(result: AppResult<SaveBookmarkOutcome>): String =
        (result.getOrNull() as SaveBookmarkOutcome.Created).bookmark.id.value

    @Test
    fun saveCreatesThenDuplicateReturnsExistingWithoutNewRow() = runBlocking {
        val first = repository.saveBookmark(draft("https://Example.com/a"), nextOp())
        val created = first.getOrNull() as SaveBookmarkOutcome.Created
        assertEquals(1, repository.observeCounts().first().bookmarkCount)

        val second = repository.saveBookmark(draft("https://example.com/a?utm_source=x"), nextOp())
        val existing = second.getOrNull() as SaveBookmarkOutcome.Existing
        assertEquals(created.bookmark.id, existing.bookmarkId)
        assertEquals(1, repository.observeCounts().first().bookmarkCount)
    }

    @Test
    fun replaySameOperationReturnsFirstResultWithoutDuplicate() = runBlocking {
        val operationId = nextOp()
        val first = repository.saveBookmark(draft("https://example.com/a"), operationId)
        val replay = repository.saveBookmark(draft("https://example.com/a"), operationId)
        assertEquals(createdId(first), createdId(replay))
        assertEquals(1, repository.observeCounts().first().bookmarkCount)
    }

    @Test
    fun sameOperationIdDifferentCommandConflicts() = runBlocking {
        val operationId = nextOp()
        assertTrue(repository.saveBookmark(draft("https://example.com/a"), operationId) is AppResult.Success)
        val conflict = repository.saveBookmark(draft("https://example.com/b"), operationId)
        assertTrue(conflict is AppResult.Failure)
        assertEquals(AppErrorCode.OPERATION_ID_CONFLICT, (conflict as AppResult.Failure).error.code)
    }

    @Test
    fun failedWriteLeavesNoReceiptAndNoHalfProduct() = runBlocking {
        assertTrue(repository.createFolder(CreateFolderCommand("Work", null), nextOp()) is AppResult.Success)
        val operationId = nextOp()
        val conflict = repository.createFolder(CreateFolderCommand("work", null), operationId)
        assertTrue(conflict is AppResult.Failure)
        assertEquals(AppErrorCode.FOLDER_NAME_CONFLICT, (conflict as AppResult.Failure).error.code)
        assertNull(database.operationReceiptDao().findById(operationId.value))
        assertEquals(1, repository.observeCounts().first().folderCount)
    }

    @Test
    fun updateMoveAndTagsReflectThroughFlows() = runBlocking {
        val id = createdId(repository.saveBookmark(draft("https://example.com/a", "Old"), nextOp()))
        val folder = repository.createFolder(CreateFolderCommand("F", null), nextOp()).getOrNull()!!

        repository.updateBookmark(com.dunodoge.flowpage.core.model.BookmarkId(id), BookmarkMetadataChange("New"), nextOp())
        repository.moveBookmark(com.dunodoge.flowpage.core.model.BookmarkId(id), folder.id, nextOp())
        repository.replaceTags(
            com.dunodoge.flowpage.core.model.BookmarkId(id),
            listOf("Reading", "reading", "Work"),
            nextOp(),
        )

        val bookmark = repository.observeBookmark(com.dunodoge.flowpage.core.model.BookmarkId(id)).first()!!
        assertEquals("New", bookmark.title)
        assertEquals(folder.id, bookmark.folderId)

        val tagCounts = repository.observeTagCounts().first()
        assertEquals(2, tagCounts.size)
        assertTrue(tagCounts.all { it.count == 1 })
    }

    @Test
    fun moveFolderIntoDescendantIsRejectedAsCycle() = runBlocking {
        val a = repository.createFolder(CreateFolderCommand("A", null), nextOp()).getOrNull()!!
        val b = repository.createFolder(CreateFolderCommand("B", a.id), nextOp()).getOrNull()!!

        val result = repository.moveFolder(MoveFolderCommand(a.id, b.id), nextOp())
        assertTrue(result is AppResult.Failure)
        assertEquals(AppErrorCode.FOLDER_CYCLE, (result as AppResult.Failure).error.code)

        val tree = repository.observeFolders().first()
        assertEquals(listOf("A", "B"), tree.map { it.folder.name })
        assertEquals(listOf(0, 1), tree.map { it.depth })
    }

    @Test
    fun deleteFolderTreeRecyclesSubtreeAndMembersIntoOneGroup() = runBlocking {
        val folder = repository.createFolder(CreateFolderCommand("F", null), nextOp()).getOrNull()!!
        val id = createdId(repository.saveBookmark(draft("https://example.com/a", folderId = folder.id), nextOp()))

        // D11 (supersedes B-06): deleting a folder recycles the folder + its member into one delete group;
        // the member stays linked to the folder (in the recycle bin), it is NOT moved to root.
        val preview = repository.deleteFolderTree(folder.id, nextOp()).getOrNull()!!
        assertEquals(setOf(folder.id), preview.subtreeFolderIds)
        assertEquals(setOf(com.dunodoge.flowpage.core.model.BookmarkId(id)), preview.memberBookmarkIds)

        val bookmark = repository.observeBookmark(com.dunodoge.flowpage.core.model.BookmarkId(id)).first()!!
        assertEquals(folder.id, bookmark.folderId)
        assertTrue(bookmark.deletedAt != null)
        assertEquals(preview.deletionGroupId.value, bookmark.deletionGroupId)
        assertTrue(repository.observeFolders().first().isEmpty())
    }

    @Test
    fun restoreKeepsValidFolderAndFallsBackToRootWhenMissing() = runBlocking {
        val folder = repository.createFolder(CreateFolderCommand("F", null), nextOp()).getOrNull()!!
        val validId = createdId(repository.saveBookmark(draft("https://example.com/a", folderId = folder.id), nextOp()))
        repository.softDeleteBookmark(com.dunodoge.flowpage.core.model.BookmarkId(validId), nextOp())
        repository.restoreBookmark(com.dunodoge.flowpage.core.model.BookmarkId(validId), nextOp())
        assertEquals(
            folder.id,
            repository.observeBookmark(com.dunodoge.flowpage.core.model.BookmarkId(validId)).first()!!.folderId,
        )

        val missingId = createdId(repository.saveBookmark(draft("https://example.com/b", folderId = folder.id), nextOp()))
        database.folderDao().deleteById(folder.id.value)
        repository.softDeleteBookmark(com.dunodoge.flowpage.core.model.BookmarkId(missingId), nextOp())
        repository.restoreBookmark(com.dunodoge.flowpage.core.model.BookmarkId(missingId), nextOp())
        assertNull(repository.observeBookmark(com.dunodoge.flowpage.core.model.BookmarkId(missingId)).first()!!.folderId)
    }

    @Test
    fun trashedBookmarksAppearOnlyUnderTrashFilter() = runBlocking {
        val id = createdId(repository.saveBookmark(draft("https://example.com/a"), nextOp()))
        repository.softDeleteBookmark(com.dunodoge.flowpage.core.model.BookmarkId(id), nextOp())

        assertTrue(repository.observeBookmarks(LibraryQuery(filter = LibraryFilter.ALL)).first().isEmpty())
        assertEquals(1, repository.observeBookmarks(LibraryQuery(filter = LibraryFilter.TRASH)).first().size)
    }

    @Test
    fun purgeWritesTombstoneAndJournalThenRemovesEntity() = runBlocking {
        val id = createdId(repository.saveBookmark(draft("https://example.com/a"), nextOp()))
        repository.softDeleteBookmark(com.dunodoge.flowpage.core.model.BookmarkId(id), nextOp())
        repository.purgeBookmark(com.dunodoge.flowpage.core.model.BookmarkId(id), nextOp())

        assertNull(repository.observeBookmark(com.dunodoge.flowpage.core.model.BookmarkId(id)).first())
        assertEquals(1, database.tombstoneDao().countOf(SyncEntityType.BOOKMARK.name, id))
        assertEquals(0, database.purgeJournalDao().countByStatus("PENDING"))
        assertEquals(1, database.purgeJournalDao().countByStatus("DONE"))
    }

    @Test
    fun purgeExpiredRespectsRetentionBoundary() = runBlocking {
        val id = createdId(repository.saveBookmark(draft("https://example.com/a"), nextOp()))
        repository.softDeleteBookmark(com.dunodoge.flowpage.core.model.BookmarkId(id), nextOp())

        val coordinator = LibraryWriteCoordinator(
            database = database,
            writerId = WriterId("w"),
            clock = { now },
            idGenerator = { "id-${seq.incrementAndGet()}" },
        )
        val purged = coordinator.purgeExpired(now + Retention.SOFT_DELETE_RETENTION_MILLIS + 1)
        assertEquals(1, purged)
        assertNull(repository.observeBookmark(com.dunodoge.flowpage.core.model.BookmarkId(id)).first())
    }

    @Test
    fun outboxEnqueuedOnlyForAuthorizedLocalWrites() = runBlocking {
        val authorized = LibraryWriteCoordinator(
            database = database,
            writerId = WriterId("w"),
            clock = { now },
            idGenerator = { "id-${seq.incrementAndGet()}" },
            authorizedConnections = { listOf(ConnectionId("c1"), ConnectionId("c2")) },
        )
        val authorizedRepository = RoomLibraryRepository(database, authorized)

        assertTrue(authorizedRepository.saveBookmark(draft("https://example.com/a"), nextOp()) is AppResult.Success)
        assertEquals(2, database.outboxDao().all().size)

        // A remote-apply write must not enqueue an echo outbox.
        assertTrue(authorized.saveBookmark(draft("https://example.com/b"), nextOp(), source = WriteSource.REMOTE_SYNC) is AppResult.Success)
        assertEquals(2, database.outboxDao().all().size)
    }

    @Test
    fun folderTreeCountsIncludeDescendantsButFilterShowsOnlyDirect() = runBlocking {
        val a = repository.createFolder(CreateFolderCommand("A", null), nextOp()).getOrNull()!!
        val b = repository.createFolder(CreateFolderCommand("B", a.id), nextOp()).getOrNull()!!
        val c = repository.createFolder(CreateFolderCommand("C", b.id), nextOp()).getOrNull()!!

        // A direct 2, B direct 3, C direct 1 -> subtree counts A=6, B=4, C=1.
        repeat(2) { repository.saveBookmark(draft("https://example.com/a/$it", folderId = a.id), nextOp()) }
        repeat(3) { repository.saveBookmark(draft("https://example.com/b/$it", folderId = b.id), nextOp()) }
        repository.saveBookmark(draft("https://example.com/c/0", folderId = c.id), nextOp())

        val counts = repository.observeFolders().first().associate { it.folder.name to it.subtreeBookmarkCount }
        assertEquals(6, counts.getValue("A"))
        assertEquals(4, counts.getValue("B"))
        assertEquals(1, counts.getValue("C"))

        // Clicking A filters only its OWN direct members (2), never the descendant members (L16/L17).
        val directA = repository.observeBookmarks(LibraryQuery(filter = LibraryFilter.ALL, folderId = a.id)).first()
        assertEquals(2, directA.size)
    }

    @Test
    fun legalFolderMoveRefreshesTreeImmediately() = runBlocking {
        val a = repository.createFolder(CreateFolderCommand("A", null), nextOp()).getOrNull()!!
        val b = repository.createFolder(CreateFolderCommand("B", null), nextOp()).getOrNull()!!
        // Initially both roots; moving B under A must show B at depth 1 in the next committed read.
        assertTrue(repository.moveFolder(MoveFolderCommand(b.id, a.id), nextOp()) is AppResult.Success)
        val tree = repository.observeFolders().first()
        assertEquals(listOf("A", "B"), tree.map { it.folder.name })
        assertEquals(listOf(0, 1), tree.map { it.depth })
    }

    @Test
    fun invalidFolderMoveKeepsTreeAndMembersUnchanged() = runBlocking {
        val a = repository.createFolder(CreateFolderCommand("A", null), nextOp()).getOrNull()!!
        val b = repository.createFolder(CreateFolderCommand("B", a.id), nextOp()).getOrNull()!!
        val id = createdId(repository.saveBookmark(draft("https://example.com/k", folderId = b.id), nextOp()))

        val before = repository.observeFolders().first().map { it.folder.id to it.folder.parentId }
        // A into its own descendant B -> cycle, rejected with zero tree/member change.
        val result = repository.moveFolder(MoveFolderCommand(a.id, b.id), nextOp())
        assertTrue(result is AppResult.Failure)
        assertEquals(AppErrorCode.FOLDER_CYCLE, (result as AppResult.Failure).error.code)

        val after = repository.observeFolders().first().map { it.folder.id to it.folder.parentId }
        assertEquals(before, after)
        assertEquals(
            b.id,
            repository.observeBookmark(com.dunodoge.flowpage.core.model.BookmarkId(id)).first()!!.folderId,
        )
    }
}