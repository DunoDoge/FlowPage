package com.dunodoge.flowpage.core.database

import android.database.sqlite.SQLiteConstraintException
import androidx.room.testing.MigrationTestHelper
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * MigrationTestHelper coverage (task 6.2). Version 1 is the initial schema, so the "first schema
 * rebuild" path is validated: the exported JSON must build a working database whose constraints are
 * enforced. There is no destructive fallback and no remote call in any migration.
 */
@RunWith(AndroidJUnit4::class)
class DatabaseMigrationTest {

    private val testDatabaseName = "migration-test.db"

    @get:Rule
    val helper = MigrationTestHelper(
        InstrumentationRegistry.getInstrumentation(),
        FlowPageDatabase::class.java,
    )

    @Test
    fun initialSchemaRebuildsAndEnforcesUrlUnique() {
        val database = helper.createDatabase(testDatabaseName, 1)
        database.execSQL(
            "INSERT INTO bookmarks (id, url, title, folderId, rev, modifiedAt, writerId, deletedAt, purgeAfter) " +
                "VALUES ('b1', 'https://example.com/a', 'A', NULL, 1, 1, 'writer', NULL, NULL)",
        )
        try {
            database.execSQL(
                "INSERT INTO bookmarks (id, url, title, folderId, rev, modifiedAt, writerId, deletedAt, purgeAfter) " +
                    "VALUES ('b2', 'https://example.com/a', 'B', NULL, 1, 1, 'writer', NULL, NULL)",
            )
            fail("url unique constraint must be enforced by the rebuilt schema")
        } catch (expected: SQLiteConstraintException) {
            assertTrue(true)
        } finally {
            database.close()
        }
    }

    @Test
    fun exportedSchemaValidatesAtVersionOne() {
        helper.createDatabase(testDatabaseName, 1).close()
        helper.runMigrationsAndValidate(testDatabaseName, 1, true).close()
    }

    @Test
    fun exportedSchemaValidatesAtVersionTwo() {
        helper.createDatabase(testDatabaseName, 1).close()
        helper.runMigrationsAndValidate(testDatabaseName, 2, true, DatabaseMigrations.MIGRATION_1_2).close()
    }

    /**
     * v1 -> v2 additive migration (tasks 3.1–3.2): every foundation row (bookmark/folder/tag/relation/
     * reading position/outbox) survives untouched, the new business columns take the B-03/B-04 defaults,
     * and the new tables/columns are created. This is the real device migration + rollback-protection
     * proof (no destructive fallback; validation fails loudly if the applied schema diverges from 2.json).
     */
    @Test
    fun migratesVersion1ToVersion2PreservingFoundationData() {
        val db = helper.createDatabase(testDatabaseName, 1)
        db.execSQL(
            "INSERT INTO bookmarks (id, url, title, folderId, rev, modifiedAt, writerId, deletedAt, purgeAfter) " +
                "VALUES ('b1', 'https://example.com/a', 'A', NULL, 1, 1, 'writer', NULL, NULL)",
        )
        db.execSQL(
            "INSERT INTO folders (id, parentKey, name, nameKey, rev, modifiedAt, writerId, deletedAt, purgeAfter) " +
                "VALUES ('f1', '__fp_root_parent__', 'Work', 'work', 1, 1, 'writer', NULL, NULL)",
        )
        db.execSQL("INSERT INTO tags (id, name, nameKey, rev, modifiedAt, writerId) " +
            "VALUES ('t1', 'Tag', 'tag', 1, 1, 'writer')")
        db.execSQL("INSERT INTO bookmark_tags (bookmarkId, tagId) VALUES ('b1', 't1')")
        db.execSQL(
            "INSERT INTO reading_positions (bookmarkId, locatorType, locatorValue, updatedAt) " +
                "VALUES ('b1', 'UNSPECIFIED', '0.5', 1)",
        )
        db.execSQL(
            "INSERT INTO outbox (operationId, connectionId, entityType, entityId, kind, targetModifiedAt, " +
                "targetRev, targetWriterId, baseModifiedAt, baseRev, baseWriterId, enqueuedAt, " +
                "status, lastError, completedAt) " +
                "VALUES ('op1', 'c1', 'BOOKMARK', 'b1', 'UPSERT', 1, 1, 'writer', " +
                "NULL, NULL, NULL, 1, 'PENDING', NULL, NULL)",
        )
        db.close()

        val migrated = helper.runMigrationsAndValidate(testDatabaseName, 2, true, DatabaseMigrations.MIGRATION_1_2)

        migrated.query(
            "SELECT title, readState, starred, archived, titleInitial, titleSortKey, deletedDirectly, " +
                "summary, note, deletionGroupId FROM bookmarks WHERE id = 'b1'",
        ).use { cursor ->
            assertTrue(cursor.moveToFirst())
            assertEquals("A", cursor.getString(0))
            assertEquals("UNREAD", cursor.getString(1))
            assertEquals(0, cursor.getInt(2))
            assertEquals(0, cursor.getInt(3))
            assertEquals("", cursor.getString(4))
            assertEquals("", cursor.getString(5))
            assertEquals(0, cursor.getInt(6))
            assertTrue(cursor.isNull(7))
            assertTrue(cursor.isNull(8))
            assertTrue(cursor.isNull(9))
        }
        migrated.query("SELECT COUNT(*) FROM outbox").use { c -> c.moveToFirst(); assertEquals(1, c.getInt(0)) }
        migrated.query("SELECT COUNT(*) FROM bookmark_tags").use { c -> c.moveToFirst(); assertEquals(1, c.getInt(0)) }
        migrated.query(
            "SELECT locatorValue, snapshotHash, blockOrdinal, textOffset FROM reading_positions " +
                "WHERE bookmarkId = 'b1'",
        ).use { c ->
            assertTrue(c.moveToFirst())
            assertEquals("0.5", c.getString(0))
            assertTrue(c.isNull(1))
            assertEquals(0, c.getInt(2))
            assertEquals(0, c.getInt(3))
        }
        migrated.query("SELECT COUNT(*) FROM bookmark_body_index").use { c ->
            c.moveToFirst()
            assertEquals(0, c.getInt(0))
        }
        migrated.close()
    }

