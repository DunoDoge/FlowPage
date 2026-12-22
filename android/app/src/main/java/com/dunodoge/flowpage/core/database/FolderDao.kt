package com.dunodoge.flowpage.core.database

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

/** Internal folder data-access surface (not exposed to pages). Root siblings use [ROOT_PARENT_KEY]. */
@Dao
internal interface FolderDao {

    @Query("SELECT * FROM folders ORDER BY nameKey ASC, id ASC")
    fun observeAll(): Flow<List<FolderEntity>>

    @Query("SELECT * FROM folders WHERE id = :id")
    fun observeById(id: String): Flow<FolderEntity?>

    @Query("SELECT * FROM folders WHERE id = :id")
    suspend fun findById(id: String): FolderEntity?

    /**
     * Every folder row (including soft-deleted ones, which keep their unique-name slot until purged,
     * B-06). Read inside the folder write transaction so name/cycle validation sees the full picture.
     */
    @Query("SELECT * FROM folders")
    suspend fun allFolders(): List<FolderEntity>

    @Query("SELECT * FROM folders WHERE parentKey = :parentKey ORDER BY nameKey ASC, id ASC")
    suspend fun childrenOf(parentKey: String): List<FolderEntity>

    @Query("SELECT COUNT(*) FROM folders")
    fun observeCount(): Flow<Int>

    @Query("SELECT COUNT(*) FROM folders WHERE deletedAt IS NULL")
    fun observeActiveCount(): Flow<Int>

    /** Expired soft-deleted folders eligible for permanent purge (30-day retention boundary). */
    @Query("SELECT * FROM folders WHERE deletedAt IS NOT NULL AND purgeAfter IS NOT NULL AND purgeAfter <= :now")
    suspend fun expired(now: Long): List<FolderEntity>

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insert(entity: FolderEntity)

    @Update(onConflict = OnConflictStrategy.ABORT)
    suspend fun update(entity: FolderEntity)

    @Query("DELETE FROM folders WHERE id = :id")
    suspend fun deleteById(id: String)
}