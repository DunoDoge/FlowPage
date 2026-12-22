package com.dunodoge.flowpage.core.database

import com.dunodoge.flowpage.core.model.AppErrorCode
import com.dunodoge.flowpage.core.model.ArticleSnapshotMeta
import com.dunodoge.flowpage.core.model.Bookmark
import com.dunodoge.flowpage.core.model.BookmarkId
import com.dunodoge.flowpage.core.model.BookmarkTag
import com.dunodoge.flowpage.core.model.Folder
import com.dunodoge.flowpage.core.model.FolderId
import com.dunodoge.flowpage.core.model.LocatorType
import com.dunodoge.flowpage.core.model.NameKey
import com.dunodoge.flowpage.core.model.NormalizedUrl
import com.dunodoge.flowpage.core.model.ReadingPosition
import com.dunodoge.flowpage.core.model.SnapshotStatus
import com.dunodoge.flowpage.core.model.Tag
import com.dunodoge.flowpage.core.model.TagId
import com.dunodoge.flowpage.core.model.WriterId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Entity<->model mapping, including the root-level `parentKey` sentinel (design 3.2). */
class EntityMappersTest {

    private val writer = WriterId("writer-1")

    @Test
    fun rootFolderRoundTripsThroughSentinel() {
        val model = Folder(
            id = FolderId("folder-root"),
            parentId = null,
            name = "Work",
            nameKey = NameKey.of("Work"),
            rev = 1,
            modifiedAt = 100,
            writerId = writer,
            deletedAt = null,
            purgeAfter = null,
        )
        val entity = model.toEntity()
        assertEquals(ROOT_PARENT_KEY, entity.parentKey)
        assertNull(entity.toModel().parentId)
        assertEquals(model, entity.toModel())
    }

    @Test
    fun childFolderRoundTripKeepsParent() {
        val model = Folder(
            id = FolderId("folder-child"),
            parentId = FolderId("folder-root"),
            name = "Reports",
            nameKey = NameKey.of("Reports"),
            rev = 2,
            modifiedAt = 200,
            writerId = writer,
            deletedAt = 5L,
            purgeAfter = 6L,
        )
        val entity = model.toEntity()
        assertEquals("folder-root", entity.parentKey)
        assertEquals(model, entity.toModel())
    }

    @Test
    fun bookmarkRoundTrip() {
        val model = Bookmark(
            id = BookmarkId("bm-1"),
            url = NormalizedUrl.requireValid("https://example.com/a"),
            title = "Example",
            folderId = FolderId("folder-1"),
            rev = 3,
            modifiedAt = 300,
            writerId = writer,
            deletedAt = null,
            purgeAfter = null,
        )
        assertEquals(model, model.toEntity().toModel())
    }

    /**
     * Regression (6.3 fix): the D11 recycle-bin metadata must survive entity<->model mapping. A missing
     * `deletionGroupId`/`deletedDirectly` mapping made a bookmark read back from Room report a null group
     * id even though deleteFolderTree persisted it.
     */
    @Test
    fun bookmarkRoundTripPreservesDeletionGroupMetadata() {
        val model = Bookmark(
            id = BookmarkId("bm-2"),
            url = NormalizedUrl.requireValid("https://example.com/b"),
            title = "Grouped",
            folderId = FolderId("folder-1"),
            rev = 4,
            modifiedAt = 400,
            writerId = writer,
            deletedAt = 410,
            purgeAfter = 420,
            deletionGroupId = "group-id-6",
            deletedDirectly = true,
        )
        val entity = model.toEntity()
        assertEquals("group-id-6", entity.deletionGroupId)
        assertTrue(entity.deletedDirectly)
        val restored = entity.toModel()
        assertEquals("group-id-6", restored.deletionGroupId)
        assertTrue(restored.deletedDirectly)
        assertEquals(model, restored)
    }

    @Test
    fun tagRoundTrip() {
        val model = Tag(
            id = TagId("tag-1"),
            name = "Reading",
            nameKey = NameKey.of("Reading"),
            rev = 1,
            modifiedAt = 10,
            writerId = writer,
        )
        assertEquals(model, model.toEntity().toModel())
    }

    @Test
    fun bookmarkTagRoundTrip() {
        val model = BookmarkTag(BookmarkId("bm-1"), TagId("tag-1"))
        assertEquals(model, model.toEntity().toModel())
    }

    @Test
    fun articleSnapshotMetaRoundTrip() {
        val model = ArticleSnapshotMeta(
            bookmarkId = BookmarkId("bm-1"),
            relativePath = "snapshots/bm-1.txt",
            formatVersion = 4,
            contentHash = "abc123",
            byteCount = 1024,
            localUpdatedAt = 500,
            status = SnapshotStatus.CORRUPT,
            lastError = AppErrorCode.SNAPSHOT_CORRUPT,
        )
        assertEquals(model, model.toEntity().toModel())
    }

    @Test
    fun readingPositionRoundTrip() {
        val model = ReadingPosition(
            bookmarkId = BookmarkId("bm-1"),
            locatorType = LocatorType.UNSPECIFIED,
            locatorValue = "0.42",
            updatedAt = 900,
        )
        assertEquals(model, model.toEntity().toModel())
    }
}