package com.dunodoge.flowpage.core.library

import androidx.room.withTransaction
import com.dunodoge.flowpage.core.contracts.AppError
import com.dunodoge.flowpage.core.contracts.AppResult
import com.dunodoge.flowpage.core.contracts.CredentialStore
import com.dunodoge.flowpage.core.contracts.DataWipeConfirmation
import com.dunodoge.flowpage.core.contracts.DataWipeOutcome
import com.dunodoge.flowpage.core.contracts.DataWipePreview
import com.dunodoge.flowpage.core.contracts.DiagnosticsRepository
import com.dunodoge.flowpage.core.contracts.LocalDataWiper
import com.dunodoge.flowpage.core.contracts.OperationKind
import com.dunodoge.flowpage.core.contracts.SettingsRepository
import com.dunodoge.flowpage.core.contracts.WipeScope
import com.dunodoge.flowpage.core.database.FlowPageDatabase
import com.dunodoge.flowpage.core.database.WipeJournalDao
import com.dunodoge.flowpage.core.database.WipeJournalEntity
import com.dunodoge.flowpage.core.database.WipePhase
import com.dunodoge.flowpage.core.files.RoomSnapshotStore
import com.dunodoge.flowpage.core.model.AppErrorCode
import com.dunodoge.flowpage.core.model.LocalSettings
import com.dunodoge.flowpage.core.sync.SyncConnectionStore
import com.dunodoge.flowpage.core.sync.SyncStatus
import com.dunodoge.flowpage.core.sync.SyncStatusStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first
import java.io.File
import java.io.IOException
import java.util.UUID

/** One persisted wipe-journal row as the orchestrator sees it (Room-backed in production). */
data class WipeJournalEntry(
    val wipeId: String,
    val phase: WipePhase,
    val remainingScopes: List<WipeScope>,
    val lastError: AppErrorCode?,
    val startedAt: Long,
    val completedAt: Long?,
)

/** Persistence port for the wipe journal (task 11.4). The row survives the user-data cleanup. */
interface WipeJournalStore {
    suspend fun upsert(entry: WipeJournalEntry)
    suspend fun findUnfinished(): List<WipeJournalEntry>
    suspend fun findById(wipeId: String): WipeJournalEntry?
    suspend fun deleteById(wipeId: String)
}

/**
 * Per-scope count/clear port. [clear] MUST throw when a scope cannot be fully cleared so the
 * orchestrator records the exact remaining scopes and reports an [DataWipeOutcome.Incomplete] instead
 * of a fake completion.
 */
interface WipeScopeStore {
    suspend fun count(scope: WipeScope): Int
    suspend fun clear(scope: WipeScope)
}

/**
 * Full local-data wipe (task 11.4 / design D21). Order is fixed and enforced here:
 * 1. persist a STARTED journal row BEFORE any destructive step;
 * 2. disconnect + disable sync first (SYNC_CONNECTIONS then CREDENTIALS) so the engine is UNCONFIGURED;
 * 3. after disconnecting sync and clearing credentials, await a safe boundary (no in-flight sync)
 *    before deleting user data — on timeout return Incomplete without touching user data (resume skips
 *    the boundary wait because sync is already disconnected);
 * 4. clear the remaining scopes one by one, shrinking the journal after each;
 * 5. complete only once every scope is empty (COMPLETED row, then the row is removed).
 *
 * Remote data is never deleted (no network call at all). Any failure keeps the row FAILED with the
 * exact remaining scopes and returns [DataWipeOutcome.Incomplete] — never a fake "done".
 */
