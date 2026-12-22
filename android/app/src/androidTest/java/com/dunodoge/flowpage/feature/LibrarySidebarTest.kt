package com.dunodoge.flowpage.feature

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.geometry.Offset
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.dunodoge.flowpage.core.contracts.FolderNode
import com.dunodoge.flowpage.core.contracts.LibraryFilter
import com.dunodoge.flowpage.core.contracts.LibraryViewCounts
import com.dunodoge.flowpage.core.contracts.TagCount
import com.dunodoge.flowpage.core.model.Folder
import com.dunodoge.flowpage.core.model.FolderId
import com.dunodoge.flowpage.core.model.NameKey
import com.dunodoge.flowpage.core.model.Tag
import com.dunodoge.flowpage.core.model.TagId
import com.dunodoge.flowpage.core.model.WriterId
import com.dunodoge.flowpage.core.ui.theme.FlowPageTheme
import com.dunodoge.flowpage.feature.collection.components.LibrarySidebar
import com.dunodoge.flowpage.feature.collection.components.LibrarySidebarHost
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Compose tests for the library sidebar (product IA): smart views, folder tree and tag filtering. */
@RunWith(AndroidJUnit4::class)
class LibrarySidebarTest {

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

    private fun renderSidebar(
        activeFilter: LibraryFilter = LibraryFilter.ALL,
        allFolders: List<FolderNode> = emptyList(),
        visibleFolders: List<FolderNode> = allFolders,
        tags: List<TagCount> = emptyList(),
        onFilterSelect: (LibraryFilter) -> Unit = {},
        onFolderOpen: (FolderId) -> Unit = {},
        onToggleFolder: (FolderId) -> Unit = {},
        onCreateFolder: (String, FolderId?) -> Unit = { _, _ -> },
        onRenameFolder: (FolderId, String) -> Unit = { _, _ -> },
        onTagSelect: (TagId) -> Unit = {},
    ) {
        composeTestRule.setContent {
            FlowPageTheme {
                LibrarySidebar(
                    activeFilter = activeFilter,
                    viewCounts = LibraryViewCounts(all = 10, unread = 3, starred = 2, archived = 1, trash = 4),
                    activeTagId = null,
                    activeFolderId = null,
                    folders = visibleFolders,
                    allFolders = allFolders,
                    expandedFolders = emptySet(),
                    tags = tags,
                    onFilterSelect = onFilterSelect,
                    onFolderOpen = onFolderOpen,
                    onToggleFolder = onToggleFolder,
                    onCreateFolder = onCreateFolder,
                    onRenameFolder = onRenameFolder,
                    onMoveFolder = { _, _ -> },
                    onDeleteFolder = {},
                    onTagSelect = onTagSelect,
                )
            }
        }
    }

    @Test
    fun smartViewRowsRenderAndFilterOnClick() {
        var picked: LibraryFilter? = null
        renderSidebar(onFilterSelect = { picked = it })
        composeTestRule.onNodeWithTag("sidebar.smartView.ALL").assertIsDisplayed()
        composeTestRule.onNodeWithTag("sidebar.smartView.TRASH").assertIsDisplayed()
        composeTestRule.onNodeWithTag("sidebar.smartView.UNREAD").performClick()
        assertEquals(LibraryFilter.UNREAD, picked)
    }

    @Test
    fun folderTreeRendersHierarchyAndOpenNotifies() {
        val parent = folder("f1", "父文件夹")
        val child = folder("f2", "子文件夹", parent = "f1")
        var opened: FolderId? = null
        var toggled: FolderId? = null
        renderSidebar(
            allFolders = listOf(FolderNode(parent, 0, 2), FolderNode(child, 1, 1)),
            onFolderOpen = { opened = it },
            onToggleFolder = { toggled = it },
        )
        composeTestRule.onNodeWithTag("sidebar.folderName.f2").assertIsDisplayed()
        composeTestRule.onNodeWithTag("sidebar.folderName.f2").performClick()
        composeTestRule.onNodeWithTag("sidebar.folderToggle.f1").performClick()
        assertEquals(FolderId("f2"), opened)
        assertEquals(FolderId("f1"), toggled)
    }

