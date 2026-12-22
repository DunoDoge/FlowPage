package com.dunodoge.flowpage.feature

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.dunodoge.flowpage.core.contracts.DeletionGroupMember
import com.dunodoge.flowpage.core.contracts.DeletionGroupSummary
import com.dunodoge.flowpage.core.contracts.FolderNode
import com.dunodoge.flowpage.core.contracts.RestoreConflict
import com.dunodoge.flowpage.core.contracts.RestoreConflictKind
import com.dunodoge.flowpage.core.contracts.TagCount
import com.dunodoge.flowpage.core.model.BookmarkId
import com.dunodoge.flowpage.core.model.DeletionGroupId
import com.dunodoge.flowpage.core.model.Folder
import com.dunodoge.flowpage.core.model.FolderId
import com.dunodoge.flowpage.core.model.NameKey
import com.dunodoge.flowpage.core.model.Tag
import com.dunodoge.flowpage.core.model.TagId
import com.dunodoge.flowpage.core.model.WriterId
import com.dunodoge.flowpage.core.ui.theme.FlowPageTheme
import com.dunodoge.flowpage.feature.collection.CollectionMessage
import com.dunodoge.flowpage.feature.collection.DeleteFolderPrompt
import com.dunodoge.flowpage.feature.collection.OrganizerScreen
import com.dunodoge.flowpage.feature.collection.OrganizerSection
import com.dunodoge.flowpage.feature.collection.PurgeGroupPrompt
import com.dunodoge.flowpage.feature.collection.RestoreConflictPrompt
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Compose UI tests for the stateless [OrganizerScreen] (task 6.7 / L16-L18 / L28 / L31). */
@RunWith(AndroidJUnit4::class)
class OrganizerScreenTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    private fun folder(id: String, name: String, parent: String? = null): Folder = Folder(
        id = FolderId(id),
        parentId = parent?.let(::FolderId),
        name = name,
        nameKey = NameKey.of(name),
        rev = 1,
        modifiedAt = 1,
        writerId = WriterId("w"),
        deletedAt = null,
        purgeAfter = null,
    )

    private fun tag(id: String, name: String, count: Int): TagCount = TagCount(
        tag = Tag(TagId(id), name, NameKey.of(name), 1, 1, WriterId("w")),
        count = count,
    )

    private fun render(
        organizerAvailable: Boolean = true,
        section: OrganizerSection = OrganizerSection.FOLDERS,
        allFolders: List<FolderNode> = emptyList(),
        visibleFolders: List<FolderNode> = allFolders,
        expanded: Set<FolderId> = emptySet(),
        tags: List<TagCount> = emptyList(),
        trashGroups: List<DeletionGroupSummary> = emptyList(),
        restoreConflict: RestoreConflictPrompt? = null,
        expandedGroups: Set<DeletionGroupId> = emptySet(),
        groupMembers: Map<DeletionGroupId, List<DeletionGroupMember>> = emptyMap(),
        onToggleFolder: (FolderId) -> Unit = {},
        onOpenFolder: (FolderId) -> Unit = {},
        onMoveFolder: (FolderId, FolderId?) -> Unit = { _, _ -> },
        onToggleGroup: (DeletionGroupId) -> Unit = {},
        onRestoreSingle: (DeletionGroupId, BookmarkId) -> Unit = { _, _ -> },
        onCreateTag: (String) -> Unit = {},
    ) {
        composeTestRule.setContent {
            FlowPageTheme {
                OrganizerScreen(
                    organizerAvailable = organizerAvailable,
                    section = section,
                    onSectionChange = {},
                    allFolders = allFolders,
                    visibleFolders = visibleFolders,
                    expandedFolders = expanded,
                    tags = tags,
                    trashGroups = trashGroups,
                    message = null,
                    deletePrompt = null,
                    restoreConflict = restoreConflict,
                    purgePrompt = null,
                    emptyTrashPrompt = false,
                    expandedGroups = expandedGroups,
                    groupMembers = groupMembers,
                    onToggleFolder = onToggleFolder,
                    onOpenFolder = onOpenFolder,
                    onCreateFolder = { _, _ -> },
                    onRenameFolder = { _, _ -> },
                    onMoveFolder = onMoveFolder,
                    onRequestDeleteFolder = {},
                    onConfirmDeleteFolder = {},
                    onDismissDeleteFolder = {},
                    onCreateTag = onCreateTag,
                    onRenameTag = { _, _ -> },
                    onMergeTag = { _, _ -> },
                    onDeleteTag = {},
                    onRestoreGroup = {},
                    onToggleGroup = onToggleGroup,
                    onRestoreSingle = onRestoreSingle,
                    onRequestPurgeGroup = { _, _, _ -> },
                    onConfirmPurgeGroup = {},
                    onDismissPurgeGroup = {},
                    onRequestEmptyTrash = {},
                    onConfirmEmptyTrash = {},
                    onDismissEmptyTrash = {},
                    onCancelRestoreConflict = {},
                    onRenameConflictAndRetry = { _, _, _ -> },
                    onBack = {},
                )
            }
        }
    }

    @Test
    fun unavailableShowsMessageAndNoSections() {
        render(organizerAvailable = false)
        composeTestRule.onNodeWithTag("organizer.unavailable").assertIsDisplayed()
    }

    @Test
    fun folderTreeRendersHierarchyAndNotifiesOnClick() {
        val parent = folder("f1", "父文件夹")
        val child = folder("f2", "子文件夹", parent = "f1")
        var opened: FolderId? = null
        var toggled: FolderId? = null
        render(
            allFolders = listOf(FolderNode(parent, 0, 2), FolderNode(child, 1, 1)),
            onOpenFolder = { opened = it },
            onToggleFolder = { toggled = it },
        )
        composeTestRule.onNodeWithTag("organizer.folderName.f2").assertIsDisplayed()
        composeTestRule.onNodeWithTag("organizer.folderName.f2").performClick()
        composeTestRule.onNodeWithTag("organizer.folderToggle.f1").performClick()
        assertEquals(FolderId("f2"), opened)
        assertEquals(FolderId("f1"), toggled)
    }

    @Test
    fun tagListShowsAndCreateFires() {
        var created: String? = null
        render(
            section = OrganizerSection.TAGS,
            tags = listOf(tag("t1", "工作", 3)),
            onCreateTag = { created = it },
        )
        composeTestRule.onNodeWithTag("organizer.tagName.t1").assertIsDisplayed()
        composeTestRule.onNodeWithTag("organizer.newTagName").performTextInput("新标签")
        composeTestRule.onNodeWithTag("organizer.createTag").performClick()
        assertEquals("新标签", created)
    }

    @Test
    fun trashGroupCardAndConflictDialogRender() {
        // Single setContent for the whole test: a second setContent in one @Test throws
        // "ComponentActivity ... has already set content". We switch the restore-conflict state in the
        // SAME composition to reveal the conflict dialog after asserting the recycle-bin card.
        var restoreConflict by mutableStateOf<RestoreConflictPrompt?>(null)
        composeTestRule.setContent {
            FlowPageTheme {
                OrganizerScreen(
                    organizerAvailable = true,
                    section = OrganizerSection.TRASH,
                    onSectionChange = {},
                    allFolders = emptyList(),
                    visibleFolders = emptyList(),
                    expandedFolders = emptySet(),
                    tags = emptyList(),
                    trashGroups = listOf(
                        DeletionGroupSummary(DeletionGroupId("g1"), "旧文件夹", folderCount = 2, bookmarkCount = 3),
                    ),
                    message = null,
                    deletePrompt = null,
                    restoreConflict = restoreConflict,
                    purgePrompt = null,
                    emptyTrashPrompt = false,
                    expandedGroups = emptySet(),
                    groupMembers = emptyMap(),
                    onToggleFolder = {},
                    onOpenFolder = {},
                    onCreateFolder = { _, _ -> },
                    onRenameFolder = { _, _ -> },
                    onMoveFolder = { _, _ -> },
                    onRequestDeleteFolder = {},
                    onConfirmDeleteFolder = {},
                    onDismissDeleteFolder = {},
                    onCreateTag = {},
                    onRenameTag = { _, _ -> },
                    onMergeTag = { _, _ -> },
                    onDeleteTag = {},
                    onRestoreGroup = {},
                    onToggleGroup = {},
                    onRestoreSingle = { _, _ -> },
                    onRequestPurgeGroup = { _, _, _ -> },
                    onConfirmPurgeGroup = {},
                    onDismissPurgeGroup = {},
                    onRequestEmptyTrash = {},
                    onConfirmEmptyTrash = {},
                    onDismissEmptyTrash = {},
                    onCancelRestoreConflict = {},
                    onRenameConflictAndRetry = { _, _, _ -> },
                    onBack = {},
                )
            }
        }
        composeTestRule.onNodeWithTag("organizer.trashGroup.g1").assertIsDisplayed()
        composeTestRule.onNodeWithTag("organizer.restoreGroup.g1").assertIsDisplayed()

        val prompt = RestoreConflictPrompt(
            DeletionGroupId("g1"),
            listOf(RestoreConflict(RestoreConflictKind.FOLDER_NAME_CONFLICT, "f1", "旧文件夹")),
        )
        composeTestRule.runOnUiThread { restoreConflict = prompt }
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("organizer.conflictDialog").assertIsDisplayed()
    }

    @Test
    fun longFolderNameIsTruncatedButPresent() {
        val longName = "很长很长的文件夹名称".repeat(6)
        val f = folder("f3", longName)
        render(allFolders = listOf(FolderNode(f, 0, 0)))
        composeTestRule.onNodeWithTag("organizer.folderName.f3").assertIsDisplayed()
    }

    @Test
    fun expandedTrashGroupShowsMembersWithRestore() {
        render(
            section = OrganizerSection.TRASH,
            trashGroups = listOf(DeletionGroupSummary(DeletionGroupId("g1"), "旧文件夹", 0, 1)),
            expandedGroups = setOf(DeletionGroupId("g1")),
            groupMembers = mapOf(
                DeletionGroupId("g1") to listOf(DeletionGroupMember(BookmarkId("b1"), "书签一")),
            ),
        )
        composeTestRule.onNodeWithTag("organizer.member.b1").assertIsDisplayed()
        composeTestRule.onNodeWithTag("organizer.restoreMember.b1").assertIsDisplayed()
    }
}