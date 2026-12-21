package com.dunodoge.flowpage.core.database

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query

/** Internal outbox surface (not exposed to pages). Enqueue happens inside the local write tx only. */
@Dao
internal interface OutboxDao {

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insert(entity: OutboxEntity)

    @Query("SELECT COUNT(*) FROM outbox WHERE connectionId = :connectionId")
    suspend fun countForConnection(connectionId: String): Int

    @Query("SELECT * FROM outbox ORDER BY enqueuedAt ASC, operationId ASC")
    suspend fun all(): List<OutboxEntity>

    @Query("SELECT * FROM outbox WHERE connectionId = :connectionId AND status = 'PENDING' ORDER BY enqueuedAt ASC, operationId ASC LIMIT :limit")
    suspend fun pendingForConnection(connectionId: String, limit: Int): List<OutboxEntity>

    @Query("SELECT * FROM outbox WHERE operationId = :operationId AND connectionId = :connectionId")
    suspend fun findByOperation(operationId: String, connectionId: String): OutboxEntity?

    @Query("UPDATE outbox SET status = 'IN_ROUND' WHERE operationId = :operationId AND connectionId = :connectionId")
    suspend fun markInRound(operationId: String, connectionId: String)

    /** Crash recovery: any round-scoped rows left behind become pending again for the next round. */
    @Query("UPDATE outbox SET status = 'PENDING' WHERE status = 'IN_ROUND'")
    suspend fun resetInRoundToPending(): Int

    @Query("UPDATE outbox SET status = 'PENDING', lastError = :errorCode WHERE operationId = :operationId AND connectionId = :connectionId")
    suspend fun markPendingWithError(operationId: String, connectionId: String, errorCode: String?)

    @Query("UPDATE outbox SET status = 'PENDING', lastError = :errorCode WHERE operationId = :operationId")
    suspend fun markPendingByOperation(operationId: String, errorCode: String?)

    @Query("UPDATE outbox SET status = 'CONFLICT', lastError = :errorCode WHERE operationId = :operationId AND connectionId = :connectionId")
    suspend fun markConflict(operationId: String, connectionId: String, errorCode: String)

    /** Precise acknowledgement: completes only when operationId + connection + target version all match. */
    @Query(
        "UPDATE outbox SET status = 'COMPLETED', completedAt = :completedAt " +
            "WHERE operationId = :operationId AND connectionId = :connectionId " +
            "AND targetModifiedAt = :targetModifiedAt AND targetRev = :targetRev AND targetWriterId = :targetWriterId",
    )
    suspend fun completeExact(
        operationId: String,
        connectionId: String,
        targetModifiedAt: Long,
        targetRev: Long,
        targetWriterId: String,
        completedAt: Long,
    ): Int

    @Query("DELETE FROM outbox WHERE status = 'COMPLETED' AND completedAt IS NOT NULL AND completedAt <= :cutoff")
    suspend fun deleteCompletedBefore(cutoff: Long): Int

    /** Merge support: drop only still-pending rows for a re-edited entity (IN_ROUND/claimed rows stay). */
    @Query("DELETE FROM outbox WHERE connectionId = :connectionId AND entityType = :entityType AND entityId = :entityId AND status = 'PENDING'")
    suspend fun deletePendingForEntity(connectionId: String, entityType: String, entityId: String): Int
}