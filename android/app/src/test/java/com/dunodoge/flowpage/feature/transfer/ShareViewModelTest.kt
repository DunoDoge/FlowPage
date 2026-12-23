package com.dunodoge.flowpage.feature.transfer

import com.dunodoge.flowpage.core.contracts.AppError
import com.dunodoge.flowpage.core.contracts.AppResult
import com.dunodoge.flowpage.core.contracts.ExportManifest
import com.dunodoge.flowpage.core.contracts.ExportOutcome
import com.dunodoge.flowpage.core.contracts.ExportRequest
import com.dunodoge.flowpage.core.contracts.ImportMergePolicy
import com.dunodoge.flowpage.core.contracts.ImportPreview
import com.dunodoge.flowpage.core.contracts.ImportProgress
import com.dunodoge.flowpage.core.contracts.ImportRequest
import com.dunodoge.flowpage.core.contracts.SafTarget
import com.dunodoge.flowpage.core.contracts.ShareOutcome
import com.dunodoge.flowpage.core.contracts.SharePreview
import com.dunodoge.flowpage.core.contracts.ShareRequest
import com.dunodoge.flowpage.core.contracts.TransferUseCases
import com.dunodoge.flowpage.core.model.AppErrorCode
import com.dunodoge.flowpage.core.model.BookmarkId
import com.dunodoge.flowpage.core.model.NormalizedUrl
import com.dunodoge.flowpage.core.model.PreviewId
import com.dunodoge.flowpage.feature.share.SharePayload
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** JVM tests for [ShareViewModel] (task 10.6): single (title/summary/url)/batch, blank-title fallback,
 *  confirm-time re-read, and truthful outcome. */
@OptIn(ExperimentalCoroutinesApi::class)
class ShareViewModelTest {

    private val dispatcher = StandardTestDispatcher()

    @Before
    fun setUp() = Dispatchers.setMain(dispatcher)

    @After
    fun tearDown() = Dispatchers.resetMain()

    private class FakeLauncher(var result: ShareOutcome = ShareOutcome(started = true)) : ShareLauncher {
        var lastPayload: SharePayload? = null
        override fun share(payload: SharePayload): ShareOutcome {
            lastPayload = payload
            return result
        }
    }

    private class FakeTransfer(var shareResult: AppResult<SharePreview>) : TransferUseCases {
        override suspend fun prepareImport(request: ImportRequest): AppResult<ImportPreview> =
            AppResult.Failure(AppError(AppErrorCode.LOCAL_WRITE_FAILED))
        override fun confirmImport(previewId: PreviewId, policy: ImportMergePolicy): Flow<ImportProgress> = flowOf()
        override suspend fun prepareExport(request: ExportRequest): AppResult<ExportManifest> =
            AppResult.Failure(AppError(AppErrorCode.LOCAL_WRITE_FAILED))
        override suspend fun writeExport(manifest: ExportManifest, target: SafTarget): AppResult<ExportOutcome> =
            AppResult.Success(ExportOutcome.Cancelled)
        override suspend fun prepareShare(request: ShareRequest): AppResult<SharePreview> = shareResult
    }

    private fun url(v: String) = NormalizedUrl.requireValid(v)
    private val id = BookmarkId("b1")

    @Test
    fun singlePreviewSharesTitleSummaryAndUrl() = runTest(dispatcher) {
        val transfer = FakeTransfer(
            AppResult.Success(SharePreview.Single(id, "Title", "My summary", url("https://example.com/x"))),
        )
        val launcher = FakeLauncher()
        val vm = ShareViewModel(transfer, launcher, workDispatcher = dispatcher)
        vm.load(setOf(id))
        advanceUntilIdle()
        assertTrue(vm.uiState.value is ShareUiState.Preview)

        vm.confirm()
        advanceUntilIdle()
        val result = vm.uiState.value as ShareUiState.Result
        assertTrue(result.outcome.started)
        assertEquals("Title\nMy summary\nhttps://example.com/x", launcher.lastPayload!!.text)
    }

