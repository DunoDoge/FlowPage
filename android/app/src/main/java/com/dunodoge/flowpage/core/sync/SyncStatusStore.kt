package com.dunodoge.flowpage.core.sync

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStoreFile
import com.dunodoge.flowpage.core.contracts.AppError
import com.dunodoge.flowpage.core.contracts.AppResult
import com.dunodoge.flowpage.core.contracts.OperationKind
import com.dunodoge.flowpage.core.model.AppErrorCode
import com.dunodoge.flowpage.core.model.SyncResultKind
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map
import java.io.IOException

/** Last completed sync attempt summary persisted for the sync page (design D21 / T21). */
data class SyncStatus(
    val lastCompletedAtEpochMillis: Long? = null,
    val lastResultKind: SyncResultKind? = null,
)

/**
 * Persists the last completed sync attempt time and result kind across process restarts (task 11.5).
 *
 * This is deliberately a separate single-writer store rather than a field on the settings contract: the
 * last-sync timestamp is operational state, not a user preference, and must not pollute the settings
 * DataStore or participate in sync. [SyncViewModel] is the sole writer via [recordCompleted]; the store
 * has no upload path and works fully offline.
 */
class SyncStatusStore(
    private val dataStore: DataStore<Preferences>,
) {

    val status: Flow<SyncStatus> = dataStore.data
        .catch { cause ->
            if (cause is IOException) emit(emptyPreferences()) else throw cause
        }
        .map { preferences ->
            SyncStatus(
                lastCompletedAtEpochMillis = preferences[LAST_COMPLETED_AT],
                lastResultKind = preferences[LAST_RESULT_KIND]?.let { raw ->
                    runCatching { SyncResultKind.valueOf(raw) }.getOrNull()
                },
            )
        }

    /** Records the completion of a sync attempt. A null [kind] clears any previously stored result. */
    suspend fun recordCompleted(atEpochMillis: Long, kind: SyncResultKind?): AppResult<Unit> = try {
        dataStore.edit { preferences ->
            preferences[LAST_COMPLETED_AT] = atEpochMillis
            if (kind == null) {
                preferences.remove(LAST_RESULT_KIND)
            } else {
                preferences[LAST_RESULT_KIND] = kind.name
            }
        }
        AppResult.Success(Unit)
    } catch (cause: IOException) {
        AppResult.Failure(AppError(AppErrorCode.LOCAL_WRITE_FAILED, OperationKind.SYNC))
    }

    companion object {
        private val LAST_COMPLETED_AT = longPreferencesKey("last_completed_at_epoch_millis")
        private val LAST_RESULT_KIND = stringPreferencesKey("last_result_kind")

        /** Builds the production store at `filesDir/datastore/flowpage_sync_status.preferences_pb`. */
        fun create(context: Context): SyncStatusStore {
            val applicationContext = context.applicationContext
            val store = PreferenceDataStoreFactory.create(
                produceFile = { applicationContext.preferencesDataStoreFile("flowpage_sync_status") },
            )
            return SyncStatusStore(store)
        }
    }
}