package com.dunodoge.flowpage.feature.intake

import androidx.lifecycle.SavedStateHandle
import com.dunodoge.flowpage.core.contracts.AppError
import com.dunodoge.flowpage.core.contracts.AppResult
import com.dunodoge.flowpage.core.contracts.BookmarkDraft
import com.dunodoge.flowpage.core.contracts.CaptureKind
import com.dunodoge.flowpage.core.contracts.CaptureOutcome
import com.dunodoge.flowpage.core.contracts.CaptureUseCase
import com.dunodoge.flowpage.core.contracts.Connectivity
import com.dunodoge.flowpage.core.contracts.IntakeItemOutcome
import com.dunodoge.flowpage.core.contracts.IntakeSource
import com.dunodoge.flowpage.core.contracts.fake.FakeDraftStore
import com.dunodoge.flowpage.core.contracts.fake.FakeLibraryRepository
import com.dunodoge.flowpage.core.intake.ConfirmIntakeUseCase
import com.dunodoge.flowpage.core.intake.DefaultIntakeUseCases
import com.dunodoge.flowpage.core.intake.ExplicitHttpLinkExtractor
import com.dunodoge.flowpage.core.intake.IntakePreviewUseCase
import com.dunodoge.flowpage.core.intake.PrepareIntakeUseCase
import com.dunodoge.flowpage.core.model.AppErrorCode
import com.dunodoge.flowpage.core.model.BookmarkId
import com.dunodoge.flowpage.core.model.OperationId
import com.dunodoge.flowpage.core.model.VersionStamp
import com.dunodoge.flowpage.core.text.LinkNormalizer
import com.dunodoge.flowpage.feature.common.ConnectivitySource
import com.dunodoge.flowpage.feature.common.MutableConnectivitySource
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * JVM behaviour tests for [IntakeViewModel] over the real prepare/preview/confirm use cases with
 * in-memory stores. They prove the state machine: empty/fixable input stays in editing, preview
 * recognizes and removes items, confirmation writes through the repository and reports conservation,
 * duplicate is reported existing, cancel writes nothing, retry is idempotent, and progress starts from
 * a real (non-synthetic) 0/N snapshot.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class IntakeViewModelTest {

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    /** Real use cases over in-memory fakes so the whole prepare -> preview -> confirm chain is exercised. */
    private class Pipeline {
        val library = FakeLibraryRepository()
        val draftStore = FakeDraftStore()
        val intake = DefaultIntakeUseCases(
            prepareUseCase = PrepareIntakeUseCase(draftStore = draftStore, extractor = ExplicitHttpLinkExtractor()),
            confirmUseCase = ConfirmIntakeUseCase(draftStore = draftStore, repository = library),
        )
        val preview = IntakePreviewUseCase(draftStore = draftStore, repository = library)
        private var seq = 0

        fun newViewModel(
            dispatcher: CoroutineDispatcher,
            handle: SavedStateHandle = SavedStateHandle(),
            clipboardReader: (() -> String?)? = null,
            captureUseCase: CaptureUseCase? = null,
            connectivitySource: ConnectivitySource? = null,
        ): IntakeViewModel = IntakeViewModel(
            savedStateHandle = handle,
            intakeUseCases = intake,
            previewUseCase = preview,
            workDispatcher = dispatcher,
            idGenerator = { "batch-${++seq}" },
            clipboardReader = clipboardReader,
            captureUseCase = captureUseCase,
            connectivitySource = connectivitySource,
        )
    }

    /** Scripted capture so the ViewModel's enrichment mapping can be driven without a real network. */
    private class ScriptedCapture(
        var result: AppResult<CaptureOutcome>,
    ) : CaptureUseCase {
        var calls: Int = 0
            private set

        override suspend fun capture(
            bookmarkId: BookmarkId,
            expectedVersion: VersionStamp,
            kind: CaptureKind,
        ): AppResult<CaptureOutcome> {
            calls += 1
            return result
        }
    }

    private fun normalized(value: String): String =
        (LinkNormalizer.normalize(value) as AppResult.Success).value.value

    @Test
    fun emptyInputStaysEditingWithoutWriting() = runTest {
        val dispatcher = UnconfinedTestDispatcher(testScheduler)
        Dispatchers.setMain(dispatcher)
        val pipeline = Pipeline()
        val viewModel = pipeline.newViewModel(dispatcher)

        viewModel.onPreview()

        val editing = viewModel.uiState.value as IntakeUiState.Editing
        assertEquals(IntakeInputIssue.EMPTY, editing.issue)
        assertFalse(editing.canPreview)
        assertEquals(0, pipeline.library.committedBookmarkCount())
    }

    @Test
    fun plainTextIsNotRecognizedAndStaysFixable() = runTest {
        val dispatcher = UnconfinedTestDispatcher(testScheduler)
        Dispatchers.setMain(dispatcher)
        val pipeline = Pipeline()
        val viewModel = pipeline.newViewModel(dispatcher)

        viewModel.onInputChange("这里没有任何链接")
        viewModel.onPreview()

        val editing = viewModel.uiState.value as IntakeUiState.Editing
        assertEquals(IntakeInputIssue.NO_SAFE_URL, editing.issue)
        assertEquals("这里没有任何链接", editing.rawInput)
        assertEquals(0, pipeline.library.committedBookmarkCount())
    }

    @Test
    fun unsafeSchemeIsRejectedWithSpecificIssue() = runTest {
        val dispatcher = UnconfinedTestDispatcher(testScheduler)
        Dispatchers.setMain(dispatcher)
        val pipeline = Pipeline()
        val viewModel = pipeline.newViewModel(dispatcher)

        viewModel.onInputChange("javascript:alert(1)")
        viewModel.onPreview()

        val editing = viewModel.uiState.value as IntakeUiState.Editing
        assertEquals(IntakeInputIssue.UNSAFE_SCHEME, editing.issue)
        assertEquals(0, pipeline.library.committedBookmarkCount())
    }

    @Test
    fun validLinkPreviewsThenConfirmsImmediately() = runTest {
        val dispatcher = UnconfinedTestDispatcher(testScheduler)
        Dispatchers.setMain(dispatcher)
        val pipeline = Pipeline()
        val viewModel = pipeline.newViewModel(dispatcher)

        viewModel.onInputChange("https://example.com/a")
        viewModel.onPreview()

        val preview = viewModel.uiState.value as IntakeUiState.Preview
        assertEquals(1, preview.recognizedCount)
        assertEquals(1, preview.validCount)
        assertTrue(preview.canConfirm)

        viewModel.onConfirm()

        val result = viewModel.uiState.value as IntakeUiState.Result
        assertEquals(1, result.result.total)
        assertEquals(1, result.result.newCount)
        assertEquals(1, pipeline.library.committedBookmarkCount())
    }

    @Test
    fun duplicateLinkReportsExistingWithoutDuplicating() = runTest {
        val dispatcher = UnconfinedTestDispatcher(testScheduler)
        Dispatchers.setMain(dispatcher)
        val pipeline = Pipeline()

        val first = pipeline.newViewModel(dispatcher)
        first.onInputChange("https://example.com/a")
        first.onPreview()
        first.onConfirm()
        first.onComplete()
        assertEquals(1, pipeline.library.committedBookmarkCount())

        val second = pipeline.newViewModel(dispatcher)
        second.onInputChange("https://example.com/a")
        second.onPreview()
        val preview = second.uiState.value as IntakeUiState.Preview
        assertEquals(1, preview.existingCount)
        second.onConfirm()

        val result = second.uiState.value as IntakeUiState.Result
        assertEquals(1, result.result.existingCount)
        assertEquals(0, result.result.newCount)
        assertEquals(1, pipeline.library.committedBookmarkCount())
    }

    @Test
    fun batchPreviewListsEveryRecognizedLink() = runTest {
        val dispatcher = UnconfinedTestDispatcher(testScheduler)
        Dispatchers.setMain(dispatcher)
        val pipeline = Pipeline()
        val viewModel = pipeline.newViewModel(dispatcher)

        viewModel.onInputChange("https://a.example.com/1 以及 https://b.example.com/2")
        viewModel.onPreview()

        val preview = viewModel.uiState.value as IntakeUiState.Preview
        assertEquals(2, preview.recognizedCount)
        assertTrue(preview.isBatch)

        viewModel.onConfirm()
        val result = viewModel.uiState.value as IntakeUiState.Result
        assertEquals(2, result.result.total)
        assertEquals(2, result.result.newCount)
        assertEquals(2, pipeline.library.committedBookmarkCount())
    }

    @Test
    fun removingItemExcludesItFromConfirmation() = runTest {
        val dispatcher = UnconfinedTestDispatcher(testScheduler)
        Dispatchers.setMain(dispatcher)
        val pipeline = Pipeline()
        val viewModel = pipeline.newViewModel(dispatcher)

        viewModel.onInputChange("https://a.example.com/1 https://b.example.com/2")
        viewModel.onPreview()
        val preview = viewModel.uiState.value as IntakeUiState.Preview
        val removedId = preview.items.first().itemId

        viewModel.onRemoveItem(removedId)

        val afterRemove = viewModel.uiState.value as IntakeUiState.Preview
        assertEquals(1, afterRemove.recognizedCount)
        assertFalse(afterRemove.items.any { it.itemId == removedId })

        viewModel.onConfirm()
        val result = viewModel.uiState.value as IntakeUiState.Result
        assertEquals(1, result.result.total)
        assertEquals(1, pipeline.library.committedBookmarkCount())
    }

    @Test
    fun cancelDiscardsDraftWithZeroWrites() = runTest {
        val dispatcher = UnconfinedTestDispatcher(testScheduler)
        Dispatchers.setMain(dispatcher)
        val pipeline = Pipeline()
        val viewModel = pipeline.newViewModel(dispatcher)

        viewModel.onInputChange("https://example.com/a")
        viewModel.onPreview()
        assertTrue(viewModel.uiState.value is IntakeUiState.Preview)

        viewModel.onCancel()

        assertTrue(viewModel.uiState.value is IntakeUiState.Editing)
        assertEquals(0, pipeline.library.committedBookmarkCount())
        assertEquals(0, pipeline.draftStore.size())
    }

    @Test
    fun failedItemIsReportedThenRetriedWithSameBatch() = runTest {
        val dispatcher = UnconfinedTestDispatcher(testScheduler)
        Dispatchers.setMain(dispatcher)
        val pipeline = Pipeline()
        val viewModel = pipeline.newViewModel(dispatcher)
        val url = "https://example.com/a"

        viewModel.onInputChange(url)
        viewModel.onPreview()

        pipeline.library.failForUrlOnce = normalized(url)
        viewModel.onConfirm()
        val failed = viewModel.uiState.value as IntakeUiState.Result
        assertEquals(1, failed.result.failedCount)
        assertEquals(0, failed.result.newCount)
        assertTrue(failed.result.hasFailed)
        assertEquals(0, pipeline.library.committedBookmarkCount())

        viewModel.onRetryFailed()
        val retried = viewModel.uiState.value as IntakeUiState.Result
        assertEquals(0, retried.result.failedCount)
        assertEquals(1, retried.result.newCount)
        assertEquals(1, pipeline.library.committedBookmarkCount())
    }

    @Test
    fun confirmStartsFromRealZeroOfNSnapshotAndConserves() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        Dispatchers.setMain(dispatcher)
        val pipeline = Pipeline()
        val viewModel = pipeline.newViewModel(dispatcher)

        viewModel.onInputChange("https://a.example.com/1 https://b.example.com/2")
        viewModel.onPreview()
        advanceUntilIdle()
        assertTrue(viewModel.uiState.value is IntakeUiState.Preview)

        viewModel.onConfirm()
        val confirming = viewModel.uiState.value as IntakeUiState.Confirming
        assertEquals(0, confirming.progress.processed)
        assertEquals(2, confirming.progress.total)

        advanceUntilIdle()
        val result = viewModel.uiState.value as IntakeUiState.Result
        assertEquals(2, result.result.total)
        assertEquals(
            result.result.total,
            result.result.newCount + result.result.existingCount +
                result.result.invalidCount + result.result.failedCount,
        )
    }

    @Test
    fun progressSnapshotAccumulatesWithConservation() {
        var snapshot = IntakeProgressSnapshot(processed = 0, total = 4, newCount = 0, existingCount = 0, invalidCount = 0, failedCount = 0)
        snapshot = snapshot.withOutcome(IntakeItemOutcome.NEW)
        snapshot = snapshot.withOutcome(IntakeItemOutcome.EXISTING)
        snapshot = snapshot.withOutcome(IntakeItemOutcome.INVALID)
        snapshot = snapshot.withOutcome(IntakeItemOutcome.FAILED)
        assertEquals(4, snapshot.newCount + snapshot.existingCount + snapshot.invalidCount + snapshot.failedCount)
    }

    @Test
    fun externalLaunchRunsSamePipelineAndRecordsSource() = runTest {
        val dispatcher = UnconfinedTestDispatcher(testScheduler)
        Dispatchers.setMain(dispatcher)
        val pipeline = Pipeline()
        val viewModel = pipeline.newViewModel(dispatcher)

        viewModel.applyExternalLaunch(IntakeSource.EXTERNAL, "https://example.com/ext")

        val preview = viewModel.uiState.value as IntakeUiState.Preview
        assertEquals(1, preview.validCount)
        // Same prepare pipeline is used; the draft carries the external source (nothing written yet).
        assertEquals(IntakeSource.EXTERNAL, pipeline.draftStore.latest()?.source)
        assertEquals(0, pipeline.library.committedBookmarkCount())

        viewModel.onConfirm()
        assertEquals(1, pipeline.library.committedBookmarkCount())
    }

    @Test
    fun pasteWithNoClipboardLeavesInputAndReportsIssue() = runTest {
        val dispatcher = UnconfinedTestDispatcher(testScheduler)
        Dispatchers.setMain(dispatcher)
        val pipeline = Pipeline()
        val viewModel = pipeline.newViewModel(dispatcher, clipboardReader = { null })

        viewModel.onInputChange("已输入内容")
        viewModel.onPaste()

        val editing = viewModel.uiState.value as IntakeUiState.Editing
        assertEquals(IntakeInputIssue.CLIPBOARD_UNAVAILABLE, editing.issue)
        // A failed read never clobbers what the user already typed and never writes.
        assertEquals("已输入内容", editing.rawInput)
        assertEquals(0, pipeline.library.committedBookmarkCount())
    }

    @Test
    fun pasteWithLinkPreviewsUnderPasteSource() = runTest {
        val dispatcher = UnconfinedTestDispatcher(testScheduler)
        Dispatchers.setMain(dispatcher)
        val pipeline = Pipeline()
        val viewModel = pipeline.newViewModel(dispatcher, clipboardReader = { "https://example.com/paste" })

        viewModel.onPaste()

        assertTrue(viewModel.uiState.value is IntakeUiState.Preview)
        assertEquals(IntakeSource.PASTE, pipeline.draftStore.latest()?.source)
        assertEquals(0, pipeline.library.committedBookmarkCount())
    }

    @Test
    fun pasteWithNonLinkTextIsRejectedWithoutWriting() = runTest {
        val dispatcher = UnconfinedTestDispatcher(testScheduler)
        Dispatchers.setMain(dispatcher)
        val pipeline = Pipeline()
        val viewModel = pipeline.newViewModel(dispatcher, clipboardReader = { "只是普通文字，没有链接" })

        viewModel.onPaste()

        val editing = viewModel.uiState.value as IntakeUiState.Editing
        assertEquals(IntakeInputIssue.NO_SAFE_URL, editing.issue)
        assertEquals(0, pipeline.library.committedBookmarkCount())
    }

    // --- 4.10 orthogonal state convergence: offline / capture / retry / gone / process recovery ------

    @Test
    fun offlineSaveKeepsBookmarkAndMarksMetadataPendingWithoutNetwork() = runTest {
        val dispatcher = UnconfinedTestDispatcher(testScheduler)
        Dispatchers.setMain(dispatcher)
        val pipeline = Pipeline()
        val offline = MutableConnectivitySource(Connectivity.OFFLINE)
        val capture = ScriptedCapture(AppResult.Success(CaptureOutcome.Captured(CaptureKind.METADATA, VersionStamp(1, 1, com.dunodoge.flowpage.core.model.WriterId("w")))))
        val viewModel = pipeline.newViewModel(dispatcher, captureUseCase = capture, connectivitySource = offline)

        viewModel.onInputChange("https://example.com/offline")
        viewModel.onPreview()
        viewModel.onConfirm()

        // I12: the local save happens regardless of connectivity; the bookmark is committed.
        assertEquals(1, pipeline.library.committedBookmarkCount())
        val result = viewModel.uiState.value as IntakeUiState.Result
        assertEquals(Connectivity.OFFLINE, result.connectivity)
        assertEquals(1, result.result.newCount)
        // The one saved item is honestly pending (待获取) and no capture network call was attempted.
        assertEquals(IntakeEnrichmentStatus.PENDING, result.result.savedItems.single().status)
        assertTrue(result.result.hasPendingEnrichment)
        assertEquals(0, capture.calls)
    }

    @Test
    fun captureSuccessMarksSavedItemCaptured() = runTest {
        val dispatcher = UnconfinedTestDispatcher(testScheduler)
        Dispatchers.setMain(dispatcher)
        val pipeline = Pipeline()
        val capture = ScriptedCapture(AppResult.Success(CaptureOutcome.Captured(CaptureKind.METADATA, VersionStamp(1, 1, com.dunodoge.flowpage.core.model.WriterId("w")))))
        val viewModel = pipeline.newViewModel(dispatcher, captureUseCase = capture)

        viewModel.onInputChange("https://example.com/a")
        viewModel.onPreview()
        viewModel.onConfirm()

        val result = viewModel.uiState.value as IntakeUiState.Result
        assertEquals(IntakeEnrichmentStatus.CAPTURED, result.result.savedItems.single().status)
        assertEquals(1, capture.calls)
        assertEquals(1, pipeline.library.committedBookmarkCount())
    }

    @Test
    fun captureFailureKeepsBookmarkWithFallbackTitleAndRetryEntry() = runTest {
        val dispatcher = UnconfinedTestDispatcher(testScheduler)
        Dispatchers.setMain(dispatcher)
        val pipeline = Pipeline()
        val capture = ScriptedCapture(AppResult.Failure(AppError(AppErrorCode.REMOTE_PROTOCOL_ERROR)))
        val viewModel = pipeline.newViewModel(dispatcher, captureUseCase = capture)

        viewModel.onInputChange("https://news.example.com/story")
        viewModel.onPreview()
        viewModel.onConfirm()

        // I13: a capture failure never rolls back the saved bookmark.
        assertEquals(1, pipeline.library.committedBookmarkCount())
        val saved = (viewModel.uiState.value as IntakeUiState.Result).result.savedItems.single()
        assertEquals(IntakeEnrichmentStatus.FAILED, saved.status)
        assertNotNull(saved.error)
        // Readable fallback = domain, and the item stays retryable + openable.
        assertEquals("news.example.com", saved.fallbackTitle)
        assertTrue(saved.canRetryCapture)
        assertTrue(saved.canOpenOriginal)
    }

    @Test
    fun providerlessSourceIsUnsupportedNotErrorAndStillSaved() = runTest {
        val dispatcher = UnconfinedTestDispatcher(testScheduler)
        Dispatchers.setMain(dispatcher)
        val pipeline = Pipeline()
        val capture = ScriptedCapture(
            AppResult.Success(CaptureOutcome.Unsupported(AppErrorCode.UNSUPPORTED_SCHEMA)),
        )
        val viewModel = pipeline.newViewModel(dispatcher, captureUseCase = capture)

        viewModel.onInputChange("https://example.com/x")
        viewModel.onPreview()
        viewModel.onConfirm()

        assertEquals(1, pipeline.library.committedBookmarkCount())
        val saved = (viewModel.uiState.value as IntakeUiState.Result).result.savedItems.single()
        assertEquals(IntakeEnrichmentStatus.UNSUPPORTED, saved.status)
        assertTrue(saved.canRetryCapture)
    }

    @Test
    fun retryCaptureAfterFailureFlipsToCaptured() = runTest {
        val dispatcher = UnconfinedTestDispatcher(testScheduler)
        Dispatchers.setMain(dispatcher)
        val pipeline = Pipeline()
        val capture = ScriptedCapture(AppResult.Failure(AppError(AppErrorCode.REMOTE_PROTOCOL_ERROR)))
        val viewModel = pipeline.newViewModel(dispatcher, captureUseCase = capture)

        viewModel.onInputChange("https://example.com/retry-capture")
        viewModel.onPreview()
        viewModel.onConfirm()
        val failedItem = (viewModel.uiState.value as IntakeUiState.Result).result.savedItems.single()
        assertEquals(IntakeEnrichmentStatus.FAILED, failedItem.status)

        capture.result = AppResult.Success(CaptureOutcome.Captured(CaptureKind.METADATA, VersionStamp(1, 1, com.dunodoge.flowpage.core.model.WriterId("w"))))
        viewModel.onRetryCapture(failedItem.itemId)

        val retried = (viewModel.uiState.value as IntakeUiState.Result).result.savedItems.single()
        assertEquals(IntakeEnrichmentStatus.CAPTURED, retried.status)
        assertEquals(2, capture.calls)
        assertEquals(1, pipeline.library.committedBookmarkCount())
    }

    @Test
    fun localSaveFailureIsExplicitAndRetainedThenRetriedUnderSameBatch() = runTest {
        val dispatcher = UnconfinedTestDispatcher(testScheduler)
        Dispatchers.setMain(dispatcher)
        val pipeline = Pipeline()
        val handle = SavedStateHandle()
        val viewModel = pipeline.newViewModel(dispatcher, handle = handle)
        val url = "https://example.com/local-write"

        viewModel.onInputChange(url)
        viewModel.onPreview()
        pipeline.library.failForUrlOnce = normalized(url)
        viewModel.onConfirm()

        // I14: failure is explicit ("未收藏") — committed count is zero and no saved item exists.
        val failed = viewModel.uiState.value as IntakeUiState.Result
        assertEquals(1, failed.result.failedCount)
        assertTrue(failed.result.savedItems.isEmpty())
        assertEquals(0, pipeline.library.committedBookmarkCount())
        // The recoverable input + draft context are retained for the retry.
        assertEquals(url, handle.get<String>("intake_raw_input"))
        assertNotNull(handle.get<String>("intake_draft_id"))

        viewModel.onRetryFailed()
        val retried = viewModel.uiState.value as IntakeUiState.Result
        assertEquals(1, retried.result.newCount)
        assertEquals(0, retried.result.failedCount)
        // Same batchId + itemId => at most one bookmark ever written.
        assertEquals(1, pipeline.library.committedBookmarkCount())
    }

    @Test
    fun existingTargetDeletedBeforeConfirmIsReEvaluatedAsNew() = runTest {
        val dispatcher = UnconfinedTestDispatcher(testScheduler)
        Dispatchers.setMain(dispatcher)
        val pipeline = Pipeline()
        val url = "https://example.com/was-existing"
        val seeded = (pipeline.library.saveBookmark(BookmarkDraft(url, "seeded"), OperationId("seed"))
            as AppResult.Success).value as com.dunodoge.flowpage.core.contracts.SaveBookmarkOutcome.Created
        val viewModel = pipeline.newViewModel(dispatcher)

        viewModel.onInputChange(url)
        viewModel.onPreview()
        val preview = viewModel.uiState.value as IntakeUiState.Preview
        assertEquals(1, preview.existingCount)

        // Another operation permanently removes the bookmark while the stale "已在库中" preview is shown.
        pipeline.library.purgeBookmark(seeded.bookmark.id, OperationId("purge"))

        viewModel.onConfirm()
        // I16: confirm re-reads the fact source; the vanished target becomes a NEW bookmark, not a stale
        // "已存在" and never a navigation to the deleted object.
        val result = viewModel.uiState.value as IntakeUiState.Result
        assertEquals(1, result.result.newCount)
        assertEquals(0, result.result.existingCount)
        assertEquals(1, pipeline.library.committedBookmarkCount())
        assertTrue(result.result.savedItems.single().bookmarkId != seeded.bookmark.id)
    }

    @Test
    fun processRestartResumesSameBatchAndNeverDuplicates() = runTest {
        val dispatcher = UnconfinedTestDispatcher(testScheduler)
        Dispatchers.setMain(dispatcher)
        val pipeline = Pipeline()
        val handle = SavedStateHandle()
        val okUrl = "https://example.com/ok"
        val retryUrl = "https://example.com/retry"

        val first = pipeline.newViewModel(dispatcher, handle = handle)
        first.onInputChange("$okUrl $retryUrl")
        first.onPreview()
        pipeline.library.failForUrlOnce = normalized(retryUrl)
        first.onConfirm()
        val firstResult = first.uiState.value as IntakeUiState.Result
        assertEquals(1, firstResult.result.newCount)
        assertEquals(1, firstResult.result.failedCount)
        assertEquals(1, pipeline.library.committedBookmarkCount())

        // Process death: reconstruct the ViewModel from the SAME SavedStateHandle (draft + batchId survive).
        val restarted = pipeline.newViewModel(dispatcher, handle = handle)
        assertTrue(restarted.uiState.value is IntakeUiState.Preview)
        restarted.onConfirm()

        val restartedResult = restarted.uiState.value as IntakeUiState.Result
        assertEquals(2, restartedResult.result.newCount + restartedResult.result.existingCount)
        // The already-committed item replay is idempotent; the retried item commits once => exactly 2.
        assertEquals(2, pipeline.library.committedBookmarkCount())
    }
}