    @Test
    fun blankSummarySharesTitleThenUrlOnly() = runTest(dispatcher) {
        val transfer = FakeTransfer(
            AppResult.Success(SharePreview.Single(id, "Title", null, url("https://example.com/x"))),
        )
        val launcher = FakeLauncher()
        val vm = ShareViewModel(transfer, launcher, workDispatcher = dispatcher)
        vm.load(setOf(id))
        advanceUntilIdle()
        vm.confirm()
        advanceUntilIdle()
        assertEquals("Title\nhttps://example.com/x", launcher.lastPayload!!.text)
    }

    @Test
    fun blankTitleFallbackShowsUrlAsTitle() = runTest(dispatcher) {
        val transfer = FakeTransfer(
            AppResult.Success(SharePreview.Single(id, "https://example.com/x", null, url("https://example.com/x"))),
        )
        val vm = ShareViewModel(transfer, FakeLauncher(), workDispatcher = dispatcher)
        vm.load(setOf(id))
        advanceUntilIdle()
        val preview = (vm.uiState.value as ShareUiState.Preview).preview as SharePreview.Single
        assertEquals("https://example.com/x", preview.title)
    }

    @Test
    fun batchPreviewSharesAggregatedSingleLine() = runTest(dispatcher) {
        val transfer = FakeTransfer(
            AppResult.Success(SharePreview.Batch(listOf(url("https://example.com/a"), url("https://example.com/b")))),
        )
        val launcher = FakeLauncher()
        val vm = ShareViewModel(transfer, launcher, workDispatcher = dispatcher)
        vm.load(setOf(id))
        advanceUntilIdle()
        vm.confirm()
        advanceUntilIdle()
        val text = launcher.lastPayload!!.text
        assertEquals("https://example.com/a https://example.com/b", text)
        assertFalse(text.contains("\n"))
    }

    @Test
    fun unavailableSelectionShowsEmptyNoShareAction() = runTest(dispatcher) {
        val transfer = FakeTransfer(AppResult.Failure(AppError(AppErrorCode.CANCELLED)))
        val launcher = FakeLauncher()
        val vm = ShareViewModel(transfer, launcher, workDispatcher = dispatcher)
        vm.load(setOf(id))
        advanceUntilIdle()
        assertTrue(vm.uiState.value is ShareUiState.Empty)
        vm.confirm()
        advanceUntilIdle()
        assertTrue(launcher.lastPayload == null)
    }

    @Test
    fun deletedBeforeConfirmIsNotShared() = runTest(dispatcher) {
        // Preview loads fine, but by confirm-time prepareShare reports the object is gone -> no launcher call.
        val transfer = FakeTransfer(
            AppResult.Success(SharePreview.Single(id, "T", null, url("https://example.com/x"))),
        )
        val launcher = FakeLauncher()
        val vm = ShareViewModel(transfer, launcher, workDispatcher = dispatcher)
        vm.load(setOf(id))
        advanceUntilIdle()
        transfer.shareResult = AppResult.Failure(AppError(AppErrorCode.CANCELLED))
        vm.confirm()
        advanceUntilIdle()
        assertTrue(launcher.lastPayload == null)
        assertTrue(vm.uiState.value is ShareUiState.Result)
    }

    @Test
    fun launcherErrorIsReportedNotSuccess() = runTest(dispatcher) {
        val transfer = FakeTransfer(AppResult.Success(SharePreview.Single(id, "T", null, url("https://example.com/x"))))
        val launcher = FakeLauncher(
            ShareOutcome(started = false, error = AppError(AppErrorCode.EXTERNAL_APP_MISSING)),
        )
        val vm = ShareViewModel(transfer, launcher, workDispatcher = dispatcher)
        vm.load(setOf(id))
        advanceUntilIdle()
        vm.confirm()
        advanceUntilIdle()
        val outcome = (vm.uiState.value as ShareUiState.Result).outcome
        assertFalse(outcome.started)
        assertEquals(AppErrorCode.EXTERNAL_APP_MISSING, outcome.error?.code)
    }
}