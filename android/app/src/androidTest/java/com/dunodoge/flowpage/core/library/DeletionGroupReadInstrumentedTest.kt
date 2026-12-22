package com.dunodoge.flowpage.core.library

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.dunodoge.flowpage.core.contracts.BookmarkDraft
import com.dunodoge.flowpage.core.contracts.CreateFolderCommand
import com.dunodoge.flowpage.core.contracts.DeletePreview
import com.dunodoge.flowpage.core.contracts.RestoreCommand
import com.dunodoge.flowpage.core.contracts.getOrNull
import com.dunodoge.flowpage.core.database.FlowPageDatabase
import com.dunodoge.flowpage.core.model.BookmarkId
import com.dunodoge.flowpage.core.model.Folder
import com.dunodoge.flowpage.core.model.OperationId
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
 * Real Room/SQLite integration for the delete-group read surface (task 6.7 / L18): a folder-subtree
 * delete is aggregated by `deletionGroupId` into one [com.dunodoge.flowpage.core.contracts.DeletionGroupSummary]
 * with the right folder/bookmark counts and top-most folder name, a same-parent same-name restore conflict
 * reports without applying anything, and a clean restore removes the group from the recycle-bin list.
 */
@RunWith(AndroidJUnit4::class)
class DeletionGroupReadInstrumentedTest {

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
        repository = RoomLibraryRepository(database, coordinator())
    }

    @After
    fun tearDown() {
        database.close()
    }

    private fun coordinator(): LibraryWriteCoordinator = LibraryWriteCoordinator(
        database = database,
        writerId = WriterId("w"),
        clock = { now },
        idGenerator = { "id-${seq.incrementAndGet()}" },
        authorizedConnections = { emptyList() },
    )

    private fun nextOp(): OperationId = OperationId("op-${seq.incrementAndGet()}")

    private suspend fun createFolder(name: String, parent: Folder?): Folder =
        repository.createFolder(CreateFolderCommand(name, parent?.id), nextOp()).getOrNull()!!

    private suspend fun saveInto(folder: Folder, slug: String): BookmarkId {
        val outcome = repository.saveBookmark(
            BookmarkDraft(rawUrl = "https://example.com/$slug", title = "T-$slug", folderId = folder.id),
            nextOp(),
        ).getOrNull()!!
        return (outcome as com.dunodoge.flowpage.core.contracts.SaveBookmarkOutcome.Created).bookmark.id
    }

    @Test
    fun subtreeDeleteListsOneGroupWithCountsAndRootName() = runBlocking {
        val parent = createFolder("Parent", null)
        val child = createFolder("Child", parent)
        saveInto(parent, "a")
        saveInto(child, "b")
        saveInto(child, "c")

        val preview: DeletePreview = repository.deleteFolderTree(parent.id, nextOp()).getOrNull()!!

        val groups = repository.observeDeletionGroups().first()
        assertEquals(1, groups.size)
        val group = groups.single()
        assertEquals(preview.deletionGroupId, group.groupId)
        assertEquals("Parent", group.rootFolderName)
        assertEquals(2, group.folderCount) // Parent + Child
        assertEquals(3, group.bookmarkCount) // 1 directly + 2 under child
    }

    @Test
    fun restoreNameConflictReportsAndAppliesNothing() = runBlocking {
        val parent = createFolder("Parent", null)
        val child = createFolder("Child", parent)
        saveInto(child, "a")
        saveInto(child, "b")
        val preview = repository.deleteFolderTree(parent.id, nextOp()).getOrNull()!!

        // Reuse the freed same-parent name while the group is in the recycle bin.
        createFolder("Parent", null)

        val outcome = repository.restoreDeletionGroup(RestoreCommand(preview.deletionGroupId)).getOrNull()!!
        assertTrue(outcome.conflicts.isNotEmpty())
        assertTrue(outcome.restoredBookmarkIds.isEmpty())
        assertTrue(outcome.restoredFolderIds.isEmpty())

        // Zero application: the group is still listed unchanged and its members stay trashed.
        val groups = repository.observeDeletionGroups().first()
        assertEquals(1, groups.size)
        assertEquals(2, groups.single().bookmarkCount)
        assertEquals(2, groups.single().folderCount)
    }

    @Test
    fun cleanRestoreRemovesTheGroupAndRevealsMembers() = runBlocking {
        val parent = createFolder("Parent", null)
        val child = createFolder("Child", parent)
        val bookmarkId = saveInto(child, "a")
        val preview = repository.deleteFolderTree(parent.id, nextOp()).getOrNull()!!

        val outcome = repository.restoreDeletionGroup(RestoreCommand(preview.deletionGroupId)).getOrNull()!!
        assertTrue(outcome.conflicts.isEmpty())
        assertNotNull(outcome.restoredBookmarkIds.firstOrNull())

        assertTrue(repository.observeDeletionGroups().first().isEmpty())
        assertNull(repository.observeBookmark(bookmarkId).first()!!.deletedAt)
    }

    @Test
    fun singleItemRestoreRevealsOneMemberAndKeepsOthersTrashed() = runBlocking {
        val parent = createFolder("Parent", null)
        val child = createFolder("Child", parent)
        val first = saveInto(child, "a")
        val second = saveInto(child, "b")
        val preview = repository.deleteFolderTree(parent.id, nextOp()).getOrNull()!!

        val members = repository.observeDeletionGroupMembers(preview.deletionGroupId).first()
        assertEquals(2, members.size)

        repository.restoreDeletionGroup(
            RestoreCommand(preview.deletionGroupId, bookmarkIds = setOf(first)),
        ).getOrNull()!!

        assertNull(repository.observeBookmark(first).first()!!.deletedAt)
        assertNotNull(repository.observeBookmark(second).first()!!.deletedAt)
    }
}