package com.dunodoge.flowpage.core.database

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

/** Internal article-snapshot metadata surface (not exposed to pages). At most one row per bookmark. */
@Dao
internal interface ArticleSnapshotMetaDao {

    @Query("SELECT * FROM article_snapshot_meta WHERE bookmarkId = :bookmarkId")
    fun observeByBookmark(bookmarkId: String): Flow<ArticleSnapshotMetaEntity?>

    @Query("SELECT * FROM article_snapshot_meta WHERE bookmarkId = :bookmarkId")
    suspend fun findById(bookmarkId: String): ArticleSnapshotMetaEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entity: ArticleSnapshotMetaEntity)

    @Query("DELETE FROM article_snapshot_meta WHERE bookmarkId = :bookmarkId")
    suspend fun deleteById(bookmarkId: String)

    /** Deletes every committed snapshot metadata row (full-wipe SNAPSHOTS scope, task 11.4). */
    @Query("DELETE FROM article_snapshot_meta")
    suspend fun clearAll()

    /** All committed snapshot metadata rows; used by orphan reconcile to learn the referenced files. */
    @Query("SELECT * FROM article_snapshot_meta")
    suspend fun all(): List<ArticleSnapshotMetaEntity>

    /** Bookmarks whose snapshot is missing/corrupt, joined to title/url for the re-fetch entry. */
    @Query(
        """
        SELECT s.bookmarkId AS bookmarkId, s.status AS status, b.title AS title, b.url AS url
        FROM article_snapshot_meta s
        LEFT JOIN bookmarks b ON b.id = s.bookmarkId
        WHERE s.status != 'AVAILABLE'
        ORDER BY b.title ASC, s.bookmarkId ASC
        """,
    )
    fun observeProblemSnapshots(): Flow<List<SnapshotProblemRow>>
}