    @Test
    fun folderMenuCreatesSubfolderUnderParent() {
        val parent = folder("f1", "父文件夹")
        var created: Pair<String, FolderId?>? = null
        renderSidebar(
            allFolders = listOf(FolderNode(parent, 0, 0)),
            onCreateFolder = { name, pid -> created = name to pid },
        )
        composeTestRule.onNodeWithTag("sidebar.folderMenu.f1").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("sidebar.folderNewSub.f1").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("sidebar.createFolderName").performTextInput("子目录")
        composeTestRule.onNodeWithTag("sidebar.createFolderConfirm").performClick()
        assertEquals("子目录" to FolderId("f1"), created)
    }

    @Test
    fun tagRowRendersAndFiltersOnClick() {
        var picked: TagId? = null
        renderSidebar(tags = listOf(tag("t1", "工作", 3)), onTagSelect = { picked = it })
        composeTestRule.onNodeWithTag("sidebar.tag.t1").assertIsDisplayed()
        composeTestRule.onNodeWithTag("sidebar.tag.t1").performClick()
        assertEquals(TagId("t1"), picked)
    }

    @Test
    fun drawerHostShowsDrawerAndClosesOnScrim() {
        var closed = false
        composeTestRule.setContent {
            FlowPageTheme {
                LibrarySidebarHost(
                    isWide = false,
                    dockedOpen = false,
                    drawerOpen = true,
                    onCloseDrawer = { closed = true },
                    sidebar = {
                        LibrarySidebar(
                            activeFilter = LibraryFilter.ALL,
                            viewCounts = null,
                            activeTagId = null,
                            activeFolderId = null,
                            folders = emptyList(),
                            allFolders = emptyList(),
                            expandedFolders = emptySet(),
                            tags = emptyList(),
                            onFilterSelect = {},
                            onFolderOpen = {},
                            onToggleFolder = {},
                            onCreateFolder = { _, _ -> },
                            onRenameFolder = { _, _ -> },
                            onMoveFolder = { _, _ -> },
                            onDeleteFolder = {},
                            onTagSelect = {},
                        )
                    },
                    content = {},
                )
            }
        }
        composeTestRule.onNodeWithTag("sidebar.drawer").assertIsDisplayed()
        composeTestRule.onNodeWithTag("sidebar.scrim").performTouchInput {
            click(Offset(width * 0.9f, height * 0.5f))
        }
        assertTrue(closed)
    }

    @Test
    fun railHostShowsRailWhenOpen() {
        composeTestRule.setContent {
            FlowPageTheme {
                LibrarySidebarHost(
                    isWide = true,
                    dockedOpen = true,
                    drawerOpen = false,
                    onCloseDrawer = {},
                    sidebar = {},
                    content = {},
                )
            }
        }
        composeTestRule.onNodeWithTag("sidebar.rail").assertIsDisplayed()
    }

    @Test
    fun railHostHidesRailWhenCollapsed() {
        composeTestRule.setContent {
            FlowPageTheme {
                LibrarySidebarHost(
                    isWide = true,
                    dockedOpen = false,
                    drawerOpen = false,
                    onCloseDrawer = {},
                    sidebar = {},
                    content = { Box(modifier = Modifier.fillMaxSize().testTag("content.marker")) },
                )
            }
        }
        composeTestRule.onNodeWithTag("sidebar.rail").assertDoesNotExist()
        composeTestRule.onNodeWithTag("content.marker").assertIsDisplayed()
    }

    @Test
    fun longFolderNameIsTruncatedInListButFullInRenameDialog() {
        val longName = "很长很长的文件夹名称".repeat(6)
        renderSidebar(allFolders = listOf(FolderNode(folder("f1", longName), 0, 0)))
        // L28: the list row stays a single line (truncated) yet remains present.
        composeTestRule.onNodeWithTag("sidebar.folderName.f1").assertIsDisplayed()
        // L28: the rename dialog prefills the FULL name so a long name stays fully readable/editable.
        composeTestRule.onNodeWithTag("sidebar.folderMenu.f1").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("sidebar.folderRename.f1").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("sidebar.renameFolderName").assertTextEquals(longName)
    }
}