package com.dunodoge.flowpage.core.library

import com.dunodoge.flowpage.core.database.FolderEntity
import com.dunodoge.flowpage.core.database.ROOT_PARENT_KEY
import com.dunodoge.flowpage.core.model.FolderId
import com.dunodoge.flowpage.core.model.NameKey

/**
 * Pure, side-effect-free deletion-group rules (design D11 / matrix L18 / L24). This is the single
 * source of truth for: which folders a folder-tree delete recycles, which ancestors a single-item
 * restore must bring back, the freed name slot a trashed folder releases, and the same-parent name
 * conflict a restore must surface explicitly. [LibraryWriteCoordinator] reads the committed rows and
 * applies these predicates inside one transaction, so the JVM-tested rules are exactly the production
 * rules (no parallel DAO copy can drift).
 *
 * D11 supersedes foundation B-06: deleting a folder removes its whole subtree into the recycle bin
 * (not "members move to root"), and a trashed folder releases its same-parent name slot so a fresh
 * folder may reuse the name — hence a later restore can hit a conflict that must be resolved explicitly.
 */
internal object DeletionGroupRules {

    /**
     * The live subtree rooted at [rootId]: the root itself plus every live descendant folder, in a
     * breadth-first order. Only live rows are walked, so a folder already trashed in a different
     * delete group is left in that group. Cycle-guarded against corrupt parent loops.
     */
    fun liveSubtree(all: List<FolderEntity>, rootId: FolderId): List<FolderEntity> {
        val live = all.filter { it.deletedAt == null }
        val byId = live.associateBy { it.id }
        val childrenByParent = live.groupBy { it.parentKey }
        val result = ArrayList<FolderEntity>()
        val visited = HashSet<String>()
        val queue = ArrayDeque<String>()
        queue.addLast(rootId.value)
        while (queue.isNotEmpty()) {
            val id = queue.removeFirst()
            if (!visited.add(id)) continue
            val folder = byId[id] ?: continue
            result += folder
            childrenByParent[id].orEmpty().forEach { child -> queue.addLast(child.id) }
        }
        return result
    }

    /**
     * A name key that no live folder can ever produce, written onto a trashed folder to FREE its
     * `(parentKey, nameKey)` unique slot (the raw unique index still spans trashed rows). Restore
     * recomputes the real key from the folder name. Prefixing a NUL sentinel keeps it collision-proof
     * because [NameKey.of] never emits NUL.
     */
    fun freedNameKey(originalNameKey: String, folderId: String): String =
        "\u0000trash:$folderId:".plus(originalNameKey)

    /**
     * Trashed ancestor folder ids that must be restored so a bookmark in [bookmarkFolderId] is visible
     * again. Walks up the parent chain, collecting only folders that are still trashed AND belong to
     * [groupId]; stops at the first live ancestor (already visible) or a folder outside the group /
     * root. Cycle-guarded.
     */
    fun necessaryAncestorIds(
        all: List<FolderEntity>,
        bookmarkFolderId: String?,
        groupId: String,
    ): Set<String> {
        val byId = all.associateBy { it.id }
        val result = LinkedHashSet<String>()
        val visited = HashSet<String>()
        var current = bookmarkFolderId
        while (current != null && visited.add(current)) {
            val folder = byId[current] ?: break
            if (folder.deletedAt == null) break
            if (folder.deletionGroupId != groupId) break
            result += folder.id
            current = if (folder.parentKey == ROOT_PARENT_KEY) null else folder.parentKey
        }
        return result
    }

    /**
     * The effective parent key when restoring [folder]: keep the stored parent if it is root, live, or
     * itself being restored ([liveOrRestoringIds]); otherwise the original parent is gone, so fall back
     * to root (same safe boundary B-06 used for a missing parent). Callers re-check name uniqueness on
     * the effective parent afterwards.
     */
    fun restoreParentKey(folder: FolderEntity, liveOrRestoringIds: Set<String>): String =
        if (folder.parentKey == ROOT_PARENT_KEY || folder.parentKey in liveOrRestoringIds) {
            folder.parentKey
        } else {
            ROOT_PARENT_KEY
        }

    /**
     * Returns the id of a live sibling folder that already occupies the `(parentKey, nameKey)` slot a
     * restore of [folderId] would need, or null when there is no conflict. Only LIVE rows conflict
     * (trashed rows have a freed name key). [parentKey] is the effective restore parent.
     */
    fun liveSiblingConflict(
        all: List<FolderEntity>,
        folderId: String,
        parentKey: String,
        name: String,
    ): String? {
        val liveNameKey = NameKey.of(name)
        return all.firstOrNull {
            it.id != folderId && it.deletedAt == null && it.parentKey == parentKey && it.nameKey == liveNameKey
        }?.id
    }
}