    @Test
    fun exportedSchemaValidatesAtVersionThree() {
        helper.createDatabase(testDatabaseName, 1).close()
        helper.runMigrationsAndValidate(
            testDatabaseName,
            3,
            true,
            DatabaseMigrations.MIGRATION_1_2,
            DatabaseMigrations.MIGRATION_2_3,
        ).close()
    }

    /**
     * v2 -> v3 additive migration (task 5.2): existing rows keep their foundation data, `createdAt` is
     * backfilled from `modifiedAt` (so "最新/最早" is correct immediately), and `domainSortKey` defaults
     * to `''` until the idempotent sort-key backfill fills it.
     */
    @Test
    fun migratesVersion2ToVersion3BackfillsCreatedAtFromModifiedAt() {
        val db = helper.createDatabase(testDatabaseName, 2)
        db.execSQL(
            "INSERT INTO bookmarks (id, url, title, folderId, rev, modifiedAt, writerId, deletedAt, purgeAfter) " +
                "VALUES ('b1', 'https://example.com/a', 'A', NULL, 1, 777, 'writer', NULL, NULL)",
        )
        db.close()

        val migrated = helper.runMigrationsAndValidate(testDatabaseName, 3, true, DatabaseMigrations.MIGRATION_2_3)
        migrated.query("SELECT createdAt, domainSortKey, title, url FROM bookmarks WHERE id = 'b1'").use { c ->
            assertTrue(c.moveToFirst())
            assertEquals(777L, c.getLong(0))
            assertEquals("", c.getString(1))
            assertEquals("A", c.getString(2))
            assertEquals("https://example.com/a", c.getString(3))
        }
        migrated.close()
    }

    @Test
    fun exportedSchemaValidatesAtVersionFour() {
        helper.createDatabase(testDatabaseName, 1).close()
        helper.runMigrationsAndValidate(
            testDatabaseName,
            4,
            true,
            DatabaseMigrations.MIGRATION_1_2,
            DatabaseMigrations.MIGRATION_2_3,
            DatabaseMigrations.MIGRATION_3_4,
        ).close()
    }

