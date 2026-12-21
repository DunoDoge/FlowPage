package com.dunodoge.flowpage.core.contracts

import com.dunodoge.flowpage.core.model.AppErrorCode
import com.dunodoge.flowpage.core.model.BookmarkPayload
import com.dunodoge.flowpage.core.model.ConnectionId
import com.dunodoge.flowpage.core.model.FolderPayload
import com.dunodoge.flowpage.core.model.TagPayload
import com.dunodoge.flowpage.core.model.OperationId
import com.dunodoge.flowpage.core.model.Outbox
import com.dunodoge.flowpage.core.model.SyncConflict
import com.dunodoge.flowpage.core.model.SyncEntityType
import com.dunodoge.flowpage.core.model.VersionStamp
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow

/** Coarse sync engine state (design D13). Drives the non-blocking sync indicator in the UI. */
enum class SyncUiState {
    UNCONFIGURED,
    OFFLINE,
    IDLE,
    SYNCING,
    PARTIAL,
    AUTH_FAILED,
    RATE_LIMITED,
    SERVICE_ERROR,
}

/** What asked for the sync run. Manual and foreground-auto share the same engine. */
enum class SyncTrigger {
    MANUAL,
    FOREGROUND_AUTO,
}

/**
 * Truthful outcome of one sync round (design 2.4). Never collapses pending/conflict/failed into
 * success; [counts] is the canonical aggregate.
 */
data class SyncRunResult(
    val succeeded: Int,
    val pending: Int,
    val conflicts: Int,
    val failed: Int,
    val contentTransferRequests: Int = 0,
    val errors: Map<AppErrorCode, Int> = emptyMap(),
) {
    val counts: SyncCounts
        get() = SyncCounts(succeeded, pending, conflicts, failed, contentTransferRequests, errors)
}

/**
 * Foreground sync coordinator (design 2.2 / D13).
 *
 * Postconditions:
 * - Single-flight: concurrent [requestSync] calls do not start a second round; they observe the
 *   in-flight round and return its result.
 * - [state] reflects the current machine state and is truthful about offline/partial/auth/rate-limit.
 * - Results carry real [SyncCounts]; pending/conflict/failed are never reported as success.
 */
interface SyncEngine {

    val state: StateFlow<SyncUiState>

    suspend fun requestSync(trigger: SyncTrigger = SyncTrigger.MANUAL): AppResult<SyncRunResult>

    fun observeConflicts(connectionId: ConnectionId): Flow<List<SyncConflict>>
}

/** A bounded batch view of that connection's pending outbox entries (not the whole library). */
data class SyncRoundSnapshot(
    val connectionId: ConnectionId,
    val items: List<Outbox>,
)

/** Typed authorized payload carried by a [RemoteRecord], sealed by entity type (B-04). */
sealed interface RemoteEntityPayload {
    data class Bookmark(val value: BookmarkPayload) : RemoteEntityPayload
    data class Folder(val value: FolderPayload) : RemoteEntityPayload
    data class Tag(val value: TagPayload) : RemoteEntityPayload
}

/**
 * A remote-sourced entity change to be applied locally (carries no local-only data).
 *
 * A non-deleted record MUST carry the typed [payload] matching its [entityType] so authorized metadata
 * (url/title/name/tagIds) can be written on apply; a deletion may omit the payload.
 */
data class RemoteRecord(
    val connectionId: ConnectionId,
    val entityType: SyncEntityType,
    val entityId: String,
    val version: VersionStamp,
    val deleted: Boolean = false,
    val payload: RemoteEntityPayload? = null,
) {
    init {
        if (!deleted) {
            require(payload != null) { "non-deleted RemoteRecord must carry a typed payload" }
            val matches = when (entityType) {
                SyncEntityType.BOOKMARK -> payload is RemoteEntityPayload.Bookmark
                SyncEntityType.FOLDER -> payload is RemoteEntityPayload.Folder
                SyncEntityType.TAG -> payload is RemoteEntityPayload.Tag
                SyncEntityType.TOMBSTONE -> false
            }
            require(matches) { "payload type does not match entityType $entityType" }
        }
    }
}

/** Outcome of [SyncLocalStore.applyRemote]. */
sealed interface RemoteApplyOutcome {
    data class Applied(val entityId: String) : RemoteApplyOutcome
    data class Conflict(val conflict: SyncConflict) : RemoteApplyOutcome
    data object StaleIgnored : RemoteApplyOutcome
    data object Unsupported : RemoteApplyOutcome
}

/**
 * Acknowledgement of a remote write. MUST carry both [operationId] and [targetVersion] so a stale
 * response can never complete a newer edit.
 */
data class RemoteAck(
    val connectionId: ConnectionId,
    val operationId: OperationId,
    val targetVersion: VersionStamp,
)

/** Result of [SyncLocalStore.purgeExpired]. */
data class PurgeOutcome(val purged: Int)

/**
 * Local sync bookkeeping writes (design 2.2 / D17). All operations are connection-isolated.
 *
 * Postconditions:
 * - [applyRemote] atomically writes the entity, its SyncRecord, any SyncConflict and outbox status;
 *   it is remote-sourced so it MUST NOT enqueue an echo outbox.
 * - [acknowledge] completes the outbox entry only when both operationId AND targetVersion match;
 *   a mismatch leaves the entry pending.
 * - [retainPending]/[retainConflict] keep failures retained (never silently dropped).
 */
interface SyncLocalStore {

    suspend fun loadRoundSnapshot(connectionId: ConnectionId, limit: Int): AppResult<SyncRoundSnapshot>

    suspend fun applyRemote(record: RemoteRecord): AppResult<RemoteApplyOutcome>

    suspend fun acknowledge(ack: RemoteAck): AppResult<Unit>

    suspend fun retainPending(operationId: OperationId, error: AppError): AppResult<Unit>

    suspend fun retainConflict(conflict: SyncConflict): AppResult<Unit>

    suspend fun purgeExpired(nowEpochMillis: Long): AppResult<PurgeOutcome>
}