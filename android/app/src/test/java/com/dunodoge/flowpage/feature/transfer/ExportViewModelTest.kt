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
import com.dunodoge.flowpage.core.contracts.SharePreview
import com.dunodoge.flowpage.core.contracts.ShareRequest
import com.dunodoge.flowpage.core.contracts.TransferFileFormat
import com.dunodoge.flowpage.core.contracts.TransferUseCases
import com.dunodoge.flowpage.core.model.AppErrorCode
import com.dunodoge.flowpage.core.model.ManifestId
import com.dunodoge.flowpage.core.model.PreviewId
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
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** JVM state-transition tests for [ExportViewModel] (task 10.5) with a fake TransferUseCases/output. */
@OptIn(ExperimentalCoroutinesApi::class)
class ExportViewModelTest {

    private val dispatcher = StandardTestDispatcher()

    @Before
    fun setUp() = Dispatchers.setMain(dispatcher)

    @After
    fun tearDown() = Dispatchers.resetMain()

    private class FakeTarget : SafTarget {
        override val displayName: String? = "f.html"
        override suspend fun write(content: ByteArray): AppResult<Unit> = AppResult.Success(Unit)
    }

    private class FakeTransfer : TransferUseCases {
        var prepareResult: AppResult<ExportManifest> = AppResult.Success(manifest(3))
        var writeResult: AppResult<ExportOutcome> = AppResult.Success(ExportOutcome.Written(10L, "f.html"))
        override suspend fun prepareImport(request: ImportRequest): AppResult<ImportPreview> =
            AppResult.Failure(AppError(AppErrorCode.LOCAL_WRITE_FAILED))
        override fun confirmImport(previewId: PreviewId, policy: ImportMergePolicy): Flow<ImportProgress> = flowOf()
        override suspend fun prepareExport(request: ExportRequest): AppResult<ExportManifest> = prepareResult
        override suspend fun writeExport(manifest: ExportManifest, target: SafTarget): AppResult<ExportOutcome> = writeResult
        override suspend fun prepareShare(request: ShareRequest): AppResult<SharePreview> =
            AppResult.Failure(AppError(AppErrorCode.LOCAL_WRITE_FAILED))
    }

    private fun previewState(vm: ExportViewModel): ExportUiState.Preview = vm.uiState.value as ExportUiState.Preview

    @Test
    fun prepareEntersPreviewWithCounts() = runTest(dispatcher) {
        val vm = ExportViewModel(FakeTransfer(), { FakeTarget() }, workDispatcher = dispatcher)
        advanceUntilIdle()
        val state = previewState(vm)
        assertEquals(3, state.manifest.bookmarkCount)
        assertTrue(!state.isEmpty)
    }

    @Test
    fun emptyScopeDisablesGenerate() = runTest(dispatcher) {
        val fake = FakeTransfer().apply { prepareResult = AppResult.Success(manifest(0)) }
        val vm = ExportViewModel(fake, { FakeTarget() }, workDispatcher = dispatcher)
        advanceUntilIdle()
        assertTrue(previewState(vm).isEmpty)
        assertTrue(vm.currentManifest() == null)
    }

    @Test
    fun changingFormatReprepares() = runTest(dispatcher) {
        val fake = FakeTransfer()
        val vm = ExportViewModel(fake, { FakeTarget() }, workDispatcher = dispatcher)
        advanceUntilIdle()
        vm.setFormat(TransferFileFormat.JSON)
        advanceUntilIdle()
        assertEquals(TransferFileFormat.JSON, vm.selection.value.format)
        assertTrue(vm.uiState.value is ExportUiState.Preview)
    }

    @Test
    fun writtenOutcomeEntersWritten() = runTest(dispatcher) {
        val fake = FakeTransfer()
        val vm = ExportViewModel(fake, { FakeTarget() }, workDispatcher = dispatcher)
        advanceUntilIdle()
        vm.onTargetChosen("content://out/1")
        advanceUntilIdle()
        val state = vm.uiState.value
        assertTrue(state is ExportUiState.Written)
        assertEquals(10L, (state as ExportUiState.Written).bytesWritten)
    }

    @Test
    fun cancelledTargetKeepsPreviewWithNotice() = runTest(dispatcher) {
        val vm = ExportViewModel(FakeTransfer(), { FakeTarget() }, workDispatcher = dispatcher)
        advanceUntilIdle()
        vm.onTargetChosen(null)
        val state = previewState(vm)
        assertEquals(ExportNotice.CANCELLED, state.notice)
    }

    @Test
    fun failedOutcomeEntersFailed() = runTest(dispatcher) {
        val fake = FakeTransfer().apply {
            writeResult = AppResult.Success(ExportOutcome.Failed(AppError(AppErrorCode.PERMISSION_DENIED)))
        }
        val vm = ExportViewModel(fake, { FakeTarget() }, workDispatcher = dispatcher)
        advanceUntilIdle()
        vm.onTargetChosen("content://out/1")
        advanceUntilIdle()
        val state = vm.uiState.value
        assertTrue(state is ExportUiState.Failed)
        assertEquals(AppErrorCode.PERMISSION_DENIED, (state as ExportUiState.Failed).error)
    }

    @Test
    fun rangeChangedRepreparesWithNotice() = runTest(dispatcher) {
        val fake = FakeTransfer().apply { writeResult = AppResult.Success(ExportOutcome.RangeChanged) }
        val vm = ExportViewModel(fake, { FakeTarget() }, workDispatcher = dispatcher)
        advanceUntilIdle()
        vm.onTargetChosen("content://out/1")
        advanceUntilIdle()
        val state = previewState(vm)
        assertEquals(ExportNotice.RANGE_CHANGED, state.notice)
    }

    private companion object {
        fun manifest(count: Int): ExportManifest = ExportManifest(
            manifestId = ManifestId("m1"),
            format = TransferFileFormat.HTML,
            fileVersion = 0,
            includeTrash = false,
            bookmarkCount = count,
            folderCount = 1,
            tagCount = 0,
            rootFallbackCount = 0,
            expectedVersions = emptyMap(),
            rangeGeneration = 1,
            defaultFileName = "flowpage-bookmarks-20260101.html",
        )
    }
}