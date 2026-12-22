package com.dunodoge.flowpage.core.library

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4

import com.dunodoge.flowpage.core.contracts.BookmarkDraft
import com.dunodoge.flowpage.core.contracts.CreateFolderCommand
import com.dunodoge.flowpage.core.contracts.RestoreCommand
import com.dunodoge.flowpage.core.contracts.RestoreConflictKind
import com.dunodoge.flowpage.core.contracts.SaveBookmarkOutcome
import com.dunodoge.flowpage.core.contracts.getOrNull
import com.dunodoge.flowpage.core.database.FlowPageDatabase
import com.dunodoge.flowpage.core.database.PurgeJournalEntity
import com.dunodoge.flowpage.core.model.BookmarkId
import com.dunodoge.flowpage.core.model.FolderId
import com.dunodoge.flowpage.core.model.NameKey
import com.dunodoge.flowpage.core.model.OperationId
import com.dunodoge.flowpage.core.database.ReadState
import com.dunodoge.flowpage.core.model.Retention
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
 * Real Room/SQLite coverage for deletion-group semantics (task 6.3 / D11 / L18 / L24 / L25):
 * whole-subtree recycle with 30-day retention, single-item restore of only the needed ancestors,
 * explicit same-parent restore conflict, state preservation, tombstone+PurgeJournal on purge, expiry,
 * and journal recovery after an interrupted purge.
 */
@RunWith(AndroidJUnit4::class)
class DeletionGroupInstrumentedTest {

    private lateinit var database: FlowPageDatabase
    private lateinit var coordinator: LibraryWriteCoordinator
    private lateinit var repository: RoomLibraryRepository
    private var now = 1_000L
    private val seq = AtomicInteger(0)

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        database = Room.inMemoryDatabaseBuilder(context, FlowPageDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        coordinator = newCoordinator()
        repository = RoomLibraryRepository(database, coordinator)
    }

    private fun newCoordinator(): LibraryWriteCoordinator = LibraryWriteCoordinator(
        database = database,
        writerId = WriterId("w"),
        clock = { now },
        idGenerator = { "id-${seq.incrementAndGet()}" },
    )

    @After
    fun tearDown() {
        database.close()
    }

    private fun op(): OperationId = OperationId("op-${seq.incrementAndGet()}")

    private suspend fun folder(name: String, parent: FolderId?): FolderId =
        repository.createFolder(CreateFolderCommand(name, parent), op()).getOrNull()!!.id

    private suspend fun save(url: String, folderId: FolderId? = null): BookmarkId =
        (repository.saveBookmark(BookmarkDraft(url, url, folderId = folderId), op()).getOrNull()
            as SaveBookmarkOutcome.Created).bookmark.id

    @Test
    fun deleteFolderTreeGroupsSubtreeMembersWith30DayRetention() = runBlocking {
        val a = folder("A", null)
        val b = folder("B", a)
        val c = folder("C", b)
        val ma = save("https://example.com/a", a)
        val mb = save("https://example.com/b", b)
        val mc = save("https://example.com/c", c)

        val preview = repository.deleteFolderTree(a, op()).getOrNull()!!
        assertEquals(setOf(a, b, c), preview.subtreeFolderIds)
        assertEquals(setOf(ma, mb, mc), preview.memberBookmarkIds)
        assertEquals(3, preview.affectedCount)
        val group = preview.deletionGroupId.value

        for (id in listOf(ma, mb, mc)) {
            val entity = database.bookmarkDao().findById(id.value)!!
            assertNotNull(entity.deletedAt)
            assertEquals(group, entity.deletionGroupId)
            assertEquals(entity.deletedAt!! + Retention.SOFT_DELETE_RETENTION_MILLIS, entity.purgeAfter)
            // Members keep their folder link (in the recycle bin) rather than moving to root.
            assertEquals(
                when (id) { ma -> a; mb -> b; else -> c }.value,
                entity.folderId,
            )
        }
        val root = database.folderDao().findById(a.value)!!
        assertNotNull(root.deletedAt)
        assertTrue(root.deletedDirectly)
        assertEquals(group, root.deletionGroupId)
        // Trashed folders release their name slot (D11).
        assertTrue(root.nameKey != NameKey.of("A"))
        assertTrue(repository.observeFolders().first().isEmpty())
    }

