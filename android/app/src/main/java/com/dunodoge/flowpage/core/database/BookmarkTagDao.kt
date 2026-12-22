package com.dunodoge.flowpage.core.database

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

/**
 * Internal bookmark<->tag relation surface (not exposed to pages). Relations are kept while the
 * bookmark row exists (soft delete only flips `deletedAt`); they cascade away only on a true delete.
 */
@Dao
internal interface BookmarkTagDao {

    @Query("SELECT tagId FROM bookmark_tags WHERE bookmarkId = :bookmarkId")
    fun observeTagIds(bookmarkId: String): Flow<List<String>>

    /** All bookmark<->tag associations, used by the collection query engine to filter by tag (task 5.1). */
    @Query("SELECT * FROM bookmark_tags")
    fun observeAllLinks(): Flow<List<BookmarkTagEntity>>

    @Query("SELECT bookmarkId FROM bookmark_tags WHERE tagId = :tagId")
    fun observeBookmarkIds(tagId: String): Flow<List<String>>

    /** One-shot bookmark ids linked to a tag (tag merge/delete impact set, task 6.4). */
    @Query("SELECT bookmarkId FROM bookmark_tags WHERE tagId = :tagId")
    suspend fun bookmarkIdsOf(tagId: String): List<String>

    @Query("SELECT tagId FROM bookmark_tags WHERE bookmarkId = :bookmarkId")
    suspend fun tagIdsOf(bookmarkId: String): List<String>

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertAll(rows: List<BookmarkTagEntity>)

    @Query("DELETE FROM bookmark_tags WHERE bookmarkId = :bookmarkId")
    suspend fun deleteForBookmark(bookmarkId: String)

    @Query("DELETE FROM bookmark_tags WHERE tagId = :tagId")
    suspend fun deleteForTag(tagId: String)
}