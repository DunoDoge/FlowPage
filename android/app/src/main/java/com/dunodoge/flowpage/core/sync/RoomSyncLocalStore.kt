package com.dunodoge.flowpage.core.sync

import androidx.room.withTransaction
import com.dunodoge.flowpage.core.contracts.AppError
import com.dunodoge.flowpage.core.contracts.AppResult
import com.dunodoge.flowpage.core.contracts.OperationKind
import com.dunodoge.flowpage.core.contracts.PurgeOutcome
import com.dunodoge.flowpage.core.contracts.RemoteAck
import com.dunodoge.flowpage.core.contracts.RemoteApplyOutcome
import com.dunodoge.flowpage.core.contracts.RemoteEntityPayload
import com.dunodoge.flowpage.core.contracts.RemoteRecord
import com.dunodoge.flowpage.core.contracts.SyncLocalStore
import com.dunodoge.flowpage.core.contracts.SyncRoundSnapshot
import com.dunodoge.flowpage.core.database.BookmarkEntity
import com.dunodoge.flowpage.core.database.FlowPageDatabase
import com.dunodoge.flowpage.core.database.FolderEntity
import com.dunodoge.flowpage.core.database.ROOT_PARENT_KEY
import com.dunodoge.flowpage.core.database.SyncConflictEntity
import com.dunodoge.flowpage.core.database.SyncRecordEntity
import com.dunodoge.flowpage.core.database.TagEntity
import com.dunodoge.flowpage.core.model.AppErrorCode
import com.dunodoge.flowpage.core.model.ConflictId
import com.dunodoge.flowpage.core.model.ConflictResolution
import com.dunodoge.flowpage.core.model.ConflictWinner
import com.dunodoge.flowpage.core.model.ConnectionId
import com.dunodoge.flowpage.core.model.ETag
import com.dunodoge.flowpage.core.model.NameKey
import com.dunodoge.flowpage.core.model.OperationId
import com.dunodoge.flowpage.core.model.Outbox
import com.dunodoge.flowpage.core.model.OutboxKind
import com.dunodoge.flowpage.core.model.OutboxStatus
import com.dunodoge.flowpage.core.model.RecordSyncState
import com.dunodoge.flowpage.core.model.SyncConflict
import com.dunodoge.flowpage.core.model.SyncEntityType
import com.dunodoge.flowpage.core.model.VersionStamp
import com.dunodoge.flowpage.core.model.WriterId
import com.dunodoge.flowpage.core.text.BookmarkSortKeys
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

/**
 * Room-backed [SyncLocalStore] (design D14/D15/D16/D25). All writes are connection-isolated and run
 * in a single transaction so a remote response never becomes a saved fact before it is committed.
 * [applyRemote] is remote-sourced and therefore never enqueues an echo outbox.
 */
