package com.dunodoge.flowpage.feature.collection.components

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.dunodoge.flowpage.core.contracts.FolderNode
import com.dunodoge.flowpage.core.contracts.LibraryFilter
import com.dunodoge.flowpage.core.contracts.LibraryViewCounts
import com.dunodoge.flowpage.core.contracts.TagCount
import com.dunodoge.flowpage.core.model.FolderId
import com.dunodoge.flowpage.core.model.TagId
import com.dunodoge.flowpage.core.ui.component.AppTextButton
import com.dunodoge.flowpage.core.ui.theme.AppTheme
import com.dunodoge.flowpage.feature.collection.smartViewEntries

/** Rail / drawer widths per the product IA. The rail is a fixed column that pushes the content area. */
private val RAIL_WIDTH = 280.dp
private val DRAWER_WIDTH = 300.dp
private val FOLDER_INDENT = 16.dp

/**
 * Library sidebar shared by the narrow modal drawer and the wide docked rail (product IA).
 *
 * Three stacked groups, each a projection of an existing data flow — no parallel query:
 *  - 智能视图: writes the collection smart view filter ([onFilterSelect]).
 *  - 文件夹树: hierarchical rows with subtree counts; opening a folder filters the list to its DIRECT
 *    bookmarks ([onFolderOpen]); each row exposes an overflow menu for new-subfolder / rename / move /
 *    delete ([onCreateFolder]/[onRenameFolder]/[onMoveFolder]/[onDeleteFolder]).
 *  - 标签: the tag list with live counts; a tap writes the tag filter ([onTagSelect]).
 *
 * Folder/tag management here reuses the organizer ViewModel's data + write commands; the sidebar itself
 * owns only transient dialog state.
 */
