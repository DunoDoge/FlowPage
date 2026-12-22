package com.dunodoge.flowpage.core.library

import com.dunodoge.flowpage.core.database.FolderEntity
import com.dunodoge.flowpage.core.database.ROOT_PARENT_KEY
import com.dunodoge.flowpage.core.model.FolderId
import com.dunodoge.flowpage.core.model.NameKey
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Pure deletion-group rules (task 6.3 / D11 / L18 / L24): subtree collection, freed name slot, the
 * necessary-ancestor set of a single-item restore, effective restore parent, and same-parent conflict
 * detection. These pin the exact production predicate without touching Room.
 */
class DeletionGroupRulesTest {

    private fun folder(
        id: String,
        parentKey: String,
        name: String,
        deletedAt: Long? = null,
        groupId: String? = null,
    ): FolderEntity = FolderEntity(
        id = id,
        parentKey = parentKey,
        name = name,
        nameKey = NameKey.of(name),
        rev = 1,
        modifiedAt = 1L,
        writerId = "w",
        deletedAt = deletedAt,
        purgeAfter = deletedAt?.let { it + 1 },
        deletionGroupId = groupId,
        deletedDirectly = deletedAt != null,
    )

    @Test
    fun liveSubtreeIncludesRootAndAllLiveDescendantsButSkipsTrashed() {
        val all = listOf(
            folder("a", ROOT_PARENT_KEY, "A"),
            folder("b", "a", "B"),
            folder("c", "b", "C"),
            folder("d", "a", "D", deletedAt = 9, groupId = "g0"),
            folder("x", ROOT_PARENT_KEY, "X"),
        )
        val subtree = DeletionGroupRules.liveSubtree(all, FolderId("a")).map { it.id }.toSet()
        // D is already trashed (different group) so it is left where it is; X is unrelated.
        assertEquals(setOf("a", "b", "c"), subtree)
    }

    @Test
    fun liveSubtreeTerminatesOnCorruptCycle() {
        val all = listOf(
            folder("a", "b", "A"),
            folder("b", "a", "B"),
        )
        val subtree = DeletionGroupRules.liveSubtree(all, FolderId("a")).map { it.id }.toSet()
        assertEquals(setOf("a", "b"), subtree)
    }

    @Test
    fun freedNameKeyDiffersFromRealKeyAndIsUniquePerFolder() {
        val original = NameKey.of("Work")
        val freedA = DeletionGroupRules.freedNameKey(original, "a")
        val freedB = DeletionGroupRules.freedNameKey(original, "b")
        assertNotEquals(original, freedA)
        assertNotEquals(freedA, freedB)
        // A fresh folder named "Work" produces the original key, never the freed one -> it never collides.
        assertNotEquals(NameKey.of("Work"), freedA)
    }

    @Test
    fun necessaryAncestorsWalkSameGroupTrashedChainOnly() {
        val all = listOf(
            folder("root", ROOT_PARENT_KEY, "R"),
            folder("a", "root", "A", deletedAt = 5, groupId = "g1"),
            folder("b", "a", "B", deletedAt = 5, groupId = "g1"),
            folder("c", "b", "C", deletedAt = 5, groupId = "g2"), // different group -> stop
        )
        val needed = DeletionGroupRules.necessaryAncestorIds(all, bookmarkFolderId = "c", groupId = "g1")
        // c is in g2 -> not collected and traversal stops there.
        assertTrue(needed.isEmpty())

        val needed2 = DeletionGroupRules.necessaryAncestorIds(all, bookmarkFolderId = "b", groupId = "g1")
        assertEquals(setOf("b", "a"), needed2) // stops at live "root"
    }

    @Test
    fun necessaryAncestorsEmptyForRootOrLiveFolder() {
        val all = listOf(folder("live", ROOT_PARENT_KEY, "L"))
        assertTrue(DeletionGroupRules.necessaryAncestorIds(all, "live", "g1").isEmpty())
        assertTrue(DeletionGroupRules.necessaryAncestorIds(all, null, "g1").isEmpty())
    }

    @Test
    fun restoreParentKeepsRootLiveOrRestoringAndFallsBackToRootOtherwise() {
        val root = folder("r", ROOT_PARENT_KEY, "R")
        val child = folder("c", "p", "C", deletedAt = 1, groupId = "g")
        assertEquals(ROOT_PARENT_KEY, DeletionGroupRules.restoreParentKey(root, emptySet()))
        // Parent p is being restored -> keep "p".
        assertEquals("p", DeletionGroupRules.restoreParentKey(child, setOf("p")))
        // Parent p is live -> keep "p".
        assertEquals("p", DeletionGroupRules.restoreParentKey(child, setOf("p", "x")))
        // Parent p is gone (not live, not restoring) -> fall back to root.
        assertEquals(ROOT_PARENT_KEY, DeletionGroupRules.restoreParentKey(child, setOf("x")))
    }

    @Test
    fun liveSiblingConflictOnlyMatchesLiveSameParentSameNameExcludingSelf() {
        val all = listOf(
            folder("old", "p", "Work", deletedAt = 1, groupId = "g"), // trashed -> does not conflict
            folder("live", "p", "Work"),
            folder("self", "p", "Other"),
        )
        assertEquals(
            "live",
            DeletionGroupRules.liveSiblingConflict(all, folderId = "self", parentKey = "p", name = "Work"),
        )
        // Named "Other": only self shares it -> no conflict.
        assertNull(DeletionGroupRules.liveSiblingConflict(all, folderId = "self", parentKey = "p", name = "Other"))
    }
}