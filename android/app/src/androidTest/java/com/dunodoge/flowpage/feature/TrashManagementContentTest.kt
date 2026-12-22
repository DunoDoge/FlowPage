package com.dunodoge.flowpage.feature

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.dunodoge.flowpage.core.contracts.DeletionGroupMember
import com.dunodoge.flowpage.core.contracts.DeletionGroupSummary
import com.dunodoge.flowpage.core.contracts.RestoreConflict
import com.dunodoge.flowpage.core.contracts.RestoreConflictKind
import com.dunodoge.flowpage.core.model.BookmarkId
import com.dunodoge.flowpage.core.model.DeletionGroupId
import com.dunodoge.flowpage.core.ui.theme.FlowPageTheme
import com.dunodoge.flowpage.feature.collection.RestoreConflictPrompt
import com.dunodoge.flowpage.feature.collection.TrashManagementContent
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Compose tests for the recycle-bin deletion-group management content (L18 / L25), which is reachable from
 * the 回收站 smart view after the organizer page was retired.
 */
@RunWith(AndroidJUnit4::class)
class TrashManagementContentTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    private fun render(
        trashGroups: List<DeletionGroupSummary> = emptyList(),
        expandedGroups: Set<DeletionGroupId> = emptySet(),
        groupMembers: Map<DeletionGroupId, List<DeletionGroupMember>> = emptyMap(),
        restoreConflict: RestoreConflictPrompt? = null,
        onRestoreGroup: (DeletionGroupId) -> Unit = {},
        onRestoreSingle: (DeletionGroupId, BookmarkId) -> Unit = { _, _ -> },
        onRequestEmptyTrash: () -> Unit = {},
    ) {
        composeTestRule.setContent {
            FlowPageTheme {
                TrashManagementContent(
                    trashGroups = trashGroups,
                    expandedGroups = expandedGroups,
                    groupMembers = groupMembers,
                    message = null,
                    purgePrompt = null,
                    emptyTrashPrompt = false,
                    restoreConflict = restoreConflict,
                    onToggleGroup = {},
                    onRestoreSingle = onRestoreSingle,
                    onRestoreGroup = onRestoreGroup,
                    onRequestPurgeGroup = { _, _, _ -> },
                    onConfirmPurgeGroup = {},
                    onDismissPurgeGroup = {},
                    onRequestEmptyTrash = onRequestEmptyTrash,
                    onConfirmEmptyTrash = {},
                    onDismissEmptyTrash = {},
                    onCancelRestoreConflict = {},
                    onRenameConflictAndRetry = { _, _, _ -> },
                )
            }
        }
    }

    @Test
    fun groupCardRendersWithCountsAndRestoreFires() {
        var restored: DeletionGroupId? = null
        render(
            trashGroups = listOf(
                DeletionGroupSummary(DeletionGroupId("g1"), "旧文件夹", folderCount = 2, bookmarkCount = 3),
            ),
            onRestoreGroup = { restored = it },
        )
        composeTestRule.onNodeWithTag("trash.group.g1").assertIsDisplayed()
        composeTestRule.onNodeWithTag("trash.restoreGroup.g1").performClick()
        assertEquals(DeletionGroupId("g1"), restored)
    }

    @Test
    fun expandedGroupShowsMemberSingleRestore() {
        var restored: Pair<DeletionGroupId, BookmarkId>? = null
        render(
            trashGroups = listOf(DeletionGroupSummary(DeletionGroupId("g1"), "旧文件夹", 0, 1)),
            expandedGroups = setOf(DeletionGroupId("g1")),
            groupMembers = mapOf(
                DeletionGroupId("g1") to listOf(DeletionGroupMember(BookmarkId("b1"), "书签一")),
            ),
            onRestoreSingle = { g, b -> restored = g to b },
        )
        composeTestRule.onNodeWithTag("trash.member.b1").assertIsDisplayed()
        composeTestRule.onNodeWithTag("trash.restoreMember.b1").performClick()
        assertEquals(DeletionGroupId("g1") to BookmarkId("b1"), restored)
    }

    @Test
    fun emptyTrashEntryFires() {
        var fired = false
        render(trashGroups = emptyList(), onRequestEmptyTrash = { fired = true })
        composeTestRule.onNodeWithTag("trash.empty").assertIsDisplayed()
        composeTestRule.onNodeWithTag("trash.emptyTrash").performClick()
        assertEquals(true, fired)
    }

    @Test
    fun conflictDialogRenders() {
        val prompt = RestoreConflictPrompt(
            DeletionGroupId("g1"),
            listOf(RestoreConflict(RestoreConflictKind.FOLDER_NAME_CONFLICT, "f1", "旧文件夹")),
        )
        render(trashGroups = emptyList(), restoreConflict = prompt)
        composeTestRule.onNodeWithTag("trash.conflictDialog").assertIsDisplayed()
    }
}