class RoomSyncLocalStore(
    private val database: FlowPageDatabase,
    private val clock: () -> Long = System::currentTimeMillis,
    private val idGenerator: () -> String = { java.util.UUID.randomUUID().toString() },
) : SyncLocalStore {

    /** Crash recovery: any round-scoped rows left behind from a killed process become pending again. */
    suspend fun recoverInRound(): Int = database.outboxDao().resetInRoundToPending()

    /** Conflict audit stream for [DefaultSyncEngine.observeConflicts] (no payload/URL/credential). */
    fun observeConflicts(connectionId: ConnectionId): Flow<List<SyncConflict>> =
        database.syncConflictDao().observeForConnection(connectionId.value)
            .map { rows -> rows.map { it.toSyncConflictModel() } }

    override suspend fun loadRoundSnapshot(connectionId: ConnectionId, limit: Int): AppResult<SyncRoundSnapshot> =
        try {
            val items = database.outboxDao()
                .pendingForConnection(connectionId.value, limit.coerceAtLeast(0))
                .map { it.toOutboxModel() }
            AppResult.Success(SyncRoundSnapshot(connectionId, items))
        } catch (e: Exception) {
            localFailure()
        }

    override suspend fun applyRemote(record: RemoteRecord): AppResult<RemoteApplyOutcome> =
        try {
            AppResult.Success(database.withTransaction { applyRemoteTx(record) })
        } catch (e: Exception) {
            localFailure()
        }

    private suspend fun applyRemoteTx(record: RemoteRecord): RemoteApplyOutcome {
        val existingVersion = existingVersion(record.entityType, record.entityId)
        if (existingVersion != null && existingVersion > record.version) {
            return RemoteApplyOutcome.StaleIgnored
        }
        if (record.deleted) {
            deleteEntity(record.entityType, record.entityId)
            writeSyncRecord(record)
            return RemoteApplyOutcome.Applied(record.entityId)
        }
        writeEntity(record)
        writeSyncRecord(record)
        return RemoteApplyOutcome.Applied(record.entityId)
    }

    private suspend fun existingVersion(entityType: SyncEntityType, entityId: String): VersionStamp? =
        when (entityType) {
            SyncEntityType.BOOKMARK -> database.bookmarkDao().findById(entityId)?.let {
                VersionStamp(it.modifiedAt, it.rev, WriterId(it.writerId))
            }
            SyncEntityType.FOLDER -> database.folderDao().findById(entityId)?.let {
                VersionStamp(it.modifiedAt, it.rev, WriterId(it.writerId))
            }
            SyncEntityType.TAG -> database.tagDao().findById(entityId)?.let {
                VersionStamp(it.modifiedAt, it.rev, WriterId(it.writerId))
            }
            SyncEntityType.TOMBSTONE -> null
        }

    private suspend fun writeEntity(record: RemoteRecord) {
        when (val payload = record.payload) {
            is RemoteEntityPayload.Bookmark -> {
                // Derive the ordering keys at import time too, so a remotely-created bookmark is
                // sortable immediately (a remote row carries no local derived columns). createdAt takes
                // the remote version time — a remote row has no separate first-collected stamp. Guard the
                // write path (task 5.4 fix) so a malformed remote `modifiedAt == 0` still stores a
                // non-zero first-collected stamp instead of ordering itself at the epoch.
                val keys = BookmarkSortKeys.of(payload.value.title, payload.value.url)
                val entity = BookmarkEntity(
                    id = record.entityId,
                    url = payload.value.url,
                    title = payload.value.title,
                    folderId = payload.value.folderId,
                    rev = record.version.rev,
                    modifiedAt = record.version.modifiedAt,
                    writerId = record.version.writerId.value,
                    deletedAt = null,
                    purgeAfter = null,
                    titleInitial = keys.titleInitial,
                    titleSortKey = keys.titleSortKey,
                    domainSortKey = keys.domainSortKey,
                    createdAt = record.version.modifiedAt.takeIf { it != 0L } ?: clock(),
                )
                upsertBookmark(entity)
            }
            is RemoteEntityPayload.Folder -> {
                val entity = FolderEntity(
                    id = record.entityId,
                    parentKey = payload.value.parentId ?: ROOT_PARENT_KEY,
                    name = payload.value.name,
                    nameKey = NameKey.of(payload.value.name),
                    rev = record.version.rev,
                    modifiedAt = record.version.modifiedAt,
                    writerId = record.version.writerId.value,
                    deletedAt = null,
                    purgeAfter = null,
                )
                upsertFolder(entity)
            }
            is RemoteEntityPayload.Tag -> {
                val entity = TagEntity(
                    id = record.entityId,
                    name = payload.value.name,
                    nameKey = NameKey.of(payload.value.name),
                    rev = record.version.rev,
                    modifiedAt = record.version.modifiedAt,
                    writerId = record.version.writerId.value,
                )
                upsertTag(entity)
            }
            null -> Unit
        }
    }

    private suspend fun upsertBookmark(entity: BookmarkEntity) {
        if (database.bookmarkDao().findById(entity.id) == null) {
            database.bookmarkDao().insert(entity)
        } else {
            database.bookmarkDao().update(entity)
            // Derived ordering keys are not part of the foundation update; persist them explicitly so a
            // remote title change keeps the A–Z/#/domain order correct (task 5.2).
            database.bookmarkDao().updateSortKeys(
                entity.id,
                entity.titleInitial,
                entity.titleSortKey,
                entity.domainSortKey,
            )
        }
    }

    private suspend fun upsertFolder(entity: FolderEntity) {
        if (database.folderDao().findById(entity.id) == null) {
            database.folderDao().insert(entity)
        } else {
            database.folderDao().update(entity)
        }
    }

    private suspend fun upsertTag(entity: TagEntity) {
        if (database.tagDao().findById(entity.id) == null) {
            database.tagDao().insert(entity)
        } else {
            database.tagDao().update(entity)
        }
    }

    private suspend fun deleteEntity(entityType: SyncEntityType, entityId: String) {
        when (entityType) {
            SyncEntityType.BOOKMARK -> database.bookmarkDao().deleteById(entityId)
            SyncEntityType.FOLDER -> database.folderDao().deleteById(entityId)
            SyncEntityType.TAG -> database.tagDao().deleteById(entityId)
            SyncEntityType.TOMBSTONE -> {
                database.bookmarkDao().deleteById(entityId)
                database.folderDao().deleteById(entityId)
                database.tagDao().deleteById(entityId)
            }
        }
    }

    private suspend fun writeSyncRecord(record: RemoteRecord) {
        database.syncRecordDao().upsert(
            SyncRecordEntity(
                connectionId = record.connectionId.value,
                entityType = record.entityType.name,
                entityId = record.entityId,
                lastSyncedModifiedAt = record.version.modifiedAt,
                lastSyncedRev = record.version.rev,
                lastSyncedWriterId = record.version.writerId.value,
                etag = null,
                lastSyncedAt = clock(),
                state = RecordSyncState.IN_SYNC.name,
                lastError = null,
            ),
        )
    }

    override suspend fun acknowledge(ack: RemoteAck): AppResult<Unit> {
        return try {
            val updated = database.outboxDao().completeExact(
                operationId = ack.operationId.value,
                connectionId = ack.connectionId.value,
                targetModifiedAt = ack.targetVersion.modifiedAt,
                targetRev = ack.targetVersion.rev,
                targetWriterId = ack.targetVersion.writerId.value,
                completedAt = clock(),
            )
            if (updated > 0) {
                AppResult.Success(Unit)
            } else {
                AppResult.Failure(AppError(AppErrorCode.OPERATION_ID_CONFLICT, OperationKind.SYNC))
            }
        } catch (e: Exception) {
            localFailure()
        }
    }

    override suspend fun retainPending(operationId: OperationId, error: AppError): AppResult<Unit> =
        try {
            database.outboxDao().markPendingByOperation(operationId.value, error.code.name)
            AppResult.Success(Unit)
        } catch (e: Exception) {
            localFailure()
        }

    override suspend fun retainConflict(conflict: SyncConflict): AppResult<Unit> =
        try {
            database.syncConflictDao().insert(conflict.toEntity(idGenerator()))
            AppResult.Success(Unit)
        } catch (e: Exception) {
            localFailure()
        }

    override suspend fun purgeExpired(nowEpochMillis: Long): AppResult<PurgeOutcome> =
        try {
            AppResult.Success(PurgeOutcome(database.outboxDao().deleteCompletedBefore(nowEpochMillis)))
        } catch (e: Exception) {
            localFailure()
        }

    private fun localFailure(): AppResult.Failure =
        AppResult.Failure(AppError(AppErrorCode.LOCAL_WRITE_FAILED, OperationKind.SYNC))
}

