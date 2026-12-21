package com.dunodoge.flowpage.core.contracts.fake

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
import com.dunodoge.flowpage.core.model.AppErrorCode
import com.dunodoge.flowpage.core.model.BookmarkPayload
import com.dunodoge.flowpage.core.model.ConnectionId
import com.dunodoge.flowpage.core.model.FolderPayload
import com.dunodoge.flowpage.core.model.OperationId
import com.dunodoge.flowpage.core.model.Outbox
import com.dunodoge.flowpage.core.model.OutboxStatus
import com.dunodoge.flowpage.core.model.SyncConflict
import com.dunodoge.flowpage.core.model.TagPayload

/**
 * In-memory [SyncLocalStore] fake. Honours connection isolation, precise acknowledgement
 * (operationId AND targetVersion), and remote writes that never enqueue an echo outbox.
 */
class FakeSyncLocalStore : SyncLocalStore {

    private val outbox = LinkedHashMap<OperationId, Outbox>()
    private val appliedRecords = mutableListOf<RemoteRecord>()
    private val conflicts = mutableListOf<SyncConflict>()
    private val appliedBookmarks = LinkedHashMap<String, BookmarkPayload>()
    private val appliedFolders = LinkedHashMap<String, FolderPayload>()
    private val appliedTags = LinkedHashMap<String, TagPayload>()

    /** Set to make the next operation return this failure. */
    var failNext: AppError? = null

    /** One-shot scripted outcome for [applyRemote] (default Applied). */
    var nextApplyOutcome: RemoteApplyOutcome? = null

    private fun consumeFailure(): AppError? {
        val failure = failNext
        failNext = null
        return failure
    }

    override suspend fun loadRoundSnapshot(connectionId: ConnectionId, limit: Int): AppResult<SyncRoundSnapshot> {
        consumeFailure()?.let { return AppResult.Failure(it) }
        val items = outbox.values.filter { it.connectionId == connectionId }.take(limit)
        return AppResult.Success(SyncRoundSnapshot(connectionId, items))
    }

    override suspend fun applyRemote(record: RemoteRecord): AppResult<RemoteApplyOutcome> {
        consumeFailure()?.let { return AppResult.Failure(it) }
        appliedRecords += record
        applyFields(record)
        val outcome = nextApplyOutcome ?: RemoteApplyOutcome.Applied(record.entityId)
        nextApplyOutcome = null
        if (outcome is RemoteApplyOutcome.Conflict) conflicts += outcome.conflict
        // Remote-sourced: never enqueue an outbox entry (no echo).
        return AppResult.Success(outcome)
    }

    /** Atomically writes the authorized fields carried by [record] (or removes them on deletion). */
    private fun applyFields(record: RemoteRecord) {
        if (record.deleted) {
            appliedBookmarks.remove(record.entityId)
            appliedFolders.remove(record.entityId)
            appliedTags.remove(record.entityId)
            return
        }
        when (val payload = record.payload) {
            is RemoteEntityPayload.Bookmark -> appliedBookmarks[record.entityId] = payload.value
            is RemoteEntityPayload.Folder -> appliedFolders[record.entityId] = payload.value
            is RemoteEntityPayload.Tag -> appliedTags[record.entityId] = payload.value
            null -> Unit
        }
    }

    override suspend fun acknowledge(ack: RemoteAck): AppResult<Unit> {
        consumeFailure()?.let { return AppResult.Failure(it) }
        val item = outbox[ack.operationId]
        val matches = item != null &&
            item.connectionId == ack.connectionId &&
            item.targetVersion == ack.targetVersion
        if (!matches) {
            return AppResult.Failure(AppError(AppErrorCode.OPERATION_ID_CONFLICT, OperationKind.SYNC))
        }
        outbox.remove(ack.operationId)
        return AppResult.Success(Unit)
    }

    override suspend fun retainPending(operationId: OperationId, error: AppError): AppResult<Unit> {
        consumeFailure()?.let { return AppResult.Failure(it) }
        outbox[operationId]?.let {
            outbox[operationId] = it.copy(status = OutboxStatus.PENDING, lastError = error.code)
        }
        return AppResult.Success(Unit)
    }

    override suspend fun retainConflict(conflict: SyncConflict): AppResult<Unit> {
        consumeFailure()?.let { return AppResult.Failure(it) }
        conflicts += conflict
        return AppResult.Success(Unit)
    }

    override suspend fun purgeExpired(nowEpochMillis: Long): AppResult<PurgeOutcome> {
        consumeFailure()?.let { return AppResult.Failure(it) }
        val removable = outbox.values
            .filter { it.completedAt?.let { completed -> completed <= nowEpochMillis } == true }
            .map { it.operationId }
        removable.forEach { outbox.remove(it) }
        return AppResult.Success(PurgeOutcome(removable.size))
    }

    /** Test helper. */
    fun addOutbox(entry: Outbox) {
        outbox[entry.operationId] = entry
    }

    fun outboxCount(): Int = outbox.size

    fun appliedCount(): Int = appliedRecords.size

    fun appliedBookmark(entityId: String): BookmarkPayload? = appliedBookmarks[entityId]

    fun appliedFolder(entityId: String): FolderPayload? = appliedFolders[entityId]

    fun appliedTag(entityId: String): TagPayload? = appliedTags[entityId]
}