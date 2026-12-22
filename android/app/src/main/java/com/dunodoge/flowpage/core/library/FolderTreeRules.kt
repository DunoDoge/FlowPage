package com.dunodoge.flowpage.core.library

import com.dunodoge.flowpage.core.database.FolderEntity
import com.dunodoge.flowpage.core.database.ROOT_PARENT_KEY
import com.dunodoge.flowpage.core.model.AppErrorCode
import com.dunodoge.flowpage.core.model.FolderId
import com.dunodoge.flowpage.core.model.NameKey
import com.dunodoge.flowpage.core.model.WriterId

/**
 * Pure, side-effect-free folder-hierarchy rules (task 6.2 / matrix L16 / L17).
 *
 * This is the ONE source of truth for same-parent unique names, recursive cycle rejection and the
 * "count includes every descendant" tree number. [LibraryWriteCoordinator] reads the committed folder
 * rows inside its transaction and applies the [FolderMutation] planned here, so the predicate tested
 * by the JVM suites is exactly the production predicate — there is no parallel DAO copy that could drift.
 *
 * Name-conflict detection runs over ALL rows (including soft-deleted folders) because a soft-deleted
 * folder keeps its unique-name slot until purged (B-06). The display tree and its counts use only live
 * rows (see [subtreeBookmarkCounts] and `buildFolderTree`).
 */
internal sealed interface FolderMutation {

    /** A new folder row to insert. */
    data class Insert(val folder: FolderEntity) : FolderMutation

    /** An existing folder row to overwrite (rename / move). */
    data class Update(val folder: FolderEntity) : FolderMutation

    /** The command was rejected; carrying no row guarantees zero tree/member change. */
    data class Reject(val code: AppErrorCode) : FolderMutation
}

internal object FolderTreeRules {

    /** Plans creating [name] under [parentKey]; rejects when a sibling already uses the same nameKey. */
    fun planCreate(
        all: List<FolderEntity>,
        parentKey: String,
        name: String,
        newId: () -> String,
        now: Long,
        writerId: WriterId,
    ): FolderMutation {
        val nameKey = NameKey.of(name)
        if (hasSiblingName(all, parentKey, nameKey, excludeId = null)) {
            return FolderMutation.Reject(AppErrorCode.FOLDER_NAME_CONFLICT)
        }
        return FolderMutation.Insert(
            FolderEntity(
                id = newId(),
                parentKey = parentKey,
                name = name,
                nameKey = nameKey,
                rev = 1,
                modifiedAt = now,
                writerId = writerId.value,
                deletedAt = null,
                purgeAfter = null,
            ),
        )
    }

    /** Plans renaming [folderId]; rejects a same-parent clash (self excluded, so an unchanged name is allowed). */
    fun planRename(
        all: List<FolderEntity>,
        folderId: FolderId,
        newName: String,
        now: Long,
    ): FolderMutation {
        val current = all.firstOrNull { it.id == folderId.value }
            ?: return FolderMutation.Reject(AppErrorCode.LOCAL_WRITE_FAILED)
        val nameKey = NameKey.of(newName)
        if (hasSiblingName(all, current.parentKey, nameKey, excludeId = current.id)) {
            return FolderMutation.Reject(AppErrorCode.FOLDER_NAME_CONFLICT)
        }
        return FolderMutation.Update(
            current.copy(name = newName, nameKey = nameKey, rev = current.rev + 1, modifiedAt = now),
        )
    }

    /**
     * Plans moving [folderId] under [newParentId] (null = root). Rejects a move into itself or any of
     * its descendants as a cycle, and a same-parent clash against the destination's siblings.
     */
    fun planMove(
        all: List<FolderEntity>,
        folderId: FolderId,
        newParentId: FolderId?,
        now: Long,
    ): FolderMutation {
        val current = all.firstOrNull { it.id == folderId.value }
            ?: return FolderMutation.Reject(AppErrorCode.LOCAL_WRITE_FAILED)
        if (newParentId != null &&
            isDescendantOrSelf(all, candidateId = newParentId.value, ancestorId = current.id)
        ) {
            return FolderMutation.Reject(AppErrorCode.FOLDER_CYCLE)
        }
        val newParentKey = newParentId?.value ?: ROOT_PARENT_KEY
        if (hasSiblingName(all, newParentKey, current.nameKey, excludeId = current.id)) {
            return FolderMutation.Reject(AppErrorCode.FOLDER_NAME_CONFLICT)
        }
        return FolderMutation.Update(
            current.copy(parentKey = newParentKey, rev = current.rev + 1, modifiedAt = now),
        )
    }

    /** True when [candidateId] is [ancestorId] itself or lies anywhere below it (walking parents). */
    private fun isDescendantOrSelf(all: List<FolderEntity>, candidateId: String, ancestorId: String): Boolean {
        val byId = all.associateBy { it.id }
        val visited = HashSet<String>()
        var current: String? = candidateId
        while (current != null && visited.add(current)) {
            if (current == ancestorId) return true
            val entity = byId[current] ?: return false
            current = if (entity.parentKey == ROOT_PARENT_KEY) null else entity.parentKey
        }
        return false
    }

    private fun hasSiblingName(
        all: List<FolderEntity>,
        parentKey: String,
        nameKey: String,
        excludeId: String?,
    ): Boolean = all.any { it.parentKey == parentKey && it.nameKey == nameKey && it.id != excludeId }

    /**
     * Bookmark count per folder over its WHOLE subtree (self + all descendants), counting only live
     * folders. [directCounts] maps a folder id to the number of live bookmarks filed DIRECTLY in it.
     * Cycle-guarded so a corrupt parent loop cannot recurse forever.
     */
    fun subtreeBookmarkCounts(
        liveFolders: List<FolderEntity>,
        directCounts: Map<String, Int>,
    ): Map<String, Int> {
        val childrenByParent = liveFolders.groupBy { it.parentKey }
        val memo = HashMap<String, Int>(liveFolders.size)

        fun total(id: String, stack: MutableSet<String>): Int {
            memo[id]?.let { return it }
            if (!stack.add(id)) return 0
            var sum = directCounts[id] ?: 0
            for (child in childrenByParent[id].orEmpty()) sum += total(child.id, stack)
            stack.remove(id)
            memo[id] = sum
            return sum
        }

        liveFolders.forEach { total(it.id, HashSet()) }
        return memo
    }
}