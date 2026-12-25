package com.dunodoge.flowpage.core.datastore

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.preferencesDataStoreFile
import com.dunodoge.flowpage.core.contracts.AppError
import com.dunodoge.flowpage.core.contracts.AppResult
import com.dunodoge.flowpage.core.contracts.OperationKind
import com.dunodoge.flowpage.core.contracts.SettingsRepository
import com.dunodoge.flowpage.core.model.AppErrorCode
import com.dunodoge.flowpage.core.model.ConnectionId
import com.dunodoge.flowpage.core.model.DisplaySettings
import com.dunodoge.flowpage.core.model.LocalSettings
import com.dunodoge.flowpage.core.model.ReadingSettings
import com.dunodoge.flowpage.core.model.SortSettings
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map
import java.io.IOException

/**
 * [SettingsRepository] backed by Preferences DataStore (B-02 / D08). DataStore is the single source
 * of device preferences; there is no Room mirror and no double-write. Writes are transactional
 * (`edit`), so a failed write leaves the previous value intact and surfaces a stable [AppError].
 */
class PreferencesSettingsRepository(
    private val dataStore: DataStore<Preferences>,
) : SettingsRepository {

    override val settings: Flow<LocalSettings> = dataStore.data
        .catch { cause ->
            if (cause is IOException) emit(emptyPreferences()) else throw cause
        }
        .map(SettingsPreferencesMapper::decode)

    override suspend fun updateDisplay(settings: DisplaySettings): AppResult<Unit> = write { preferences ->
        val darkTheme = settings.darkTheme
        if (darkTheme == null) {
            preferences.remove(SettingsPreferencesMapper.DARK_THEME)
        } else {
            preferences[SettingsPreferencesMapper.DARK_THEME] = darkTheme
        }
    }

    override suspend fun updateSorting(settings: SortSettings): AppResult<Unit> = write { preferences ->
        preferences[SettingsPreferencesMapper.SORT_ORDER] = settings.order.name
    }

    override suspend fun updateReading(settings: ReadingSettings): AppResult<Unit> = write { preferences ->
        val clamped = settings.clamped()
        preferences[SettingsPreferencesMapper.FONT_SCALE] = clamped.fontScale
        preferences[SettingsPreferencesMapper.LINE_SPACING] = clamped.lineSpacing
        preferences[SettingsPreferencesMapper.READER_THEME] = clamped.theme.name
        preferences[SettingsPreferencesMapper.LOAD_IMAGES] = clamped.loadImages
    }

    override suspend fun setMetadataSyncAuthorized(
        connectionId: ConnectionId,
        enabled: Boolean,
    ): AppResult<Unit> = write { preferences ->
        preferences[SettingsPreferencesMapper.metadataKey(connectionId.value)] = enabled
    }

    override suspend fun setSnapshotSyncEnabled(
        connectionId: ConnectionId,
        enabled: Boolean,
    ): AppResult<Unit> = write { preferences ->
        preferences[SettingsPreferencesMapper.snapshotKey(connectionId.value)] = enabled
    }

    /** Clears every persisted preference back to defaults (full-wipe PREFERENCES scope, task 11.4). */
    override suspend fun clearAll(): AppResult<Unit> = try {
        dataStore.edit { preferences -> preferences.clear() }
        AppResult.Success(Unit)
    } catch (cause: IOException) {
        AppResult.Failure(AppError(AppErrorCode.LOCAL_WRITE_FAILED, OperationKind.SETTINGS))
    }

    private suspend fun write(block: (MutablePreferences) -> Unit): AppResult<Unit> = try {
        dataStore.edit { preferences -> block(preferences) }
        AppResult.Success(Unit)
    } catch (cause: IOException) {
        AppResult.Failure(AppError(AppErrorCode.LOCAL_WRITE_FAILED, OperationKind.SETTINGS))
    }

    companion object {
        /** Builds the production settings store at `filesDir/datastore/flowpage_settings.preferences_pb`. */
        fun create(context: Context): PreferencesSettingsRepository {
            val applicationContext = context.applicationContext
            val store = PreferenceDataStoreFactory.create(
                produceFile = { applicationContext.preferencesDataStoreFile("flowpage_settings") },
            )
            return PreferencesSettingsRepository(store)
        }
    }
}