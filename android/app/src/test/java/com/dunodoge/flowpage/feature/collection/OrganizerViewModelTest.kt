package com.dunodoge.flowpage.feature.collection

import androidx.lifecycle.SavedStateHandle
import com.dunodoge.flowpage.core.contracts.CreateFolderCommand
import com.dunodoge.flowpage.core.contracts.DeletePreview

import com.dunodoge.flowpage.core.contracts.fake.FakeLibraryRepository
import com.dunodoge.flowpage.core.contracts.getOrNull
import com.dunodoge.flowpage.core.library.TagFilterMigrationBus
import com.dunodoge.flowpage.core.model.BookmarkId
import com.dunodoge.flowpage.core.model.Folder
import com.dunodoge.flowpage.core.model.OperationId
import com.dunodoge.flowpage.core.ui.theme.FeedbackKind
import com.dunodoge.flowpage.feature.common.MutableConnectivitySource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** Organizer ViewModel tests (task 6.7 / L16-L20 / L31) over the production-semantics fake. */
@OptIn(ExperimentalCoroutinesApi::class)
class OrganizerViewModelTest {

    private lateinit var library: FakeLibraryRepository
    private var ops = 0

    @Before
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        library = FakeLibraryRepository()
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun op(): OperationId = OperationId("op-${++ops}")

    private suspend fun folder(name: String, parent: Folder? = null): Folder =
        library.createFolder(CreateFolderCommand(name, parent?.id), op()).getOrNull()!!

    private suspend fun saveBookmarkIn(folder: Folder, slug: String): BookmarkId {
        val outcome = library.saveBookmark(
            com.dunodoge.flowpage.core.contracts.BookmarkDraft("https://example.com/$slug", "t-$slug", folderId = folder.id),
            op(),
        ).getOrNull()!!
        return (outcome as com.dunodoge.flowpage.core.contracts.SaveBookmarkOutcome.Created).bookmark.id
    }

    @Test
    fun treeShowsHierarchyWithSubtreeCounts() = runTest {
        val parent = folder("Parent")
        val child = folder("Child", parent)
        library.saveBookmark(
            com.dunodoge.flowpage.core.contracts.BookmarkDraft("https://example.com/x", "x", folderId = child.id),
            op(),
        )
        val viewModel = OrganizerViewModel(library)

        val nodes = viewModel.folders.first()
        val parentNode = nodes.first { it.folder.id == parent.id }
        val childNode = nodes.first { it.folder.id == child.id }
        assertEquals(0, parentNode.depth)
        assertEquals(1, childNode.depth)
        // Parent count includes its descendant's bookmark.
        assertEquals(1, parentNode.subtreeBookmarkCount)
    }

    @Test
    fun illegalRenameReportsErrorAndChangesNothing() = runTest {
        folder("A")
        val b = folder("B")
        val viewModel = OrganizerViewModel(library)

        viewModel.renameFolder(b.id, "A")
        advanceUntilIdle()

        assertEquals(FeedbackKind.ERROR, viewModel.message.value?.kind)
        assertEquals("B", library.snapshotFolders().first { it.id == b.id }.name)
    }

    @Test
    fun tagMergeEmitsMigrationThatTheCollectionApplies() = runTest {
        val bus = TagFilterMigrationBus()
        library.ensureTagEntity("A")
        library.ensureTagEntity("B")
        val source = library.tagIdForName("A")!!
        val target = library.tagIdForName("B")!!

        val savedState = SavedStateHandle(mapOf("collection_tag" to source.value))
        val collection = CollectionViewModel(
            savedStateHandle = savedState,
            library = library,
            connectivitySource = MutableConnectivitySource(),
            tagFilterMigrations = bus.events,
        )
        val organizer = OrganizerViewModel(library, bus)

        organizer.mergeTag(source, target)
        advanceUntilIdle()

        // L20: the active tag filter migrated from the merged-away source to the target.
        assertEquals(target.value, savedState.get<String>("collection_tag"))
        assertEquals(target, collection.queryState.value.tagId)
    }

    @Test
    fun restoreConflictSetsConflictState() = runTest {
        val parent = folder("Parent")
        val child = folder("Child", parent)
        library.saveBookmark(
            com.dunodoge.flowpage.core.contracts.BookmarkDraft("https://example.com/y", "y", folderId = child.id),
            op(),
        )
        val preview: DeletePreview = library.deleteFolderTree(parent.id, op()).getOrNull()!!
        // Reuse the freed same-parent name so the restore hits an explicit conflict.
        folder("Parent")

        val viewModel = OrganizerViewModel(library)
        viewModel.restoreGroup(preview.deletionGroupId)
        advanceUntilIdle()

        assertNotNull(viewModel.restoreConflict.value)
    }

    @Test
    fun purgeGroupRemovesItFromTrash() = runTest {
        val parent = folder("Parent")
        folder("Child", parent)
        val preview = library.deleteFolderTree(parent.id, op()).getOrNull()!!
        val viewModel = OrganizerViewModel(library)

        viewModel.requestPurgeGroup(preview.deletionGroupId, "Parent", 2)
        viewModel.confirmPurgeGroup()
        advanceUntilIdle()

        assertTrue(viewModel.trashGroups.first().isEmpty())
        assertEquals(FeedbackKind.SUCCESS, viewModel.message.value?.kind)
    }

    @Test
    fun organizerUnavailableWhenNoRepository() = runTest {
        val viewModel = OrganizerViewModel(null)
        assertTrue(!viewModel.organizerAvailable)
        assertTrue(viewModel.folders.first().isEmpty())
    }

    @Test
    fun singleRestoreRevealsOneBookmarkAndLeavesOthersTrashed() = runTest {
        val parent = folder("Parent")
        val child = folder("Child", parent)
        val b1 = saveBookmarkIn(child, "a")
        val b2 = saveBookmarkIn(child, "b")
        val preview = library.deleteFolderTree(parent.id, op()).getOrNull()!!
        val viewModel = OrganizerViewModel(library)

        viewModel.expandGroup(preview.deletionGroupId)
        advanceUntilIdle()
        assertEquals(2, viewModel.groupMembers.value[preview.deletionGroupId].orEmpty().size)

        viewModel.restoreSingle(preview.deletionGroupId, b1)
        advanceUntilIdle()

        // Selected bookmark restored & visible; the other member stays in the recycle bin (L18).
        assertNull(library.peekBookmark(b1)?.deletedAt)
        assertNotNull(library.peekBookmark(b2)?.deletedAt)
    }

    @Test
    fun illegalMoveIntoDescendantChangesNothing() = runTest {
        val parent = folder("Parent")
        val child = folder("Child", parent)
        val viewModel = OrganizerViewModel(library)

        viewModel.moveFolder(parent.id, child.id)
        advanceUntilIdle()

        assertEquals(FeedbackKind.ERROR, viewModel.message.value?.kind)
        val folders = library.snapshotFolders()
        assertNull(folders.first { it.id == parent.id }.parentId)
        assertEquals(parent.id, folders.first { it.id == child.id }.parentId)
    }
}