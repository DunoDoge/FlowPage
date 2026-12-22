package com.dunodoge.flowpage.feature.collection

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.dunodoge.flowpage.core.contracts.DeletionGroupMember
import com.dunodoge.flowpage.core.contracts.DeletionGroupSummary
import com.dunodoge.flowpage.core.contracts.FolderNode
import com.dunodoge.flowpage.core.contracts.RestoreConflict
import com.dunodoge.flowpage.core.contracts.TagCount
import com.dunodoge.flowpage.core.model.BookmarkId
import com.dunodoge.flowpage.core.model.DeletionGroupId
import com.dunodoge.flowpage.core.model.FolderId
import com.dunodoge.flowpage.core.model.TagId
import com.dunodoge.flowpage.core.ui.component.AppTextButton
import com.dunodoge.flowpage.core.ui.component.FeedbackBanner
import com.dunodoge.flowpage.core.ui.theme.AppTheme
import com.dunodoge.flowpage.feature.shell.FeatureDependencies

/**
 * Organizer route: builds the [OrganizerViewModel] from the composition root and drives the stateless screen
 * (task 6.7 / L16-L20 / L28 / L31). Tapping a folder opens the collection filtered to that folder's DIRECT
 * bookmarks via [onOpenFolder] (the caller navigates back and applies the folder filter).
 */
@Composable
fun OrganizerRoute(
    dependencies: FeatureDependencies,
    onOpenFolder: (FolderId) -> Unit,
    onBack: () -> Unit,
) {
    val viewModel: OrganizerViewModel = viewModel(
        factory = viewModelFactory {
            initializer { OrganizerViewModel(repository = dependencies.organizerRepository) }
        },
    )
    val allFolders by viewModel.folders.collectAsStateWithLifecycle()
    val visibleFolders by viewModel.visibleFolders.collectAsStateWithLifecycle()
    val expanded by viewModel.expandedFolders.collectAsStateWithLifecycle()
    val tags by viewModel.tags.collectAsStateWithLifecycle()
    val trash by viewModel.trashGroups.collectAsStateWithLifecycle()
    val message by viewModel.message.collectAsStateWithLifecycle()
    val deletePrompt by viewModel.deletePrompt.collectAsStateWithLifecycle()
    val restoreConflict by viewModel.restoreConflict.collectAsStateWithLifecycle()
    val purgePrompt by viewModel.purgePrompt.collectAsStateWithLifecycle()
    val emptyTrashPrompt by viewModel.emptyTrashPrompt.collectAsStateWithLifecycle()
    val expandedGroups by viewModel.expandedGroups.collectAsStateWithLifecycle()
    val groupMembers by viewModel.groupMembers.collectAsStateWithLifecycle()

    var section by rememberSaveable { mutableStateOf(OrganizerSection.FOLDERS) }

    OrganizerScreen(
        organizerAvailable = viewModel.organizerAvailable,
        section = section,
        onSectionChange = { section = it },
        allFolders = allFolders,
        visibleFolders = visibleFolders,
        expandedFolders = expanded,
        tags = tags,
        trashGroups = trash,
        message = message,
        deletePrompt = deletePrompt,
        restoreConflict = restoreConflict,
        purgePrompt = purgePrompt,
        emptyTrashPrompt = emptyTrashPrompt,
        expandedGroups = expandedGroups,
        groupMembers = groupMembers,
        onToggleFolder = viewModel::toggleFolder,
        onOpenFolder = onOpenFolder,
        onCreateFolder = viewModel::createFolder,
        onRenameFolder = viewModel::renameFolder,
        onMoveFolder = viewModel::moveFolder,
        onRequestDeleteFolder = viewModel::requestDeleteFolder,
        onConfirmDeleteFolder = viewModel::confirmDeleteFolder,
        onDismissDeleteFolder = viewModel::dismissDeleteFolder,
        onCreateTag = viewModel::createTag,
        onRenameTag = viewModel::renameTag,
        onMergeTag = viewModel::mergeTag,
        onDeleteTag = viewModel::deleteTag,
        onRestoreGroup = viewModel::restoreGroup,
        onToggleGroup = viewModel::toggleGroup,
        onRestoreSingle = viewModel::restoreSingle,
        onRequestPurgeGroup = viewModel::requestPurgeGroup,
        onConfirmPurgeGroup = viewModel::confirmPurgeGroup,
        onDismissPurgeGroup = viewModel::dismissPurgeGroup,
        onRequestEmptyTrash = viewModel::requestEmptyTrash,
        onConfirmEmptyTrash = viewModel::confirmEmptyTrash,
        onDismissEmptyTrash = viewModel::dismissEmptyTrash,
        onCancelRestoreConflict = viewModel::dismissRestoreConflict,
        onRenameConflictAndRetry = viewModel::renameConflictAndRetry,
        onBack = onBack,
    )
}

