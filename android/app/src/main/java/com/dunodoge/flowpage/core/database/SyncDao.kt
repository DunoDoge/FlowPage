package com.dunodoge.flowpage.core.database

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

/** Connection registry access (design D13). Not exposed to pages. */
@Dao
internal interface SyncConnectionDao {

    @Query("SELECT * FROM sync_connections WHERE id = :id")
    suspend fun findById(id: String): SyncConnectionEntity?

    @Query("SELECT * FROM sync_connections ORDER BY id ASC")
    suspend fun all(): List<SyncConnectionEntity>

    @Query("SELECT * FROM sync_connections ORDER BY id ASC")
    fun observeAll(): Flow<List<SyncConnectionEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entity: SyncConnectionEntity)

    @Query("DELETE FROM sync_connections WHERE id = :id")
    suspend fun deleteById(id: String)
}

/** Per-(connection, entity) reconciliation record access (design D14). */
@Dao
internal interface SyncRecordDao {

    @Query("SELECT * FROM sync_records WHERE connectionId = :connectionId AND entityType = :entityType AND entityId = :entityId")
    suspend fun find(connectionId: String, entityType: String, entityId: String): SyncRecordEntity?

    @Query("SELECT * FROM sync_records WHERE connectionId = :connectionId")
    suspend fun forConnection(connectionId: String): List<SyncRecordEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entity: SyncRecordEntity)
}

/** Local, queryable conflict audit access (design D15 / D18). Carries no payload/URL/credential. */
@Dao
internal interface SyncConflictDao {

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(entity: SyncConflictEntity)

    @Query("SELECT * FROM sync_conflicts WHERE connectionId = :connectionId ORDER BY occurredAt DESC")
    fun observeForConnection(connectionId: String): Flow<List<SyncConflictEntity>>

    @Query("SELECT * FROM sync_conflicts WHERE connectionId = :connectionId ORDER BY occurredAt DESC")
    suspend fun forConnection(connectionId: String): List<SyncConflictEntity>
}

/** Per-(connection, bookmark) snapshot transfer bookkeeping (design D17). */
@Dao
internal interface SnapshotSyncRecordDao {

    @Query("SELECT * FROM snapshot_sync_records WHERE connectionId = :connectionId AND bookmarkId = :bookmarkId")
    suspend fun find(connectionId: String, bookmarkId: String): SnapshotSyncRecordEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entity: SnapshotSyncRecordEntity)
}