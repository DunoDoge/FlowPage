package com.dunodoge.flowpage.core.sync

import com.dunodoge.flowpage.core.contracts.AppError
import com.dunodoge.flowpage.core.contracts.AppResult
import com.dunodoge.flowpage.core.contracts.OperationKind
import com.dunodoge.flowpage.core.contracts.SyncRunResult
import com.dunodoge.flowpage.core.model.AppErrorCode
import com.dunodoge.flowpage.core.model.SyncResultKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Pure mapping of a sync round outcome to the closed four-field diagnostic (T23 / design D21). */
class SyncDiagnosticRecorderTest {

    @Test
    fun cleanSuccessIsSuccessWithRealContentTransferCount() {
        val result = AppResult.Success(
            SyncRunResult(succeeded = 4, pending = 0, conflicts = 0, failed = 0, contentTransferRequests = 7),
        )

        val diagnostic = SyncDiagnosticRecorder.record(result, durationMillis = 120L)

        assertEquals(SyncResultKind.SUCCESS, diagnostic.result)
        assertNull(diagnostic.errorCategory)
        // requestCount is the real content-transfer count, not the processed record total (4).
        assertEquals(7, diagnostic.requestCount)
        assertEquals(120L, diagnostic.durationMillis)
    }

    @Test
    fun anyLeftoverMakesTheRoundPartial() {
        val pending = AppResult.Success(SyncRunResult(1, pending = 1, conflicts = 0, failed = 0))
        val conflict = AppResult.Success(SyncRunResult(1, pending = 0, conflicts = 2, failed = 0))
        val failed = AppResult.Success(SyncRunResult(1, pending = 0, conflicts = 0, failed = 3))

        assertEquals(SyncResultKind.PARTIAL, SyncDiagnosticRecorder.record(pending, 1L).result)
        assertEquals(SyncResultKind.PARTIAL, SyncDiagnosticRecorder.record(conflict, 1L).result)
        assertEquals(SyncResultKind.PARTIAL, SyncDiagnosticRecorder.record(failed, 1L).result)
    }

    @Test
    fun successErrorCategoryIsFirstCollectedErrorCode() {
        val errors = linkedMapOf(AppErrorCode.RATE_LIMITED to 2, AppErrorCode.TIMEOUT to 1)
        val result = AppResult.Success(
            SyncRunResult(succeeded = 0, pending = 1, conflicts = 0, failed = 2, errors = errors),
        )

        val diagnostic = SyncDiagnosticRecorder.record(result, 10L)

        assertEquals(SyncResultKind.PARTIAL, diagnostic.result)
        assertEquals(AppErrorCode.RATE_LIMITED, diagnostic.errorCategory)
    }

    @Test
    fun failureCodesMapToStableKinds() {
        assertEquals(SyncResultKind.AUTH_FAILED, failure(AppErrorCode.AUTHENTICATION_FAILED).result)
        assertEquals(SyncResultKind.RATE_LIMITED, failure(AppErrorCode.RATE_LIMITED).result)
        assertEquals(SyncResultKind.SERVICE_ERROR, failure(AppErrorCode.SERVICE_UNAVAILABLE).result)
        assertEquals(SyncResultKind.OFFLINE, failure(AppErrorCode.OFFLINE).result)
        assertEquals(SyncResultKind.CANCELLED, failure(AppErrorCode.CANCELLED).result)
        assertEquals(SyncResultKind.FAILED, failure(AppErrorCode.TIMEOUT).result)
        assertEquals(SyncResultKind.FAILED, failure(AppErrorCode.LOCAL_WRITE_FAILED).result)
    }

    @Test
    fun failureKeepsItsErrorCategoryAndZeroRequestCount() {
        val diagnostic = failure(AppErrorCode.AUTHENTICATION_FAILED)

        assertEquals(AppErrorCode.AUTHENTICATION_FAILED, diagnostic.errorCategory)
        assertEquals(0, diagnostic.requestCount)
    }

    @Test
    fun negativeDurationIsClampedToZero() {
        val result = AppResult.Success(SyncRunResult(1, 0, 0, 0))

        assertEquals(0L, SyncDiagnosticRecorder.record(result, durationMillis = -50L).durationMillis)
    }

    @Test
    fun explicitErrorOverridesFailureContext() {
        val result = AppResult.Failure(AppError(AppErrorCode.SERVICE_UNAVAILABLE, OperationKind.SYNC))
        val override = AppError(AppErrorCode.RATE_LIMITED, OperationKind.SYNC)

        val diagnostic = SyncDiagnosticRecorder.record(result, 5L, error = override)

        assertEquals(SyncResultKind.RATE_LIMITED, diagnostic.result)
        assertEquals(AppErrorCode.RATE_LIMITED, diagnostic.errorCategory)
    }

    private fun failure(code: AppErrorCode) =
        SyncDiagnosticRecorder.record(
            AppResult.Failure(AppError(code, OperationKind.SYNC)),
            durationMillis = 3L,
        )
}