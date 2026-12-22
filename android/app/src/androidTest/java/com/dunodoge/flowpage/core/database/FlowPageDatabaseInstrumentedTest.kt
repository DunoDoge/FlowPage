package com.dunodoge.flowpage.core.database

import android.content.Context
import android.database.sqlite.SQLiteConstraintException
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.dunodoge.flowpage.core.model.NameKey
import com.dunodoge.flowpage.core.model.Retention
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** Real-SQLite verification of the schema constraints and DAO support layer (task 6.1). */
@RunWith(AndroidJUnit4::class)
class FlowPageDatabaseInstrumentedTest {

    private lateinit var database: FlowPageDatabase

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        database = Room.inMemoryDatabaseBuilder(context, FlowPageDatabase::class.java)
            .allowMainThreadQueries()
            .build()
    }

    @After
    fun tearDown() {
        database.close()
    }

    private fun bookmark(id: String, url: String, folderId: String? = null): BookmarkEntity = BookmarkEntity(
        id = id,
        url = url,
        title = id,
        folderId = folderId,
        rev = 1,
        modifiedAt = 1,
        writerId = "writer",
        deletedAt = null,
        purgeAfter = null,
    )

    private fun folder(id: String, parentKey: String, name: String, deletedAt: Long? = null): FolderEntity =
        FolderEntity(
            id = id,
            parentKey = parentKey,
            name = name,
            nameKey = NameKey.of(name),
            rev = 1,
            modifiedAt = 1,
            writerId = "writer",
            deletedAt = deletedAt,
            purgeAfter = deletedAt?.let { it + Retention.SOFT_DELETE_RETENTION_MILLIS },
        )

    @Test
    fun bookmarkUrlIsUnique() = runBlocking {
        database.bookmarkDao().insert(bookmark("b1", "https://example.com/a"))
        try {
            database.bookmarkDao().insert(bookmark("b2", "https://example.com/a"))
            fail("duplicate url must be rejected")
        } catch (expected: SQLiteConstraintException) {
            // expected: unique index on bookmarks.url
        }
    }

    @Test
    fun folderNameKeyUniqueAcrossAllRowsButTrashFreesSlot() = runBlocking {
        val folderDao = database.folderDao()
        folderDao.insert(folder(id = "f1", parentKey = ROOT_PARENT_KEY, name = "Work"))

        // The raw (parentKey, nameKey) unique index still spans every row (two identical keys rejected).
        try {
            folderDao.insert(folder(id = "dup", parentKey = ROOT_PARENT_KEY, name = "Work"))
            fail("(parentKey, nameKey) unique must reject a raw duplicate")
        } catch (expected: SQLiteConstraintException) {
            // expected
        }

        // D11: soft-deleting frees its name slot (the write layer rewrites nameKey on soft delete), so a
        // fresh folder may reuse the name while the old one sits in the recycle bin.
        val trashed = folderDao.findById("f1")!!.copy(
            deletedAt = 5,
            purgeAfter = 5 + Retention.SOFT_DELETE_RETENTION_MILLIS,
            nameKey = "\u0000trash:f1",
        )
        folderDao.update(trashed)
        folderDao.insert(folder(id = "f2", parentKey = ROOT_PARENT_KEY, name = "Work"))
        assertEquals(2, folderDao.allFolders().count { it.name == "Work" })
    }

    @Test
    fun tagNameKeyIsGloballyUnique() = runBlocking {
        val tagDao = database.tagDao()
        tagDao.insert(TagEntity("t1", "Reading", NameKey.of("Reading"), 1, 1, "writer"))
        try {
            tagDao.insert(TagEntity("t2", "  reading ", NameKey.of("  reading "), 1, 1, "writer"))
            fail("equal nameKey must be rejected")
        } catch (expected: SQLiteConstraintException) {
            // expected: unique index on tags.nameKey
        }
    }

    @Test
    fun bookmarkTagIsBidirectionalAndCascadesOnDelete() = runBlocking {
        database.bookmarkDao().insert(bookmark("b1", "https://example.com/1"))
        database.tagDao().insert(TagEntity("t1", "Reading", NameKey.of("Reading"), 1, 1, "writer"))

        database.bookmarkTagDao().insertAll(listOf(BookmarkTagEntity("b1", "t1")))
        assertEquals(listOf("t1"), database.bookmarkTagDao().tagIdsOf("b1"))
        assertEquals(listOf("b1"), database.bookmarkTagDao().observeBookmarkIds("t1").first())

        database.bookmarkDao().deleteById("b1")
        assertEquals(emptyList<String>(), database.bookmarkTagDao().tagIdsOf("b1"))
    }

    @Test
    fun rootFolderMapsToNullParentAtTheBoundary() = runBlocking {
        database.folderDao().insert(folder(id = "root", parentKey = ROOT_PARENT_KEY, name = "Work"))
        val entity = database.folderDao().findById("root")!!
        assertEquals(ROOT_PARENT_KEY, entity.parentKey)
        assertNull(entity.toModel().parentId)
    }

    @Test
    fun observeActiveExcludesTrashedBookmarks() = runBlocking {
        database.bookmarkDao().insert(bookmark("b1", "https://example.com/1"))
        database.bookmarkDao().insert(bookmark("b2", "https://example.com/2"))

        val trashed = database.bookmarkDao().findById("b2")!!.copy(deletedAt = 9)
        database.bookmarkDao().update(trashed)

        assertEquals(listOf("b1"), database.bookmarkDao().observeActive().first().map { it.id })
        assertEquals(listOf("b2"), database.bookmarkDao().observeTrashed().first().map { it.id })
    }
}