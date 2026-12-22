package com.dunodoge.flowpage.core.contracts

import com.dunodoge.flowpage.core.contracts.fake.FakeLibraryRepository
import com.dunodoge.flowpage.core.model.AppErrorCode
import com.dunodoge.flowpage.core.model.FolderId
import com.dunodoge.flowpage.core.model.OperationId
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

@Suppress("UNCHECKED_CAST")
private fun <T> AppResult<T>.requireSuccess(): T = (this as AppResult.Success<T>).value

/**
 * Consumer-expectation + implementation (fake) contract tests for [LibraryRepository]: Flow queries
 * observe committed facts, writes are idempotent by operationId, duplicate saves return the existing
 * location, and failures are surfaced (not swallowed).
 */
class LibraryRepositoryContractTest {

    private fun op(value: String) = OperationId(value)

    @Test
    fun saveCommitsAndIsObservableThroughFlow() = runTest {
        val repo = FakeLibraryRepository()
        val created = repo.saveBookmark(BookmarkDraft("https://example.com/a", "标题A"), op("op-save"))
            .requireSuccess() as SaveBookmarkOutcome.Created

        assertEquals(created.bookmark, repo.observeBookmark(created.bookmark.id).first())
        assertEquals(
            listOf(created.bookmark.id),
            repo.observeBookmarks(LibraryQuery()).first().map { it.id },
        )
    }

    @Test
    fun duplicateSaveReturnsExistingWithFolderLocation() = runTest {
        val repo = FakeLibraryRepository()
        val folder = repo.createFolder(CreateFolderCommand("工作", null), op("op-folder")).requireSuccess()
        val draft = BookmarkDraft("https://example.com/x", "X", folderId = folder.id)

        val first = repo.saveBookmark(draft, op("op-1")).requireSuccess() as SaveBookmarkOutcome.Created
        val existing = repo.saveBookmark(draft, op("op-2")).requireSuccess() as SaveBookmarkOutcome.Existing

        assertEquals(first.bookmark.id, existing.bookmarkId)
        assertEquals(listOf(folder), existing.folderPath)
        assertEquals(1, repo.committedBookmarkCount())
    }

    @Test
    fun operationIdReplayReturnsFirstResultWithoutDoubleWrite() = runTest {
        val repo = FakeLibraryRepository()
        val draft = BookmarkDraft("https://example.com/y", "Y")
        val first = repo.saveBookmark(draft, op("same")).requireSuccess() as SaveBookmarkOutcome.Created
        val replay = repo.saveBookmark(draft, op("same")).requireSuccess() as SaveBookmarkOutcome.Created

        assertEquals(first.bookmark.id, replay.bookmark.id)
        assertEquals(1, repo.committedBookmarkCount())
    }

    @Test
    fun failureIsSurfacedAndNothingPersisted() = runTest {
        val repo = FakeLibraryRepository()
        repo.failNext = AppError(AppErrorCode.LOCAL_WRITE_FAILED, OperationKind.SAVE_BOOKMARK)

        val result = repo.saveBookmark(BookmarkDraft("https://example.com/z", "Z"), op("fail"))

        assertTrue(result is AppResult.Failure)
        assertEquals(AppErrorCode.LOCAL_WRITE_FAILED, (result as AppResult.Failure).error.code)
        assertEquals(0, repo.committedBookmarkCount())
        assertTrue(repo.observeBookmarks(LibraryQuery()).first().isEmpty())
    }

    @Test
    fun updateAndCountsReflectCommittedState() = runTest {
        val repo = FakeLibraryRepository()
        val created = repo.saveBookmark(BookmarkDraft("https://example.com/m", "Old"), op("s"))
            .requireSuccess() as SaveBookmarkOutcome.Created

        repo.updateBookmark(created.bookmark.id, BookmarkMetadataChange("New"), op("u")).requireSuccess()

        assertEquals("New", repo.observeBookmark(created.bookmark.id).first()?.title)
        assertEquals(1, repo.observeCounts().first().bookmarkCount)
    }