    /**
     * v3 -> v4 additive migration (task 5.4): existing rows are untouched and the four keyset sort
     * indexes are created with the exact ASC/DESC order the pagination ORDER BY relies on.
     */
    @Test
    fun migratesVersion3ToVersion4AddsSortIndexes() {
        val db = helper.createDatabase(testDatabaseName, 3)
        db.execSQL(
            "INSERT INTO bookmarks (id, url, title, folderId, rev, modifiedAt, writerId, deletedAt, purgeAfter) " +
                "VALUES ('b1', 'https://example.com/a', 'A', NULL, 1, 1, 'writer', NULL, NULL)",
        )
        db.close()

        val migrated = helper.runMigrationsAndValidate(testDatabaseName, 4, true, DatabaseMigrations.MIGRATION_3_4)
        val names = mutableSetOf<String>()
        migrated.query(
            "SELECT name FROM sqlite_master WHERE type = 'index' AND tbl_name = 'bookmarks'",
        ).use { c ->
            while (c.moveToNext()) names += c.getString(0)
        }
        assertTrue(names.contains("index_bookmarks_sort_latest"))
        assertTrue(names.contains("index_bookmarks_sort_earliest"))
        assertTrue(names.contains("index_bookmarks_sort_title"))
        assertTrue(names.contains("index_bookmarks_sort_domain"))
        // Data preserved through the additive index-only migration.
        migrated.query("SELECT title FROM bookmarks WHERE id = 'b1'").use { c ->
            assertTrue(c.moveToFirst())
            assertEquals("A", c.getString(0))
        }
        migrated.close()
    }

    @Test
    fun exportedSchemaValidatesAtVersionFive() {
        helper.createDatabase(testDatabaseName, 1).close()
        helper.runMigrationsAndValidate(
            testDatabaseName,
            5,
            true,
            DatabaseMigrations.MIGRATION_1_2,
            DatabaseMigrations.MIGRATION_2_3,
            DatabaseMigrations.MIGRATION_3_4,
            DatabaseMigrations.MIGRATION_4_5,
        ).close()
    }

    /**
     * v4 -> v5 additive migration (task 6.3 / D11): folder rows keep their data and gain the deletion-group
     * columns with defaults (NULL / 0 = "not in a group"); the group-id indexes exist on both tables.
     */
    @Test
    fun migratesVersion4ToVersion5AddsDeletionGroupColumnsAndIndexes() {
        val db = helper.createDatabase(testDatabaseName, 4)
        db.execSQL(
            "INSERT INTO folders (id, parentKey, name, nameKey, rev, modifiedAt, writerId, deletedAt, purgeAfter) " +
                "VALUES ('f1', '__fp_root_parent__', 'Work', 'work', 1, 1, 'writer', NULL, NULL)",
        )
        db.execSQL(
            "INSERT INTO bookmarks (id, url, title, folderId, rev, modifiedAt, writerId, deletedAt, purgeAfter) " +
                "VALUES ('b1', 'https://example.com/a', 'A', 'f1', 1, 1, 'writer', NULL, NULL)",
        )
        db.close()

        val migrated = helper.runMigrationsAndValidate(testDatabaseName, 5, true, DatabaseMigrations.MIGRATION_4_5)

        migrated.query(
            "SELECT name, nameKey, deletionGroupId, deletedDirectly FROM folders WHERE id = 'f1'",
        ).use { c ->
            assertTrue(c.moveToFirst())
            assertEquals("Work", c.getString(0))
            assertEquals("work", c.getString(1))
            assertTrue(c.isNull(2))
            assertEquals(0, c.getInt(3))
        }
        val folderIndexes = mutableSetOf<String>()
        migrated.query(
            "SELECT name FROM sqlite_master WHERE type = 'index' AND tbl_name = 'folders'",
        ).use { c -> while (c.moveToNext()) folderIndexes += c.getString(0) }
        assertTrue(folderIndexes.contains("index_folders_deletionGroupId"))
        val bookmarkIndexes = mutableSetOf<String>()
        migrated.query(
            "SELECT name FROM sqlite_master WHERE type = 'index' AND tbl_name = 'bookmarks'",
        ).use { c -> while (c.moveToNext()) bookmarkIndexes += c.getString(0) }
        assertTrue(bookmarkIndexes.contains("index_bookmarks_deletionGroupId"))
        migrated.close()
    }
}