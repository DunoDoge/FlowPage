package com.dunodoge.flowpage.core.database

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

/** Internal reading-position surface (not exposed to pages). Local-only, never synced. */
@Dao
internal interface ReadingPositionDao {

    @Query("SELECT * FROM reading_positions WHERE bookmarkId = :bookmarkId")
    fun observeByBookmark(bookmarkId: String): Flow<ReadingPositionEntity?>

    @Query("SELECT * FROM reading_positions WHERE bookmarkId = :bookmarkId")
    suspend fun findById(bookmarkId: String): ReadingPositionEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entity: ReadingPositionEntity)

    @Query("DELETE FROM reading_positions WHERE bookmarkId = :bookmarkId")
    suspend fun deleteById(bookmarkId: String)
}