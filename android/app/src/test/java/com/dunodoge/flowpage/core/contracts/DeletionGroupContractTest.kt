package com.dunodoge.flowpage.core.contracts

import com.dunodoge.flowpage.core.contracts.fake.FakeCollectionRepository
import com.dunodoge.flowpage.core.contracts.fake.FakeLibraryRepository

import com.dunodoge.flowpage.core.model.BookmarkId
import com.dunodoge.flowpage.core.model.FolderId
import com.dunodoge.flowpage.core.model.OperationId
import com.dunodoge.flowpage.core.model.ReadState
import com.dunodoge.flowpage.core.model.Retention
import com.dunodoge.flowpage.core.model.TagId
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@Suppress("UNCHECKED_CAST")
private fun <T> AppResult<T>.ok(): T = (this as AppResult.Success<T>).value

/**
 * D11 deletion-group contract flow (task 6.3 / L18 / L24 / L25) against the production-semantics fakes:
 * whole-subtree recycle, single-item restore of only the needed ancestors, state preservation,
 * explicit same-parent restore conflict, group purge and empty-trash. The fakes back onto one store, so
 * each assertion observes a real committed fact (not a stub).
 */
class DeletionGroupContractTest {

    private suspend fun tree(inner: FakeLibraryRepository): Triple<com.dunodoge.flowpage.core.model.Folder, com.dunodoge.flowpage.core.model.Folder, com.dunodoge.flowpage.core.model.Folder> {
        val a = inner.createFolder(CreateFolderCommand("A", null), OperationId("fa")).ok()
        val b = inner.createFolder(CreateFolderCommand("B", a.id), OperationId("fb")).ok()
        val c = inner.createFolder(CreateFolderCommand("C", b.id), OperationId("fc")).ok()
        return Triple(a, b, c)
    }

    private suspend fun save(inner: FakeLibraryRepository, url: String, folderId: FolderId? = null): BookmarkId {
        val created = inner.saveBookmark(BookmarkDraft(url, url, folderId = folderId), OperationId("s-$url"))
            .ok() as SaveBookmarkOutcome.Created
        return created.bookmark.id
    }

    @Test
    fun deleteFolderTreeRecyclesSubtreeAndMembersAsOneGroupWithRetention() = runTest {
        val inner = FakeLibraryRepository()
        val collection = FakeCollectionRepository(inner)
        val (a, b, c) = tree(inner)
        val inA = save(inner, "https://example.com/a", a.id)
        val inC = save(inner, "https://example.com/c", c.id)

        val preview = collection.deleteFolderTree(a.id, OperationId("del")).ok()

        assertEquals(setOf(a.id, b.id, c.id), preview.subtreeFolderIds)
        assertEquals(setOf(inA, inC), preview.memberBookmarkIds)
        assertEquals(2, preview.affectedCount)
        val groupId = preview.deletionGroupId.value
        // Every recycled bookmark retains its folder link and shares the group id + a 30-day retention.
        for (id in listOf(inA, inC)) {
            val member = inner.peekBookmark(id)!!
            assertNotNull(member.deletedAt)
            assertEquals(groupId, member.deletionGroupId)
            assertEquals(member.deletedAt!! + Retention.SOFT_DELETE_RETENTION_MILLIS, member.purgeAfter)
        }
        // The whole subtree is trashed and shares the group id.
        val trashedFolders = inner.snapshotFolders().filter { it.deletedAt != null }
        assertEquals(setOf(a.id, b.id, c.id), trashedFolders.map { it.id }.toSet())
        assertTrue(trashedFolders.all { it.deletionGroupId == groupId })
    }

    @Test
    fun singleItemRestoreBringsBackOnlyNecessaryAncestorsAndLeavesOthersTrashed() = runTest {
        val inner = FakeLibraryRepository()
        val collection = FakeCollectionRepository(inner)
        val (a, b, c) = tree(inner)
        val inA = save(inner, "https://example.com/a", a.id)
        val inB = save(inner, "https://example.com/b", b.id)
        val inC = save(inner, "https://example.com/c", c.id)
        val preview = collection.deleteFolderTree(a.id, OperationId("del")).ok()

        val outcome = collection.restoreDeletionGroup(
            RestoreCommand(preview.deletionGroupId, bookmarkIds = setOf(inC)),
        ).ok()

        assertEquals(setOf(inC), outcome.restoredBookmarkIds)
        // The whole ancestor chain A->B->C is restored so C is visible again.
        assertEquals(setOf(a.id, b.id, c.id), outcome.restoredFolderIds)
        assertEquals(c.id, inner.peekBookmark(inC)!!.folderId)
        assertNull(inner.peekBookmark(inC)!!.deletedAt)
        // Other members stay in the recycle bin.
        assertNotNull(inner.peekBookmark(inA)!!.deletedAt)
        assertNotNull(inner.peekBookmark(inB)!!.deletedAt)
    }

