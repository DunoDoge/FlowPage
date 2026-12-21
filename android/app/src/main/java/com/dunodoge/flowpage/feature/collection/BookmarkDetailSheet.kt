package com.dunodoge.flowpage.feature.collection

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import com.dunodoge.flowpage.core.contracts.FolderNode
import com.dunodoge.flowpage.core.model.Bookmark
import com.dunodoge.flowpage.core.model.FolderId
import com.dunodoge.flowpage.core.ui.component.AppBottomSheet
import com.dunodoge.flowpage.core.ui.component.AppPrimaryButton
import com.dunodoge.flowpage.core.ui.component.AppSecondaryButton
import com.dunodoge.flowpage.core.ui.component.AppTextButton
import com.dunodoge.flowpage.core.ui.component.FeedbackBanner
import com.dunodoge.flowpage.core.ui.theme.AppTheme

/**
 * Detail / organize sheet for the selected bookmark (tasks 7.5 / 7.6). It renders the bookmark
 * observed from the real repository and exposes edit title, move, replace tags, soft-delete and (for a
 * trashed bookmark) restore / purge. The sheet is only shown while a selection exists; when the
 * observed bookmark disappears the ViewModel vacates the selection and the sheet closes.
 */
@Composable
fun BookmarkDetailSheet(
    bookmark: Bookmark,
    folders: List<FolderNode>,
    busy: Boolean,
    message: CollectionMessage?,
    onDismiss: () -> Unit,
    onUpdateTitle: (String) -> Unit,
    onMoveTo: (FolderId?) -> Unit,
    onReplaceTags: (List<String>) -> Unit,
    onDelete: () -> Unit,
    onRestore: () -> Unit,
    onPurge: () -> Unit,
) {
    AppBottomSheet(onDismiss = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = AppTheme.spacing.lg, vertical = AppTheme.spacing.sm),
            verticalArrangement = Arrangement.spacedBy(AppTheme.spacing.sm),
        ) {
            Text(
                text = bookmark.title.ifBlank { bookmark.url.value },
                style = AppTheme.typography.titleMedium,
                color = AppTheme.colors.contentPrimary,
            )
            Text(
                text = bookmark.url.value,
                style = AppTheme.typography.labelSmall,
                color = AppTheme.colors.contentMuted,
            )
            if (message != null) {
                FeedbackBanner(kind = message.kind, message = message.text)
            }

            if (bookmark.isDeleted) {
                Row(horizontalArrangement = Arrangement.spacedBy(AppTheme.spacing.md)) {
                    AppPrimaryButton(text = "恢复", onClick = onRestore, enabled = !busy)
                    AppSecondaryButton(text = "彻底删除", onClick = onPurge, enabled = !busy)
                }
            } else {
                var titleText by rememberSaveable(bookmark.id.value) { mutableStateOf(bookmark.title) }
                OutlinedTextField(
                    value = titleText,
                    onValueChange = { titleText = it },
                    modifier = Modifier.fillMaxWidth().testTag("detail.title"),
                    label = { Text("标题") },
                    singleLine = true,
                )
                AppPrimaryButton(
                    text = "保存标题",
                    onClick = { onUpdateTitle(titleText) },
                    enabled = !busy,
                )

                var tagsText by rememberSaveable(bookmark.id.value) { mutableStateOf("") }
                OutlinedTextField(
                    value = tagsText,
                    onValueChange = { tagsText = it },
                    modifier = Modifier.fillMaxWidth().testTag("detail.tags"),
                    label = { Text("标签（逗号分隔）") },
                    singleLine = true,
                )
                AppPrimaryButton(
                    text = "保存标签",
                    onClick = {
                        onReplaceTags(
                            tagsText.split(',', '，').map { it.trim() }.filter { it.isNotEmpty() },
                        )
                    },
                    enabled = !busy,
                )

                Text(
                    text = "移动到",
                    style = AppTheme.typography.labelLarge,
                    color = AppTheme.colors.contentSecondary,
                )
                AppTextButton(
                    text = "根目录",
                    onClick = { onMoveTo(null) },
                    enabled = !busy,
                )
                folders.forEach { node ->
                    val indent = "  ".repeat(node.depth)
                    AppTextButton(
                        text = "$indent${node.folder.name}",
                        onClick = { onMoveTo(node.folder.id) },
                        enabled = !busy,
                    )
                }

                AppSecondaryButton(
                    text = "移入回收站",
                    onClick = onDelete,
                    enabled = !busy,
                )
            }
        }
    }
}