    @Test
    fun singleItemRestoreRestoresNecessaryAncestorsAndLeavesOthersTrashed() = runBlocking {
        val a = folder("A", null)
        val b = folder("B", a)
        val c = folder("C", b)
        val ma = save("https://example.com/a", a)
        val mb = save("https://example.com/b", b)
        val mc = save("https://example.com/c", c)
        val preview = repository.deleteFolderTree(a, op()).getOrNull()!!

        val outcome = repository.restoreDeletionGroup(
            RestoreCommand(preview.deletionGroupId, bookmarkIds = setOf(mc)),
        ).getOrNull()!!

        assertEquals(setOf(mc), outcome.restoredBookmarkIds)
        assertEquals(setOf(a, b, c), outcome.restoredFolderIds)
        assertEquals(c, database.bookmarkDao().findById(mc.value)!!.folderId?.let(::FolderId))
        assertNull(database.bookmarkDao().findById(mc.value)!!.deletedAt)
        // Other members stay in the recycle bin.
        assertNotNull(database.bookmarkDao().findById(ma.value)!!.deletedAt)
        assertNotNull(database.bookmarkDao().findById(mb.value)!!.deletedAt)
        // Restored folders are live again with real name keys.
        assertEquals(NameKey.of("A"), database.folderDao().findById(a.value)!!.nameKey)
    }

    @Test
    fun restorePreservesTagsStarArchiveAndReadState() = runBlocking {
        val f = folder("Inbox", null)
        val id = save("https://example.com/m", f)
        repository.replaceTags(id, listOf("work"), op())
        database.bookmarkDao().updateBusinessState(id.value, ReadState.READ, starred = true, archived = true)
        val preview = repository.deleteFolderTree(f, op()).getOrNull()!!

        repository.restoreDeletionGroup(RestoreCommand(preview.deletionGroupId)).getOrNull()!!

        val restored = database.bookmarkDao().findById(id.value)!!
        assertNull(restored.deletedAt)
        assertEquals(f.value, restored.folderId)
        assertEquals(ReadState.READ, restored.readState)
        assertTrue(restored.starred)
        assertTrue(restored.archived)
        assertEquals(1, database.bookmarkTagDao().tagIdsOf(id.value).size)
    }

    @Test
    fun restoreReportsSameParentConflictAndAppliesNothing() = runBlocking {
        val work = folder("Work", null)
        val member = save("https://example.com/w", work)
        val preview = repository.deleteFolderTree(work, op()).getOrNull()!!

        // Name slot freed on recycle, so a fresh "Work" can be created; restoring the old one conflicts.
        val replacement = folder("Work", null)

        val outcome = repository.restoreDeletionGroup(RestoreCommand(preview.deletionGroupId)).getOrNull()!!

        assertEquals(1, outcome.conflicts.size)
        assertEquals(RestoreConflictKind.FOLDER_NAME_CONFLICT, outcome.conflicts.single().kind)
        assertTrue(outcome.restoredBookmarkIds.isEmpty())
        assertTrue(outcome.restoredFolderIds.isEmpty())
        // Nothing changed: old folder + member still trashed; replacement stays live.
        assertNotNull(database.folderDao().findById(work.value)!!.deletedAt)
        assertNotNull(database.bookmarkDao().findById(member.value)!!.deletedAt)
        assertNull(database.folderDao().findById(replacement.value)!!.deletedAt)
    }

    @Test
    fun purgeDeletionGroupWritesTombstonesAndCompletedJournal() = runBlocking {
        val a = folder("A", null)
        val b = folder("B", a)
        val ma = save("https://example.com/a", a)
        val mb = save("https://example.com/b", b)
        val preview = repository.deleteFolderTree(a, op()).getOrNull()!!

        val purged = repository.purgeDeletionGroup(preview.deletionGroupId, op()).getOrNull()!!

        assertEquals(4, purged) // 2 folders + 2 members
        assertNull(database.bookmarkDao().findById(ma.value))
        assertNull(database.bookmarkDao().findById(mb.value))
        assertNull(database.folderDao().findById(a.value))
        assertNull(database.folderDao().findById(b.value))
        assertEquals(1, database.tombstoneDao().countOf(SyncEntityType.BOOKMARK.name, ma.value))
        assertEquals(1, database.tombstoneDao().countOf(SyncEntityType.FOLDER.name, a.value))
        assertEquals(0, database.purgeJournalDao().countByStatus("PENDING"))
        assertEquals(4, database.purgeJournalDao().countByStatus("DONE"))
    }

