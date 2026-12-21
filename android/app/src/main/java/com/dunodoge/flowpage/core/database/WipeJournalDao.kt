package com.dunodoge.flowpage.core.database

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query

/**
 * Internal surface for the local wipe journal (design D21 / task 3.2). The full-data wipe use case (task
 * 11.4) persists a row before any destructive step and resumes any unfinished row after a restart.
 * LOCAL-ONLY: never synced, exported or diagnosed.
 */
@Dao
internal interface WipeJournalDao {

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entity: WipeJournalEntity)

    @Query("SELECT * FROM wipe_journal WHERE wipeId = :wipeId")
    suspend fun findById(wipeId: String): WipeJournalEntity?

    @Query("SELECT * FROM wipe_journal WHERE phase != 'COMPLETED' ORDER BY startedAt ASC")
    suspend fun findUnfinished(): List<WipeJournalEntity>

    @Query("DELETE FROM wipe_journal WHERE wipeId = :wipeId")
    suspend fun deleteById(wipeId: String)

    @Query("DELETE FROM wipe_journal")
    suspend fun clearAll()
}