@Composable
fun LibrarySidebar(
    activeFilter: LibraryFilter,
    viewCounts: LibraryViewCounts?,
    activeTagId: TagId?,
    activeFolderId: FolderId?,
    folders: List<FolderNode>,
    allFolders: List<FolderNode>,
    expandedFolders: Set<FolderId>,
    tags: List<TagCount>,
    onFilterSelect: (LibraryFilter) -> Unit,
    onFolderOpen: (FolderId) -> Unit,
    onToggleFolder: (FolderId) -> Unit,
    onCreateFolder: (String, FolderId?) -> Unit,
    onRenameFolder: (FolderId, String) -> Unit,
    onMoveFolder: (FolderId, FolderId?) -> Unit,
    onDeleteFolder: (FolderId) -> Unit,
    onTagSelect: (TagId) -> Unit,
    modifier: Modifier = Modifier,
) {
    // Transient dialog state for the folder-row overflow menu.
    var createParent by remember { mutableStateOf<FolderNode?>(null) }
    var createRoot by remember { mutableStateOf(false) }
    var renameTarget by remember { mutableStateOf<FolderNode?>(null) }
    var moveTarget by remember { mutableStateOf<FolderNode?>(null) }
    var deleteTarget by remember { mutableStateOf<FolderNode?>(null) }

    Column(
        modifier = modifier
            .fillMaxHeight()
            .verticalScroll(rememberScrollState())
            .padding(vertical = AppTheme.spacing.md),
    ) {
        SectionHeader(title = "智能视图", testTag = "sidebar.section.smart")
        smartViewEntries(viewCounts).forEach { entry ->
            SmartViewRow(
                label = entry.label,
                count = entry.count,
                selected = activeFilter == entry.filter,
                testTag = "sidebar.smartView.${entry.filter.name}",
                onClick = { onFilterSelect(entry.filter) },
            )
        }

        HorizontalDivider(color = AppTheme.colors.border, modifier = Modifier.padding(vertical = AppTheme.spacing.sm))
        SectionHeader(
            title = "文件夹",
            testTag = "sidebar.section.folders",
            trailing = {
                AppTextButton(
                    text = "新建",
                    onClick = { createRoot = true },
                    modifier = Modifier.testTag("sidebar.newRootFolder"),
                )
            },
        )
        if (folders.isEmpty()) {
            MutedHint("暂无文件夹", "sidebar.foldersEmpty")
        }
        folders.forEach { node ->
            val id = node.folder.id
            val hasChildren = allFolders.any { it.folder.parentId == id }
            FolderRow(
                node = node,
                hasChildren = hasChildren,
                expanded = id in expandedFolders,
                selected = activeFolderId == id,
                onToggle = { onToggleFolder(id) },
                onOpen = { onFolderOpen(id) },
                onNewSubfolder = { createParent = node },
                onRename = { renameTarget = node },
                onMove = { moveTarget = node },
                onDelete = { deleteTarget = node },
            )
        }

        if (tags.isNotEmpty()) {
            HorizontalDivider(color = AppTheme.colors.border, modifier = Modifier.padding(vertical = AppTheme.spacing.sm))
            SectionHeader(title = "标签", testTag = "sidebar.section.tags")
            tags.forEach { row ->
                TagRow(
                    row = row,
                    selected = activeTagId == row.tag.id,
                    onClick = { onTagSelect(row.tag.id) },
                )
            }
        }
    }


    if (createRoot || createParent != null) {
        CreateFolderDialog(
            parentLabel = createParent?.folder?.name,
            onDismiss = { createRoot = false; createParent = null },
            onConfirm = { name ->
                onCreateFolder(name, createParent?.folder?.id)
                createRoot = false
                createParent = null
            },
        )
    }

    renameTarget?.let { target ->
        RenameFolderDialog(
            current = target.folder.name,
            onDismiss = { renameTarget = null },
            onConfirm = { name ->
                onRenameFolder(target.folder.id, name)
                renameTarget = null
            },
        )
    }

    moveTarget?.let { target ->
        MoveFolderDialog(
            moving = target,
            candidates = allFolders.filter { it.folder.id != target.folder.id },
            onDismiss = { moveTarget = null },
            onConfirm = { parentId ->
                onMoveFolder(target.folder.id, parentId)
                moveTarget = null
            },
        )
    }

    deleteTarget?.let { target ->
        AlertDialog(
            onDismissRequest = { deleteTarget = null },
            title = { Text("移入回收站") },
            text = {
                Text("将把「${target.folder.name}」及其子树（约 ${target.subtreeBookmarkCount} 条书签）移入回收站。")
            },
            confirmButton = {
                AppTextButton(
                    text = "删除",
                    onClick = { onDeleteFolder(target.folder.id); deleteTarget = null },
                    modifier = Modifier.testTag("sidebar.deleteFolderConfirm"),
                )
            },
            dismissButton = {
                AppTextButton(text = "取消", onClick = { deleteTarget = null })
            },
        )
    }
}

/**
 * Hosts the sidebar around the collection content, switching between the wide docked rail (left column
 * that pushes the content, [dockedOpen] collapses it away) and the narrow modal drawer ([drawerOpen] +
 * scrim over the content).
 */
@Composable
fun LibrarySidebarHost(
    isWide: Boolean,
    dockedOpen: Boolean,
    drawerOpen: Boolean,
    onCloseDrawer: () -> Unit,
    sidebar: @Composable () -> Unit,
    content: @Composable () -> Unit,
) {
    if (isWide) {
        Row(modifier = Modifier.fillMaxSize()) {
            if (dockedOpen) {
                Box(
                    modifier = Modifier
                        .width(RAIL_WIDTH)
                        .fillMaxHeight()
                        .background(AppTheme.colors.surfaceAlt)
                        .testTag("sidebar.rail"),
                ) {
                    sidebar()
                }
            }
            Box(modifier = Modifier.weight(1f).fillMaxHeight()) {
                content()
            }
        }
    } else {
        Box(modifier = Modifier.fillMaxSize()) {
            content()
            if (drawerOpen) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(AppTheme.colors.overlayScrim)
                        .clickable(onClick = onCloseDrawer)
                        .testTag("sidebar.scrim"),
                )
                Box(
                    modifier = Modifier
                        .width(DRAWER_WIDTH)
                        .fillMaxHeight()
                        .background(AppTheme.colors.surfaceAlt)
                        .testTag("sidebar.drawer"),
                ) {
                    sidebar()
                }
            }
        }
    }
}

