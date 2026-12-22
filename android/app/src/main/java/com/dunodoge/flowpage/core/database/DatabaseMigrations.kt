package com.dunodoge.flowpage.core.database

import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

/**
 * Explicit migration registry (design D07 / 4.2 / D25). Every published schema version ships a real
 * [Migration]; destructive fallback is deliberately NEVER registered on the database builder.
 *
 * Migrations operate on local schema only and MUST NOT perform any remote/network call or read a
 * snapshot file — they only add columns / create tables / indexes. Column definitions here mirror the
 * KSP-exported `2.json` exactly (affinity, NOT NULL, DEFAULT clause) so Room's migration validation
 * passes.
 */
internal object DatabaseMigrations {

    /**
     * v1 -> v2: additive collection business increment (design 3.2 / tasks 3.1–3.2). Existing bookmark
     * rows, folders, tags, relations, outbox, tombstones and sync records are preserved untouched; every
     * new column carries the B-03/B-04 default so an upgraded row is immediately usable.
     */
    val MIGRATION_1_2: Migration = object : Migration(1, 2) {
        override fun migrate(db: SupportSQLiteDatabase) {
            // ---- bookmarks: business metadata / state / sort keys / deletion group (LOCAL-ONLY) ----
            db.execSQL("ALTER TABLE `bookmarks` ADD COLUMN `summary` TEXT")
            db.execSQL("ALTER TABLE `bookmarks` ADD COLUMN `note` TEXT")
            db.execSQL("ALTER TABLE `bookmarks` ADD COLUMN `readState` TEXT NOT NULL DEFAULT 'UNREAD'")
            db.execSQL("ALTER TABLE `bookmarks` ADD COLUMN `starred` INTEGER NOT NULL DEFAULT 0")
            db.execSQL("ALTER TABLE `bookmarks` ADD COLUMN `archived` INTEGER NOT NULL DEFAULT 0")
            db.execSQL("ALTER TABLE `bookmarks` ADD COLUMN `titleInitial` TEXT NOT NULL DEFAULT ''")
            db.execSQL("ALTER TABLE `bookmarks` ADD COLUMN `titleSortKey` TEXT NOT NULL DEFAULT ''")
            db.execSQL("ALTER TABLE `bookmarks` ADD COLUMN `deletionGroupId` TEXT")
            db.execSQL("ALTER TABLE `bookmarks` ADD COLUMN `deletedDirectly` INTEGER NOT NULL DEFAULT 0")

            // ---- reading_positions: snapshot-scoped anchor columns (LOCAL-ONLY) ----
            db.execSQL("ALTER TABLE `reading_positions` ADD COLUMN `snapshotHash` TEXT")
            db.execSQL("ALTER TABLE `reading_positions` ADD COLUMN `blockKey` TEXT")
            db.execSQL("ALTER TABLE `reading_positions` ADD COLUMN `blockOrdinal` INTEGER NOT NULL DEFAULT 0")
            db.execSQL("ALTER TABLE `reading_positions` ADD COLUMN `textOffset` INTEGER NOT NULL DEFAULT 0")

            // ---- bookmark_body_index: text-only full-text index (LOCAL-ONLY) ----
            db.execSQL(
                "CREATE TABLE IF NOT EXISTS `bookmark_body_index` (" +
                    "`bookmarkId` TEXT NOT NULL, " +
                    "`bodyText` TEXT NOT NULL, " +
                    "`searchText` TEXT NOT NULL, " +
                    "`snapshotHash` TEXT, " +
                    "`indexState` TEXT NOT NULL, " +
                    "PRIMARY KEY(`bookmarkId`), " +
                    "FOREIGN KEY(`bookmarkId`) REFERENCES `bookmarks`(`id`) " +
                    "ON UPDATE NO ACTION ON DELETE CASCADE )",
            )

            // ---- wipe_journal: resumable local wipe journal (LOCAL-ONLY) ----
            db.execSQL(
                "CREATE TABLE IF NOT EXISTS `wipe_journal` (" +
                    "`wipeId` TEXT NOT NULL, " +
                    "`phase` TEXT NOT NULL, " +
                    "`remainingScopes` TEXT NOT NULL, " +
                    "`lastError` TEXT, " +
                    "`startedAt` INTEGER NOT NULL, " +
                    "`completedAt` INTEGER, " +
                    "PRIMARY KEY(`wipeId`))",
            )
            db.execSQL("CREATE INDEX IF NOT EXISTS `index_wipe_journal_phase` ON `wipe_journal` (`phase`)")
        }
    }