class DefaultLocalDataWiper(
    private val journalStore: WipeJournalStore,
    private val scopeStore: WipeScopeStore,
    private val awaitSafeBoundary: suspend () -> Boolean,
    private val clock: () -> Long = System::currentTimeMillis,
    private val idGenerator: () -> String = { UUID.randomUUID().toString() },
) : LocalDataWiper {

    override suspend fun preview(): AppResult<DataWipePreview> = try {
        val counts = ALL_SCOPE_ORDER.associateWith { scopeStore.count(it) }
        AppResult.Success(DataWipePreview(scopeCounts = counts, irrecoverable = true, remoteDeleted = false))
    } catch (cancel: CancellationException) {
        throw cancel
    } catch (failure: Exception) {
        AppResult.Failure(AppError(AppErrorCode.LOCAL_WRITE_FAILED, OperationKind.UNKNOWN))
    }

    override suspend fun execute(confirmation: DataWipeConfirmation): AppResult<DataWipeOutcome> {
        if (confirmation.token.isBlank()) {
            // No dedicated "invalid confirmation" code exists in the frozen set; a blank token is a
            // rejected local request surfaced as LOCAL_WRITE_FAILED without touching any data.
            return AppResult.Failure(AppError(AppErrorCode.LOCAL_WRITE_FAILED, OperationKind.UNKNOWN))
        }
        // Supersede any leftover unfinished/failed journal row from an earlier attempt so same-process
        // retries never accumulate rows; resume() remains idempotent for real crash recovery.
        runCatching { journalStore.findUnfinished().forEach { journalStore.deleteById(it.wipeId) } }
        val wipeId = idGenerator()
        val startedAt = clock()
        // Persist the durable intent BEFORE the first destructive step. A DB error here must fail the
        // request (never throw out of the use case) and leaves nothing destructive done.
        val persisted = runCatching {
            journalStore.upsert(WipeJournalEntry(wipeId, WipePhase.STARTED, ALL_SCOPE_ORDER, null, startedAt, null))
        }
        if (persisted.isFailure) {
            return AppResult.Failure(AppError(AppErrorCode.LOCAL_WRITE_FAILED, OperationKind.UNKNOWN))
        }
        return runWipe(wipeId, startedAt, ALL_SCOPE_ORDER, requireSafeBoundary = true)
    }

    override suspend fun resumeIncomplete(): AppResult<DataWipeOutcome> {
        val unfinished = try {
            journalStore.findUnfinished()
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (failure: Exception) {
            return AppResult.Failure(AppError(AppErrorCode.LOCAL_WRITE_FAILED, OperationKind.UNKNOWN))
        }
        if (unfinished.isEmpty()) {
            return AppResult.Success(DataWipeOutcome.Completed(emptySet()))
        }
        var last: DataWipeOutcome = DataWipeOutcome.Completed(emptySet())
        for (entry in unfinished) {
            when (val result = runWipe(entry.wipeId, entry.startedAt, entry.remainingScopes, requireSafeBoundary = false)) {
                is AppResult.Failure -> return result
                is AppResult.Success -> {
                    last = result.value
                    // A still-incomplete wipe stays disconnected; stop and report the residue honestly.
                    if (result.value is DataWipeOutcome.Incomplete) return AppResult.Success(result.value)
                }
            }
        }
        return AppResult.Success(last)
    }

    private suspend fun runWipe(
        wipeId: String,
        startedAt: Long,
        initialRemaining: List<WipeScope>,
        requireSafeBoundary: Boolean,
    ): AppResult<DataWipeOutcome> {
        var remaining = initialRemaining.toList()
        try {
            // Step 1: disconnect + disable sync BEFORE anything destructive. `remaining` is updated
            // inline (not via a helper) so a mid-batch failure keeps the exact residue.
            for (scope in SYNC_SCOPE_ORDER) {
                if (scope !in remaining) continue
                scopeStore.clear(scope)
                remaining = remaining - scope
                journalStore.upsert(journal(wipeId, WipePhase.IN_PROGRESS, remaining, null, startedAt))
            }
            // Step 2: wait for the in-flight sync to reach a safe boundary; never delete mid-sync.
            if (requireSafeBoundary && !awaitSafeBoundary()) {
                val error = AppErrorCode.SERVICE_UNAVAILABLE
                journalStore.upsert(journal(wipeId, WipePhase.FAILED, remaining, error, startedAt))
                return AppResult.Success(DataWipeOutcome.Incomplete(remaining.toSet(), error))
            }
            // Step 3: clear the remaining data scopes in canonical order.
            for (scope in DATA_SCOPE_ORDER) {
                if (scope !in remaining) continue
                scopeStore.clear(scope)
                remaining = remaining - scope
                journalStore.upsert(journal(wipeId, WipePhase.IN_PROGRESS, remaining, null, startedAt))
            }
            // Step 4: only now is the wipe complete.
            journalStore.upsert(journal(wipeId, WipePhase.COMPLETED, emptyList(), null, startedAt))
            journalStore.deleteById(wipeId)
            return AppResult.Success(DataWipeOutcome.Completed(ALL_SCOPE_ORDER.toSet()))
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (failure: Exception) {
            val error = AppErrorCode.LOCAL_WRITE_FAILED
            runCatching { journalStore.upsert(journal(wipeId, WipePhase.FAILED, remaining, error, startedAt)) }
            return AppResult.Success(DataWipeOutcome.Incomplete(remaining.toSet(), error))
        }
    }

    private fun journal(
        wipeId: String,
        phase: WipePhase,
        remaining: List<WipeScope>,
        lastError: AppErrorCode?,
        startedAt: Long,
    ): WipeJournalEntry = WipeJournalEntry(
        wipeId = wipeId,
        phase = phase,
        remainingScopes = remaining,
        lastError = lastError,
        startedAt = startedAt,
        completedAt = if (phase == WipePhase.COMPLETED) clock() else null,
    )

    companion object {
        /** Sync-related scopes cleared first, before the safe-boundary wait. */
        val SYNC_SCOPE_ORDER: List<WipeScope> = listOf(
            WipeScope.SYNC_CONNECTIONS,
            WipeScope.CREDENTIALS,
        )

        /** Content scopes cleared after the safe boundary, in the frozen order. */
        val DATA_SCOPE_ORDER: List<WipeScope> = listOf(
            WipeScope.ROOM_USER_DATA,
            WipeScope.SNAPSHOTS,
            WipeScope.MEDIA,
            WipeScope.READING_POSITIONS,
            WipeScope.OUTBOX,
            WipeScope.DIAGNOSTICS,
            WipeScope.PREFERENCES,
        )

        val ALL_SCOPE_ORDER: List<WipeScope> = SYNC_SCOPE_ORDER + DATA_SCOPE_ORDER

        /** Production assembly wiring the real Room/roomSnapshotStore/diagnostics/settings/credentials. */
        fun create(
            database: FlowPageDatabase,
            snapshotStore: RoomSnapshotStore,
            diagnosticsRepository: DiagnosticsRepository,
            settingsRepository: SettingsRepository,
            credentialStore: CredentialStore,
            syncConnectionStore: SyncConnectionStore,
            syncStatusStore: SyncStatusStore,
            cacheDir: File,
            awaitSafeBoundary: suspend () -> Boolean,
            clock: () -> Long = System::currentTimeMillis,
            idGenerator: () -> String = { UUID.randomUUID().toString() },
        ): DefaultLocalDataWiper = DefaultLocalDataWiper(
            journalStore = RoomWipeJournalStore(database.wipeJournalDao()),
            scopeStore = RoomWipeScopeStore(
                database = database,
                snapshotStore = snapshotStore,
                diagnosticsRepository = diagnosticsRepository,
                settingsRepository = settingsRepository,
                credentialStore = credentialStore,
                syncConnectionStore = syncConnectionStore,
                syncStatusStore = syncStatusStore,
                cacheDir = cacheDir,
            ),
            awaitSafeBoundary = awaitSafeBoundary,
            clock = clock,
            idGenerator = idGenerator,
        )
    }
}

/** Room-backed [WipeJournalStore]. Maps the persisted comma-separated remaining scopes back to enums. */
internal class RoomWipeJournalStore(private val dao: WipeJournalDao) : WipeJournalStore {

    override suspend fun upsert(entry: WipeJournalEntry) = dao.upsert(entry.toEntity())

    override suspend fun findUnfinished(): List<WipeJournalEntry> = dao.findUnfinished().map { it.toEntry() }

    override suspend fun findById(wipeId: String): WipeJournalEntry? = dao.findById(wipeId)?.toEntry()

    override suspend fun deleteById(wipeId: String) = dao.deleteById(wipeId)

    private fun WipeJournalEntry.toEntity(): WipeJournalEntity = WipeJournalEntity(
        wipeId = wipeId,
        phase = phase,
        remainingScopes = remainingScopes.joinToString(",") { it.name },
        lastError = lastError?.name,
        startedAt = startedAt,
        completedAt = completedAt,
    )

    private fun WipeJournalEntity.toEntry(): WipeJournalEntry = WipeJournalEntry(
        wipeId = wipeId,
        phase = phase,
        remainingScopes = remainingScopes
            .split(",")
            .mapNotNull { raw -> raw.trim().takeIf { it.isNotEmpty() }?.let { runCatching { WipeScope.valueOf(it) }.getOrNull() } },
        lastError = lastError?.let { runCatching { AppErrorCode.valueOf(it) }.getOrNull() },
        startedAt = startedAt,
        completedAt = completedAt,
    )
}

/** Room/file-backed [WipeScopeStore] used in production. */
internal class RoomWipeScopeStore(
    private val database: FlowPageDatabase,
    private val snapshotStore: RoomSnapshotStore,
    private val diagnosticsRepository: DiagnosticsRepository,
    private val settingsRepository: SettingsRepository,
    private val credentialStore: CredentialStore,
    private val syncConnectionStore: SyncConnectionStore,
    private val cacheDir: File,
    private val syncStatusStore: SyncStatusStore? = null,
) : WipeScopeStore {

    override suspend fun count(scope: WipeScope): Int = when (scope) {
        WipeScope.SYNC_CONNECTIONS -> database.wipeDao().countSyncConnections()
        WipeScope.CREDENTIALS -> syncConnectionStore.list().count { credentialStore.hasUsableCredentials(it.id) }
        WipeScope.ROOM_USER_DATA -> database.wipeDao().countBookmarks()
        WipeScope.SNAPSHOTS -> database.wipeDao().countSnapshotMeta()
        WipeScope.MEDIA -> countFiles(CacheCleanupPolicy.imagesCacheDir(cacheDir))
        WipeScope.READING_POSITIONS -> database.wipeDao().countReadingPositions()
        WipeScope.OUTBOX -> database.wipeDao().countOutbox()
        WipeScope.DIAGNOSTICS -> diagnosticsRepository.observe().first().size
        WipeScope.PREFERENCES -> {
            val settingsDirty = settingsRepository.settings.first() != LocalSettings()
            val statusDirty = syncStatusStore?.status?.first()?.let { it != SyncStatus() } ?: false
            if (settingsDirty || statusDirty) 1 else 0
        }
    }

    override suspend fun clear(scope: WipeScope) {
        when (scope) {
            WipeScope.SYNC_CONNECTIONS -> syncConnectionStore.disableAll()
            WipeScope.CREDENTIALS -> credentialStore.clearAll().requireSuccess()
            WipeScope.ROOM_USER_DATA -> database.withTransaction {
                val dao = database.wipeDao()
                dao.deleteBookmarks()
                dao.deleteFolders()
                dao.deleteTags()
                dao.deleteBookmarkTags()
                dao.deleteBodyIndex()
                dao.deleteSnapshotMeta()
                dao.deleteOperationReceipts()
                dao.deleteTombstones()
                dao.deletePurgeJournal()
                dao.deleteSyncRecords()
                dao.deleteSyncConflicts()
                dao.deleteSnapshotSyncRecords()
            }
            WipeScope.SNAPSHOTS -> snapshotStore.clearAll().requireSuccess()
            WipeScope.MEDIA -> {
                val mediaDir = CacheCleanupPolicy.imagesCacheDir(cacheDir)
                // deleteRecursively 返回 false 表示有残留未删掉，必须抛错让上层记 FAILED 与剩余范围。
                if (mediaDir.exists() && (!mediaDir.deleteRecursively() || mediaDir.exists())) {
                    throw IOException("media cache directory not fully removed")
                }
            }
            WipeScope.READING_POSITIONS -> database.wipeDao().clearReadingPositions()
            WipeScope.OUTBOX -> database.wipeDao().clearOutbox()
            WipeScope.DIAGNOSTICS -> diagnosticsRepository.clear().requireSuccess()
            WipeScope.PREFERENCES -> {
                settingsRepository.clearAll().requireSuccess()
                // Full wipe also drops the persisted last-sync summary so the page shows no stale state.
                syncStatusStore?.clear()?.requireSuccess()
            }
        }
    }

    private fun AppResult<Unit>.requireSuccess() {
        if (this is AppResult.Failure) throw IllegalStateException("scope clear failed: ${error.code}")
    }

    private fun countFiles(dir: File): Int {
        if (!dir.exists()) return 0
        val files = dir.listFiles() ?: return 0
        return files.sumOf { if (it.isDirectory) countFiles(it) else 1 }
    }
}