@Composable
private fun SectionHeader(
    title: String,
    testTag: String,
    trailing: @Composable (() -> Unit)? = null,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 40.dp)
            .padding(start = AppTheme.spacing.lg, end = AppTheme.spacing.sm)
            .testTag(testTag),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = title,
            style = AppTheme.typography.labelLarge,
            color = AppTheme.colors.contentSecondary,
            modifier = Modifier.weight(1f),
        )
        trailing?.invoke()
    }
}

@Composable
private fun SmartViewRow(
    label: String,
    count: Int?,
    selected: Boolean,
    testTag: String,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 44.dp)
            .background(if (selected) AppTheme.colors.surface else AppTheme.colors.surfaceAlt)
            .clickable(onClick = onClick)
            .padding(horizontal = AppTheme.spacing.lg)
            .testTag(testTag),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = label,
            style = AppTheme.typography.bodyMedium,
            color = if (selected) AppTheme.colors.contentPrimary else AppTheme.colors.contentSecondary,
            modifier = Modifier.weight(1f),
        )
        if (count != null) {
            Text(
                text = count.toString(),
                style = AppTheme.typography.labelSmall,
                color = AppTheme.colors.contentMuted,
            )
        }
    }
}

@Composable
private fun FolderRow(
    node: FolderNode,
    hasChildren: Boolean,
    expanded: Boolean,
    selected: Boolean,
    onToggle: () -> Unit,
    onOpen: () -> Unit,
    onNewSubfolder: () -> Unit,
    onRename: () -> Unit,
    onMove: () -> Unit,
    onDelete: () -> Unit,
) {
    var menuOpen by remember { mutableStateOf(false) }
    val id = node.folder.id
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 44.dp)
            .background(if (selected) AppTheme.colors.surface else AppTheme.colors.surfaceAlt)
            .padding(start = AppTheme.spacing.sm, end = AppTheme.spacing.xs)
            .testTag("sidebar.folder.${id.value}"),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Spacer(modifier = Modifier.width(FOLDER_INDENT * node.depth))
        if (hasChildren) {
            Text(
                text = if (expanded) "▾" else "▸",
                color = AppTheme.colors.contentSecondary,
                modifier = Modifier
                    .clickable(onClick = onToggle)
                    .padding(horizontal = AppTheme.spacing.xs)
                    .testTag("sidebar.folderToggle.${id.value}"),
            )
        } else {
            Spacer(modifier = Modifier.width(AppTheme.spacing.lg))
        }
        Text(
            text = node.folder.name,
            style = AppTheme.typography.bodyMedium,
            color = if (selected) AppTheme.colors.contentPrimary else AppTheme.colors.contentSecondary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier
                .weight(1f)
                .clickable(onClick = onOpen)
                .testTag("sidebar.folderName.${id.value}"),
        )
        Text(
            text = node.subtreeBookmarkCount.toString(),
            style = AppTheme.typography.labelSmall,
            color = AppTheme.colors.contentMuted,
        )
        Box {
            Text(
                text = "⋯",
                color = AppTheme.colors.contentMuted,
                modifier = Modifier
                    .clickable { menuOpen = true }
                    .padding(horizontal = AppTheme.spacing.sm, vertical = AppTheme.spacing.xs)
                    .testTag("sidebar.folderMenu.${id.value}"),
            )
            DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                DropdownMenuItem(
                    text = { Text("新建子文件夹") },
                    onClick = { menuOpen = false; onNewSubfolder() },
                    modifier = Modifier.testTag("sidebar.folderNewSub.${id.value}"),
                )
                DropdownMenuItem(
                    text = { Text("改名") },
                    onClick = { menuOpen = false; onRename() },
                    modifier = Modifier.testTag("sidebar.folderRename.${id.value}"),
                )
                DropdownMenuItem(
                    text = { Text("移动") },
                    onClick = { menuOpen = false; onMove() },
                    modifier = Modifier.testTag("sidebar.folderMove.${id.value}"),
                )
                DropdownMenuItem(
                    text = { Text("删除") },
                    onClick = { menuOpen = false; onDelete() },
                    modifier = Modifier.testTag("sidebar.folderDelete.${id.value}"),
                )
            }
        }
    }
}

