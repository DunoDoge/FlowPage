package com.dunodoge.flowpage.core.model

/**
 * Sync models (design 3.3). These mirror the local sync bookkeeping tables; they intentionally carry
 * no body text, payload copies, URLs or credentials. Version/ETag semantics are spec; other fields
 * are implementation proposals per the design table.
 */

/** Only the first verified provider is in scope for the foundation. */
enum class SyncProvider {
    JIANGUO_WEBDAV,
}

/** A configured remote connection. Stores only a credential alias, never a password. */
data class SyncConnection(
    val id: ConnectionId,
    val provider: SyncProvider,
    val endpoint: String,
    val account: String,
    val credentialAlias: String,
    val verifiedAt: Long?,
)

/** Entity types tracked per remote resource. BookmarkTag is embedded in the bookmark payload on the wire. */
enum class SyncEntityType {
    BOOKMARK,
    FOLDER,
    TAG,
    TOMBSTONE,
}

/** Reconciliation state of a single entity against a connection. */
enum class RecordSyncState {
    NEVER_SYNCED,
    IN_SYNC,
    PENDING,
    CONFLICT,
    UNSUPPORTED_SCHEMA,
    ERROR,
}

/**
 * Per-(connection, entity) reconciliation record. Last synced version only advances after a write is
 * acknowledged; a missing ETag means the entity stays un-reconciled for the next round.
 */
data class SyncRecord(
    val connectionId: ConnectionId,
    val entityType: SyncEntityType,
    val entityId: String,
    val lastSyncedVersion: VersionStamp?,
    val etag: ETag?,
    val lastSyncedAt: Long?,
    val state: RecordSyncState,
    val lastError: AppErrorCode?,
)

/** Outbox operation kind. */
enum class OutboxKind {
    UPSERT,
    DELETE,
    TOMBSTONE,
}

/** Outbox lifecycle state (closed set). A failed item is retained, never marked completed. */
enum class OutboxStatus {
    PENDING,
    IN_ROUND,
    CONFLICT,
    COMPLETED,
}

/**
 * Durable outbox entry. Acknowledgement matches `operationId + targetVersion`; there is no payload
 * copy here (relations are read from the local fact tables). Local-only bookkeeping.
 */
data class Outbox(
    val operationId: OperationId,
    val connectionId: ConnectionId,
    val entityType: SyncEntityType,
    val entityId: String,
    val kind: OutboxKind,
    val targetVersion: VersionStamp,
    val baseVersion: VersionStamp?,
    val enqueuedAt: Long,
    val status: OutboxStatus,
    val lastError: AppErrorCode?,
    val completedAt: Long?,
)

/**
 * Independent deletion fact, unique per (entityType, entityId) and independent of any connection.
 * Prevents resurrection by records not newer than the tombstone; cache cleanup must never remove it.
 * The per-connection ETag is tracked by a `TOMBSTONE`-typed [SyncRecord].
 */
data class Tombstone(
    val entityType: SyncEntityType,
    val entityId: String,
    val version: VersionStamp,
    val deletedAt: Long,
)

/** Which side won a condition-write conflict. */
enum class ConflictWinner {
    LOCAL,
    REMOTE,
    TOMBSTONE,
}

/** Conflict resolution strategy in scope. */
enum class ConflictResolution {
    LWW,
}

/**
 * Local, queryable conflict audit record. Carries no payload, body, URL, query or credential — only
 * the two revisions/ETags, timestamps, stamps and the winner.
 */
data class SyncConflict(
    val conflictId: ConflictId,
    val connectionId: ConnectionId,
    val entityType: SyncEntityType,
    val entityId: String,
    val localRev: Long,
    val remoteRev: Long,
    val localEtag: ETag?,
    val remoteEtag: ETag?,
    val localVersion: VersionStamp,
    val remoteVersion: VersionStamp,
    val occurredAt: Long,
    val winner: ConflictWinner,
    val resolution: ConflictResolution,
)

/**
 * Per-(connection, bookmark) snapshot transfer bookkeeping. A matching `contentHash` skips content
 * transfer. Never carries reading positions; snapshot sync is off by default and local-first.
 */
data class SnapshotSyncRecord(
    val connectionId: ConnectionId,
    val bookmarkId: BookmarkId,
    val contentHash: String,
    val etag: ETag?,
    val lastSyncedAt: Long,
)

/** Outcome of one sync run, for the closed diagnostic record. */
enum class SyncResultKind {
    SUCCESS,
    PARTIAL,
    PENDING,
    CONFLICT,
    AUTH_FAILED,
    RATE_LIMITED,
    SERVICE_ERROR,
    OFFLINE,
    CANCELLED,
    FAILED,
}

/**
 * Minimal local sync diagnostic. Exactly four allowed fields (result, duration, error category,
 * request count). LOCAL-ONLY: no upload channel; must never record URL, query, body, account,
 * credential or file path.
 */
data class SyncDiagnostic(
    val result: SyncResultKind,
    val durationMillis: Long,
    val errorCategory: AppErrorCode?,
    val requestCount: Int,
)