@Composable
fun OrganizerScreen(
    organizerAvailable: Boolean,
    section: OrganizerSection,
    onSectionChange: (OrganizerSection) -> Unit,
    allFolders: List<FolderNode>,
    visibleFolders: List<FolderNode>,
    expandedFolders: Set<FolderId>,
    tags: List<TagCount>,
    trashGroups: List<DeletionGroupSummary>,
    message: CollectionMessage?,
    deletePrompt: DeleteFolderPrompt?,
    restoreConflict: RestoreConflictPrompt?,
    purgePrompt: PurgeGroupPrompt?,
    emptyTrashPrompt: Boolean,
    expandedGroups: Set<DeletionGroupId>,
    groupMembers: Map<DeletionGroupId, List<DeletionGroupMember>>,
    onToggleFolder: (FolderId) -> Unit,
    onOpenFolder: (FolderId) -> Unit,
    onCreateFolder: (String, FolderId?) -> Unit,
    onRenameFolder: (FolderId, String) -> Unit,
    onMoveFolder: (FolderId, FolderId?) -> Unit,
    onRequestDeleteFolder: (FolderId) -> Unit,
    onConfirmDeleteFolder: () -> Unit,
    onDismissDeleteFolder: () -> Unit,
    onCreateTag: (String) -> Unit,
    onRenameTag: (TagId, String) -> Unit,
    onMergeTag: (TagId, TagId) -> Unit,
    onDeleteTag: (TagId) -> Unit,
    onRestoreGroup: (DeletionGroupId) -> Unit,
    onToggleGroup: (DeletionGroupId) -> Unit,
    onRestoreSingle: (DeletionGroupId, BookmarkId) -> Unit,
    onRequestPurgeGroup: (DeletionGroupId, String, Int) -> Unit,
    onConfirmPurgeGroup: () -> Unit,
    onDismissPurgeGroup: () -> Unit,
    onRequestEmptyTrash: () -> Unit,
    onConfirmEmptyTrash: () -> Unit,
    onDismissEmptyTrash: () -> Unit,
    onCancelRestoreConflict: () -> Unit,
    onRenameConflictAndRetry: (DeletionGroupId, FolderId, String) -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier.fillMaxSize().padding(AppTheme.spacing.lg),
        verticalArrangement = Arrangement.spacedBy(AppTheme.spacing.sm),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(text = "整理", style = AppTheme.typography.titleLarge, color = AppTheme.colors.contentPrimary)
            AppTextButton(text = "返回", onClick = onBack, modifier = Modifier.testTag("organizer.back"))
        }

        if (!organizerAvailable) {
            Text(
                text = "整理功能不可用。",
                style = AppTheme.typography.bodyMedium,
                color = AppTheme.colors.contentMuted,
                modifier = Modifier.testTag("organizer.unavailable"),
            )
            return
        }

        if (message != null) {
            FeedbackBanner(kind = message.kind, message = message.text)
        }

        Row(
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(AppTheme.spacing.sm),
        ) {
            SectionChip("文件夹", OrganizerSection.FOLDERS, section, onSectionChange)
            SectionChip("标签", OrganizerSection.TAGS, section, onSectionChange)
            SectionChip("回收站", OrganizerSection.TRASH, section, onSectionChange)
        }
        HorizontalDivider(color = AppTheme.colors.border)

        when (section) {
            OrganizerSection.FOLDERS -> FolderSection(
                allFolders = allFolders,
                visibleFolders = visibleFolders,
                expanded = expandedFolders,
                onToggleFolder = onToggleFolder,
                onOpenFolder = onOpenFolder,
                onCreateFolder = onCreateFolder,
                onRenameFolder = onRenameFolder,
                onMoveFolder = onMoveFolder,
                onRequestDeleteFolder = onRequestDeleteFolder,
            )
            OrganizerSection.TAGS -> TagSection(
                tags = tags,
                onCreateTag = onCreateTag,
                onRenameTag = onRenameTag,
                onMergeTag = onMergeTag,
                onDeleteTag = onDeleteTag,
            )
            OrganizerSection.TRASH -> TrashSection(
                trashGroups = trashGroups,
                expandedGroups = expandedGroups,
                groupMembers = groupMembers,
                onToggleGroup = onToggleGroup,
                onRestoreSingle = onRestoreSingle,
                onRestoreGroup = onRestoreGroup,
                onRequestPurgeGroup = onRequestPurgeGroup,
                onRequestEmptyTrash = onRequestEmptyTrash,
            )
        }
    }

    if (deletePrompt != null) {
        AlertDialog(
            onDismissRequest = onDismissDeleteFolder,
            title = { Text("移入回收站") },
            text = {
                Text(
                    text = "将把「${deletePrompt.name}」及其子树（约 ${deletePrompt.subtreeBookmarkCount} 条书签）移入回收站。",
                )
            },
            confirmButton = {
                AppTextButton(text = "删除", onClick = onConfirmDeleteFolder, modifier = Modifier.testTag("organizer.deleteConfirm"))
            },
            dismissButton = {
                AppTextButton(text = "取消", onClick = onDismissDeleteFolder, modifier = Modifier.testTag("organizer.deleteCancel"))
            },
        )
    }

    if (purgePrompt != null) {
        AlertDialog(
            onDismissRequest = onDismissPurgeGroup,
            title = { Text("彻底删除") },
            text = { Text("将永久删除「${purgePrompt.label}」（${purgePrompt.count} 项），不可恢复。") },
            confirmButton = {
                AppTextButton(text = "彻底删除", onClick = onConfirmPurgeGroup, modifier = Modifier.testTag("organizer.purgeConfirm"))
            },
            dismissButton = {
                AppTextButton(text = "取消", onClick = onDismissPurgeGroup, modifier = Modifier.testTag("organizer.purgeCancel"))
            },
        )
    }

    if (emptyTrashPrompt) {
        AlertDialog(
            onDismissRequest = onDismissEmptyTrash,
            title = { Text("清空回收站") },
            text = { Text("将永久删除回收站内所有内容，不可恢复。") },
            confirmButton = {
                AppTextButton(text = "清空", onClick = onConfirmEmptyTrash, modifier = Modifier.testTag("organizer.emptyTrashConfirm"))
            },
            dismissButton = {
                AppTextButton(text = "取消", onClick = onDismissEmptyTrash, modifier = Modifier.testTag("organizer.emptyTrashCancel"))
            },
        )
    }

    if (restoreConflict != null) {
        RestoreConflictDialog(
            prompt = restoreConflict,
            onCancel = onCancelRestoreConflict,
            onRenameAndRetry = onRenameConflictAndRetry,
        )
    }
}

