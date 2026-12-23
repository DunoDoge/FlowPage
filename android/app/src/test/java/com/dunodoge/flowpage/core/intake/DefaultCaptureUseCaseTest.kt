package com.dunodoge.flowpage.core.intake

import com.dunodoge.flowpage.core.contracts.AppError
import com.dunodoge.flowpage.core.contracts.AppResult
import com.dunodoge.flowpage.core.contracts.CaptureKind
import com.dunodoge.flowpage.core.contracts.CaptureOutcome
import com.dunodoge.flowpage.core.contracts.CaptureRejection
import com.dunodoge.flowpage.core.contracts.ExtractedArticle
import com.dunodoge.flowpage.core.contracts.SnapshotHandle
import com.dunodoge.flowpage.core.contracts.fake.FakeExtractionProvider
import com.dunodoge.flowpage.core.files.sha256Hex
import com.dunodoge.flowpage.core.intake.fake.FakePageMetadataFetcher
import com.dunodoge.flowpage.core.library.CaptureBookmarkSnapshot
import com.dunodoge.flowpage.core.library.fake.FakeCaptureBookmarkStore
import com.dunodoge.flowpage.core.model.AppErrorCode
import com.dunodoge.flowpage.core.model.ArticleBlock
import com.dunodoge.flowpage.core.model.BookmarkId
import com.dunodoge.flowpage.core.model.NormalizedUrl
import com.dunodoge.flowpage.core.model.SnapshotDocument
import com.dunodoge.flowpage.core.model.VersionStamp
import com.dunodoge.flowpage.core.model.WriterId
import com.dunodoge.flowpage.core.reader.SnapshotCodec
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

@Suppress("UNCHECKED_CAST")
private fun <T> AppResult<T>.value(): T = (this as AppResult.Success<T>).value

/**
 * Task 4.5 (matrix I12/I13): post-commit capture enriches a saved bookmark under the D06 version guard
 * and never rolls it back. Covers offline/timeout (Pending), non-retryable failure, user-edit and delete
 * races (Rejected), unregistered provider (Unsupported), fallback-title replacement, and real article
 * write-through (snapshot + body index).
 */
class DefaultCaptureUseCaseTest {

    private fun snapshot(
        id: String = "b1",
        url: String = "https://example.com/article",
        title: String = "example.com",
        summary: String? = null,
        rev: Long = 1,
        modifiedAt: Long = 100,
    ) = CaptureBookmarkSnapshot(
        id = BookmarkId(id),
        url = NormalizedUrl.requireValid(url),
        title = title,
        summary = summary,
        version = VersionStamp(modifiedAt, rev, WriterId("w")),
        deleted = false,
    )

    private fun metadataCase(
        store: FakeCaptureBookmarkStore,
        fetcher: FakePageMetadataFetcher,
        providers: ExtractionProviderRegistry = ExtractionProviderRegistry(emptyList()),
    ) = DefaultCaptureUseCase(store, fetcher, providers)

    // ---- METADATA ---------------------------------------------------------------------------------

    @Test
    fun metadataReplacesFallbackTitleAndFillsSummary() = runTest {
        val store = FakeCaptureBookmarkStore()
        val bookmark = snapshot(title = "example.com")
        store.seed(bookmark)
        val fetcher = FakePageMetadataFetcher(
            AppResult.Success(PageMetadata(title = "Real Title", description = "A summary")),
        )

        val outcome = metadataCase(store, fetcher).capture(bookmark.id, bookmark.version, CaptureKind.METADATA).value()

        assertTrue(outcome is CaptureOutcome.Captured)
        val captured = outcome as CaptureOutcome.Captured
        assertEquals(CaptureKind.METADATA, captured.kind)
        val updated = store.peek(bookmark.id)!!
        assertEquals("Real Title", updated.title)
        assertEquals("A summary", updated.summary)
        assertTrue("fallback title replacement must bump the version", updated.version > bookmark.version)
    }

