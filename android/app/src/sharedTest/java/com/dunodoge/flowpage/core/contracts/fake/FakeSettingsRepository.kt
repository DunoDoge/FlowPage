package com.dunodoge.flowpage.core.contracts.fake

import com.dunodoge.flowpage.core.contracts.AppError
import com.dunodoge.flowpage.core.contracts.AppResult
import com.dunodoge.flowpage.core.contracts.SettingsRepository
import com.dunodoge.flowpage.core.model.ConnectionId
import com.dunodoge.flowpage.core.model.ConnectionSyncSettings
import com.dunodoge.flowpage.core.model.DisplaySettings
import com.dunodoge.flowpage.core.model.LocalSettings
import com.dunodoge.flowpage.core.model.ReadingSettings
import com.dunodoge.flowpage.core.model.SortSettings
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * In-memory [SettingsRepository] fake. Single-writer, atomic updates that re-emit on [settings];
 * supports injected failures so tests can assert the previous value is retained on error.
 */
class FakeSettingsRepository(initial: LocalSettings = LocalSettings()) : SettingsRepository {

    private val state = MutableStateFlow(initial)

    override val settings: Flow<LocalSettings> = state.asStateFlow()

    /** Set to make the next update return this failure (previous value retained). */
    var failNext: AppError? = null

    private fun consumeFailure(): AppError? {
        val failure = failNext
        failNext = null
        return failure
    }

    private fun mutate(block: (LocalSettings) -> LocalSettings): AppResult<Unit> {
        consumeFailure()?.let { return AppResult.Failure(it) }
        state.value = block(state.value)
        return AppResult.Success(Unit)
    }

    private fun mutateConnection(
        connectionId: ConnectionId,
        block: (ConnectionSyncSettings) -> ConnectionSyncSettings,
    ): AppResult<Unit> = mutate { current ->
        val updated = current.connections.toMutableMap()
        updated[connectionId] = block(current.connections[connectionId] ?: ConnectionSyncSettings())
        current.copy(connections = updated)
    }

    override suspend fun updateDisplay(settings: DisplaySettings): AppResult<Unit> =
        mutate { it.copy(display = settings) }

    override suspend fun updateSorting(settings: SortSettings): AppResult<Unit> =
        mutate { it.copy(sort = settings) }

    override suspend fun updateReading(settings: ReadingSettings): AppResult<Unit> =
        mutate { it.copy(reading = settings) }

    override suspend fun setMetadataSyncAuthorized(connectionId: ConnectionId, enabled: Boolean): AppResult<Unit> =
        mutateConnection(connectionId) { it.copy(metadataSyncAuthorized = enabled) }

    override suspend fun setSnapshotSyncEnabled(connectionId: ConnectionId, enabled: Boolean): AppResult<Unit> =
        mutateConnection(connectionId) { it.copy(snapshotSyncEnabled = enabled) }

    override suspend fun clearAll(): AppResult<Unit> = mutate { LocalSettings() }

    /** Test helper: current committed settings. */
    fun current(): LocalSettings = state.value
}