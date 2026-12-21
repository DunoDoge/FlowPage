package com.dunodoge.flowpage.core.database

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

/** Internal tag data-access surface (not exposed to pages). */
@Dao
internal interface TagDao {

    @Query("SELECT * FROM tags ORDER BY nameKey ASC, id ASC")
    fun observeAll(): Flow<List<TagEntity>>

    @Query("SELECT * FROM tags WHERE nameKey = :nameKey LIMIT 1")
    suspend fun findByNameKey(nameKey: String): TagEntity?

    @Query("SELECT * FROM tags WHERE id = :id LIMIT 1")
    suspend fun findById(id: String): TagEntity?

    @Query("SELECT COUNT(*) FROM tags")
    fun observeCount(): Flow<Int>

    /** Tags joined to their live (non-soft-deleted bookmark) usage counts. */
    @Query(
        """
        SELECT t.id AS id, t.name AS name, t.nameKey AS nameKey, t.rev AS rev,
               t.modifiedAt AS modifiedAt, t.writerId AS writerId, COUNT(b.id) AS count
        FROM tags t
        LEFT JOIN bookmark_tags bt ON bt.tagId = t.id
        LEFT JOIN bookmarks b ON b.id = bt.bookmarkId AND b.deletedAt IS NULL
        GROUP BY t.id, t.name, t.nameKey, t.rev, t.modifiedAt, t.writerId
        ORDER BY t.nameKey ASC, t.id ASC
        """,
    )
    fun observeTagCounts(): Flow<List<TagWithCount>>

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insert(entity: TagEntity)

    @Update(onConflict = OnConflictStrategy.ABORT)
    suspend fun update(entity: TagEntity)

    @Query("DELETE FROM tags WHERE id = :id")
    suspend fun deleteById(id: String)
}