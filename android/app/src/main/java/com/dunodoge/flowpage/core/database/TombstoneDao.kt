package com.dunodoge.flowpage.core.database

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query

/** Internal tombstone surface (not exposed to pages). Written in the purge transaction. */
@Dao
internal interface TombstoneDao {

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(entity: TombstoneEntity)

    @Query("SELECT COUNT(*) FROM tombstones WHERE entityType = :entityType AND entityId = :entityId")
    suspend fun countOf(entityType: String, entityId: String): Int

    @Query("SELECT * FROM tombstones")
    suspend fun all(): List<TombstoneEntity>
}