@Composable
private fun TagRow(row: TagCount, selected: Boolean, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 44.dp)
            .background(if (selected) AppTheme.colors.surface else AppTheme.colors.surfaceAlt)
            .clickable(onClick = onClick)
            .padding(horizontal = AppTheme.spacing.lg)
            .testTag("sidebar.tag.${row.tag.id.value}"),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = row.tag.name,
            style = AppTheme.typography.bodyMedium,
            color = if (selected) AppTheme.colors.contentPrimary else AppTheme.colors.contentSecondary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        Text(
            text = row.count.toString(),
            style = AppTheme.typography.labelSmall,
            color = AppTheme.colors.contentMuted,
        )
    }
}

@Composable
private fun MutedHint(text: String, testTag: String) {
    Text(
        text = text,
        style = AppTheme.typography.labelSmall,
        color = AppTheme.colors.contentMuted,
        modifier = Modifier.padding(horizontal = AppTheme.spacing.lg, vertical = AppTheme.spacing.sm).testTag(testTag),
    )
}

@Composable
private fun CreateFolderDialog(
    parentLabel: String?,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit,
) {
    var text by rememberSaveable { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (parentLabel != null) "在「$parentLabel」下新建" else "新建文件夹") },
        text = {
            OutlinedTextField(
                value = text,
                onValueChange = { text = it },
                singleLine = true,
                label = { Text("文件夹名称") },
                modifier = Modifier.testTag("sidebar.createFolderName"),
            )
        },
        confirmButton = {
            AppTextButton(
                text = "确定",
                onClick = { if (text.isNotBlank()) onConfirm(text.trim()) },
                modifier = Modifier.testTag("sidebar.createFolderConfirm"),
            )
        },
        dismissButton = { AppTextButton(text = "取消", onClick = onDismiss) },
    )
}

@Composable
private fun RenameFolderDialog(
    current: String,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit,
) {
    var text by remember { mutableStateOf(current) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("重命名文件夹") },
        text = {
            OutlinedTextField(
                value = text,
                onValueChange = { text = it },
                singleLine = true,
                modifier = Modifier.testTag("sidebar.renameFolderName"),
            )
        },
        confirmButton = {
            AppTextButton(
                text = "确定",
                onClick = { if (text.isNotBlank()) onConfirm(text.trim()) },
                modifier = Modifier.testTag("sidebar.renameFolderConfirm"),
            )
        },
        dismissButton = { AppTextButton(text = "取消", onClick = onDismiss) },
    )
}

@Composable
private fun MoveFolderDialog(
    moving: FolderNode,
    candidates: List<FolderNode>,
    onDismiss: () -> Unit,
    onConfirm: (FolderId?) -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("移动「${moving.folder.name}」到…") },
        text = {
            Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                Text(
                    text = "根目录",
                    style = AppTheme.typography.bodyMedium,
                    color = AppTheme.colors.contentPrimary,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { onConfirm(null) }
                        .padding(vertical = AppTheme.spacing.sm)
                        .testTag("sidebar.moveTargetRoot"),
                )
                candidates.forEach { target ->
                    Text(
                        text = "　".repeat(target.depth) + target.folder.name,
                        style = AppTheme.typography.bodyMedium,
                        color = AppTheme.colors.contentPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onConfirm(target.folder.id) }
                            .padding(vertical = AppTheme.spacing.sm)
                            .testTag("sidebar.moveTarget.${target.folder.id.value}"),
                    )
                }
            }
        },
        confirmButton = { AppTextButton(text = "取消", onClick = onDismiss) },
    )
}