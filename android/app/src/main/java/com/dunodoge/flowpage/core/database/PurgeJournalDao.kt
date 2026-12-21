package com.dunodoge.flowpage.core.database

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query

/** Internal purge-compensation journal surface (not exposed to pages). */
@Dao
internal interface PurgeJournalDao {

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insert(entity: PurgeJournalEntity)

    @Query("SELECT * FROM purge_journal WHERE status = :status ORDER BY createdAt ASC")
    suspend fun byStatus(status: String): List<PurgeJournalEntity>

    @Query("UPDATE purge_journal SET status = :status WHERE id = :id")
    suspend fun updateStatus(id: String, status: String)

    @Query("SELECT COUNT(*) FROM purge_journal WHERE status = :status")
    suspend fun countByStatus(status: String): Int
}