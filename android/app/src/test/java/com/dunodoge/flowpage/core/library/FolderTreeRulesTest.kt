package com.dunodoge.flowpage.core.library

import com.dunodoge.flowpage.core.database.FolderEntity
import com.dunodoge.flowpage.core.database.ROOT_PARENT_KEY
import com.dunodoge.flowpage.core.model.AppErrorCode
import com.dunodoge.flowpage.core.model.FolderId
import com.dunodoge.flowpage.core.model.NameKey
import com.dunodoge.flowpage.core.model.WriterId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Pure folder-hierarchy rules (task 6.2 / L16 / L17): same-parent uniqueness, recursive cycle
 * rejection, and whole-subtree counts, all decided without touching Room so the exact production
 * predicate is pinned here.
 */
class FolderTreeRulesTest {

    private val writer = WriterId("w")

    private fun folder(id: String, parentKey: String, name: String): FolderEntity = FolderEntity(
        id = id,
        parentKey = parentKey,
        name = name,
        nameKey = NameKey.of(name),
        rev = 1,
        modifiedAt = 1L,
        writerId = "w",
        deletedAt = null,
        purgeAfter = null,
    )

    // --- create: same-parent unique ---------------------------------------------------------------

    @Test
    fun createRejectsSiblingNameIgnoringCaseAndWhitespace() {
        val all = listOf(folder("a", ROOT_PARENT_KEY, "Work"))
        val plan = FolderTreeRules.planCreate(all, ROOT_PARENT_KEY, "  WORK  ", { "new" }, now = 2L, writerId = writer)
        assertEquals(FolderMutation.Reject(AppErrorCode.FOLDER_NAME_CONFLICT), plan)
    }

    @Test
    fun createAllowsSameNameUnderDifferentParent() {
        val all = listOf(folder("a", ROOT_PARENT_KEY, "Work"))
        val plan = FolderTreeRules.planCreate(all, "a", "Work", { "new" }, now = 2L, writerId = writer)
        assertTrue(plan is FolderMutation.Insert)
        val inserted = (plan as FolderMutation.Insert).folder
        assertEquals("new", inserted.id)
        assertEquals("a", inserted.parentKey)
        assertEquals(NameKey.of("Work"), inserted.nameKey)
        assertEquals(1L, inserted.rev)
    }

    // --- rename: same-parent unique, self excluded ------------------------------------------------

    @Test
    fun renameRejectsSiblingName() {
        val all = listOf(
            folder("a", ROOT_PARENT_KEY, "Work"),
            folder("b", ROOT_PARENT_KEY, "Home"),
        )
        val plan = FolderTreeRules.planRename(all, FolderId("b"), "work", now = 2L)
        assertEquals(FolderMutation.Reject(AppErrorCode.FOLDER_NAME_CONFLICT), plan)
    }

    @Test
    fun renameToItsOwnNameIsAllowedAndBumpsRev() {
        val all = listOf(folder("a", ROOT_PARENT_KEY, "Work"))
        val plan = FolderTreeRules.planRename(all, FolderId("a"), "WORK", now = 2L)
        assertTrue(plan is FolderMutation.Update)
        val updated = (plan as FolderMutation.Update).folder
        assertEquals("WORK", updated.name)
        assertEquals(2L, updated.rev)
    }

    @Test
    fun renameMissingFolderIsRejected() {
        val plan = FolderTreeRules.planRename(emptyList(), FolderId("ghost"), "X", now = 2L)
        assertEquals(FolderMutation.Reject(AppErrorCode.LOCAL_WRITE_FAILED), plan)
    }

    // --- move: recursive cycle & same-parent unique -----------------------------------------------

    @Test
    fun moveIntoItselfIsRejectedAsCycle() {
        val all = listOf(folder("a", ROOT_PARENT_KEY, "A"))
        val plan = FolderTreeRules.planMove(all, FolderId("a"), FolderId("a"), now = 2L)
        assertEquals(FolderMutation.Reject(AppErrorCode.FOLDER_CYCLE), plan)
    }

