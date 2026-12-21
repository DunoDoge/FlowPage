package com.dunodoge.flowpage.core.model

/**
 * Immutable deterministic version stamp (design D15 / B-05).
 *
 * Total order is fixed as `modifiedAt -> rev -> writerId`. Every peer must derive the same winner
 * from the same pair of stamps, so this ordering drives whole-record LWW arbitration. The `writerId`
 * comparison is a plain opaque string comparison and only acts as the final tie-breaker.
 */
data class VersionStamp(
    val modifiedAt: Long,
    val rev: Long,
    val writerId: WriterId,
) : Comparable<VersionStamp> {

    init {
        require(modifiedAt >= 0L) { "VersionStamp.modifiedAt must be >= 0: $modifiedAt" }
        require(rev >= 0L) { "VersionStamp.rev must be >= 0: $rev" }
    }

    override fun compareTo(other: VersionStamp): Int {
        val byModifiedAt = modifiedAt.compareTo(other.modifiedAt)
        if (byModifiedAt != 0) return byModifiedAt
        val byRev = rev.compareTo(other.rev)
        if (byRev != 0) return byRev
        return writerId.value.compareTo(other.writerId.value)
    }
}