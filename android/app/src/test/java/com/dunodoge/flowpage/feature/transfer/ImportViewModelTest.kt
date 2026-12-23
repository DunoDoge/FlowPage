package com.dunodoge.flowpage.feature.transfer

import com.dunodoge.flowpage.core.contracts.AppError
import com.dunodoge.flowpage.core.contracts.AppResult
import com.dunodoge.flowpage.core.contracts.ExportManifest
import com.dunodoge.flowpage.core.contracts.ExportOutcome
import com.dunodoge.flowpage.core.contracts.ExportRequest
import com.dunodoge.flowpage.core.contracts.ImportItemResult
import com.dunodoge.flowpage.core.contracts.ImportItemStatus
import com.dunodoge.flowpage.core.contracts.ImportMergePolicy
import com.dunodoge.flowpage.core.contracts.ImportMetadataField
import com.dunodoge.flowpage.core.contracts.ImportPreview
import com.dunodoge.flowpage.core.contracts.ImportProgress
import com.dunodoge.flowpage.core.contracts.ImportRequest
import com.dunodoge.flowpage.core.contracts.SafTarget
import com.dunodoge.flowpage.core.contracts.SharePreview
import com.dunodoge.flowpage.core.contracts.ShareRequest
import com.dunodoge.flowpage.core.contracts.TransferFileFormat
import com.dunodoge.flowpage.core.contracts.TransferUseCases
import com.dunodoge.flowpage.core.model.AppErrorCode
import com.dunodoge.flowpage.core.model.PreviewId
import com.dunodoge.flowpage.core.transfer.ImportSourceHolder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * JVM unit tests for [ImportViewModel] (matrix T06/T07/T08). Drives the VM with a fake TransferUseCases
 * so prepare/confirm mapping, zero-write cancellation, merge-option -> policy translation, permission
 * rejection, and retry-without-double-count (per-itemKey conservation) are asserted without Android deps.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class ImportViewModelTest {

    private val dispatcher = StandardTestDispatcher()

    @Before
    fun setUp() {
        Dispatchers.setMain(dispatcher)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private class FakeResolver(
        private val size: Long = 123L,
        private val name: String? = "bookmarks.html",
    ) : ImportFileMetadataResolver {
        override fun sizeBytes(uriString: String): Long = size
        override fun displayName(uriString: String): String? = name
    }

    private class FakeTransfer(
        var prepareResult: AppResult<ImportPreview>,
    ) : TransferUseCases {
        var prepareCount = 0
        var confirmCount = 0
        var lastRequest: ImportRequest? = null
        var lastPolicy: ImportMergePolicy? = null
        var confirmFlowFactory: (PreviewId, ImportMergePolicy) -> Flow<ImportProgress> = { _, _ -> flowOf() }
        val confirmFlows: ArrayDeque<Flow<ImportProgress>> = ArrayDeque()

        override suspend fun prepareImport(request: ImportRequest): AppResult<ImportPreview> {
            prepareCount += 1
            lastRequest = request
            return prepareResult
        }

        override fun confirmImport(previewId: PreviewId, policy: ImportMergePolicy): Flow<ImportProgress> {
            confirmCount += 1
            lastPolicy = policy
            return if (confirmFlows.isNotEmpty()) confirmFlows.removeFirst() else confirmFlowFactory(previewId, policy)
        }

        override suspend fun prepareExport(request: ExportRequest): AppResult<ExportManifest> =
            AppResult.Failure(AppError(AppErrorCode.LOCAL_WRITE_FAILED))

        override suspend fun writeExport(manifest: ExportManifest, target: SafTarget): AppResult<ExportOutcome> =
            AppResult.Failure(AppError(AppErrorCode.LOCAL_WRITE_FAILED))

        override suspend fun prepareShare(request: ShareRequest): AppResult<SharePreview> =
            AppResult.Failure(AppError(AppErrorCode.LOCAL_WRITE_FAILED))
    }

    private fun preview(
        total: Int = 4,
        new: Int = 2,
        existing: Int = 1,
        skipped: Int = 1,
        invalid: Int = 0,
        merged: Int = 0,
        failed: Int = 0,
    ) = ImportPreview(
        previewId = PreviewId("p1"),
        sourceFingerprint = "fp",
        format = TransferFileFormat.JSON,
        fileVersion = 1,
        totalCount = total,
        validCount = total - invalid,
        newCount = new,
        mergedCount = merged,
        existingCount = existing,
        skippedCount = skipped,
        invalidCount = invalid,
        failedCount = failed,
        folderCount = 1,
        tagCount = 2,
        ignoredSemanticMarkerCount = 0,
        folderReferenceIssues = emptyList(),
        supportedMerge = ImportMergePolicy(
            mergeFolderAssignment = true,
            metadataFields = setOf(ImportMetadataField.TITLE, ImportMetadataField.NOTE),
            preserveFileCreatedAt = true,
        ),
    )

    private fun progress(
        status: ImportItemStatus,
        processed: Int,
        total: Int,
        done: Boolean,
        key: String = "bookmark-$processed",
        error: AppErrorCode? = null,
    ) = ImportProgress(PreviewId("p1"), ImportItemResult(key, status, error), processed, total, done)

    private fun vm(fake: FakeTransfer, holder: ImportSourceHolder = ImportSourceHolder()): ImportViewModel =
        ImportViewModel(fake, holder, FakeResolver(), workDispatcher = dispatcher, ioDispatcher = dispatcher)

    @Test
    fun prepareSuccessEntersPreviewWithCountsAndClearsHolder() = runTest(dispatcher) {
        val fake = FakeTransfer(AppResult.Success(preview()))
        val holder = ImportSourceHolder()
        val vm = vm(fake, holder)

        vm.onStart("content://file/1")
        advanceUntilIdle()

        val state = vm.uiState.value
        assertTrue(state is ImportUiState.Preview)
        state as ImportUiState.Preview
        assertEquals(4, state.preview.totalCount)
        assertEquals(2, state.preview.newCount)
        assertEquals("bookmarks.html", state.displayName)
        assertEquals(123L, fake.lastRequest?.sizeBytes)
        // The holder is one-shot: cleared once the private copy exists.
        assertEquals(null, holder.peek())
    }

    @Test
    fun emptyRejectionMapsToEmptyState() = runTest(dispatcher) {
        val fake = FakeTransfer(AppResult.Failure(AppError(AppErrorCode.IMPORT_EMPTY)))
        val vm = vm(fake)
        vm.onStart("content://file/empty")
        advanceUntilIdle()
        assertTrue(vm.uiState.value is ImportUiState.Empty)
    }

    @Test
    fun futureVersionMapsToErrorState() = runTest(dispatcher) {
        val fake = FakeTransfer(AppResult.Failure(AppError(AppErrorCode.UNSUPPORTED_SCHEMA)))
        val vm = vm(fake)
        vm.onStart("content://file/future")
        advanceUntilIdle()
        val state = vm.uiState.value
        assertTrue(state is ImportUiState.Error)
        assertEquals(ImportFailure.FUTURE_VERSION, (state as ImportUiState.Error).failure)
    }

    @Test
    fun tooLargeMapsToErrorState() = runTest(dispatcher) {
        val fake = FakeTransfer(AppResult.Failure(AppError(AppErrorCode.IMPORT_TOO_LARGE)))
        val vm = vm(fake)
        vm.onStart("content://file/big")
        advanceUntilIdle()
        assertEquals(ImportFailure.TOO_LARGE, (vm.uiState.value as ImportUiState.Error).failure)
    }

    @Test
    fun permissionDeniedMapsToErrorState() = runTest(dispatcher) {
        val fake = FakeTransfer(AppResult.Failure(AppError(AppErrorCode.PERMISSION_DENIED)))
        val vm = vm(fake)
        vm.onStart("content://file/denied")
        advanceUntilIdle()
        assertEquals(ImportFailure.PERMISSION_DENIED, (vm.uiState.value as ImportUiState.Error).failure)
    }

    @Test
    fun confirmFlowAccumulatesResultCountsAndFailures() = runTest(dispatcher) {
        val fake = FakeTransfer(AppResult.Success(preview()))
        fake.confirmFlowFactory = { _, _ ->
            flowOf(
                progress(ImportItemStatus.NEW, 1, 4, false, "k0"),
                progress(ImportItemStatus.MERGED, 2, 4, false, "k1"),
                progress(ImportItemStatus.EXISTING, 3, 4, false, "k2"),
                progress(ImportItemStatus.FAILED, 4, 4, true, "k3", AppErrorCode.LOCAL_WRITE_FAILED),
            )
        }
        val vm = vm(fake)
        vm.onStart("content://file/1")
        advanceUntilIdle()
        assertTrue(vm.uiState.value is ImportUiState.Preview)

        vm.onConfirm()
        advanceUntilIdle()

        val state = vm.uiState.value
        assertTrue(state is ImportUiState.Result)
        val result = (state as ImportUiState.Result).result
        assertEquals(4, result.total)
        assertEquals(1, result.newCount)
        assertEquals(1, result.mergedCount)
        assertEquals(1, result.existingCount)
        assertEquals(1, result.failedCount)
        assertEquals(1, result.failedItems.size)
        assertEquals("k3", result.failedItems.single().itemKey)
        // Conservation: counts sum to the total.
        assertEquals(
            result.total,
            result.newCount + result.mergedCount + result.existingCount +
                result.skippedCount + result.invalidCount + result.failedCount,
        )
    }

    @Test
    fun retryUpdatesOnlyFailedAndConservesCounts() = runTest(dispatcher) {
        val fake = FakeTransfer(AppResult.Success(preview(total = 2, new = 2, existing = 0, skipped = 0)))
        // 1st run: k0 is NEW, k1 FAILS.
        fake.confirmFlows.add(
            flowOf(
                progress(ImportItemStatus.NEW, 1, 2, false, "k0"),
                progress(ImportItemStatus.FAILED, 2, 2, true, "k1", AppErrorCode.LOCAL_WRITE_FAILED),
            ),
        )
        // Retry run: k0 replays its stored NEW, k1 now succeeds as NEW.
        fake.confirmFlows.add(
            flowOf(
                progress(ImportItemStatus.NEW, 1, 2, false, "k0"),
                progress(ImportItemStatus.NEW, 2, 2, true, "k1"),
            ),
        )
        val vm = vm(fake)
        vm.onStart("content://file/1")
        advanceUntilIdle()

        vm.onConfirm()
        advanceUntilIdle()
        val first = (vm.uiState.value as ImportUiState.Result).result
        assertEquals(2, first.total)
        assertEquals(1, first.newCount)
        assertEquals(1, first.failedCount)

        vm.onRetryFailed()
        advanceUntilIdle()
        val retry = (vm.uiState.value as ImportUiState.Result).result
        // No inflation: still 2 items, both NEW, no failures; k0 was not double counted.
        assertEquals(2, retry.total)
        assertEquals(2, retry.newCount)
        assertEquals(0, retry.failedCount)
        assertTrue(retry.failedItems.isEmpty())
        assertEquals(2, retry.newCount + retry.failedCount)
    }

    @Test
    fun cancelFromPreviewReturnsIdleWithoutWriting() = runTest(dispatcher) {
        val fake = FakeTransfer(AppResult.Success(preview()))
        val vm = vm(fake)
        vm.onStart("content://file/1")
        advanceUntilIdle()
        assertTrue(vm.uiState.value is ImportUiState.Preview)
        assertEquals(0, fake.confirmCount)

        vm.onCancel()

        assertTrue(vm.uiState.value is ImportUiState.Idle)
        assertEquals(0, fake.confirmCount)
    }

    @Test
    fun mergeOptionsDefaultToNoChangeAndPolicyReflectsToggles() = runTest(dispatcher) {
        val fake = FakeTransfer(AppResult.Success(preview()))
        fake.confirmFlowFactory = { _, _ -> flowOf(progress(ImportItemStatus.NEW, 1, 4, true, "k0")) }
        val vm = vm(fake)
        vm.onStart("content://file/1")
        advanceUntilIdle()

        val state = vm.uiState.value as ImportUiState.Preview
        assertEquals(false, state.options.mergeFolderAssignment)
        assertEquals(false, state.options.title)
        assertEquals(false, state.options.note)
        assertEquals(true, state.options.preserveFileCreatedAt)

        vm.setMetadataField(ImportMetadataField.TITLE, true)
        vm.setMergeFolderAssignment(true)
        vm.onConfirm()
        advanceUntilIdle()

        val policy = fake.lastPolicy!!
        assertTrue(policy.mergeFolderAssignment)
        assertEquals(setOf(ImportMetadataField.TITLE), policy.metadataFields)
        assertTrue(policy.preserveFileCreatedAt)
    }

    @Test
    fun cancelConfirmStopsFurtherWrites() = runTest(dispatcher) {
        val fake = FakeTransfer(AppResult.Success(preview(total = 2, new = 2, existing = 0, skipped = 0)))
        fake.confirmFlowFactory = { _, _ ->
            flow {
                emit(progress(ImportItemStatus.NEW, 1, 2, false, "k0"))
                delay(1000)
                emit(progress(ImportItemStatus.NEW, 2, 2, true, "k1"))
            }
        }
        val vm = vm(fake)
        vm.onStart("content://file/1")
        advanceUntilIdle()
        vm.onConfirm()
        advanceTimeBy(100)
        assertTrue(vm.uiState.value is ImportUiState.Confirming)

        vm.cancelConfirm()
        advanceUntilIdle()

        // Cancelled before the second item: never reaches Result and no further item is committed/counted.
        assertTrue(vm.uiState.value is ImportUiState.Confirming)
    }
}
