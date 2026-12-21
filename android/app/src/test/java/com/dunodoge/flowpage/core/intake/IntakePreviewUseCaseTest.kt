package com.dunodoge.flowpage.core.intake

import com.dunodoge.flowpage.core.contracts.AppResult
import com.dunodoge.flowpage.core.contracts.BookmarkDraft
import com.dunodoge.flowpage.core.contracts.CreateFolderCommand
import com.dunodoge.flowpage.core.contracts.IntakeSource
import com.dunodoge.flowpage.core.contracts.IntakeValidation
import com.dunodoge.flowpage.core.contracts.PrepareIntakeRequest
import com.dunodoge.flowpage.core.contracts.SaveBookmarkOutcome
import com.dunodoge.flowpage.core.contracts.fake.FakeDraftStore
import com.dunodoge.flowpage.core.contracts.fake.FakeLibraryRepository
import com.dunodoge.flowpage.core.model.OperationId
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@Suppress("UNCHECKED_CAST")
private fun <T> AppResult<T>.requireSuccess(): T = (this as AppResult.Success<T>).value

/**
 * Task 4.3: preview duplicate detection reports the CURRENT location (folder or recycle bin) and is
 * read-only; confirmation-time re-read re-evaluates against the latest facts (a target deleted before
 * confirm becomes NEW, and a trash duplicate never adds a second row).
 */
class IntakePreviewUseCaseTest {

    private fun previewUseCase(store: FakeDraftStore, repo: FakeLibraryRepository) =
        IntakePreviewUseCase(store, repo)

    private suspend fun prepareDraft(store: FakeDraftStore, url: String) =
        PrepareIntakeUseCase(store, ExplicitHttpLinkExtractor())
            .prepare(PrepareIntakeRequest(IntakeSource.BATCH, listOf(url)))
            .requireSuccess()

    @Test
    fun previewMarksExistingFolderLocation() = runTest {
        val repo = FakeLibraryRepository()
        val store = FakeDraftStore()
        val folder = repo.createFolder(CreateFolderCommand("工作", null), OperationId("f1")).requireSuccess()
        val created = repo.saveBookmark(
            BookmarkDraft("https://example.com/a", "A", folderId = folder.id),
            OperationId("s1"),
        ).requireSuccess() as SaveBookmarkOutcome.Created

        val draft = prepareDraft(store, "https://example.com/a")
        val previewed = previewUseCase(store, repo).preview(draft.draftId).requireSuccess()

        val item = previewed.items.single()
        assertEquals(IntakeValidation.OK, item.validation)
        assertEquals(created.bookmark.id, item.existingBookmarkId)
        assertEquals(false, item.existingLocation?.inTrash)
        assertEquals(listOf(folder), item.existingLocation?.folderPath)
    }

    @Test
    fun previewMarksTrashLocation() = runTest {
        val repo = FakeLibraryRepository()
        val store = FakeDraftStore()
        val created = repo.saveBookmark(BookmarkDraft("https://example.com/t", "T"), OperationId("s1"))
            .requireSuccess() as SaveBookmarkOutcome.Created
        repo.softDeleteBookmark(created.bookmark.id, OperationId("d1")).requireSuccess()

        val draft = prepareDraft(store, "https://example.com/t")
        val item = previewUseCase(store, repo).preview(draft.draftId).requireSuccess().items.single()

        assertEquals(created.bookmark.id, item.existingBookmarkId)
        assertEquals(true, item.existingLocation?.inTrash)
    }

    @Test
    fun previewIsReadOnly() = runTest {
        val repo = FakeLibraryRepository()
        val store = FakeDraftStore()
        repo.saveBookmark(BookmarkDraft("https://example.com/a", "A"), OperationId("s1")).requireSuccess()
        val baseline = repo.committedBookmarkCount()
        val outboxBaseline = repo.outboxWrites

        val draft = prepareDraft(store, "https://example.com/a")
        previewUseCase(store, repo).preview(draft.draftId).requireSuccess()

        assertEquals(baseline, repo.committedBookmarkCount())
        assertEquals(outboxBaseline, repo.outboxWrites)
    }

    @Test
    fun duplicateSaveNeverIncreasesTotal() = runTest {
        val repo = FakeLibraryRepository()
        val first = repo.saveBookmark(BookmarkDraft("https://example.com/x", "X"), OperationId("a"))
            .requireSuccess()
        val second = repo.saveBookmark(BookmarkDraft("https://example.com/x", "X"), OperationId("b"))
            .requireSuccess()

        assertTrue(first is SaveBookmarkOutcome.Created)
        assertTrue(second is SaveBookmarkOutcome.Existing)
        assertEquals(1, repo.committedBookmarkCount())
    }

    @Test
    fun disappearingTargetIsReevaluatedAsNew() = runTest {
        val repo = FakeLibraryRepository()
        val store = FakeDraftStore()
        val created = repo.saveBookmark(BookmarkDraft("https://example.com/gone", "G"), OperationId("s1"))
            .requireSuccess() as SaveBookmarkOutcome.Created

        val draft = prepareDraft(store, "https://example.com/gone")
        val previewed = previewUseCase(store, repo).preview(draft.draftId).requireSuccess()
        assertEquals(created.bookmark.id, previewed.items.single().existingBookmarkId)

        // Target is permanently deleted before confirmation.
        repo.purgeBookmark(created.bookmark.id, OperationId("p1")).requireSuccess()

        // Re-reading facts after the deletion shows no existing target (a stale preview is not trusted).
        val repreviewed = previewUseCase(store, repo).preview(draft.draftId).requireSuccess()
        assertNull(repreviewed.items.single().existingBookmarkId)

        // Confirmation re-reads Room through saveBookmark and creates a NEW bookmark.
        val outcome = repo.saveBookmark(BookmarkDraft("https://example.com/gone", "G"), OperationId("confirm"))
            .requireSuccess()
        assertTrue(outcome is SaveBookmarkOutcome.Created)
        assertEquals(1, repo.committedBookmarkCount())
    }
}