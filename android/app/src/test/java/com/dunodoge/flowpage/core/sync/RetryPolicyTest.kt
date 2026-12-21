package com.dunodoge.flowpage.core.sync

import com.dunodoge.flowpage.core.contracts.AppError
import com.dunodoge.flowpage.core.contracts.OperationKind
import com.dunodoge.flowpage.core.contracts.TransportResult
import com.dunodoge.flowpage.core.model.AppErrorCode
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** [RetryPolicy]: Retry-After ≤5s overrides delay; >5s early-stops; non-retryable never retries. */
@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class RetryPolicyTest {

    @Test
    fun retryAfterWithinBudgetWaitsAndRetries() = runTest {
        var attempts = 0
        val result = RetryPolicy(maxAttempts = 3, baseDelayMillis = 10L).execute {
            attempts += 1
            if (attempts == 1) {
                TransportResult.Failure(
                    AppError(AppErrorCode.RATE_LIMITED, OperationKind.SYNC),
                    mapOf("retry-after" to "1"),
                )
            } else {
                TransportResult.Success(Unit)
            }
        }

        assertTrue(result is TransportResult.Success)
        assertEquals(2, attempts)
    }

    @Test
    fun retryAfterAboveFiveSecondsEarlyStops() = runTest {
        var attempts = 0
        val result = RetryPolicy(maxAttempts = 3, baseDelayMillis = 10L).execute {
            attempts += 1
            TransportResult.Failure(
                AppError(AppErrorCode.RATE_LIMITED, OperationKind.SYNC),
                mapOf("retry-after" to "10"),
            )
        }

        assertTrue(result is TransportResult.Failure)
        assertEquals(1, attempts)
    }

    @Test
    fun nonRetryableStopsImmediately() = runTest {
        var attempts = 0
        val result = RetryPolicy(maxAttempts = 3).execute {
            attempts += 1
            TransportResult.Failure(AppError(AppErrorCode.AUTHENTICATION_FAILED, OperationKind.SYNC))
        }

        assertTrue(result is TransportResult.Failure)
        assertEquals(1, attempts)
    }
}