    @Test
    fun expiredDeletionGroupIsPurgedWithTombstones() = runBlocking {
        val a = folder("A", null)
        val member = save("https://example.com/a", a)
        repository.deleteFolderTree(a, op()).getOrNull()!!

        // Before the 30-day boundary nothing is purged.
        assertEquals(0, coordinator.purgeExpired(now + Retention.SOFT_DELETE_RETENTION_MILLIS - 1))
        assertNotNull(database.bookmarkDao().findById(member.value))

        val purged = coordinator.purgeExpired(now + Retention.SOFT_DELETE_RETENTION_MILLIS + 1)
        assertEquals(2, purged) // folder + member
        assertNull(database.bookmarkDao().findById(member.value))
        assertNull(database.folderDao().findById(a.value))
        assertEquals(1, database.tombstoneDao().countOf(SyncEntityType.BOOKMARK.name, member.value))
        assertEquals(1, database.tombstoneDao().countOf(SyncEntityType.FOLDER.name, a.value))
    }

    @Test
    fun interruptedPurgeJournalIsReconciledOnRestart() = runBlocking {
        // Simulate a crash after a folder purge committed its tombstone+row delete but before the journal
        // row was marked DONE (only file/index cleanup is post-commit for branches; folders have none).
        database.purgeJournalDao().insert(
            PurgeJournalEntity("leftover-j", SyncEntityType.FOLDER.name, "gone-folder", "PENDING", now),
        )
        assertEquals(1, database.purgeJournalDao().countByStatus("PENDING"))

        val done = coordinator.reconcilePurgeJournal()

        assertEquals(1, done)
        assertEquals(0, database.purgeJournalDao().countByStatus("PENDING"))
        assertEquals(1, database.purgeJournalDao().countByStatus("DONE"))
    }

    @Test
    fun emptyTrashPurgesEveryTrashedRow() = runBlocking {
        val keepFolder = folder("Keep", null)
        val keep = save("https://example.com/keep", keepFolder)
        val trashFolder = folder("Trash", null)
        val inTrash = save("https://example.com/trash", trashFolder)
        val directTrash = save("https://example.com/direct")
        repository.softDeleteBookmark(directTrash, op())
        repository.deleteFolderTree(trashFolder, op())

        val purged = repository.emptyTrash(op()).getOrNull()!!

        assertTrue(purged >= 3) // trashed folder + its member + the direct trashed bookmark, plus folder
        assertNull(database.bookmarkDao().findById(inTrash.value))
        assertNull(database.bookmarkDao().findById(directTrash.value))
        assertNull(database.folderDao().findById(trashFolder.value))
        // Non-trashed stays.
        assertNotNull(database.bookmarkDao().findById(keep.value))
        assertNotNull(database.folderDao().findById(keepFolder.value))
    }

    @Test
    fun singleBookmarkSoftDeleteFormsItsOwnGroupAndIsDirect() = runBlocking {
        val id = save("https://example.com/solo")
        repository.softDeleteBookmark(id, op())

        val entity = database.bookmarkDao().findById(id.value)!!
        assertNotNull(entity.deletedAt)
        assertNotNull(entity.deletionGroupId)
        assertTrue(entity.deletedDirectly)
    }

    @Test
    fun deleteFolderTreeEnqueuesDistinctOutboxRowsPerEntityWithoutKeyCollision() = runBlocking {
        val a = folder("A", null)
        val b = folder("B", a)
        save("https://example.com/a", a)
        save("https://example.com/b", b)

        // A fresh authorized coordinator enqueues one UPSERT per recycled folder + member. The outbox PK
        // is (operationId, connectionId), so distinct per-entity sub-keys must keep the inserts collision-free.
        val authorized = LibraryWriteCoordinator(
            database = database,
            writerId = WriterId("w"),
            clock = { now },
            idGenerator = { "id-${seq.incrementAndGet()}" },
            authorizedConnections = { listOf(com.dunodoge.flowpage.core.model.ConnectionId("c1")) },
        )
        val authorizedRepository = RoomLibraryRepository(database, authorized)
        authorizedRepository.deleteFolderTree(a, op()).getOrNull()!!

        assertEquals(4, database.outboxDao().all().size) // 2 folders + 2 members
        assertEquals(4, database.outboxDao().all().map { it.operationId }.toSet().size)
    }
}