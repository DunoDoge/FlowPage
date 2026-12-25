package com.dunodoge.flowpage.core.database

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase

/** Current on-device schema version. Starts at 1; every bump adds a [DatabaseMigrations] entry. */
const val FLOWPAGE_DATABASE_VERSION: Int = 5

/** On-device database file name. */
const val FLOWPAGE_DATABASE_NAME: String = "flowpage.db"

/**
 * The single Room database for the local library (design D07). Schema is exported to
 * `app/schemas` via the KSP `room.schemaLocation` argument; migrations are explicit and there is no
 * destructive fallback (see [DatabaseMigrations]).
 *
 * DAO accessors are `internal`: pages must go through `core/contracts` repositories, never a DAO.
 */
@Database(
    entities = [
        BookmarkEntity::class,
        FolderEntity::class,
        TagEntity::class,
        BookmarkTagEntity::class,
        ArticleSnapshotMetaEntity::class,
        ReadingPositionEntity::class,
        BookmarkBodyIndexEntity::class,
        WipeJournalEntity::class,
        OperationReceiptEntity::class,
        OutboxEntity::class,
        TombstoneEntity::class,
        PurgeJournalEntity::class,
        SyncConnectionEntity::class,
        SyncRecordEntity::class,
        SyncConflictEntity::class,
        SnapshotSyncRecordEntity::class,
    ],
    version = FLOWPAGE_DATABASE_VERSION,
    exportSchema = true,
)
abstract class FlowPageDatabase : RoomDatabase() {

    internal abstract fun bookmarkDao(): BookmarkDao

    internal abstract fun folderDao(): FolderDao

    internal abstract fun tagDao(): TagDao

    internal abstract fun bookmarkTagDao(): BookmarkTagDao

    internal abstract fun articleSnapshotMetaDao(): ArticleSnapshotMetaDao

    internal abstract fun readingPositionDao(): ReadingPositionDao

    internal abstract fun bookmarkBodyIndexDao(): BookmarkBodyIndexDao

    internal abstract fun wipeJournalDao(): WipeJournalDao

    /** Table-wide deletes/counts for the full local-data wipe (task 11.4); no schema change. */
    internal abstract fun wipeDao(): WipeDao

    internal abstract fun operationReceiptDao(): OperationReceiptDao

    internal abstract fun outboxDao(): OutboxDao

    internal abstract fun tombstoneDao(): TombstoneDao

    internal abstract fun purgeJournalDao(): PurgeJournalDao

    internal abstract fun syncConnectionDao(): SyncConnectionDao

    internal abstract fun syncRecordDao(): SyncRecordDao

    internal abstract fun syncConflictDao(): SyncConflictDao

    internal abstract fun snapshotSyncRecordDao(): SnapshotSyncRecordDao

    companion object {
        /** Builds the production database. No destructive fallback; only registered migrations apply. */
        fun create(context: Context): FlowPageDatabase =
            Room.databaseBuilder(
                context.applicationContext,
                FlowPageDatabase::class.java,
                FLOWPAGE_DATABASE_NAME,
            )
                .addMigrations(*DatabaseMigrations.ALL)
                .build()
    }
}