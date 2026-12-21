package com.dunodoge.flowpage.core.contracts

import com.dunodoge.flowpage.core.model.AppErrorCode

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

private fun err(code: AppErrorCode) = AppError.of(code, OperationKind.SYNC)

/** AppResult success/failure semantics. */
class AppResultTest {

    @Test
    fun successCarriesValue() {
        val result = AppResult.Success("ok")
        assertEquals("ok", result.getOrNull())
    }

    @Test
    fun failureCarriesErrorAndNoValue() {
        val result: AppResult<String> = AppResult.Failure(err(AppErrorCode.TIMEOUT))
        assertNull(result.getOrNull())
        assertTrue(result is AppResult.Failure)
        assertEquals(AppErrorCode.TIMEOUT, (result as AppResult.Failure).error.code)
    }
}

/** Error code -> retry policy, user-safe message, and UI state mapping (design 2.4). */
class AppErrorMappingTest {

    @Test
    fun retryableSetMatchesPolicyTable() {
        val retryable = setOf(
            AppErrorCode.OFFLINE,
            AppErrorCode.NETWORK_INTERRUPTED,
            AppErrorCode.TIMEOUT,
            AppErrorCode.RATE_LIMITED,
            AppErrorCode.SERVICE_UNAVAILABLE,
        )
        for (code in AppErrorCode.values()) {
            assertEquals("retryable($code)", code in retryable, err(code).retryable)
        }
    }

    @Test
    fun userMessageIsStableAndLeakFreeForEveryCode() {
        for (code in AppErrorCode.values()) {
            val message = err(code).userMessage
            assertTrue("message for $code must be non-blank", message.isNotBlank())
            val lower = message.lowercase()
            assertFalse("message must not leak url($code)", lower.contains("http") || message.contains("://"))
            assertFalse("message must not leak credential($code)", lower.contains("password") || lower.contains("token"))
            assertFalse("message must not leak exception($code)", lower.contains("exception"))
        }
    }

    @Test
    fun offlineMapsToOfflineElseError() {
        assertTrue(err(AppErrorCode.OFFLINE).toUiState() is UiState.Offline)
        assertTrue(err(AppErrorCode.AUTHENTICATION_FAILED).toUiState() is UiState.Error)
        assertTrue(err(AppErrorCode.LOCAL_WRITE_FAILED).toUiState() is UiState.Error)
    }
}

/** UiState mapping, including offline/non-blocking errors that must preserve local content. */
class UiStateMappingTest {

    @Test
    fun successMapsToContent() {
        val state = AppResult.Success(listOf("a")).toUiState()
        assertTrue(state is UiState.Content)
        assertEquals(listOf("a"), (state as UiState.Content).data)
    }

    @Test
    fun failureWithExistingContentBecomesNonBlockingContent() {
        val existing = listOf("cached")
        val state = AppResult.Failure(err(AppErrorCode.SERVICE_UNAVAILABLE)).toUiState(existing)
        assertTrue(state is UiState.Content)
        val content = state as UiState.Content
        assertEquals(existing, content.data)
        assertEquals(Connectivity.ONLINE, content.connectivity)
        assertEquals(AppErrorCode.SERVICE_UNAVAILABLE, content.nonBlockingError?.code)
    }

    @Test
    fun offlineWithExistingContentKeepsContentAndFlagsOffline() {
        val state = AppResult.Failure(err(AppErrorCode.OFFLINE)).toUiState(listOf("cached"))
        val content = state as UiState.Content
        assertEquals(listOf("cached"), content.data)
        assertEquals(Connectivity.OFFLINE, content.connectivity)
        assertEquals(AppErrorCode.OFFLINE, content.nonBlockingError?.code)
    }

    @Test
    fun failureWithoutExistingContentOfflineIsOfflineOtherwiseError() {
        assertTrue(AppResult.Failure(err(AppErrorCode.OFFLINE)).toUiState<String>() is UiState.Offline)
        assertTrue(AppResult.Failure(err(AppErrorCode.TIMEOUT)).toUiState<String>() is UiState.Error)
    }
}


/** SyncCounts must never inflate success; partial runs are not full success. */
class SyncCountsTest {

    @Test
    fun fullSuccessRequiresNoPendingConflictOrFailure() {
        assertTrue(SyncCounts(succeeded = 5).isFullSuccess)
        assertFalse(SyncCounts(succeeded = 5, pending = 1).isFullSuccess)
        assertFalse(SyncCounts(succeeded = 5, conflicts = 1).isFullSuccess)
        assertFalse(SyncCounts(succeeded = 5, failed = 1).isFullSuccess)
    }

    @Test
    fun partialRunTotalsIncludeEveryBucket() {
        val counts = SyncCounts(succeeded = 3, pending = 2, conflicts = 1, failed = 4)
        assertEquals(10, counts.total)
        assertFalse(counts.isFullSuccess)
    }

    @Test
    fun negativeCountsAreRejected() {
        assertThrows(IllegalArgumentException::class.java) { SyncCounts(failed = -1) }
        assertThrows(IllegalArgumentException::class.java) { SyncCounts(pending = -1) }
    }

    @Test
    fun errorsMapIsRetained() {
        val counts = SyncCounts(succeeded = 1, failed = 2, errors = mapOf(AppErrorCode.TIMEOUT to 2))
        assertEquals(2, counts.errors[AppErrorCode.TIMEOUT])
    }
}