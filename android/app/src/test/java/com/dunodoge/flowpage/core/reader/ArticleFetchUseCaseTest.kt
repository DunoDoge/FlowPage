package com.dunodoge.flowpage.core.reader

import com.dunodoge.flowpage.core.contracts.AppError
import com.dunodoge.flowpage.core.contracts.AppResult
import com.dunodoge.flowpage.core.contracts.CaptureKind
import com.dunodoge.flowpage.core.contracts.CaptureOutcome
import com.dunodoge.flowpage.core.contracts.CaptureRejection
import com.dunodoge.flowpage.core.contracts.CaptureUseCase
import com.dunodoge.flowpage.core.contracts.ExtractedArticle
import com.dunodoge.flowpage.core.contracts.ExtractionCapability
import com.dunodoge.flowpage.core.contracts.ExtractionProvider
import com.dunodoge.flowpage.core.contracts.fake.FakeExtractionProvider
import com.dunodoge.flowpage.core.intake.DefaultCaptureUseCase
import com.dunodoge.flowpage.core.intake.ExtractionProviderRegistry
import com.dunodoge.flowpage.core.intake.fake.FakePageMetadataFetcher
import com.dunodoge.flowpage.core.library.CaptureBookmarkSnapshot
import com.dunodoge.flowpage.core.library.fake.FakeCaptureBookmarkStore
import com.dunodoge.flowpage.core.model.AppErrorCode
import com.dunodoge.flowpage.core.model.BookmarkId
import com.dunodoge.flowpage.core.model.NormalizedUrl
import com.dunodoge.flowpage.core.model.VersionStamp
import com.dunodoge.flowpage.core.model.WriterId
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

@Suppress("UNCHECKED_CAST")
private fun <T> AppResult<T>.value(): T = (this as AppResult.Success<T>).value

/**
 * Task 7.3 / matrix R02 + R03 + R27: [ArticleFetchUseCase] reads the CURRENT bookmark version and then
 * runs exactly one version-guarded ARTICLE capture. A missing/deleted bookmark is never captured (no
 * network work) and the capture's real outcome (Unsupported / Pending / Failed / Rejected) is passed
 * through unchanged, while the bookmark itself is never modified by this use case.
 */
class ArticleFetchUseCaseTest {

    private val bookmark = BookmarkId("b1")
    private val url = "https://example.com/article"
    private val version = VersionStamp(modifiedAt = 100L, rev = 2L, writerId = WriterId("w"))

    private fun snapshot(deleted: Boolean = false) = CaptureBookmarkSnapshot(
        id = bookmark,
        url = NormalizedUrl.requireValid(url),
        title = "example.com",
        summary = null,
        version = version,
        deleted = deleted,
    )

    private class RecordingCapture(
        var result: AppResult<CaptureOutcome> = AppResult.Success(CaptureOutcome.Pending),
    ) : CaptureUseCase {
        val calls = ArrayList<Triple<BookmarkId, VersionStamp, CaptureKind>>()

        override suspend fun capture(
            bookmarkId: BookmarkId,
            expectedVersion: VersionStamp,
            kind: CaptureKind,
        ): AppResult<CaptureOutcome> {
            calls.add(Triple(bookmarkId, expectedVersion, kind))
            return result
        }
    }

    /** Mirrors the Room version adapter: a missing or soft-deleted row yields null. */
    private fun versionSourceOf(store: FakeCaptureBookmarkStore) = BookmarkVersionSource { id ->
        store.peek(id)?.takeUnless { it.deleted }?.version
    }

    private fun realCapture(
        store: FakeCaptureBookmarkStore,
        providers: List<ExtractionProvider> = emptyList(),
    ) = DefaultCaptureUseCase(store, FakePageMetadataFetcher(), ExtractionProviderRegistry(providers))

    private fun verifiedProvider(result: AppResult<ExtractedArticle>) = FakeExtractionProvider(
        capability = ExtractionCapability(
            providerId = "example",
            supportedHosts = setOf("example.com"),
            verified = true,
        ),
        result = result,
    )

    @Test
    fun readsCurrentVersionAndCapturesArticleExactlyOnce() = runTest {
        val capture = RecordingCapture(AppResult.Success(CaptureOutcome.Pending))
        val asked = ArrayList<BookmarkId>()
        val useCase = ArticleFetchUseCase(
            versionSource = BookmarkVersionSource { id ->
                asked.add(id)
                version
            },
            capture = capture,
        )

        val result = useCase.fetch(bookmark)

        assertEquals(listOf(bookmark), asked)
        assertEquals(listOf(Triple(bookmark, version, CaptureKind.ARTICLE)), capture.calls)
        assertEquals(AppResult.Success(CaptureOutcome.Pending), result)
    }

