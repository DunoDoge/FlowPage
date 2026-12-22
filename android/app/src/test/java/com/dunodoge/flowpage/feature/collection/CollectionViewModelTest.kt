package com.dunodoge.flowpage.feature.collection

import androidx.lifecycle.SavedStateHandle
import com.dunodoge.flowpage.core.contracts.AppError
import com.dunodoge.flowpage.core.contracts.AppResult
import com.dunodoge.flowpage.core.contracts.BatchAction
import com.dunodoge.flowpage.core.contracts.BatchItemResult
import com.dunodoge.flowpage.core.contracts.BatchItemStatus
import com.dunodoge.flowpage.core.contracts.BatchOperationReport
import com.dunodoge.flowpage.core.contracts.OperationKind
import com.dunodoge.flowpage.core.contracts.SaveBookmarkOutcome
import com.dunodoge.flowpage.core.contracts.fake.FakeLibraryRepository
import com.dunodoge.flowpage.core.contracts.getOrNull
import com.dunodoge.flowpage.core.model.AppErrorCode
import com.dunodoge.flowpage.core.model.BookmarkId
import com.dunodoge.flowpage.core.ui.theme.FeedbackKind
import com.dunodoge.flowpage.feature.common.MutableConnectivitySource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** Write-path tests for the collection ViewModel (task 5.3): failure keeps input, success clears. */
@OptIn(ExperimentalCoroutinesApi::class)
class CollectionViewModelTest {

    private lateinit var library: FakeLibraryRepository

    @Before
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        library = FakeLibraryRepository()
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun newViewModel(): CollectionViewModel = CollectionViewModel(
        savedStateHandle = SavedStateHandle(),
        library = library,
        connectivitySource = MutableConnectivitySource(),
        batchRepository = library,
    )

    @Test
    fun saveSuccessClearsDraftAndWritesOnce() = runTest {
        val viewModel = newViewModel()
        viewModel.onDraftUrlChange("https://example.com/a")
        viewModel.onDraftTitleChange("示例")

        val result = viewModel.saveDraft()

        assertTrue(result.getOrNull() is SaveBookmarkOutcome.Created)
        assertEquals(1, library.committedBookmarkCount())
        assertEquals("", viewModel.draftUrl.value)
        assertEquals("", viewModel.draftTitle.value)
    }

    @Test
    fun saveFailureKeepsDraftAndWritesNothing() = runTest {
        val viewModel = newViewModel()
        viewModel.onDraftUrlChange("https://example.com/a")
        viewModel.onDraftTitleChange("示例")
        library.failNext = AppError(AppErrorCode.LOCAL_WRITE_FAILED, OperationKind.SAVE_BOOKMARK)

        val result = viewModel.saveDraft()

        assertTrue(result is AppResult.Failure)
        assertEquals(0, library.committedBookmarkCount())
        assertEquals("https://example.com/a", viewModel.draftUrl.value)
        assertEquals("示例", viewModel.draftTitle.value)
    }

    @Test
    fun confirmingTwiceWritesOnlyOnce() = runTest {
        val viewModel = newViewModel()
        viewModel.onDraftUrlChange("https://example.com/a")
        viewModel.saveDraft()

        viewModel.onDraftUrlChange("https://example.com/a")
        val second = viewModel.saveDraft()

        assertTrue(second.getOrNull() is SaveBookmarkOutcome.Existing)
        assertEquals(1, library.committedBookmarkCount())
    }

    @Test
    fun selectionModeTogglesSelectAllAndPrunes() = runTest {
        val viewModel = newViewModel()
        assertEquals(BatchSelectionState.Idle, viewModel.selection.value)

        viewModel.enterSelectionMode(BookmarkId("a"))
        assertEquals(setOf(BookmarkId("a")), (viewModel.selection.value as BatchSelectionState.Active).selectedIds)

        viewModel.toggleSelection(BookmarkId("b"))
        assertEquals(
            setOf(BookmarkId("a"), BookmarkId("b")),
            (viewModel.selection.value as BatchSelectionState.Active).selectedIds,
        )
        viewModel.toggleSelection(BookmarkId("a"))
        assertEquals(setOf(BookmarkId("b")), (viewModel.selection.value as BatchSelectionState.Active).selectedIds)

        viewModel.selectAll(setOf(BookmarkId("b"), BookmarkId("c")))
        assertEquals(
            setOf(BookmarkId("b"), BookmarkId("c")),
            (viewModel.selection.value as BatchSelectionState.Active).selectedIds,
        )
        // A vanished id drops out of the selection.
        viewModel.pruneSelection(setOf(BookmarkId("c")))
        assertEquals(setOf(BookmarkId("c")), (viewModel.selection.value as BatchSelectionState.Active).selectedIds)

        viewModel.exitSelectionMode()
        assertEquals(BatchSelectionState.Idle, viewModel.selection.value)
    }

    @Test
    fun runBatchMapsPartialReportWithoutFakingSuccess() = runTest {
        val viewModel = newViewModel()
        viewModel.enterSelectionMode(BookmarkId("a"))
        viewModel.toggleSelection(BookmarkId("b"))
        library.batchOutcome = { command ->
            val ids = command.selectedIds.toList()
            AppResult.Success(
                BatchOperationReport(
                    command.batchId,
                    listOf(
                        BatchItemResult(ids[0].value, ids[0], BatchItemStatus.APPLIED),
                        BatchItemResult(ids[1].value, ids[1], BatchItemStatus.FAILED),
                    ),
                ),
            )
        }

        val report = viewModel.runBatch(BatchAction.STAR)

        assertEquals(1, report?.applied)
        assertEquals(1, report?.failed)
        val message = viewModel.message.value!!
        assertTrue(message.text.contains("成功 1"))
        assertTrue(message.text.contains("失败 1"))
        assertEquals(FeedbackKind.ERROR, message.kind)
        assertEquals(BatchSelectionState.Idle, viewModel.selection.value)
    }

    @Test
    fun runBatchAllSuccessUsesSuccessToneAndExitsSelection() = runTest {
        val viewModel = newViewModel()
        viewModel.enterSelectionMode(BookmarkId("a"))

        val report = viewModel.runBatch(BatchAction.MARK_READ)

        assertEquals(1, report?.applied)
        assertEquals(FeedbackKind.SUCCESS, viewModel.message.value!!.kind)
        assertEquals(BatchSelectionState.Idle, viewModel.selection.value)
    }

    @Test
    fun runBatchSkippedOnlyReportUsesInfoToneWithoutFailure() = runTest {
        val viewModel = newViewModel()
        viewModel.enterSelectionMode(BookmarkId("a"))
        viewModel.toggleSelection(BookmarkId("b"))
        library.batchOutcome = { command ->
            val items = command.selectedIds.map { BatchItemResult(it.value, it, BatchItemStatus.SKIPPED) }
            AppResult.Success(BatchOperationReport(command.batchId, items))
        }

        val report = viewModel.runBatch(BatchAction.MOVE)

        // Pure-skip report (no applied, no failed): INFO tone, message carries the real skip count.
        assertEquals(0, report?.applied)
        assertEquals(2, report?.skipped)
        assertEquals(0, report?.failed)
        val message = viewModel.message.value!!
        assertTrue(message.text.contains("跳过 2"))
        assertEquals(FeedbackKind.INFO, message.kind)
    }
}