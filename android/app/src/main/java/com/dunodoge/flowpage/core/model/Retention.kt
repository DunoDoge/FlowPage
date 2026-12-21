package com.dunodoge.flowpage.core.model

/**
 * Soft-delete retention window (design 3.2, B-06).
 *
 * Soft-deleted bookmarks/folders keep their row for 30 days before a purge job may turn them into
 * tombstones. The actual database constraint and cleanup scheduler land with the schema in task 6.x;
 * this constant is the single source of the model-level retention value.
 */
object Retention {
    const val SOFT_DELETE_RETENTION_DAYS: Int = 30
    const val MILLIS_PER_DAY: Long = 24L * 60L * 60L * 1000L
    const val SOFT_DELETE_RETENTION_MILLIS: Long = SOFT_DELETE_RETENTION_DAYS * MILLIS_PER_DAY
}