    @Test
    fun metadataKeepsUserTitleButStillFillsSummary() = runTest {
        val store = FakeCaptureBookmarkStore()
        val bookmark = snapshot(title = "My Own Title")
        store.seed(bookmark)
        val fetcher = FakePageMetadataFetcher(
            AppResult.Success(PageMetadata(title = "Fetched", description = "desc")),
        )

        val outcome = metadataCase(store, fetcher).capture(bookmark.id, bookmark.version, CaptureKind.METADATA).value()

        assertTrue(outcome is CaptureOutcome.Captured)
        val updated = store.peek(bookmark.id)!!
        assertEquals("My Own Title", updated.title) // never overwrite a user/previous title
        assertEquals("desc", updated.summary)
        assertEquals(bookmark.version, updated.version) // summary-only change keeps the version
    }

    @Test
    fun offlineCaptureIsPendingAndKeepsBookmark() = runTest {
        val store = FakeCaptureBookmarkStore()
        val bookmark = snapshot()
        store.seed(bookmark)
        val fetcher = FakePageMetadataFetcher(AppResult.Failure(AppError(AppErrorCode.OFFLINE)))

        val outcome = metadataCase(store, fetcher).capture(bookmark.id, bookmark.version, CaptureKind.METADATA).value()

        assertEquals(CaptureOutcome.Pending, outcome)
        assertEquals(1, fetcher.calls)
        assertNotNull("an offline capture must never remove the saved bookmark", store.peek(bookmark.id))
        assertEquals("example.com", store.peek(bookmark.id)!!.title)
    }

    @Test
    fun timeoutCaptureIsPending() = runTest {
        val store = FakeCaptureBookmarkStore()
        val bookmark = snapshot()
        store.seed(bookmark)
        val fetcher = FakePageMetadataFetcher(AppResult.Failure(AppError(AppErrorCode.TIMEOUT)))

        val outcome = metadataCase(store, fetcher).capture(bookmark.id, bookmark.version, CaptureKind.METADATA).value()

        assertEquals(CaptureOutcome.Pending, outcome)
    }

    @Test
    fun nonRetryableFetchFailureIsFailed() = runTest {
        val store = FakeCaptureBookmarkStore()
        val bookmark = snapshot()
        store.seed(bookmark)
        val fetcher = FakePageMetadataFetcher(AppResult.Failure(AppError(AppErrorCode.REMOTE_PROTOCOL_ERROR)))

        val outcome = metadataCase(store, fetcher).capture(bookmark.id, bookmark.version, CaptureKind.METADATA).value()

        assertTrue(outcome is CaptureOutcome.Failed)
        assertEquals(AppErrorCode.REMOTE_PROTOCOL_ERROR, (outcome as CaptureOutcome.Failed).error.code)
        assertEquals("example.com", store.peek(bookmark.id)!!.title)
    }

    @Test
    fun staleExpectedVersionIsRejectedBeforeAnyFetch() = runTest {
        val store = FakeCaptureBookmarkStore()
        val committed = snapshot(rev = 1, modifiedAt = 100)
        store.seed(committed)
        store.editTitle(committed.id, "User Edited") // current version now newer
        val fetcher = FakePageMetadataFetcher(AppResult.Success(PageMetadata("Late", null)))

        val outcome = metadataCase(store, fetcher)
            .capture(committed.id, committed.version, CaptureKind.METADATA).value()

        assertEquals(CaptureOutcome.Rejected(CaptureRejection.VERSION_MISMATCH), outcome)
        assertEquals("no network work is done for an already-stale target", 0, fetcher.calls)
        assertEquals("User Edited", store.peek(committed.id)!!.title)
    }

    @Test
    fun deletedBookmarkIsRejectedAsGone() = runTest {
        val store = FakeCaptureBookmarkStore()
        val fetcher = FakePageMetadataFetcher(AppResult.Success(PageMetadata("x", null)))

        val outcome = metadataCase(store, fetcher)
            .capture(BookmarkId("missing"), VersionStamp(100, 1, WriterId("w")), CaptureKind.METADATA).value()

        assertEquals(CaptureOutcome.Rejected(CaptureRejection.BOOKMARK_GONE), outcome)
        assertEquals(0, fetcher.calls)
    }

