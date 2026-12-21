package com.dunodoge.flowpage.core.model

/**
 * Local idempotency receipt (design 3.2 / D24). Keyed by [operationId], written in the same local
 * transaction as the domain write; a replay of the same operation returns the first stored result.
 * Holds only a minimal result allowlist and a one-way request fingerprint — never body text,
 * credentials, search queries or full command text.
 *
 * LOCAL-ONLY: not synced, not exported, not part of diagnostics. `retentionUntil` semantics are
 * pending B-11; receipts are not auto-pruned until confirmed, and cache clearing must not delete them.
 * `operationKind` / `resultKind` are opaque codes here; their closed enums are fixed in the contracts
 * layer.
 */
data class OperationReceipt(
    val operationId: OperationId,
    val operationKind: String,
    val requestFingerprint: String,
    val resultSchemaVersion: Int,
    val resultKind: String,
    val resultPayload: String,
    val completedAt: Long,
    val retentionUntil: Long? = null,
)