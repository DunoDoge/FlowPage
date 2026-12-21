package com.dunodoge.flowpage.core.contracts.fake

import com.dunodoge.flowpage.core.contracts.AppError
import com.dunodoge.flowpage.core.contracts.AppResult
import com.dunodoge.flowpage.core.contracts.DiagnosticsRepository
import com.dunodoge.flowpage.core.model.SyncDiagnostic
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * In-memory bounded [DiagnosticsRepository] fake. Stores only [SyncDiagnostic] (four fields), evicts
 * oldest beyond [capacity], and exposes no upload path.
 */
class FakeDiagnosticsRepository(private val capacity: Int = 50) : DiagnosticsRepository {

    init {
        require(capacity > 0) { "capacity must be > 0: $capacity" }
    }

    private val state = MutableStateFlow<List<SyncDiagnostic>>(emptyList())

    /** Set to make the next write/clear return this failure. */
    var failNext: AppError? = null

    private fun consumeFailure(): AppError? {
        val failure = failNext
        failNext = null
        return failure
    }

    override suspend fun record(entry: SyncDiagnostic): AppResult<Unit> {
        consumeFailure()?.let { return AppResult.Failure(it) }
        state.value = (listOf(entry) + state.value).take(capacity)
        return AppResult.Success(Unit)
    }

    override fun observe(): Flow<List<SyncDiagnostic>> = state.asStateFlow()

    override suspend fun clear(): AppResult<Unit> {
        consumeFailure()?.let { return AppResult.Failure(it) }
        state.value = emptyList()
        return AppResult.Success(Unit)
    }
}