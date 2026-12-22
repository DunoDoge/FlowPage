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
            createdAt = modifiedAt,
        )

    /** A row carrying the persisted sort keys (task 5.2) for the exhaustive ordering tests. */
    private fun row(
        id: String,
        url: String = "https://example.com/$id",
        modifiedAt: Long = 1,
        createdAt: Long = 0,
        title: String = "",
        titleInitial: String = "",
        titleSortKey: String = "",
        domainSortKey: String = "",
    ): BookmarkEntity = BookmarkEntity(
        id = id,
        url = url,
        title = title,
        folderId = null,
        rev = 1,
        modifiedAt = modifiedAt,
        writerId = "w",
        deletedAt = null,
        purgeAfter = null,
        titleInitial = titleInitial,
        titleSortKey = titleSortKey,
        domainSortKey = domainSortKey,
        createdAt = createdAt,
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
    fun treeNodesCarryWholeSubtreeBookmarkCounts() {
        val entities = listOf(
            folder("p", ROOT_PARENT_KEY, "P"),
            folder("c", "p", "C"),
        )
        // p direct 3 + c direct 5 -> p shows 8 (includes descendant), c shows 5.
        val nodes = buildFolderTree(entities, directCounts = mapOf("p" to 3, "c" to 5))
        assertEquals(listOf("p", "c"), nodes.map { it.folder.id.value })
        assertEquals(listOf(8, 5), nodes.map { it.subtreeBookmarkCount })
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

    @Test
    fun latestUsesCreatedAtNotModifiedAtAndTiesById() {
        val rows = listOf(
            row("b", createdAt = 20, modifiedAt = 999),
            row("a", createdAt = 20, modifiedAt = 1),
            row("c", createdAt = 30),
        )
        // Latest = newest first-collected first; editing (modifiedAt) does not reorder. Tie -> id asc.
        assertEquals(listOf("c", "a", "b"), sortBookmarks(rows, SortOrder.LATEST).map { it.id })
        assertEquals(listOf("a", "b", "c"), sortBookmarks(rows, SortOrder.EARLIEST).map { it.id })
    }

    @Test
    fun zeroCreatedAtIsOrderedAsRawTimestampNotByModifiedAt() {
        // createdAt == 0 is a genuine (oldest) stamp and must NOT fall back to modifiedAt, so the
        // in-memory order matches the SQL keyset (raw createdAt). a/b tie at 0 -> id asc; c(createdAt=5)
        // is newest. The old 0 -> modifiedAt fallback would have put b(50) before a(100) in LATEST.
        val rows = listOf(
            row("a", createdAt = 0, modifiedAt = 100),
            row("b", createdAt = 0, modifiedAt = 50),
            row("c", createdAt = 5, modifiedAt = 1),
        )
        assertEquals(listOf("c", "a", "b"), sortBookmarks(rows, SortOrder.LATEST).map { it.id })
        assertEquals(listOf("a", "b", "c"), sortBookmarks(rows, SortOrder.EARLIEST).map { it.id })
    }

    @Test
    fun titleSortGroupsAZBeforeHashAndTiesById() {
        val rows = listOf(
            row("h1", titleInitial = "#", titleSortKey = "123 a"),
            row("a2", titleInitial = "A", titleSortKey = "apple"),
            row("a1", titleInitial = "A", titleSortKey = "apple"), // tie -> id asc
            row("z1", titleInitial = "Z", titleSortKey = "zebra"),
        )
        assertEquals(listOf("a1", "a2", "z1", "h1"), sortBookmarks(rows, SortOrder.TITLE).map { it.id })
    }

    @Test
    fun domainSortUsesKeyThenId() {
        val rows = listOf(
            row("d2", domainSortKey = "b.com"),
            row("d3", domainSortKey = "a.com"),
            row("d1", domainSortKey = "a.com"),
        )
        assertEquals(listOf("d1", "d3", "d2"), sortBookmarks(rows, SortOrder.DOMAIN).map { it.id })
    }
}