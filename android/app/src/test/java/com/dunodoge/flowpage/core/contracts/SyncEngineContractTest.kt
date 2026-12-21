package com.dunodoge.flowpage.core.contracts

import com.dunodoge.flowpage.core.contracts.fake.FakeSyncEngine
import com.dunodoge.flowpage.core.model.AppErrorCode
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

@Suppress("UNCHECKED_CAST")
private fun <T> AppResult<T>.requireSuccess(): T = (this as AppResult.Success<T>).value

/** [SyncEngine] contract: single-flight merge, truthful counts, truthful state machine. */
class SyncEngineContractTest {

    @Test
    fun concurrentRequestsShareOneRound() = runTest {
        var runs = 0
        val expected = AppResult.Success(SyncRunResult(succeeded = 2, pending = 0, conflicts = 0, failed = 0))
        val engine = FakeSyncEngine {
            runs += 1
            delay(50)
            expected
        }

        val first = async { engine.requestSync(SyncTrigger.MANUAL) }
        val second = async { engine.requestSync(SyncTrigger.MANUAL) }

        assertEquals(expected, first.await())
        assertEquals(expected, second.await())
        assertEquals(1, runs)
        assertEquals(1, engine.roundCount)
    }

    @Test
    fun countsAreTruthfulAndPartialStateIsReported() = runTest {
        val engine = FakeSyncEngine {
            AppResult.Success(SyncRunResult(succeeded = 2, pending = 1, conflicts = 0, failed = 1))
        }

        val result = engine.requestSync().requireSuccess()

        assertEquals(2, result.counts.succeeded)
        assertEquals(1, result.counts.pending)
        assertEquals(1, result.counts.failed)
        assertFalse(result.counts.isFullSuccess)
        assertEquals(SyncUiState.PARTIAL, engine.state.value)
    }

    @Test
    fun authFailureIsSurfacedAndStateBecomesAuthFailed() = runTest {
        val engine = FakeSyncEngine {
            AppResult.Failure(AppError(AppErrorCode.AUTHENTICATION_FAILED, OperationKind.SYNC))
        }

        val result = engine.requestSync()

        assertTrue(result is AppResult.Failure)
        assertEquals(AppErrorCode.AUTHENTICATION_FAILED, (result as AppResult.Failure).error.code)
        assertEquals(SyncUiState.AUTH_FAILED, engine.state.value)
    }
}