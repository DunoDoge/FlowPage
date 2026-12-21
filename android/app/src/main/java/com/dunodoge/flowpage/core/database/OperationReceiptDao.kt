package com.dunodoge.flowpage.core.database

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query

/** Internal idempotency-receipt surface (not exposed to pages). Reads/inserts inside the write tx. */
@Dao
internal interface OperationReceiptDao {

    @Query("SELECT * FROM operation_receipts WHERE operationId = :operationId")
    suspend fun findById(operationId: String): OperationReceiptEntity?

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insert(entity: OperationReceiptEntity)

    /**
     * B-11/G7: receipts completed before [cutoff], excluding any whose operation still has an unfinished
     * (non-COMPLETED) outbox row (protects unfinished sync / active drafts). Ordered oldest-first, capped.
     */
    @Query(
        "SELECT operationId FROM operation_receipts WHERE completedAt <= :cutoff " +
            "AND operationId NOT IN (SELECT operationId FROM outbox WHERE status != 'COMPLETED') " +
            "ORDER BY completedAt ASC LIMIT :limit",
    )
    suspend fun expiredIds(cutoff: Long, limit: Int): List<String>

    @Query("DELETE FROM operation_receipts WHERE operationId IN (:ids)")
    suspend fun deleteByIds(ids: List<String>): Int
}