@Composable
private fun SectionChip(label: String, target: OrganizerSection, current: OrganizerSection, onChange: (OrganizerSection) -> Unit) {
    FilterChip(
        selected = current == target,
        onClick = { onChange(target) },
        label = { Text(label) },
        modifier = Modifier.testTag("organizer.section.${target.name}"),
    )
}

@Composable
private fun FolderSection(
    allFolders: List<FolderNode>,
    visibleFolders: List<FolderNode>,
    expanded: Set<FolderId>,
    onToggleFolder: (FolderId) -> Unit,
    onOpenFolder: (FolderId) -> Unit,
    onCreateFolder: (String, FolderId?) -> Unit,
    onRenameFolder: (FolderId, String) -> Unit,
    onMoveFolder: (FolderId, FolderId?) -> Unit,
    onRequestDeleteFolder: (FolderId) -> Unit,
) {
    var newName by rememberSaveable { mutableStateOf("") }
    var renameTarget by remember { mutableStateOf<FolderNode?>(null) }
    var moveTarget by remember { mutableStateOf<FolderNode?>(null) }
    Column(modifier = Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(AppTheme.spacing.sm)) {
        Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(
                value = newName,
                onValueChange = { newName = it },
                modifier = Modifier.weight(1f).testTag("organizer.newFolderName"),
                label = { Text("新建文件夹") },
                singleLine = true,
            )
            AppTextButton(
                text = "新建",
                onClick = {
                    if (newName.isNotBlank()) {
                        onCreateFolder(newName, null)
                        newName = ""
                    }
                },
                modifier = Modifier.testTag("organizer.createFolder"),
            )
        }
        LazyColumn(modifier = Modifier.fillMaxSize().testTag("organizer.folderList")) {
            items(visibleFolders, key = { it.folder.id.value }) { node ->
                val id = node.folder.id
                val hasChildren = allFolders.any { it.folder.parentId == id }
                Row(
                    modifier = Modifier.fillMaxWidth().heightIn(min = 44.dp).testTag("organizer.folder.${id.value}"),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Spacer(modifier = Modifier.width((node.depth * 16).dp))
                    if (hasChildren) {
                        Text(
                            text = if (id in expanded) "▾" else "▸",
                            color = AppTheme.colors.contentSecondary,
                            modifier = Modifier
                                .padding(end = AppTheme.spacing.xs)
                                .clickable { onToggleFolder(id) }
                                .testTag("organizer.folderToggle.${id.value}"),
                        )
                    }
                    Text(
                        text = node.folder.name,
                        style = AppTheme.typography.bodyMedium,
                        color = AppTheme.colors.contentPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier
                            .weight(1f)
                            .clickable { onOpenFolder(id) }
                            .testTag("organizer.folderName.${id.value}"),
                    )
                    Text(
                        text = node.subtreeBookmarkCount.toString(),
                        style = AppTheme.typography.labelSmall,
                        color = AppTheme.colors.contentMuted,
                    )
                    AppTextButton(
                        text = "改名",
                        onClick = { renameTarget = node },
                        modifier = Modifier.testTag("organizer.folderRename.${id.value}"),
                    )
                    AppTextButton(
                        text = "移动",
                        onClick = { moveTarget = node },
                        modifier = Modifier.testTag("organizer.folderMove.${id.value}"),
                    )
                    AppTextButton(
                        text = "删除",
                        onClick = { onRequestDeleteFolder(id) },
                        modifier = Modifier.testTag("organizer.folderDelete.${id.value}"),
                    )
                }
            }
        }
    }

    val rename = renameTarget
    if (rename != null) {
        // Prefilled with the FULL current name so a long name is fully readable/editable (L28).
        var text by remember(rename) { mutableStateOf(rename.folder.name) }
        AlertDialog(
            onDismissRequest = { renameTarget = null },
            title = { Text("重命名文件夹") },
            text = {
                OutlinedTextField(
                    value = text,
                    onValueChange = { text = it },
                    singleLine = true,
                    modifier = Modifier.testTag("organizer.renameFolderName"),
                )
            },
            confirmButton = {
                AppTextButton(
                    text = "确定",
                    onClick = { onRenameFolder(rename.folder.id, text); renameTarget = null },
                    modifier = Modifier.testTag("organizer.renameFolderConfirm"),
                )
            },
            dismissButton = { AppTextButton(text = "取消", onClick = { renameTarget = null }) },
        )
    }

    val move = moveTarget
    if (move != null) {
        AlertDialog(
            onDismissRequest = { moveTarget = null },
            title = { Text("移动到…") },
            text = {
                Column {
                    Text(
                        text = "根目录",
                        style = AppTheme.typography.bodyMedium,
                        color = AppTheme.colors.contentPrimary,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onMoveFolder(move.folder.id, null); moveTarget = null }
                            .padding(vertical = AppTheme.spacing.sm)
                            .testTag("organizer.moveTargetRoot"),
                    )
                    allFolders.filter { it.folder.id != move.folder.id }.forEach { target ->
                        Text(
                            text = target.folder.name,
                            style = AppTheme.typography.bodyMedium,
                            color = AppTheme.colors.contentPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { onMoveFolder(move.folder.id, target.folder.id); moveTarget = null }
                                .padding(vertical = AppTheme.spacing.sm)
                                .testTag("organizer.moveTarget.${target.folder.id.value}"),
                        )
                    }
                }
            },
            confirmButton = { AppTextButton(text = "取消", onClick = { moveTarget = null }) },
        )
    }
}

