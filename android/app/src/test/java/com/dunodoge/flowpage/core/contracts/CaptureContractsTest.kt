package com.dunodoge.flowpage.core.contracts

import com.dunodoge.flowpage.core.contracts.fake.FakeCaptureUseCase
import com.dunodoge.flowpage.core.contracts.fake.FakeExtractionProvider
import com.dunodoge.flowpage.core.contracts.fake.FakeLibraryRepository
import com.dunodoge.flowpage.core.model.Bookmark
import com.dunodoge.flowpage.core.model.BookmarkId
import com.dunodoge.flowpage.core.model.NormalizedUrl
import com.dunodoge.flowpage.core.model.OperationId
import com.dunodoge.flowpage.core.model.WriterId
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

@Suppress("UNCHECKED_CAST")
private fun <T> AppResult<T>.requireSuccess(): T = (this as AppResult.Success<T>).value

/**
 * Contract tests for post-commit capture (task 3.3 / D06): the version guard prevents a late capture
 * result from overwriting a newer user edit or a deleted bookmark, and offline/unsupported are normal
 * outcomes that never touch the saved bookmark.
 */
class CaptureContractsTest {

    private fun seed(repo: FakeLibraryRepository, id: BookmarkId, title: String): Bookmark {
        val bookmark = Bookmark(
            id = id,
            url = NormalizedUrl.requireValid("https://example.com/${id.value}"),
            title = title,
            folderId = null,
            rev = 1,
            modifiedAt = 100,
            writerId = WriterId("w"),
            deletedAt = null,
            purgeAfter = null,
        )
        repo.seedBookmark(bookmark)
        return bookmark
    }

    @Test
    fun captureWritesOnlyWhenVersionStillMatches() = runTest {
        val repo = FakeLibraryRepository()
        val bookmark = seed(repo, BookmarkId("b1"), "Original")
        val capture = FakeCaptureUseCase(repo).apply { capturedTitle = "Enriched" }

        val outcome = capture.capture(bookmark.id, bookmark.version, CaptureKind.METADATA).requireSuccess()

        assertTrue(outcome is CaptureOutcome.Captured)
        assertEquals("Enriched", repo.peekBookmark(bookmark.id)?.title)
    }

    @Test
    fun staleExpectedVersionNeverOverwritesUserEdit() = runTest {
        val repo = FakeLibraryRepository()
        val bookmark = seed(repo, BookmarkId("b2"), "Original")
        val originalVersion = bookmark.version
        // User edits the title between commit and the late capture result.
        repo.updateBookmark(bookmark.id, BookmarkMetadataChange("User edit"), OperationId("edit")).requireSuccess()
        val capture = FakeCaptureUseCase(repo).apply { capturedTitle = "Late result" }

        val outcome = capture.capture(bookmark.id, originalVersion, CaptureKind.METADATA).requireSuccess()

        assertEquals(CaptureOutcome.Rejected(CaptureRejection.VERSION_MISMATCH), outcome)
        assertEquals("User edit", repo.peekBookmark(bookmark.id)?.title)
    }

    @Test
    fun deletedBookmarkIsRejectedNotResurrected() = runTest {
        val repo = FakeLibraryRepository()
        val bookmark = seed(repo, BookmarkId("b3"), "Original")
        val version = bookmark.version
        repo.purgeBookmark(bookmark.id, OperationId("purge")).requireSuccess()
        val capture = FakeCaptureUseCase(repo)

        val outcome = capture.capture(bookmark.id, version, CaptureKind.ARTICLE).requireSuccess()

        assertEquals(CaptureOutcome.Rejected(CaptureRejection.BOOKMARK_GONE), outcome)
        assertEquals(null, repo.peekBookmark(bookmark.id))
    }

    @Test
    fun offlineIsPendingAndUnsupportedKeepsBookmark() = runTest {
        val repo = FakeLibraryRepository()
        val bookmark = seed(repo, BookmarkId("b4"), "Original")
        val capture = FakeCaptureUseCase(repo)

        capture.offline = true
        assertEquals(CaptureOutcome.Pending, capture.capture(bookmark.id, bookmark.version, CaptureKind.METADATA).requireSuccess())

        capture.offline = false
        capture.providerRegistered = false
        val unsupported = capture.capture(bookmark.id, bookmark.version, CaptureKind.ARTICLE).requireSuccess()
        assertTrue(unsupported is CaptureOutcome.Unsupported)
        assertEquals("Original", repo.peekBookmark(bookmark.id)?.title)
    }

    @Test
    fun extractionProviderIsScriptableAndSubstitutable() = runTest {
        val provider = FakeExtractionProvider()
        val url = NormalizedUrl.requireValid("https://example.com/a")
        val article = ExtractedArticle(url, "Title", "body text")
        provider.result = AppResult.Success(article)

        val result = provider.extract(ExtractionRequest(url)).requireSuccess()

        assertEquals(article, result)
        assertEquals(1, provider.calls)
        assertNotNull(provider.capability.providerId)
    }
}