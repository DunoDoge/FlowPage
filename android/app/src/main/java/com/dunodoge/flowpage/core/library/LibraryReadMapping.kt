package com.dunodoge.flowpage.core.library

import com.dunodoge.flowpage.core.contracts.FolderNode
import com.dunodoge.flowpage.core.database.BookmarkEntity
import com.dunodoge.flowpage.core.database.FolderEntity
import com.dunodoge.flowpage.core.database.ROOT_PARENT_KEY
import com.dunodoge.flowpage.core.database.toModel
import com.dunodoge.flowpage.core.model.SortOrder
import java.util.Locale

/** Pure read-mapping helpers (tree flattening + list sorting), kept side-effect free for JVM tests. */

internal fun bookmarkDomain(url: String): String =
    url.substringAfter("://").substringBefore('/').lowercase(Locale.ROOT)

internal fun sortBookmarks(entities: List<BookmarkEntity>, order: SortOrder): List<BookmarkEntity> =
    when (order) {
        SortOrder.LATEST -> entities.sortedWith(
            compareByDescending<BookmarkEntity> { it.modifiedAt }.thenBy { it.id },
        )
        SortOrder.EARLIEST -> entities.sortedWith(
            compareBy<BookmarkEntity> { it.modifiedAt }.thenBy { it.id },
        )
        SortOrder.TITLE -> entities.sortedWith(
            compareBy<BookmarkEntity> { it.title.lowercase(Locale.ROOT) }.thenBy { it.id },
        )
        SortOrder.DOMAIN -> entities.sortedWith(
            compareBy<BookmarkEntity> { bookmarkDomain(it.url) }.thenBy { it.id },
        )
    }

/**
 * Flattens a parent/child folder forest into a depth-ordered list for the sidebar. Only non-deleted
 * rows are passed in; a node whose parent is missing becomes a depth-0 root so nothing is dropped
 * (late folder references stay visible). A visited-set guards against accidental cycles.
 */
internal fun buildFolderTree(entities: List<FolderEntity>): List<FolderNode> {
    val byId = entities.associateBy { it.id }
    val children = entities.groupBy { it.parentKey }
    val nodes = ArrayList<FolderNode>(entities.size)
    val visited = HashSet<String>()

    fun visit(folder: FolderEntity, depth: Int) {
        if (!visited.add(folder.id)) return
        nodes.add(FolderNode(folder.toModel(), depth))
        children[folder.id].orEmpty().sortedBy { it.nameKey }.forEach { visit(it, depth + 1) }
    }

    val roots = entities.filter { it.parentKey == ROOT_PARENT_KEY || byId[it.parentKey] == null }
        .sortedBy { it.nameKey }
    roots.forEach { visit(it, 0) }
    entities.sortedBy { it.nameKey }.forEach { if (!visited.contains(it.id)) visit(it, 0) }
    return nodes
}