@Composable
private fun TagSection(
    tags: List<TagCount>,
    onCreateTag: (String) -> Unit,
    onRenameTag: (TagId, String) -> Unit,
    onMergeTag: (TagId, TagId) -> Unit,
    onDeleteTag: (TagId) -> Unit,
) {
    var newName by rememberSaveable { mutableStateOf("") }
    var renameTarget by remember { mutableStateOf<TagCount?>(null) }
    var mergeSource by remember { mutableStateOf<TagCount?>(null) }

    Column(modifier = Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(AppTheme.spacing.sm)) {
        Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(
                value = newName,
                onValueChange = { newName = it },
                modifier = Modifier.weight(1f).testTag("organizer.newTagName"),
                label = { Text("新建标签") },
                singleLine = true,
            )
            AppTextButton(
                text = "新建",
                onClick = {
                    if (newName.isNotBlank()) {
                        onCreateTag(newName)
                        newName = ""
                    }
                },
                modifier = Modifier.testTag("organizer.createTag"),
            )
        }
        LazyColumn(modifier = Modifier.fillMaxSize().testTag("organizer.tagList")) {
            items(tags, key = { it.tag.id.value }) { row ->
                Row(
                    modifier = Modifier.fillMaxWidth().heightIn(min = 44.dp).testTag("organizer.tag.${row.tag.id.value}"),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(AppTheme.spacing.xs),
                ) {
                    Text(
                        text = row.tag.name,
                        style = AppTheme.typography.bodyMedium,
                        color = AppTheme.colors.contentPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f).testTag("organizer.tagName.${row.tag.id.value}"),
                    )
                    Text(text = row.count.toString(), style = AppTheme.typography.labelSmall, color = AppTheme.colors.contentMuted)
                    AppTextButton(text = "改名", onClick = { renameTarget = row })
                    AppTextButton(text = "合并", onClick = { mergeSource = row })
                    AppTextButton(text = "删除", onClick = { onDeleteTag(row.tag.id) })
                }
            }
        }
    }

    val rename = renameTarget
    if (rename != null) {
        var text by remember(rename) { mutableStateOf(rename.tag.name) }
        AlertDialog(
            onDismissRequest = { renameTarget = null },
            title = { Text("重命名标签") },
            text = { OutlinedTextField(value = text, onValueChange = { text = it }, singleLine = true) },
            confirmButton = {
                AppTextButton(text = "确定", onClick = { onRenameTag(rename.tag.id, text); renameTarget = null })
            },
            dismissButton = { AppTextButton(text = "取消", onClick = { renameTarget = null }) },
        )
    }

    val merge = mergeSource
    if (merge != null) {
        AlertDialog(
            onDismissRequest = { mergeSource = null },
            title = { Text("合并到…") },
            text = {
                Column {
                    tags.filter { it.tag.id != merge.tag.id }.forEach { target ->
                        Text(
                            text = target.tag.name,
                            style = AppTheme.typography.bodyMedium,
                            color = AppTheme.colors.contentPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { onMergeTag(merge.tag.id, target.tag.id); mergeSource = null }
                                .padding(vertical = AppTheme.spacing.sm)
                                .testTag("organizer.mergeTarget.${target.tag.id.value}"),
                        )
                    }
                }
            },
            confirmButton = { AppTextButton(text = "取消", onClick = { mergeSource = null }) },
        )
    }
}

