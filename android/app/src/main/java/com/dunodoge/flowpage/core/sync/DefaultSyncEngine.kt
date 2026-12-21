package com.dunodoge.flowpage.core.sync

import com.dunodoge.flowpage.core.contracts.AppError
import com.dunodoge.flowpage.core.contracts.AppResult
import com.dunodoge.flowpage.core.contracts.OperationKind
import com.dunodoge.flowpage.core.contracts.SyncEngine
import com.dunodoge.flowpage.core.contracts.SyncRunResult
import com.dunodoge.flowpage.core.contracts.SyncTrigger
import com.dunodoge.flowpage.core.contracts.SyncUiState
import com.dunodoge.flowpage.core.model.AppErrorCode
import com.dunodoge.flowpage.core.model.ConnectionId
import com.dunodoge.flowpage.core.model.SyncConflict
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * One reconciliation round body (design D13/D14). Kept as an injection seam so the coordinator's
 * single-flight/state machine can be tested in isolation, and so the network reconciliation (W5-2
 * phase 12) can be supplied without changing the coordinator.
 */
fun interface SyncRoundBody {
    suspend fun run(connectionId: ConnectionId): AppResult<SyncRunResult>
}

/**
 * Foreground sync coordinator (design D13). Truthful single-flight: concurrent [requestSync] calls
 * share one in-flight round and observe its result (the round body runs once). State is derived
 * truthfully from the outcome; unconfigured and offline are surfaced before any request is dispatched.
 * Background safety is the caller's concern (auto triggers only run in the foreground); a manual round
 * may continue under an explicit lifetime scope.
 */
class DefaultSyncEngine(
    private val configuredConnection: () -> ConnectionId?,
    private val online: () -> Boolean,
    private val round: SyncRoundBody,
    private val conflicts: (ConnectionId) -> Flow<List<SyncConflict>> = { emptyFlow() },
) : SyncEngine {

    private val stateFlow = MutableStateFlow(
        if (configuredConnection() == null) SyncUiState.UNCONFIGURED else SyncUiState.IDLE,
    )
    override val state: StateFlow<SyncUiState> = stateFlow.asStateFlow()

    private val mutex = Mutex()
    private var active: CompletableDeferred<AppResult<SyncRunResult>>? = null

    override suspend fun requestSync(trigger: SyncTrigger): AppResult<SyncRunResult> {
        val (deferred, isOwner) = mutex.withLock {
            val current = active
            if (current != null) {
                current to false
            } else {
                val created = CompletableDeferred<AppResult<SyncRunResult>>()
                active = created
                created to true
            }
        }
        if (!isOwner) return deferred.await()
        val result = runOwner()
        mutex.withLock { if (active === deferred) active = null }
        deferred.complete(result)
        return result
    }

    private suspend fun runOwner(): AppResult<SyncRunResult> {
        val connectionId = configuredConnection()
        if (connectionId == null) {
            stateFlow.value = SyncUiState.UNCONFIGURED
            return AppResult.Success(SyncRunResult(succeeded = 0, pending = 0, conflicts = 0, failed = 0))
        }
        if (!online()) {
            stateFlow.value = SyncUiState.OFFLINE
            return AppResult.Failure(AppError(AppErrorCode.OFFLINE, OperationKind.SYNC))
        }
        stateFlow.value = SyncUiState.SYNCING
        val result = try {
            round.run(connectionId)
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (e: Exception) {
            AppResult.Failure(AppError(AppErrorCode.NETWORK_INTERRUPTED, OperationKind.SYNC))
        }
        stateFlow.value = stateFor(result)
        return result
    }

    override fun observeConflicts(connectionId: ConnectionId): Flow<List<SyncConflict>> =
        conflicts(connectionId)

    private fun stateFor(result: AppResult<SyncRunResult>): SyncUiState = when (result) {
        is AppResult.Failure -> when (result.error.code) {
            AppErrorCode.AUTHENTICATION_FAILED -> SyncUiState.AUTH_FAILED
            AppErrorCode.OFFLINE -> SyncUiState.OFFLINE
            AppErrorCode.RATE_LIMITED -> SyncUiState.RATE_LIMITED
            AppErrorCode.SERVICE_UNAVAILABLE -> SyncUiState.SERVICE_ERROR
            else -> SyncUiState.PARTIAL
        }
        is AppResult.Success -> {
            val run = result.value
            if (run.pending > 0 || run.conflicts > 0 || run.failed > 0) SyncUiState.PARTIAL else SyncUiState.IDLE
        }
    }
}