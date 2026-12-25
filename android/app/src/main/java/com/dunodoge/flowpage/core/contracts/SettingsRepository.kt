package com.dunodoge.flowpage.core.contracts

import com.dunodoge.flowpage.core.model.ConnectionId
import com.dunodoge.flowpage.core.model.DisplaySettings
import com.dunodoge.flowpage.core.model.LocalSettings
import com.dunodoge.flowpage.core.model.ReadingSettings
import com.dunodoge.flowpage.core.model.SortSettings
import kotlinx.coroutines.flow.Flow

/**
 * Device settings contract (design 2.2 / B-02). DataStore is the single source of device preferences;
 * there is no second copy in Room (no double-write).
 *
 * Postconditions:
 * - [settings] emits the persisted value and re-emits after every successful update.
 * - A successful update means the preference is already persisted; on failure the previous value is
 *   retained (no partial/dual write).
 * - [setSnapshotSyncEnabled] defaults to false; it must be explicitly enabled per connection.
 */
interface SettingsRepository {

    val settings: Flow<LocalSettings>

    suspend fun updateDisplay(settings: DisplaySettings): AppResult<Unit>

    suspend fun updateSorting(settings: SortSettings): AppResult<Unit>

    suspend fun updateReading(settings: ReadingSettings): AppResult<Unit>

    suspend fun setMetadataSyncAuthorized(connectionId: ConnectionId, enabled: Boolean): AppResult<Unit>

    suspend fun setSnapshotSyncEnabled(connectionId: ConnectionId, enabled: Boolean): AppResult<Unit>

    /**
     * Clears every persisted device preference back to defaults (full local-data wipe PREFERENCES
     * scope, task 11.4). A single transactional edit; on failure the previous values are retained.
     */
    suspend fun clearAll(): AppResult<Unit>
}