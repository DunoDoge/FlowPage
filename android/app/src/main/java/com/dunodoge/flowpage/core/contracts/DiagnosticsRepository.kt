package com.dunodoge.flowpage.core.contracts

import com.dunodoge.flowpage.core.model.SyncDiagnostic
import kotlinx.coroutines.flow.Flow

/**
 * Local, bounded diagnostics contract (design 2.2 / D20).
 *
 * Postconditions:
 * - Records ONLY the four [SyncDiagnostic] fields (result, duration, error category, request count).
 * - The collection is bounded (oldest evicted); it is local-only with NO upload channel.
 * - [observe] and [clear] are offline-capable; [record] only stores locally.
 */
interface DiagnosticsRepository {

    suspend fun record(entry: SyncDiagnostic): AppResult<Unit>

    fun observe(): Flow<List<SyncDiagnostic>>

    suspend fun clear(): AppResult<Unit>
}