    @Test
    fun wholeGroupRestorePreservesTagsStarArchiveAndRead() = runTest {
        val inner = FakeLibraryRepository()
        val collection = FakeCollectionRepository(inner)
        val folder = inner.createFolder(CreateFolderCommand("Inbox", null), OperationId("f")).ok()
        val id = save(inner, "https://example.com/m", folder.id)
        inner.mutateBookmark(id) { it.copy(starred = true, archived = true, readState = ReadState.READ) }
        inner.seedTagAssociation(id, "work")
        val preview = collection.deleteFolderTree(folder.id, OperationId("del")).ok()

        collection.restoreDeletionGroup(RestoreCommand(preview.deletionGroupId)).ok()

        val restored = inner.peekBookmark(id)!!
        assertNull(restored.deletedAt)
        assertEquals(folder.id, restored.folderId)
        assertTrue(restored.starred)
        assertTrue(restored.archived)
        assertEquals(ReadState.READ, restored.readState)
        assertTrue(inner.snapshotTagIds(id).contains(inner.tagIdForName("work") as TagId))
    }

    @Test
    fun restoreReportsSameParentConflictAndAppliesNothing() = runTest {
        val inner = FakeLibraryRepository()
        val collection = FakeCollectionRepository(inner)
        val folder = inner.createFolder(CreateFolderCommand("Work", null), OperationId("f")).ok()
        val id = save(inner, "https://example.com/w", folder.id)
        val preview = collection.deleteFolderTree(folder.id, OperationId("del")).ok()

        // Recycle period frees the name slot, so a fresh folder may reuse "Work"; restore then conflicts.
        val replacement = inner.createFolder(CreateFolderCommand("Work", null), OperationId("f2")).ok()

        val outcome = collection.restoreDeletionGroup(RestoreCommand(preview.deletionGroupId)).ok()

        assertEquals(1, outcome.conflicts.size)
        assertEquals(RestoreConflictKind.FOLDER_NAME_CONFLICT, outcome.conflicts.single().kind)
        // Nothing restored: old folder + member still in the recycle bin; the live replacement is untouched.
        assertNotNull(inner.peekBookmark(id)!!.deletedAt)
        assertNotNull(inner.snapshotFolders().first { it.id == folder.id }.deletedAt)
        assertNull(inner.snapshotFolders().first { it.id == replacement.id }.deletedAt)
    }

    @Test
    fun purgeDeletionGroupWritesTombstoneSemanticsByRemovingAllGroupRows() = runTest {
        val inner = FakeLibraryRepository()
        val collection = FakeCollectionRepository(inner)
        val (a, _, c) = tree(inner)
        val inA = save(inner, "https://example.com/a", a.id)
        val inC = save(inner, "https://example.com/c", c.id)
        val preview = collection.deleteFolderTree(a.id, OperationId("del")).ok()

        val purged = collection.purgeDeletionGroup(preview.deletionGroupId, OperationId("purge")).ok()

        assertEquals(5, purged) // three folders (A,B,C) + two member bookmarks
        assertNull(inner.peekBookmark(inA))
        assertNull(inner.peekBookmark(inC))
        assertTrue(inner.snapshotFolders().none { it.deletionGroupId == preview.deletionGroupId.value })
    }

    @Test
    fun emptyTrashRemovesEveryTrashedRowAndKeepsActive() = runTest {
        val inner = FakeLibraryRepository()
        val collection = FakeCollectionRepository(inner)
        val keep = save(inner, "https://example.com/keep")
        val direct = save(inner, "https://example.com/direct")
        inner.softDeleteBookmark(direct, OperationId("sd")).ok()

        val purged = collection.emptyTrash(OperationId("empty")).ok()

        assertTrue(purged >= 1)
        assertNull(inner.peekBookmark(direct))
        assertNotNull(inner.peekBookmark(keep))
        assertFalse(inner.peekBookmark(keep)!!.isDeleted)
    }
}