    @Test
    fun missingBookmarkIsNeverCapturedAndReportsGone() = runTest {
        val capture = RecordingCapture()
        val useCase = ArticleFetchUseCase(BookmarkVersionSource { null }, capture)

        val result = useCase.fetch(bookmark)

        assertEquals(CaptureOutcome.Rejected(CaptureRejection.BOOKMARK_GONE), result.value())
        assertTrue("a missing bookmark must not trigger any capture work", capture.calls.isEmpty())
    }

    @Test
    fun softDeletedBookmarkIsNeverCapturedAndKeepsItsState() = runTest {
        val store = FakeCaptureBookmarkStore()
        store.seed(snapshot(deleted = true))
        val capture = RecordingCapture()
        val useCase = ArticleFetchUseCase(versionSourceOf(store), capture)

        val result = useCase.fetch(bookmark)

        assertEquals(CaptureOutcome.Rejected(CaptureRejection.BOOKMARK_GONE), result.value())
        assertTrue(capture.calls.isEmpty())
        assertTrue("the deleted bookmark is not resurrected", store.peek(bookmark)!!.deleted)
        assertEquals(0, store.snapshotWrites)
    }

    @Test
    fun emptyRegistryIsReportedAsUnsupportedWithoutWriting() = runTest {
        val store = FakeCaptureBookmarkStore()
        store.seed(snapshot())
        val useCase = ArticleFetchUseCase(versionSourceOf(store), realCapture(store))

        val outcome = useCase.fetch(bookmark).value()

        assertTrue(
            "no verified provider must surface as Unsupported, got $outcome",
            outcome is CaptureOutcome.Unsupported,
        )
        assertEquals(0, store.snapshotWrites)
        assertEquals("the saved bookmark stays untouched", snapshot(), store.peek(bookmark))
    }

    @Test
    fun verifiedProviderCapturesTheArticleSnapshot() = runTest {
        val store = FakeCaptureBookmarkStore()
        store.seed(snapshot())
        val provider = verifiedProvider(AppResult.Success(ExtractedArticle(snapshot().url, "Title", "Body text.")))
        val useCase = ArticleFetchUseCase(versionSourceOf(store), realCapture(store, listOf(provider)))

        val outcome = useCase.fetch(bookmark).value()

        assertTrue("expected Captured, got $outcome", outcome is CaptureOutcome.Captured)
        assertEquals(CaptureKind.ARTICLE, (outcome as CaptureOutcome.Captured).kind)
        assertEquals(1, provider.calls)
        assertEquals(1, store.snapshotWrites)
    }

    @Test
    fun authenticationFailureIsFailedAndKeepsTheBookmark() = runTest {
        val store = FakeCaptureBookmarkStore()
        store.seed(snapshot())
        val provider = verifiedProvider(AppResult.Failure(AppError(AppErrorCode.AUTHENTICATION_FAILED)))
        val useCase = ArticleFetchUseCase(versionSourceOf(store), realCapture(store, listOf(provider)))

        val outcome = useCase.fetch(bookmark).value()

        assertTrue("expected Failed, got $outcome", outcome is CaptureOutcome.Failed)
        assertEquals(AppErrorCode.AUTHENTICATION_FAILED, (outcome as CaptureOutcome.Failed).error.code)
        assertEquals(0, store.snapshotWrites)
        assertFalse("an auth failure must never delete the bookmark", store.peek(bookmark) == null)
    }

    @Test
    fun localFailureIsPropagatedAsIs() = runTest {
        val store = FakeCaptureBookmarkStore()
        store.seed(snapshot())
        store.failNext = AppError(AppErrorCode.LOCAL_WRITE_FAILED)
        val useCase = ArticleFetchUseCase(versionSourceOf(store), realCapture(store))

        val result = useCase.fetch(bookmark)

        assertTrue("a store failure is an AppResult.Failure, not a fake outcome", result is AppResult.Failure)
        assertEquals(AppErrorCode.LOCAL_WRITE_FAILED, (result as AppResult.Failure).error.code)
        assertEquals(0, store.snapshotWrites)
    }
}