    @Test
    fun userEditDuringFetchNeverOverwritesLateResult() = runTest {
        val store = FakeCaptureBookmarkStore()
        val bookmark = snapshot(title = "example.com")
        store.seed(bookmark)
        val fetcher = FakePageMetadataFetcher(AppResult.Success(PageMetadata("Late Result", "late desc")))
        fetcher.onFetch = { store.editTitle(bookmark.id, "User Edit") }

        val outcome = metadataCase(store, fetcher)
            .capture(bookmark.id, bookmark.version, CaptureKind.METADATA).value()

        assertEquals(CaptureOutcome.Rejected(CaptureRejection.VERSION_MISMATCH), outcome)
        val updated = store.peek(bookmark.id)!!
        assertEquals("User Edit", updated.title) // late result must not clobber the edit
        assertEquals(null, updated.summary)
    }

    @Test
    fun deleteDuringFetchIsRejectedAndNotResurrected() = runTest {
        val store = FakeCaptureBookmarkStore()
        val bookmark = snapshot()
        store.seed(bookmark)
        val fetcher = FakePageMetadataFetcher(AppResult.Success(PageMetadata("Late", null)))
        fetcher.onFetch = { store.delete(bookmark.id) }

        val outcome = metadataCase(store, fetcher)
            .capture(bookmark.id, bookmark.version, CaptureKind.METADATA).value()

        assertEquals(CaptureOutcome.Rejected(CaptureRejection.BOOKMARK_GONE), outcome)
        assertTrue("bookmark stays deleted, never resurrected", store.peek(bookmark.id)!!.deleted)
    }

    // ---- ARTICLE ----------------------------------------------------------------------------------

    @Test
    fun articleWithoutVerifiedProviderIsUnsupported() = runTest {
        val store = FakeCaptureBookmarkStore()
        val bookmark = snapshot("b2", "https://verified-only.example/x", "verified-only.example")
        store.seed(bookmark)
        val fetcher = FakePageMetadataFetcher()
        // Provider present but unverified: the registry must not expose it.
        val unverified = FakeExtractionProvider(
            capability = com.dunodoge.flowpage.core.contracts.ExtractionCapability(
                providerId = "unverified",
                supportedHosts = setOf("verified-only.example"),
                verified = false,
            ),
        )

        val outcome = metadataCase(store, fetcher, ExtractionProviderRegistry(listOf(unverified)))
            .capture(bookmark.id, bookmark.version, CaptureKind.ARTICLE).value()

        assertTrue(outcome is CaptureOutcome.Unsupported)
        assertEquals(0, unverified.calls)
        assertEquals(0, store.snapshotWrites)
        assertEquals("verified-only.example", store.peek(bookmark.id)!!.title)
    }

    @Test
    fun articleWithVerifiedProviderWritesSnapshotAndBodyIndex() = runTest {
        val store = FakeCaptureBookmarkStore()
        val bookmark = snapshot("b3", "https://example.com/post", "example.com")
        store.seed(bookmark)
        val provider = FakeExtractionProvider(
            capability = com.dunodoge.flowpage.core.contracts.ExtractionCapability(
                providerId = "example",
                supportedHosts = setOf("example.com"),
                verified = true,
            ),
        )
        provider.result = AppResult.Success(
            ExtractedArticle(bookmark.url, "Article Title", "The full body text."),
        )

        val outcome = metadataCase(store, FakePageMetadataFetcher(), ExtractionProviderRegistry(listOf(provider)))
            .capture(bookmark.id, bookmark.version, CaptureKind.ARTICLE).value()

        assertTrue(outcome is CaptureOutcome.Captured)
        assertEquals(CaptureKind.ARTICLE, (outcome as CaptureOutcome.Captured).kind)
        assertEquals(1, provider.calls)
        assertEquals(1, store.snapshotWrites)
        assertEquals("The full body text.", store.bodyTexts.single().second)
        assertEquals("Article Title", store.peek(bookmark.id)!!.title)
    }

