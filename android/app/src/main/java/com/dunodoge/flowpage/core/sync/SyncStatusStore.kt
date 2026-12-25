package com.dunodoge.flowpage.core.sync

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStoreFile
import com.dunodoge.flowpage.core.contracts.AppError
import com.dunodoge.flowpage.core.contracts.AppResult
import com.dunodoge.flowpage.core.contracts.OperationKind
import com.dunodoge.flowpage.core.contracts.SyncRunResult
import com.dunodoge.flowpage.core.model.AppErrorCode
import com.dunodoge.flowpage.core.model.SyncResultKind
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map
import java.io.IOException

/**
 * Last completed sync attempt summary persisted for the sync page (design D21 / T21 / M1).
 *
 * Besides the completion time and result kind it keeps the truthful four-bucket counts of that run and
 * a [hasLocalError] flag so a local write failure is still surfaced after a process restart (M2).
 */
data class SyncStatus(
    val lastCompletedAtEpochMillis: Long? = null,
    val lastResultKind: SyncResultKind? = null,
    val succeeded: Int = 0,
    val pending: Int = 0,
    val conflicts: Int = 0,
    val failed: Int = 0,
    val hasLocalError: Boolean = false,
)

/**
 * Local-write-class error categories (M2). These mean the entity could not be persisted ON THIS DEVICE
 * (unlike remote/network failures), so the sync page shows a distinct "本地保存失败" notice without
 * changing the closed [com.dunodoge.flowpage.core.contracts.SyncUiState] set or adding an error code.
 */
object SyncLocalErrors {

    val CODES: Set<AppErrorCode> = setOf(
        AppErrorCode.LOCAL_WRITE_FAILED,
        AppErrorCode.OPERATION_ID_CONFLICT,
    )

    fun isLocal(code: AppErrorCode?): Boolean = code != null && code in CODES

    fun anyIn(errors: Map<AppErrorCode, Int>): Boolean = errors.keys.any { it in CODES }
}

/**
 * Pure mapping of one completed sync round to the persisted [SyncStatus] (M1). Single source of truth
 * for "what the sync page shows": result kind, four-bucket counts and whether the round hit a local
 * write error. Used by the composition-root round wrapper (the SINGLE writer path for manual + automatic
 * sync); the sync page only reads the result back.
 */
object SyncStatusFactory {

    fun fromCompletion(atEpochMillis: Long, result: AppResult<SyncRunResult>): SyncStatus {
        val kind = SyncDiagnosticRecorder.record(result, durationMillis = 0L).result
        return when (result) {
            is AppResult.Success -> SyncStatus(
                lastCompletedAtEpochMillis = atEpochMillis,
                lastResultKind = kind,
                succeeded = result.value.succeeded,
                pending = result.value.pending,
                conflicts = result.value.conflicts,
                failed = result.value.failed,
                hasLocalError = SyncLocalErrors.anyIn(result.value.errors),
            )

            is AppResult.Failure -> SyncStatus(
                lastCompletedAtEpochMillis = atEpochMillis,
                lastResultKind = kind,
                hasLocalError = SyncLocalErrors.isLocal(result.error.code),
            )
        }
    }
}

/**
 * Persists the last completed sync attempt across process restarts (task 11.5 / M1/M2).
 *
 * This is deliberately a separate store rather than a field on the settings contract: the last-sync
 * summary is operational state, not a user preference, and must not pollute the settings DataStore or
 * participate in sync. The composition-root sync round wrapper is the SOLE writer via [recordCompleted];
 * the sync page observes [status]. There is no upload path and it works fully offline.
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
                succeeded = preferences[SUCCEEDED] ?: 0,
                pending = preferences[PENDING] ?: 0,
                conflicts = preferences[CONFLICTS] ?: 0,
                failed = preferences[FAILED] ?: 0,
                hasLocalError = preferences[HAS_LOCAL_ERROR] ?: false,
            )
        }

    /** Records one completed sync round. A null [SyncStatus.lastResultKind] clears the stored kind. */
    suspend fun recordCompleted(status: SyncStatus): AppResult<Unit> = try {
        dataStore.edit { preferences ->
            val completedAt = status.lastCompletedAtEpochMillis
            if (completedAt == null) {
                preferences.remove(LAST_COMPLETED_AT)
            } else {
                preferences[LAST_COMPLETED_AT] = completedAt
            }
            val kind = status.lastResultKind
            if (kind == null) {
                preferences.remove(LAST_RESULT_KIND)
            } else {
                preferences[LAST_RESULT_KIND] = kind.name
            }
            preferences[SUCCEEDED] = status.succeeded
            preferences[PENDING] = status.pending
            preferences[CONFLICTS] = status.conflicts
            preferences[FAILED] = status.failed
            preferences[HAS_LOCAL_ERROR] = status.hasLocalError
        }
        AppResult.Success(Unit)
    } catch (cause: IOException) {
        AppResult.Failure(AppError(AppErrorCode.LOCAL_WRITE_FAILED, OperationKind.SYNC))
    }

    /**
     * Clears the persisted last-sync summary back to empty (full local-data wipe PREFERENCES scope,
     * task 11.4/11.7). After a wipe the sync page must not show the pre-wipe "last synced"/result.
     */
    suspend fun clear(): AppResult<Unit> = try {
        dataStore.edit { preferences -> preferences.clear() }
        AppResult.Success(Unit)
    } catch (cause: IOException) {
        AppResult.Failure(AppError(AppErrorCode.LOCAL_WRITE_FAILED, OperationKind.SYNC))
    }

    companion object {
        private val LAST_COMPLETED_AT = longPreferencesKey("last_completed_at_epoch_millis")
        private val LAST_RESULT_KIND = stringPreferencesKey("last_result_kind")
        private val SUCCEEDED = intPreferencesKey("last_succeeded")
        private val PENDING = intPreferencesKey("last_pending")
        private val CONFLICTS = intPreferencesKey("last_conflicts")
        private val FAILED = intPreferencesKey("last_failed")
        private val HAS_LOCAL_ERROR = booleanPreferencesKey("last_has_local_error")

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