package com.dunodoge.flowpage.core.contracts

import com.dunodoge.flowpage.core.model.AppErrorCode

/**
 * Truthful counts of one sync run (design 2.4). Never collapse failures or pending items into the
 * success bucket: [succeeded] counts only records actually reconciled, and [isFullSuccess] is true
 * only when nothing is pending, conflicted or failed.
 */
data class SyncCounts(
    val succeeded: Int = 0,
    val pending: Int = 0,
    val conflicts: Int = 0,
    val failed: Int = 0,
    val contentTransferRequests: Int = 0,
    val errors: Map<AppErrorCode, Int> = emptyMap(),
) {
    init {
        require(succeeded >= 0) { "succeeded must be >= 0: $succeeded" }
        require(pending >= 0) { "pending must be >= 0: $pending" }
        require(conflicts >= 0) { "conflicts must be >= 0: $conflicts" }
        require(failed >= 0) { "failed must be >= 0: $failed" }
        require(contentTransferRequests >= 0) { "contentTransferRequests must be >= 0: $contentTransferRequests" }
    }

    /** A run is a full success only when nothing is left pending, conflicted or failed. */
    val isFullSuccess: Boolean get() = pending == 0 && conflicts == 0 && failed == 0

    /** Total processed records across all outcome buckets. */
    val total: Int get() = succeeded + pending + conflicts + failed
}