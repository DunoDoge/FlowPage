package com.dunodoge.flowpage.core.database

import com.dunodoge.flowpage.core.model.SnapshotStatus

/**
 * Read projection for a tag together with its live (non-soft-deleted bookmark) usage count.
 * Room maps columns by name; this is a query result type, never a table.
 */
internal data class TagWithCount(
    val id: String,
    val name: String,
    val nameKey: String,
    val rev: Long,
    val modifiedAt: Long,
    val writerId: String,
    val count: Int,
)

/** Projection of a bookmark whose snapshot is missing or corrupt, for surfacing a re-fetch entry. */
internal data class SnapshotProblemRow(
    val bookmarkId: String,
    val status: SnapshotStatus,
    val title: String?,
    val url: String?,
)
/** A bookmark that needs (re)indexing and the snapshot hash the index row should be keyed to. */
internal data class BodyIndexCandidate(
    val bookmarkId: String,
    val snapshotHash: String,
)
/** Lightweight identity of a body index row; used as a change trigger and stale-hash filter (task 5.3). */
internal data class BodyIndexStamp(
    val bookmarkId: String,
    val snapshotHash: String?,
)
/** The original-case body text of one indexed bookmark, loaded only for rows that already matched. */
internal data class BodySearchRow(
    val bookmarkId: String,
    val bodyText: String,
)
/** A bookmark whose derived ordering keys are still empty and must be (re)computed (task 5.2). */
internal data class SortKeyBackfillCandidate(
    val id: String,
    val title: String,
    val url: String,
)