@Composable
private fun TrashSection(
    trashGroups: List<DeletionGroupSummary>,
    expandedGroups: Set<DeletionGroupId>,
    groupMembers: Map<DeletionGroupId, List<DeletionGroupMember>>,
    onToggleGroup: (DeletionGroupId) -> Unit,
    onRestoreSingle: (DeletionGroupId, BookmarkId) -> Unit,
    onRestoreGroup: (DeletionGroupId) -> Unit,
    onRequestPurgeGroup: (DeletionGroupId, String, Int) -> Unit,
    onRequestEmptyTrash: () -> Unit,
) {
    Column(modifier = Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(AppTheme.spacing.sm)) {
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
            AppTextButton(text = "清空回收站", onClick = onRequestEmptyTrash, modifier = Modifier.testTag("organizer.emptyTrash"))
        }
        LazyColumn(modifier = Modifier.fillMaxSize().testTag("organizer.trashList")) {
            items(trashGroups, key = { it.groupId.value }) { group ->
                val label = group.rootFolderName ?: "书签组"
                Column(
                    modifier = Modifier.fillMaxWidth().testTag("organizer.trashGroup.${group.groupId.value}"),
                    verticalArrangement = Arrangement.spacedBy(AppTheme.spacing.xxs),
                ) {
                    Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = label,
                            style = AppTheme.typography.bodyMedium,
                            color = AppTheme.colors.contentPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        AppTextButton(
                            text = "成员",
                            onClick = { onToggleGroup(group.groupId) },
                            modifier = Modifier.testTag("organizer.groupToggle.${group.groupId.value}"),
                        )
                    }
                    Text(
                        text = "文件夹 ${group.folderCount} · 书签 ${group.bookmarkCount}",
                        style = AppTheme.typography.labelSmall,
                        color = AppTheme.colors.contentMuted,
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(AppTheme.spacing.sm)) {
                        AppTextButton(
                            text = "恢复",
                            onClick = { onRestoreGroup(group.groupId) },
                            modifier = Modifier.testTag("organizer.restoreGroup.${group.groupId.value}"),
                        )
                        AppTextButton(
                            text = "彻底删除",
                            onClick = { onRequestPurgeGroup(group.groupId, label, group.folderCount + group.bookmarkCount) },
                            modifier = Modifier.testTag("organizer.purgeGroup.${group.groupId.value}"),
                        )
                    }
                    if (group.groupId in expandedGroups) {
                        groupMembers[group.groupId].orEmpty().forEach { member ->
                            Row(
                                modifier = Modifier.fillMaxWidth().heightIn(min = 40.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = member.title.ifBlank { "(无标题)" },
                                    style = AppTheme.typography.labelSmall,
                                    color = AppTheme.colors.contentSecondary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f).testTag("organizer.member.${member.bookmarkId.value}"),
                                )
                                AppTextButton(
                                    text = "恢复",
                                    onClick = { onRestoreSingle(group.groupId, member.bookmarkId) },
                                    modifier = Modifier.testTag("organizer.restoreMember.${member.bookmarkId.value}"),
                                )
                            }
                        }
                    }
                    HorizontalDivider(color = AppTheme.colors.border)
                }
            }
        }
    }
}