    /**
     * v2 -> v3: sort keys / creation time for deterministic ordering (design D07 / task 5.2). Purely
     * additive LOCAL-ONLY columns on `bookmarks`:
     * - `createdAt`: stable first-collected time; backfilled from `modifiedAt` for existing rows with a
     *   plain SQL UPDATE (no snapshot read, no network; design D25), so "最新/最早" is correct immediately.
     * - `domainSortKey`: ICU4J-folded host key; left `''` here and filled by the idempotent foreground
     *   sort-key backfill (title keys are recomputed in the same pass).
     */
    val MIGRATION_2_3: Migration = object : Migration(2, 3) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL("ALTER TABLE `bookmarks` ADD COLUMN `createdAt` INTEGER NOT NULL DEFAULT 0")
            db.execSQL("ALTER TABLE `bookmarks` ADD COLUMN `domainSortKey` TEXT NOT NULL DEFAULT ''")
            db.execSQL("UPDATE `bookmarks` SET `createdAt` = `modifiedAt`")
        }
    }

    /**
     * v3 -> v4: keyset pagination sort indexes (design D08 / task 5.4). Purely additive — no column or
     * row change. Each index mirrors a `LibraryPagingSql` ORDER BY so a page is an index range scan
     * instead of a full table scan + temp sort. Column order and ASC/DESC mirror the KSP-exported
     * `4.json` exactly so Room's migration validation passes.
     */
    val MIGRATION_3_4: Migration = object : Migration(3, 4) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL(
                "CREATE INDEX IF NOT EXISTS `index_bookmarks_sort_latest` " +
                    "ON `bookmarks` (`deletedAt` ASC, `archived` ASC, `createdAt` DESC, `id` ASC)",
            )
            db.execSQL(
                "CREATE INDEX IF NOT EXISTS `index_bookmarks_sort_earliest` " +
                    "ON `bookmarks` (`deletedAt`, `archived`, `createdAt`, `id`)",
            )
            db.execSQL(
                "CREATE INDEX IF NOT EXISTS `index_bookmarks_sort_title` " +
                    "ON `bookmarks` (`deletedAt`, `archived`, `titleInitial`, `titleSortKey`, `id`)",
            )
            db.execSQL(
                "CREATE INDEX IF NOT EXISTS `index_bookmarks_sort_domain` " +
                    "ON `bookmarks` (`deletedAt`, `archived`, `domainSortKey`, `id`)",
            )
        }
    }

    /**
     * v4 -> v5: deletion-group recycle-bin metadata (design D11 / task 6.3). Purely additive LOCAL-ONLY
     * columns + indexes:
     * - `folders.deletionGroupId` / `folders.deletedDirectly`: which delete operation removed a folder and
     *   whether it was the delete root vs. a cascade descendant, so an entire deleted subtree restores as
     *   a group. `bookmarks` already carries the same two columns since v2.
     * - Indexes on both `deletionGroupId` columns so group restore/purge reads by group id are index scans.
     * No row is rewritten (existing folders default to `NULL`/`0`, i.e. "not in a deletion group").
     */
    val MIGRATION_4_5: Migration = object : Migration(4, 5) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL("ALTER TABLE `folders` ADD COLUMN `deletionGroupId` TEXT")
            db.execSQL("ALTER TABLE `folders` ADD COLUMN `deletedDirectly` INTEGER NOT NULL DEFAULT 0")
            db.execSQL(
                "CREATE INDEX IF NOT EXISTS `index_folders_deletionGroupId` ON `folders` (`deletionGroupId`)",
            )
            db.execSQL(
                "CREATE INDEX IF NOT EXISTS `index_bookmarks_deletionGroupId` ON `bookmarks` (`deletionGroupId`)",
            )
        }
    }

    val ALL: Array<Migration> = arrayOf(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5)
}