package com.dunodoge.flowpage.core.sync

import com.dunodoge.flowpage.core.contracts.AppResult
import com.dunodoge.flowpage.core.contracts.SyncRunResult
import com.dunodoge.flowpage.core.contracts.SyncTrigger
import com.dunodoge.flowpage.core.contracts.SyncUiState
import com.dunodoge.flowpage.core.model.AppErrorCode
import com.dunodoge.flowpage.core.model.ConnectionId
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * [DefaultSyncEngine] coordinator semantics: single-flight (concurrent calls share one round), offline
 * and unconfigured gating (no round dispatched), and truthful state derivation (design D13).
 */
@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class DefaultSyncEngineTest {

    private val connectionId = ConnectionId("conn-1")

    @Test
    fun singleFlightSharesOneRound() = runTest {
        var roundCount = 0
        val gate = CompletableDeferred<Unit>()
        val engine = DefaultSyncEngine(
            configuredConnection = { connectionId },
            online = { true },
            round = {
                roundCount += 1
                gate.await()
                AppResult.Success(SyncRunResult(succeeded = 1, pending = 0, conflicts = 0, failed = 0))
            },
        )

        val first = async { engine.requestSync(SyncTrigger.MANUAL) }
        runCurrent()
        val second = async { engine.requestSync(SyncTrigger.FOREGROUND_AUTO) }
        runCurrent()
        gate.complete(Unit)

        val r1 = first.await()
        val r2 = second.await()

        assertEquals(1, roundCount)
        assertEquals(r1, r2)
        assertEquals(SyncUiState.IDLE, engine.state.value)
    }

    @Test
    fun offlineShortCircuitsWithoutRound() = runTest {
        var roundRan = false
        val engine = DefaultSyncEngine(
            configuredConnection = { connectionId },
            online = { false },
            round = { roundRan = true; AppResult.Success(SyncRunResult(0, 0, 0, 0)) },
        )

        val result = engine.requestSync(SyncTrigger.MANUAL)

        assertTrue(result is AppResult.Failure)
        assertEquals(AppErrorCode.OFFLINE, (result as AppResult.Failure).error.code)
        assertEquals(false, roundRan)
        assertEquals(SyncUiState.OFFLINE, engine.state.value)
    }

    @Test
    fun unconfiguredDoesNotRunRoundAndReportsUnconfigured() = runTest {
        var roundRan = false
        val engine = DefaultSyncEngine(
            configuredConnection = { null },
            online = { true },
            round = { roundRan = true; AppResult.Success(SyncRunResult(0, 0, 0, 0)) },
        )

        val result = engine.requestSync(SyncTrigger.MANUAL)

        assertTrue(result is AppResult.Success)
        assertEquals(false, roundRan)
        assertEquals(SyncUiState.UNCONFIGURED, engine.state.value)
    }

    @Test
    fun pendingItemsYieldPartialNotSuccess() = runTest {
        val engine = DefaultSyncEngine(
            configuredConnection = { connectionId },
            online = { true },
            round = { AppResult.Success(SyncRunResult(succeeded = 1, pending = 2, conflicts = 0, failed = 0)) },
        )

        engine.requestSync(SyncTrigger.MANUAL)

        assertEquals(SyncUiState.PARTIAL, engine.state.value)
    }

    @Test
    fun authFailureMapsToAuthFailed() = runTest {
        val engine = DefaultSyncEngine(
            configuredConnection = { connectionId },
            online = { true },
            round = {
                AppResult.Failure(
                    com.dunodoge.flowpage.core.contracts.AppError(
                        AppErrorCode.AUTHENTICATION_FAILED,
                        com.dunodoge.flowpage.core.contracts.OperationKind.SYNC,
                    ),
                )
            },
        )

        engine.requestSync(SyncTrigger.MANUAL)

        assertEquals(SyncUiState.AUTH_FAILED, engine.state.value)
    }

    @Test
    fun rateLimitedFailureMapsToRateLimited() = runTest {
        val engine = DefaultSyncEngine(
            configuredConnection = { connectionId },
            online = { true },
            round = {
                AppResult.Failure(
                    com.dunodoge.flowpage.core.contracts.AppError(
                        AppErrorCode.RATE_LIMITED,
                        com.dunodoge.flowpage.core.contracts.OperationKind.SYNC,
                    ),
                )
            },
        )

        val result = engine.requestSync(SyncTrigger.MANUAL)

        assertTrue(result is AppResult.Failure)
        assertEquals(AppErrorCode.RATE_LIMITED, (result as AppResult.Failure).error.code)
        assertEquals(SyncUiState.RATE_LIMITED, engine.state.value)
    }

    @Test
    fun serviceUnavailableFailureMapsToServiceError() = runTest {
        val engine = DefaultSyncEngine(
            configuredConnection = { connectionId },
            online = { true },
            round = {
                AppResult.Failure(
                    com.dunodoge.flowpage.core.contracts.AppError(
                        AppErrorCode.SERVICE_UNAVAILABLE,
                        com.dunodoge.flowpage.core.contracts.OperationKind.SYNC,
                    ),
                )
            },
        )

        val result = engine.requestSync(SyncTrigger.MANUAL)

        assertTrue(result is AppResult.Failure)
        assertEquals(AppErrorCode.SERVICE_UNAVAILABLE, (result as AppResult.Failure).error.code)
        assertEquals(SyncUiState.SERVICE_ERROR, engine.state.value)
    }

    @Test
    fun otherFailureMapsToPartial() = runTest {
        val engine = DefaultSyncEngine(
            configuredConnection = { connectionId },
            online = { true },
            round = {
                AppResult.Failure(
                    com.dunodoge.flowpage.core.contracts.AppError(
                        AppErrorCode.NETWORK_INTERRUPTED,
                        com.dunodoge.flowpage.core.contracts.OperationKind.SYNC,
                    ),
                )
            },
        )

        val result = engine.requestSync(SyncTrigger.MANUAL)

        assertTrue(result is AppResult.Failure)
        assertEquals(SyncUiState.PARTIAL, engine.state.value)
    }

    @Test
    fun offlineFailureFromRoundMapsToOfflineWhenPrecheckOnline() = runTest {
        val engine = DefaultSyncEngine(
            configuredConnection = { connectionId },
            online = { true },
            round = {
                AppResult.Failure(
                    com.dunodoge.flowpage.core.contracts.AppError(
                        AppErrorCode.OFFLINE,
                        com.dunodoge.flowpage.core.contracts.OperationKind.SYNC,
                    ),
                )
            },
        )

        val result = engine.requestSync(SyncTrigger.MANUAL)

        assertTrue(result is AppResult.Failure)
        assertEquals(AppErrorCode.OFFLINE, (result as AppResult.Failure).error.code)
        assertEquals(SyncUiState.OFFLINE, engine.state.value)
    }
}
