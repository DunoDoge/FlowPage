package com.dunodoge.flowpage.core.database

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

/**
 * Internal surface for the derived text-only body index (design D09 / task 3.2). Not exposed to pages;
 * the query/search layer (task 5.3) and the foreground backfill consume it. LOCAL-ONLY, never synced.
 */
@Dao
internal interface BookmarkBodyIndexDao {

    @Query("SELECT * FROM bookmark_body_index WHERE bookmarkId = :bookmarkId")
    suspend fun findById(bookmarkId: String): BookmarkBodyIndexEntity?

    /**
     * Bookmark ids whose indexed body contains [likePattern] (a `%<escaped>%` substring pattern built
     * with [com.dunodoge.flowpage.core.text.SqlLike]). Uses `ESCAPE '\'` so `%`/`_`/`\` in the keyword
     * are literal (task 5.3 / L10). Case-insensitive because [BookmarkBodyIndexEntity.searchText] is the
     * `Locale.ROOT` lower-case projection; callers lower-case the keyword to match.
     */
    @Query(
        "SELECT bookmarkId FROM bookmark_body_index " +
            "WHERE searchText LIKE :likePattern ESCAPE '\\'",
    )
    suspend fun searchBookmarkIds(likePattern: String): List<String>

    /**
     * Which of the given bookmarks are body hits for [likePattern] (task 5.4 paged search): the same
     * escaped substring rule as [searchBookmarkIds], but narrowed to the rows of one loaded page so the
     * body-hit marker/snippet can be derived per page without re-scanning the whole index.
     */
    @Query(
        "SELECT bookmarkId FROM bookmark_body_index " +
            "WHERE bookmarkId IN (:bookmarkIds) AND searchText LIKE :likePattern ESCAPE '\\'",
    )
    suspend fun searchBookmarkIdsAmong(bookmarkIds: List<String>, likePattern: String): List<String>

    /** Original-case body text for the given bookmarks (only the rows that already matched), for snippets. */
    @Query(
        "SELECT bookmarkId AS bookmarkId, bodyText AS bodyText FROM bookmark_body_index " +
            "WHERE bookmarkId IN (:bookmarkIds)",
    )
    suspend fun bodyTextsFor(bookmarkIds: List<String>): List<BodySearchRow>

    /**
     * Lightweight identity of every index row. Collected as a change trigger so a foreground backfill
     * that adds/updates index rows re-emits body search results (L12 convergence) without re-reading the
     * (potentially large) body text for rows that do not match.
     */
    @Query("SELECT bookmarkId AS bookmarkId, snapshotHash AS snapshotHash FROM bookmark_body_index")
    fun observeStamps(): Flow<List<BodyIndexStamp>>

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