package com.dunodoge.flowpage.feature.intake

import androidx.lifecycle.SavedStateHandle
import com.dunodoge.flowpage.core.contracts.AppResult
import com.dunodoge.flowpage.core.contracts.IntakeItemOutcome
import com.dunodoge.flowpage.core.contracts.IntakeSource
import com.dunodoge.flowpage.core.contracts.fake.FakeDraftStore
import com.dunodoge.flowpage.core.contracts.fake.FakeLibraryRepository
import com.dunodoge.flowpage.core.intake.ConfirmIntakeUseCase
import com.dunodoge.flowpage.core.intake.DefaultIntakeUseCases
import com.dunodoge.flowpage.core.intake.ExplicitHttpLinkExtractor
import com.dunodoge.flowpage.core.intake.IntakePreviewUseCase
import com.dunodoge.flowpage.core.intake.PrepareIntakeUseCase
import com.dunodoge.flowpage.core.text.LinkNormalizer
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
        ): IntakeViewModel = IntakeViewModel(
            savedStateHandle = handle,
            intakeUseCases = intake,
            previewUseCase = preview,
            workDispatcher = dispatcher,
            idGenerator = { "batch-${++seq}" },
            clipboardReader = clipboardReader,
        )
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
}