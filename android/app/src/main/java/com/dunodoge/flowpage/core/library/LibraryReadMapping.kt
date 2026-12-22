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

/**
 * Total order for the four sort modes (design D07 / task 5.2 / 5.4), every one tie-broken by the stable
 * bookmark id so the sequence is fully deterministic:
 * - LATEST / EARLIEST: by the raw, persisted [BookmarkEntity.createdAt] (first-collected time) — NOT
 *   `modifiedAt` (which moves on every edit) and NOT a sort-time fallback. Using the raw column keeps this
 *   in-memory order identical to the SQL keyset `ORDER BY` in `LibraryPagingSql` (`createdAt DESC|ASC,
 *   id ASC`), so the paged SQL result and this list can never diverge — including at the `createdAt == 0`
 *   boundary, where a sort-time `0 -> modifiedAt` fallback would silently order rows differently than SQL.
 *   The write path guarantees a non-zero `createdAt` (see `LibraryWriteCoordinator.save` and
 *   `RoomSyncLocalStore`); a legacy `0` is ordered as the genuine oldest stamp rather than rewritten
 *   during sort, so memory and SQL stay in lock-step.
 * - TITLE: by the persisted ICU4J [BookmarkEntity.titleSortKey], with the `#` bucket (digits/symbols/
 *   other) pushed to the end via [BookmarkEntity.titleInitial] so A–Z groups precede it.
 * - DOMAIN: by the persisted ICU4J [BookmarkEntity.domainSortKey].
 * The `ifEmpty` fallbacks only matter for rows whose keys have not been backfilled yet; they never
 * invent an order — they fall back to the raw value on the same rule.
 */
internal fun sortBookmarks(entities: List<BookmarkEntity>, order: SortOrder): List<BookmarkEntity> =
    when (order) {
        SortOrder.LATEST -> entities.sortedWith(
            compareByDescending<BookmarkEntity> { it.createdAt }.thenBy { it.id },
        )
        SortOrder.EARLIEST -> entities.sortedWith(
            compareBy<BookmarkEntity> { it.createdAt }.thenBy { it.id },
        )
        SortOrder.TITLE -> entities.sortedWith(
            compareBy<BookmarkEntity> { it.titleInitial == HASH_INITIAL }
                .thenBy { it.titleSortKey.ifEmpty { it.title.lowercase(Locale.ROOT) } }
                .thenBy { it.id },
        )
        SortOrder.DOMAIN -> entities.sortedWith(
            compareBy<BookmarkEntity> { it.domainSortKey.ifEmpty { bookmarkDomain(it.url) } }.thenBy { it.id },
        )
    }

private const val HASH_INITIAL = "#"

/**
 * Flattens a parent/child folder forest into a depth-ordered list for the sidebar. Only non-deleted
 * rows are passed in; a node whose parent is missing becomes a depth-0 root so nothing is dropped
 * (late folder references stay visible). A visited-set guards against accidental cycles.
 *
 * Each node carries its whole-subtree live bookmark count ([FolderNode.subtreeBookmarkCount]) derived
 * from [directCounts] (live bookmarks filed directly in each folder), so a parent's number includes its
 * descendants' while direct-membership filtering still shows only the folder's own bookmarks (L16).
 */
internal fun buildFolderTree(
    entities: List<FolderEntity>,
    directCounts: Map<String, Int> = emptyMap(),
): List<FolderNode> {
    val byId = entities.associateBy { it.id }
    val children = entities.groupBy { it.parentKey }
    val subtreeCounts = FolderTreeRules.subtreeBookmarkCounts(entities, directCounts)
    val nodes = ArrayList<FolderNode>(entities.size)
    val visited = HashSet<String>()

    fun visit(folder: FolderEntity, depth: Int) {
        if (!visited.add(folder.id)) return
        nodes.add(FolderNode(folder.toModel(), depth, subtreeCounts[folder.id] ?: 0))
        children[folder.id].orEmpty().sortedBy { it.nameKey }.forEach { visit(it, depth + 1) }
    }

    val roots = entities.filter { it.parentKey == ROOT_PARENT_KEY || byId[it.parentKey] == null }
        .sortedBy { it.nameKey }
    roots.forEach { visit(it, 0) }
    entities.sortedBy { it.nameKey }.forEach { if (!visited.contains(it.id)) visit(it, 0) }
    return nodes
}