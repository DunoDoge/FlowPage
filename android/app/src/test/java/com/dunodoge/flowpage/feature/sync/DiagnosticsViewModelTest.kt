package com.dunodoge.flowpage.feature.sync

import com.dunodoge.flowpage.core.contracts.AppError
import com.dunodoge.flowpage.core.contracts.AppResult
import com.dunodoge.flowpage.core.contracts.ExportOutcome
import com.dunodoge.flowpage.core.contracts.SafTarget
import com.dunodoge.flowpage.core.contracts.fake.FakeDiagnosticsRepository
import com.dunodoge.flowpage.core.model.AppErrorCode
import com.dunodoge.flowpage.core.model.SyncDiagnostic
import com.dunodoge.flowpage.core.model.SyncResultKind
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * [DiagnosticsViewModel] export behavior (T23/T24 / B1): the empty store cannot export (no empty success
 * report), a successful SAF write maps to Written, a cancelled picker is Cancelled (never success), a
 * failed write keeps the local records and maps to Failed (retryable), and the exported bytes never carry
 * URL/token/query text.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class DiagnosticsViewModelTest {

    @Before
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun viewModel(repository: FakeDiagnosticsRepository) =
        DiagnosticsViewModel(diagnosticsRepository = repository, appVersion = "1.0.0", clock = { 7L })

    @Test
    fun emptyStoreCannotExport() = runTest {
        val repository = FakeDiagnosticsRepository()
        val vm = viewModel(repository)
        runCurrent()
        val target = RecordingTarget()

        vm.export(target)
        runCurrent()

        assertTrue("no bytes may be written for an empty report", target.written == null)
        assertNull(vm.lastOutcome.value)
        assertEquals("暂无诊断记录可导出", vm.message.value)
        assertTrue(vm.entries.value.isEmpty())
    }

    @Test
    fun successfulExportMapsToWrittenAndKeepsRecords() = runTest {
        val repository = FakeDiagnosticsRepository()
        repository.record(SyncDiagnostic(SyncResultKind.SUCCESS, 5L, null, 2))
        repository.record(SyncDiagnostic(SyncResultKind.PARTIAL, 9L, AppErrorCode.RATE_LIMITED, 1))
        val vm = viewModel(repository)
        runCurrent()
        val target = RecordingTarget(displayName = "diag.json")

        vm.export(target)
        runCurrent()

        val outcome = vm.lastOutcome.value
        assertTrue(outcome is ExportOutcome.Written)
        assertEquals("已导出诊断报告", vm.message.value)
        assertTrue(target.written != null)
        assertEquals("records are preserved after export", 2, vm.entries.value.size)
    }

    @Test
    fun cancelledPickerIsNotSuccess() = runTest {
        val repository = FakeDiagnosticsRepository()
        repository.record(SyncDiagnostic(SyncResultKind.SUCCESS, 5L, null, 2))
        val vm = viewModel(repository)
        runCurrent()

        vm.export(null)
        runCurrent()

        assertEquals(ExportOutcome.Cancelled, vm.lastOutcome.value)
        assertEquals("已取消导出", vm.message.value)
        assertEquals(1, vm.entries.value.size)
    }

    @Test
    fun failedExportKeepsRecordsAndMapsToFailed() = runTest {
        val repository = FakeDiagnosticsRepository()
        repository.record(SyncDiagnostic(SyncResultKind.SUCCESS, 5L, null, 2))
        val vm = viewModel(repository)
        runCurrent()
        val target = RecordingTarget(result = AppResult.Failure(AppError(AppErrorCode.LOCAL_WRITE_FAILED)))

        vm.export(target)
        runCurrent()

        val outcome = vm.lastOutcome.value
        assertTrue(outcome is ExportOutcome.Failed)
        assertEquals("导出失败，请重试。", vm.message.value)
        assertEquals("records survive a failed export for retry", 1, vm.entries.value.size)
    }

    @Test
    fun exportedBytesCarryNoSensitiveText() = runTest {
        val canary = "CANARY https://secret.example.com/private?token=abc123&query=x"
        val repository = FakeDiagnosticsRepository()
        repository.record(SyncDiagnostic(SyncResultKind.FAILED, 5L, AppErrorCode.NETWORK_INTERRUPTED, 2))
        val vm = viewModel(repository)
        runCurrent()
        val target = RecordingTarget()

        vm.export(target)
        runCurrent()

        val text = requireNotNull(target.written).toString(Charsets.UTF_8)
        assertTrue("detector must flag embedded sensitive text", containsSensitiveText("{\"x\":\"$canary\"}"))
        assertTrue("exported report must carry no URL/token/query", !containsSensitiveText(text))
    }

    @Test
    fun clearRemovesEntries() = runTest {
        val repository = FakeDiagnosticsRepository()
        repository.record(SyncDiagnostic(SyncResultKind.SUCCESS, 5L, null, 2))
        val vm = viewModel(repository)
        runCurrent()

        vm.clearDiagnostics()
        runCurrent()

        assertTrue(vm.entries.value.isEmpty())
    }

    private fun containsSensitiveText(text: String): Boolean =
        text.contains("http://") || text.contains("https://") || text.contains("token=") ||
            text.contains("query=") || text.contains("CANARY")

    private class RecordingTarget(
        override val displayName: String? = "diagnostics.json",
        private val result: AppResult<Unit> = AppResult.Success(Unit),
    ) : SafTarget {
        var written: ByteArray? = null
            private set

        override suspend fun write(content: ByteArray): AppResult<Unit> {
            written = content
            return result
        }
    }
}