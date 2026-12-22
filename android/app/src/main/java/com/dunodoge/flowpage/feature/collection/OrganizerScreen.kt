package com.dunodoge.flowpage.feature.collection

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.dunodoge.flowpage.core.contracts.DeletionGroupMember
import com.dunodoge.flowpage.core.contracts.DeletionGroupSummary
import com.dunodoge.flowpage.core.contracts.RestoreConflict
import com.dunodoge.flowpage.core.model.BookmarkId
import com.dunodoge.flowpage.core.model.DeletionGroupId
import com.dunodoge.flowpage.core.model.FolderId
import com.dunodoge.flowpage.core.ui.component.AppTextButton
import com.dunodoge.flowpage.core.ui.component.FeedbackBanner
import com.dunodoge.flowpage.core.ui.theme.AppTheme

/**
 * Recycle-bin deletion-group management content (design D11 / L18 / L25).
 *
 * The retired organizer page's recycle-bin section lives here as a reusable surface reachable from the
 * 回收站 smart view (a "回收站管理" entry). It keeps the delete-group semantics that the row-level
 * restore/purge in the detail does not cover: restore a whole group, single-item restore within a group,
 * permanently purge one group, and empty the bin — each with an explicit, counted confirmation.
 *
 * Stateless: the host owns the dialog state through the organizer ViewModel and passes callbacks.
 */
@Composable
fun TrashManagementContent(
    trashGroups: List<DeletionGroupSummary>,
    expandedGroups: Set<DeletionGroupId>,
    groupMembers: Map<DeletionGroupId, List<DeletionGroupMember>>,
    message: CollectionMessage?,
    purgePrompt: PurgeGroupPrompt?,
    emptyTrashPrompt: Boolean,
    restoreConflict: RestoreConflictPrompt?,
    onToggleGroup: (DeletionGroupId) -> Unit,
    onRestoreSingle: (DeletionGroupId, BookmarkId) -> Unit,
    onRestoreGroup: (DeletionGroupId) -> Unit,
    onRequestPurgeGroup: (DeletionGroupId, String, Int) -> Unit,
    onConfirmPurgeGroup: () -> Unit,
    onDismissPurgeGroup: () -> Unit,
    onRequestEmptyTrash: () -> Unit,
    onConfirmEmptyTrash: () -> Unit,
    onDismissEmptyTrash: () -> Unit,
    onCancelRestoreConflict: () -> Unit,
    onRenameConflictAndRetry: (DeletionGroupId, FolderId, String) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier.fillMaxWidth().padding(AppTheme.spacing.lg),
        verticalArrangement = Arrangement.spacedBy(AppTheme.spacing.sm),
    ) {
        Text(text = "回收站管理", style = AppTheme.typography.titleMedium, color = AppTheme.colors.contentPrimary)

        if (message != null) {
            FeedbackBanner(kind = message.kind, message = message.text)
        }

        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
            AppTextButton(
                text = "清空回收站",
                onClick = onRequestEmptyTrash,
                modifier = Modifier.testTag("trash.emptyTrash"),
            )
        }

        if (trashGroups.isEmpty()) {
            Text(
                text = "回收站为空。",
                style = AppTheme.typography.bodyMedium,
                color = AppTheme.colors.contentMuted,
                modifier = Modifier.testTag("trash.empty"),
            )
        } else {
            LazyColumn(modifier = Modifier.fillMaxWidth().heightIn(max = 420.dp).testTag("trash.list")) {
                items(trashGroups, key = { it.groupId.value }) { group ->
                    val label = group.rootFolderName ?: "书签组"
                    Column(
                        modifier = Modifier.fillMaxWidth().testTag("trash.group.${group.groupId.value}"),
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
                                modifier = Modifier.testTag("trash.groupToggle.${group.groupId.value}"),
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
                                modifier = Modifier.testTag("trash.restoreGroup.${group.groupId.value}"),
                            )
                            AppTextButton(
                                text = "彻底删除",
                                onClick = {
                                    onRequestPurgeGroup(
                                        group.groupId,
                                        label,
                                        group.folderCount + group.bookmarkCount,
                                    )
                                },
                                modifier = Modifier.testTag("trash.purgeGroup.${group.groupId.value}"),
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
                                        modifier = Modifier.weight(1f).testTag("trash.member.${member.bookmarkId.value}"),
                                    )
                                    AppTextButton(
                                        text = "恢复",
                                        onClick = { onRestoreSingle(group.groupId, member.bookmarkId) },
                                        modifier = Modifier.testTag("trash.restoreMember.${member.bookmarkId.value}"),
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

    if (purgePrompt != null) {
        AlertDialog(
            onDismissRequest = onDismissPurgeGroup,
            title = { Text("彻底删除") },
            text = { Text("将永久删除「${purgePrompt.label}」（${purgePrompt.count} 项），不可恢复。") },
            confirmButton = {
                AppTextButton(
                    text = "彻底删除",
                    onClick = onConfirmPurgeGroup,
                    modifier = Modifier.testTag("trash.purgeConfirm"),
                )
            },
            dismissButton = {
                AppTextButton(text = "取消", onClick = onDismissPurgeGroup, modifier = Modifier.testTag("trash.purgeCancel"))
            },
        )
    }

    if (emptyTrashPrompt) {
        AlertDialog(
            onDismissRequest = onDismissEmptyTrash,
            title = { Text("清空回收站") },
            text = { Text("将永久删除回收站内所有内容，不可恢复。") },
            confirmButton = {
                AppTextButton(
                    text = "清空",
                    onClick = onConfirmEmptyTrash,
                    modifier = Modifier.testTag("trash.emptyTrashConfirm"),
                )
            },
            dismissButton = {
                AppTextButton(text = "取消", onClick = onDismissEmptyTrash, modifier = Modifier.testTag("trash.emptyTrashCancel"))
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
            Column(modifier = Modifier.testTag("trash.conflictDialog")) {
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
                        modifier = Modifier.testTag("trash.conflictRetry.${conflict.entityId}"),
                    )
                }
            }
        },
        confirmButton = {
            AppTextButton(text = "取消", onClick = onCancel, modifier = Modifier.testTag("trash.conflictCancel"))
        },
    )
}