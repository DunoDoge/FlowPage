package com.dunodoge.flowpage.core.database

/**
 * B-11/G7: OperationReceipt lifecycle (design D24). Receipts are kept for [RETENTION_MILLIS] (7 days)
 * and purged in bounded batches of [DEFAULT_BATCH] (200) per foreground call. Receipts for operations
 * that still have an unfinished outbox row (or an active draft) are excluded from purging so an
 * uncommitted local write is never lost. Result DTO compatibility is limited to major version 1
 * ([RESULT_SCHEMA_VERSION_SUPPORTED]); other versions are treated as non-replayable by callers.
 */
internal class OperationReceiptMaintenance(
    private val dao: OperationReceiptDao,
    private val clock: () -> Long = { System.currentTimeMillis() },
) {

    /** Deletes at most [batch] eligible expired receipts; returns the number deleted. */
    suspend fun purgeBatch(now: Long = clock(), batch: Int = DEFAULT_BATCH): Int {
        if (batch <= 0) return 0
        val cutoff = now - RETENTION_MILLIS
        val ids = dao.expiredIds(cutoff, batch)
        if (ids.isEmpty()) return 0
        return dao.deleteByIds(ids)
    }

    companion object {
        /** 7 days in milliseconds. */
        const val RETENTION_MILLIS: Long = 7L * 24L * 60L * 60L * 1000L

        /** Foreground cleanup batch size (receipts per call). */
        const val DEFAULT_BATCH: Int = 200

        /** Only result DTO major version 1 is replayable; others are ignored by callers. */
        const val RESULT_SCHEMA_VERSION_SUPPORTED: Int = 1
    }
}