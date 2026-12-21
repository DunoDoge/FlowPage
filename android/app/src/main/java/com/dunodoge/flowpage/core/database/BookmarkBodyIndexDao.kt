package com.dunodoge.flowpage.core.database

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query

/**
 * Internal surface for the derived text-only body index (design D09 / task 3.2). Not exposed to pages;
 * the query/search layer (task 5.3) and the foreground backfill consume it. LOCAL-ONLY, never synced.
 */
@Dao
internal interface BookmarkBodyIndexDao {

    @Query("SELECT * FROM bookmark_body_index WHERE bookmarkId = :bookmarkId")
    suspend fun findById(bookmarkId: String): BookmarkBodyIndexEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entity: BookmarkBodyIndexEntity)

    @Query("DELETE FROM bookmark_body_index WHERE bookmarkId = :bookmarkId")
    suspend fun deleteById(bookmarkId: String)

    @Query("DELETE FROM bookmark_body_index")
    suspend fun clearAll()

    @Query("SELECT COUNT(*) FROM bookmark_body_index")
    suspend fun count(): Int

    /**
     * Idempotent backfill candidates: active bookmarks whose snapshot is available but whose index row
     * is missing, or was built from a different (older) snapshot hash. Rows already matching the current
     * snapshot are excluded, so re-running after a successful pass yields nothing.
     */
    @Query(
        "SELECT b.id AS bookmarkId, m.contentHash AS snapshotHash " +
            "FROM bookmarks b " +
            "INNER JOIN article_snapshot_meta m ON m.bookmarkId = b.id " +
            "LEFT JOIN bookmark_body_index bi ON bi.bookmarkId = b.id " +
            "WHERE b.deletedAt IS NULL AND m.status = 'AVAILABLE' " +
            "AND (bi.bookmarkId IS NULL OR bi.snapshotHash IS NULL OR bi.snapshotHash != m.contentHash) " +
            "ORDER BY b.id ASC",
    )
    suspend fun findAllBackfillCandidates(): List<BodyIndexCandidate>
}