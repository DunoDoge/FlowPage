package com.dunodoge.flowpage.core.database

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * Sync bookkeeping tables (design 3.3 / D13 / D14 / D15). Folded into schema version 1 because the
 * on-device schema has not been published yet (same policy as the write-path tables). Every table is
 * connection-isolated: rows carry `connectionId` and are indexed on it so one connection's round can
 * never read or replay another connection's queue. Enums/errors are stored as their stable names and
 * mapped at the repository boundary; no payloads, URLs, bodies or credentials are stored here.
 */

@Entity(
    tableName = "sync_connections",
    indices = [Index(value = ["provider"])],
)
data class SyncConnectionEntity(
    @PrimaryKey val id: String,
    val provider: String,
    val endpoint: String,
    val account: String,
    val credentialAlias: String,
    val verifiedAt: Long?,
)

@Entity(
    tableName = "sync_records",
    primaryKeys = ["connectionId", "entityType", "entityId"],
    indices = [
        Index(value = ["connectionId", "entityType"]),
        Index(value = ["connectionId", "state"]),
    ],
)
data class SyncRecordEntity(
    val connectionId: String,
    val entityType: String,
    val entityId: String,
    val lastSyncedModifiedAt: Long?,
    val lastSyncedRev: Long?,
    val lastSyncedWriterId: String?,
    val etag: String?,
    val lastSyncedAt: Long?,
    val state: String,
    val lastError: String?,
)

@Entity(
    tableName = "sync_conflicts",
    indices = [Index(value = ["connectionId", "occurredAt"])],
)
data class SyncConflictEntity(
    @PrimaryKey val conflictId: String,
    val connectionId: String,
    val entityType: String,
    val entityId: String,
    val localRev: Long,
    val remoteRev: Long,
    val localEtag: String?,
    val remoteEtag: String?,
    val localModifiedAt: Long,
    val localWriterId: String,
    val remoteModifiedAt: Long,
    val remoteWriterId: String,
    val occurredAt: Long,
    val winner: String,
    val resolution: String,
)

@Entity(
    tableName = "snapshot_sync_records",
    primaryKeys = ["connectionId", "bookmarkId"],
    indices = [Index(value = ["connectionId"])],
)
data class SnapshotSyncRecordEntity(
    val connectionId: String,
    val bookmarkId: String,
    val contentHash: String,
    val etag: String?,
    val lastSyncedAt: Long,
)