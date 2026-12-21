package com.dunodoge.flowpage.core.database

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * Write-path bookkeeping tables (design D10 / D24 / D25 / 3.3). These live in the local fact store
 * but are LOCAL-ONLY: never synced, exported, diagnosed or cache-cleared.
 *
 * They are folded into schema version 1 because the on-device schema has not been published yet; see
 * docs/local-data-write.md for the version/migration note.
 */

/** Idempotency receipt keyed by operationId (D24). Stores only a minimal result allowlist + fingerprint. */
@Entity(tableName = "operation_receipts")
data class OperationReceiptEntity(
    @PrimaryKey val operationId: String,
    val operationKind: String,
    val requestFingerprint: String,
    val resultSchemaVersion: Int,
    val resultKind: String,
    val resultPayload: String,
    val completedAt: Long,
    val retentionUntil: Long?,
)

/**
 * Durable sync intent (design 3.3). One row per (operation, connection); no payload copy — relations
 * are read from the fact tables. A remote-apply write never enqueues here (no echo outbox).
 */
@Entity(
    tableName = "outbox",
    primaryKeys = ["operationId", "connectionId"],
    indices = [
        Index(value = ["connectionId", "status", "enqueuedAt"]),
        Index(value = ["entityType", "entityId"]),
    ],
)
data class OutboxEntity(
    val operationId: String,
    val connectionId: String,
    val entityType: String,
    val entityId: String,
    val kind: String,
    val targetModifiedAt: Long,
    val targetRev: Long,
    val targetWriterId: String,
    val baseModifiedAt: Long?,
    val baseRev: Long?,
    val baseWriterId: String?,
    val enqueuedAt: Long,
    val status: String,
    val lastError: String?,
    val completedAt: Long?,
)

/** Independent deletion fact, unique per (entityType, entityId); prevents resurrection (D14/D25). */
@Entity(
    tableName = "tombstones",
    primaryKeys = ["entityType", "entityId"],
    indices = [Index(value = ["deletedAt"])],
)
data class TombstoneEntity(
    val entityType: String,
    val entityId: String,
    val versionModifiedAt: Long,
    val versionRev: Long,
    val versionWriterId: String,
    val deletedAt: Long,
)

/**
 * Post-commit compensation journal for permanent purge (design 4.1). The row is committed with the
 * tombstone+row deletion; file/index cleanup that happens after the transaction is idempotently
 * replayed by id for any PENDING rows on next launch.
 */
@Entity(tableName = "purge_journal", indices = [Index(value = ["status"])])
data class PurgeJournalEntity(
    @PrimaryKey val id: String,
    val entityType: String,
    val entityId: String,
    val status: String,
    val createdAt: Long,
)