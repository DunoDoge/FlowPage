package com.dunodoge.flowpage.core.library

import com.dunodoge.flowpage.core.database.BookmarkEntity
import com.dunodoge.flowpage.core.database.FolderEntity
import com.dunodoge.flowpage.core.database.ROOT_PARENT_KEY
import com.dunodoge.flowpage.core.model.NameKey
import com.dunodoge.flowpage.core.model.SortOrder
import org.junit.Assert.assertEquals
import org.junit.Test

/** Pure read mapping (tree flatten + list sort) — deterministic JVM coverage (no Android). */
class LibraryReadMappingTest {

    private fun folder(id: String, parentKey: String, name: String): FolderEntity = FolderEntity(
        id = id,
        parentKey = parentKey,
        name = name,
        nameKey = NameKey.of(name),
        rev = 1,
        modifiedAt = 1,
        writerId = "w",
        deletedAt = null,
        purgeAfter = null,
    )

    private fun bookmark(id: String, url: String, modifiedAt: Long, title: String): BookmarkEntity =
        BookmarkEntity(
            id = id,
            url = url,
            title = title,
            folderId = null,
            rev = 1,
            modifiedAt = modifiedAt,
            writerId = "w",
            deletedAt = null,
            purgeAfter = null,
        )

    @Test
    fun flattensTreeDepthFirstWithDepths() {
        val entities = listOf(
            folder("a", ROOT_PARENT_KEY, "A"),
            folder("b", ROOT_PARENT_KEY, "B"),
            folder("a1", "a", "A1"),
            folder("a1x", "a1", "A1X"),
        )
        val nodes = buildFolderTree(entities)
        assertEquals(listOf("a", "a1", "a1x", "b"), nodes.map { it.folder.id.value })
        assertEquals(listOf(0, 1, 2, 0), nodes.map { it.depth })
    }

    @Test
    fun missingParentBecomesRoot() {
        val nodes = buildFolderTree(listOf(folder("orphan", "ghost", "Orphan")))
        assertEquals(1, nodes.size)
        assertEquals(0, nodes[0].depth)
        // Late reference tolerated: the raw parentId is preserved (staged), just surfaced as a root.
        assertEquals("ghost", nodes[0].folder.parentId?.value)
    }

    @Test
    fun sortsByLatestEarliestTitleAndDomain() {
        val rows = listOf(
            bookmark("1", "https://b.com/x", 10, "banana"),
            bookmark("2", "https://a.com/y", 30, "apple"),
            bookmark("3", "https://c.com/z", 20, "cherry"),
        )
        assertEquals(listOf("2", "3", "1"), sortBookmarks(rows, SortOrder.LATEST).map { it.id })
        assertEquals(listOf("1", "3", "2"), sortBookmarks(rows, SortOrder.EARLIEST).map { it.id })
        assertEquals(listOf("2", "1", "3"), sortBookmarks(rows, SortOrder.TITLE).map { it.id })
        assertEquals(listOf("2", "1", "3"), sortBookmarks(rows, SortOrder.DOMAIN).map { it.id })
    }
}