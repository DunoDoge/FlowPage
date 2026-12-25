package com.dunodoge.flowpage.core.database

import androidx.room.Dao
import androidx.room.Query

/**
 * Table-wide counts and deletes used ONLY by the full local-data wipe (task 11.4 / design D21). Every
 * statement is a targeted single-table DELETE; there is NO `clearAllTables`, so the `wipe_journal`
 * recovery row is never removed by the user-data cleanup. Adding this DAO does not change the schema
 * version and forbids any destructive migration.
 */
@Dao
internal interface WipeDao {

    // --- preview counts ------------------------------------------------------------------------
    @Query("SELECT COUNT(*) FROM bookmarks")
    suspend fun countBookmarks(): Int

    @Query("SELECT COUNT(*) FROM article_snapshot_meta")
    suspend fun countSnapshotMeta(): Int

    @Query("SELECT COUNT(*) FROM reading_positions")
    suspend fun countReadingPositions(): Int

    @Query("SELECT COUNT(*) FROM outbox")
    suspend fun countOutbox(): Int

    @Query("SELECT COUNT(*) FROM sync_connections")
    suspend fun countSyncConnections(): Int

    // --- ROOM_USER_DATA: collection rows + their relations/bookkeeping (never sync_connections) --
    @Query("DELETE FROM bookmarks")
    suspend fun deleteBookmarks()

    @Query("DELETE FROM folders")
    suspend fun deleteFolders()

    @Query("DELETE FROM tags")
    suspend fun deleteTags()

    @Query("DELETE FROM bookmark_tags")
    suspend fun deleteBookmarkTags()

    @Query("DELETE FROM bookmark_body_index")
    suspend fun deleteBodyIndex()

    @Query("DELETE FROM article_snapshot_meta")
    suspend fun deleteSnapshotMeta()

    @Query("DELETE FROM operation_receipts")
    suspend fun deleteOperationReceipts()

    @Query("DELETE FROM tombstones")
    suspend fun deleteTombstones()

    @Query("DELETE FROM purge_journal")
    suspend fun deletePurgeJournal()

    @Query("DELETE FROM sync_records")
    suspend fun deleteSyncRecords()

    @Query("DELETE FROM sync_conflicts")
    suspend fun deleteSyncConflicts()

    @Query("DELETE FROM snapshot_sync_records")
    suspend fun deleteSnapshotSyncRecords()

    // --- dedicated remaining scopes ------------------------------------------------------------
    @Query("DELETE FROM reading_positions")
    suspend fun clearReadingPositions()

    @Query("DELETE FROM outbox")
    suspend fun clearOutbox()
}