    @Test
    fun moveIntoDeepDescendantIsRejectedAsCycle() {
        val all = listOf(
            folder("a", ROOT_PARENT_KEY, "A"),
            folder("b", "a", "B"),
            folder("c", "b", "C"),
        )
        val plan = FolderTreeRules.planMove(all, FolderId("a"), FolderId("c"), now = 2L)
        assertEquals(FolderMutation.Reject(AppErrorCode.FOLDER_CYCLE), plan)
    }

    @Test
    fun moveToParentWithSiblingNameClashIsRejected() {
        val all = listOf(
            folder("p", ROOT_PARENT_KEY, "P"),
            folder("x1", "p", "X"),
            folder("a", ROOT_PARENT_KEY, "X"),
        )
        val plan = FolderTreeRules.planMove(all, FolderId("a"), FolderId("p"), now = 2L)
        assertEquals(FolderMutation.Reject(AppErrorCode.FOLDER_NAME_CONFLICT), plan)
    }

    @Test
    fun validMoveReparentsOnlyTheTargetFolderAndLeavesTheRestUntouched() {
        val all = listOf(
            folder("p", ROOT_PARENT_KEY, "P"),
            folder("a", ROOT_PARENT_KEY, "A"),
        )
        val plan = FolderTreeRules.planMove(all, FolderId("a"), FolderId("p"), now = 5L)
        assertTrue(plan is FolderMutation.Update)
        val updated = (plan as FolderMutation.Update).folder
        assertEquals("a", updated.id)
        assertEquals("p", updated.parentKey)
        assertEquals(2L, updated.rev)
        // 成员/其他文件夹保持不变：计划只描述被移动的那个实体，输入列表原样不变。
        assertEquals(2, all.size)
        assertEquals(ROOT_PARENT_KEY, all.first { it.id == "p" }.parentKey)
        assertEquals(1L, all.first { it.id == "p" }.rev)
    }

    @Test
    fun rejectionsCarryNoRowWhichGuaranteesZeroChanges() {
        val all = listOf(folder("a", ROOT_PARENT_KEY, "A"), folder("b", "a", "B"))
        val createClash = FolderTreeRules.planCreate(all, ROOT_PARENT_KEY, "a", { "n" }, 2L, writer)
        val cycle = FolderTreeRules.planMove(all, FolderId("a"), FolderId("b"), 2L)
        assertTrue(createClash is FolderMutation.Reject)
        assertTrue(cycle is FolderMutation.Reject)
    }

    // --- whole-subtree counts (L16) ---------------------------------------------------------------

    @Test
    fun parentCountIsDirectPlusChildPerSpecExample() {
        // 父直属三条 + 子五条 -> 父节点计数为八（规格 L16 场景）。
        val all = listOf(folder("p", ROOT_PARENT_KEY, "P"), folder("c", "p", "C"))
        val counts = FolderTreeRules.subtreeBookmarkCounts(all, mapOf("p" to 3, "c" to 5))
        assertEquals(8, counts["p"])
        assertEquals(5, counts["c"])
    }

    @Test
    fun subtreeCountsIncludeEveryDescendantLevel() {
        val all = listOf(
            folder("a", ROOT_PARENT_KEY, "A"),
            folder("b", "a", "B"),
            folder("c", "b", "C"),
            folder("d", ROOT_PARENT_KEY, "D"),
        )
        val counts = FolderTreeRules.subtreeBookmarkCounts(all, mapOf("a" to 3, "b" to 5, "c" to 2, "d" to 1))
        assertEquals(3 + 5 + 2, counts["a"])
        assertEquals(5 + 2, counts["b"])
        assertEquals(2, counts["c"])
        assertEquals(1, counts["d"])
    }

    @Test
    fun subtreeCountsTerminateOnCorruptCycle() {
        // 仅防御性：损坏数据形成 a<->b 非根环时也必须收敛，不得无限递归。
        val counts = FolderTreeRules.subtreeBookmarkCounts(
            listOf(folder("a", "b", "A"), folder("b", "a", "B")),
            mapOf("a" to 1, "b" to 2),
        )
        assertEquals(2, counts.size)
        assertTrue(counts.values.all { it >= 0 })
    }
}