private fun com.dunodoge.flowpage.core.database.OutboxEntity.toOutboxModel(): Outbox = Outbox(
    operationId = OperationId(operationId),
    connectionId = ConnectionId(connectionId),
    entityType = SyncEntityType.valueOf(entityType),
    entityId = entityId,
    kind = OutboxKind.valueOf(kind),
    targetVersion = VersionStamp(targetModifiedAt, targetRev, WriterId(targetWriterId)),
    baseVersion = if (baseModifiedAt != null && baseRev != null && baseWriterId != null) {
        VersionStamp(baseModifiedAt, baseRev, WriterId(baseWriterId))
    } else {
        null
    },
    enqueuedAt = enqueuedAt,
    status = OutboxStatus.valueOf(status),
    lastError = lastError?.let { AppErrorCode.valueOf(it) },
    completedAt = completedAt,
)

private fun SyncConflict.toEntity(conflictId: String): SyncConflictEntity = SyncConflictEntity(
    conflictId = conflictId,
    connectionId = connectionId.value,
    entityType = entityType.name,
    entityId = entityId,
    localRev = localRev,
    remoteRev = remoteRev,
    localEtag = localEtag?.value,
    remoteEtag = remoteEtag?.value,
    localModifiedAt = localVersion.modifiedAt,
    localWriterId = localVersion.writerId.value,
    remoteModifiedAt = remoteVersion.modifiedAt,
    remoteWriterId = remoteVersion.writerId.value,
    occurredAt = occurredAt,
    winner = winner.name,
    resolution = resolution.name,
)

private fun SyncConflictEntity.toSyncConflictModel(): SyncConflict = SyncConflict(
    conflictId = ConflictId(conflictId),
    connectionId = ConnectionId(connectionId),
    entityType = SyncEntityType.valueOf(entityType),
    entityId = entityId,
    localRev = localRev,
    remoteRev = remoteRev,
    localEtag = localEtag?.let { ETag(it) },
    remoteEtag = remoteEtag?.let { ETag(it) },
    localVersion = VersionStamp(localModifiedAt, localRev, WriterId(localWriterId)),
    remoteVersion = VersionStamp(remoteModifiedAt, remoteRev, WriterId(remoteWriterId)),
    occurredAt = occurredAt,
    winner = ConflictWinner.valueOf(winner),
    resolution = ConflictResolution.valueOf(resolution),
)