    @Test
    fun movingFolderIntoOwnSubtreeReturnsCycle() = runTest {
        val repo = FakeLibraryRepository()
        val parent = repo.createFolder(CreateFolderCommand("P", null), op("p")).requireSuccess()
        val child = repo.createFolder(CreateFolderCommand("C", parent.id), op("c")).requireSuccess()

        val result = repo.moveFolder(MoveFolderCommand(parent.id, child.id), op("mv"))

        assertTrue(result is AppResult.Failure)
        assertEquals(AppErrorCode.FOLDER_CYCLE, (result as AppResult.Failure).error.code)
    }

    @Test
    fun softDeleteFolderRecyclesWholeSubtreeAsOneGroup() = runTest {
        val repo = FakeLibraryRepository()
        val folder = repo.createFolder(CreateFolderCommand("F", null), op("f")).requireSuccess()
        val created = repo.saveBookmark(
            BookmarkDraft("https://example.com/in", "In", folderId = folder.id),
            op("b"),
        ).requireSuccess() as SaveBookmarkOutcome.Created

        // D11 (supersedes B-06): deleting a folder recycles the folder AND its members into one group;
        // members are NOT moved to root — they go to the recycle bin with the same deletion group id.
        repo.softDeleteFolder(folder.id, op("delf")).requireSuccess()

        val member = repo.peekBookmark(created.bookmark.id)!!
        assertEquals(folder.id, member.folderId)
        assertTrue(member.isDeleted)
        assertEquals(member.deletionGroupId, repo.snapshotFolders().first { it.id == folder.id }.deletionGroupId)
    }

    @Test
    fun restoreBookmarkWithInvalidFolderFallsBackToRoot() = runTest {
        val repo = FakeLibraryRepository()
        val ghost = FolderId("ghost-folder")
        val created = repo.saveBookmark(
            BookmarkDraft("https://example.com/g", "G", folderId = ghost),
            op("s"),
        ).requireSuccess() as SaveBookmarkOutcome.Created

        repo.softDeleteBookmark(created.bookmark.id, op("sd")).requireSuccess()
        repo.restoreBookmark(created.bookmark.id, op("rs")).requireSuccess()

        val restored = repo.peekBookmark(created.bookmark.id)!!
        assertEquals(null, restored.folderId)
        assertEquals(false, restored.isDeleted)
    }

    @Test
    fun restoreBookmarkWithValidFolderKeepsFolder() = runTest {
        val repo = FakeLibraryRepository()
        val folder = repo.createFolder(CreateFolderCommand("V", null), op("f")).requireSuccess()
        val created = repo.saveBookmark(
            BookmarkDraft("https://example.com/v", "V", folderId = folder.id),
            op("s"),
        ).requireSuccess() as SaveBookmarkOutcome.Created

        repo.softDeleteBookmark(created.bookmark.id, op("sd")).requireSuccess()
        repo.restoreBookmark(created.bookmark.id, op("rs")).requireSuccess()

        assertEquals(folder.id, repo.peekBookmark(created.bookmark.id)!!.folderId)
    }

    @Test
    fun createFolderSameParentNameConflict() = runTest {
        val repo = FakeLibraryRepository()
        repo.createFolder(CreateFolderCommand("工作", null), op("f1")).requireSuccess()

        val duplicate = repo.createFolder(CreateFolderCommand("  工作  ", null), op("f2"))

        assertTrue(duplicate is AppResult.Failure)
        assertEquals(AppErrorCode.FOLDER_NAME_CONFLICT, (duplicate as AppResult.Failure).error.code)
    }

    @Test
    fun createFolderSameNameUnderDifferentParentsIsAllowed() = runTest {
        val repo = FakeLibraryRepository()
        val parentA = repo.createFolder(CreateFolderCommand("A", null), op("a")).requireSuccess()
        val parentB = repo.createFolder(CreateFolderCommand("B", null), op("b")).requireSuccess()

        val childA = repo.createFolder(CreateFolderCommand("X", parentA.id), op("x1"))
        val childB = repo.createFolder(CreateFolderCommand("X", parentB.id), op("x2"))

        assertTrue(childA is AppResult.Success)
        assertTrue(childB is AppResult.Success)
    }
}