    @Test
    fun articleOfflineIsPending() = runTest {
        val store = FakeCaptureBookmarkStore()
        val bookmark = snapshot("b4", "https://example.com/offline", "example.com")
        store.seed(bookmark)
        val provider = FakeExtractionProvider()
        provider.result = AppResult.Failure(AppError(AppErrorCode.OFFLINE))

        val outcome = metadataCase(store, FakePageMetadataFetcher(), ExtractionProviderRegistry(listOf(provider)))
            .capture(bookmark.id, bookmark.version, CaptureKind.ARTICLE).value()

        assertEquals(CaptureOutcome.Pending, outcome)
        assertEquals(0, store.snapshotWrites)
    }

    @Test
    fun articleUrlIdentityMismatchIsRejected() = runTest {
        val store = FakeCaptureBookmarkStore()
        val bookmark = snapshot("b5", "https://example.com/wanted", "example.com")
        store.seed(bookmark)
        val provider = FakeExtractionProvider()
        provider.result = AppResult.Success(
            ExtractedArticle(NormalizedUrl.requireValid("https://evil.example/other"), "T", "body"),
        )

        val outcome = metadataCase(store, FakePageMetadataFetcher(), ExtractionProviderRegistry(listOf(provider)))
            .capture(bookmark.id, bookmark.version, CaptureKind.ARTICLE).value()

        assertEquals(CaptureOutcome.Rejected(CaptureRejection.VERSION_MISMATCH), outcome)
        assertEquals(0, store.snapshotWrites)
    }

    @Test
    fun articleNonRetryableProviderFailureIsFailed() = runTest {
        val store = FakeCaptureBookmarkStore()
        val bookmark = snapshot("b6", "https://example.com/broken", "example.com")
        store.seed(bookmark)
        val provider = FakeExtractionProvider()
        provider.result = AppResult.Failure(AppError(AppErrorCode.PERMISSION_DENIED))

        val outcome = metadataCase(store, FakePageMetadataFetcher(), ExtractionProviderRegistry(listOf(provider)))
            .capture(bookmark.id, bookmark.version, CaptureKind.ARTICLE).value()

        assertTrue(outcome is CaptureOutcome.Failed)
        assertEquals(0, store.snapshotWrites)
    }

    @Test
    fun articleWritesStructuredSnapshotWireThatParses() = runTest {
        val store = FakeCaptureBookmarkStore()
        val bookmark = snapshot("b7", "https://example.com/structured", "example.com")
        store.seed(bookmark)
        val provider = FakeExtractionProvider(
            capability = com.dunodoge.flowpage.core.contracts.ExtractionCapability(
                providerId = "example",
                supportedHosts = setOf("example.com"),
                verified = true,
            ),
        )
        provider.result = AppResult.Success(
            ExtractedArticle(bookmark.url, "Structured Title", "Para one.\n\nPara two."),
        )

        metadataCase(store, FakePageMetadataFetcher(), ExtractionProviderRegistry(listOf(provider)))
            .capture(bookmark.id, bookmark.version, CaptureKind.ARTICLE).value()

        val payload = store.snapshotPayloads.single()
        val bytes = payload.content
        val handle = SnapshotHandle(
            bookmarkId = bookmark.id,
            relativePath = "snapshots/${bookmark.id.value}.txt",
            formatVersion = SnapshotDocument.CURRENT_SCHEMA_VERSION,
            contentHash = sha256Hex(bytes),
            byteCount = bytes.size.toLong(),
        )
        val parsed = SnapshotCodec.parse(handle, bytes)
        assertTrue("written content must be a valid FLOWPAGE-SNAPSHOT wire: $parsed", parsed is AppResult.Success)
        val document = (parsed as AppResult.Success<SnapshotDocument>).value
        val paragraphs = document.blocks.filterIsInstance<ArticleBlock.Paragraph>()
        assertEquals(listOf("Para one.", "Para two."), paragraphs.map { it.content.text })
        assertEquals("body index still receives plain text", "Para one.\n\nPara two.", store.bodyTexts.single().second)
    }
}