@Composable
private fun RestoreConflictDialog(
    prompt: RestoreConflictPrompt,
    onCancel: () -> Unit,
    onRenameAndRetry: (DeletionGroupId, FolderId, String) -> Unit,
) {
    val names = remember(prompt) {
        mutableStateMapOf<String, String>().also { map -> prompt.conflicts.forEach { map[it.entityId] = it.name } }
    }
    AlertDialog(
        onDismissRequest = onCancel,
        title = { Text("恢复冲突") },
        text = {
            Column(modifier = Modifier.testTag("organizer.conflictDialog")) {
                Text("以下文件夹在回收期间已被同名占用，请重命名后重试或取消。")
                prompt.conflicts.forEach { conflict: RestoreConflict ->
                    OutlinedTextField(
                        value = names[conflict.entityId].orEmpty(),
                        onValueChange = { names[conflict.entityId] = it },
                        singleLine = true,
                        label = { Text("冲突文件夹：${conflict.name}") },
                        modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                    )
                    AppTextButton(
                        text = "改名重试",
                        onClick = {
                            onRenameAndRetry(prompt.groupId, FolderId(conflict.entityId), names[conflict.entityId].orEmpty())
                        },
                        modifier = Modifier.testTag("organizer.conflictRetry.${conflict.entityId}"),
                    )
                }
            }
        },
        confirmButton = { AppTextButton(text = "取消", onClick = onCancel, modifier = Modifier.testTag("organizer.conflictCancel")) },
    )
}