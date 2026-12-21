package com.dunodoge.flowpage.core.contracts.fake

import com.dunodoge.flowpage.core.contracts.AppError
import com.dunodoge.flowpage.core.contracts.AppResult
import com.dunodoge.flowpage.core.contracts.SyncEngine
import com.dunodoge.flowpage.core.contracts.SyncRunResult
import com.dunodoge.flowpage.core.contracts.SyncTrigger
import com.dunodoge.flowpage.core.contracts.SyncUiState
import com.dunodoge.flowpage.core.model.AppErrorCode
import com.dunodoge.flowpage.core.model.ConnectionId
import com.dunodoge.flowpage.core.model.SyncConflict
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * In-memory [SyncEngine] fake with real single-flight semantics: concurrent [requestSync] calls share
 * one in-flight round and return its result (the round body runs once). State is derived truthfully
 * from the round outcome; a round body can be injected (including a suspending one) to drive tests.
 */
class FakeSyncEngine(
    private val round: suspend (SyncTrigger) -> AppResult<SyncRunResult> = {
        AppResult.Success(SyncRunResult(succeeded = 0, pending = 0, conflicts = 0, failed = 0))
    },
) : SyncEngine {

    private val stateFlow = MutableStateFlow(SyncUiState.IDLE)
    override val state: StateFlow<SyncUiState> = stateFlow.asStateFlow()

    private val mutex = Mutex()
    private var active: CompletableDeferred<AppResult<SyncRunResult>>? = null
    private val conflicts = MutableStateFlow<List<SyncConflict>>(emptyList())

    var roundCount = 0
        private set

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

        stateFlow.value = SyncUiState.SYNCING
        roundCount += 1
        val result = round(trigger)
        stateFlow.value = stateFor(result)
        mutex.withLock { if (active === deferred) active = null }
        deferred.complete(result)
        return result
    }

    override fun observeConflicts(connectionId: ConnectionId): Flow<List<SyncConflict>> =
        conflicts.map { list -> list.filter { it.connectionId == connectionId } }

    /** Test helper: publish a conflict for [observeConflicts] consumers. */
    fun emitConflict(conflict: SyncConflict) {
        conflicts.value = conflicts.value + conflict
    }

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