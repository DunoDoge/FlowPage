package com.dunodoge.flowpage.feature.collection

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import com.dunodoge.flowpage.core.contracts.DetailEdit
import com.dunodoge.flowpage.core.contracts.FolderNode
import com.dunodoge.flowpage.core.model.Bookmark
import com.dunodoge.flowpage.core.model.BookmarkId
import com.dunodoge.flowpage.core.model.FolderId
import com.dunodoge.flowpage.core.model.ReadState
import com.dunodoge.flowpage.core.ui.component.AppPrimaryButton
import com.dunodoge.flowpage.core.ui.component.AppSecondaryButton
import com.dunodoge.flowpage.core.ui.component.AppTextButton
import com.dunodoge.flowpage.core.ui.component.FeedbackBanner
import com.dunodoge.flowpage.core.ui.component.LoadingState
import com.dunodoge.flowpage.core.ui.theme.AppTheme

/**
 * Detail destination content (task 6.8 / L21–L29), driven entirely by [DetailState]:
 *
 * - [DetailState.Unavailable]: renders NOTHING. A selection that is missing, soft-deleted, purged or
 *   removed by a synced tombstone closes the ordinary detail entry and leaves no title/body/action
 *   residue (L26). The caller also clears the selection, so the sheet is removed from composition.
 * - [DetailState.Loading]: a transient resolving state.
 * - [DetailState.Available]: the editable detail (L21/L22/L23/L28).
 *
 * The form submits title + note + folder + tags as ONE [DetailEdit] so all four commit together (L21);
 * a failed save leaves the entered text intact because the fields are owned by the composable and are
 * never reset on failure. Long titles/notes wrap inside a scrollable column so the full value is readable
 * in the detail while the list still truncates (L28).
 */
@Composable
fun DetailScreen(
    state: DetailState,
    folders: List<FolderNode>,
    busy: Boolean,
    message: CollectionMessage?,
    onSave: (DetailEdit) -> Unit,
    onSetRead: (Boolean) -> Unit,
    onSetStar: (Boolean) -> Unit,
    onSetArchive: (Boolean) -> Unit,
    onSoftDelete: () -> Unit,
    onOpenReader: ((BookmarkId) -> Unit)? = null,
    onShare: ((BookmarkId) -> Unit)? = null,
) {
    when (state) {
        DetailState.Unavailable -> Unit
        is DetailState.Loading -> LoadingState()
        is DetailState.Available -> DetailForm(
            bookmark = state.bookmark,
            tagNames = state.tagNames,
            folders = folders,
            busy = busy,
            message = message,
            onSave = onSave,
            onSetRead = onSetRead,
            onSetStar = onSetStar,
            onSetArchive = onSetArchive,
            onSoftDelete = onSoftDelete,
            onOpenReader = onOpenReader,
            onShare = onShare,
        )
    }
}

@Composable
private fun DetailForm(
    bookmark: Bookmark,
    tagNames: List<String>,
    folders: List<FolderNode>,
    busy: Boolean,
    message: CollectionMessage?,
    onSave: (DetailEdit) -> Unit,
    onSetRead: (Boolean) -> Unit,
    onSetStar: (Boolean) -> Unit,
    onSetArchive: (Boolean) -> Unit,
    onSoftDelete: () -> Unit,
    onOpenReader: ((BookmarkId) -> Unit)?,
    onShare: ((BookmarkId) -> Unit)?,
) {
    var title by rememberSaveable(bookmark.id.value) { mutableStateOf(bookmark.title) }
    var note by rememberSaveable(bookmark.id.value) { mutableStateOf(bookmark.note.orEmpty()) }
    var tagsText by rememberSaveable(bookmark.id.value) { mutableStateOf(tagNames.joinToString(", ")) }
    var folderIdValue by rememberSaveable(bookmark.id.value) { mutableStateOf(bookmark.folderId?.value) }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = AppTheme.spacing.lg, vertical = AppTheme.spacing.sm)
            .testTag("detail.screen"),
        verticalArrangement = Arrangement.spacedBy(AppTheme.spacing.sm),
    ) {
        Text(
            text = bookmark.url.value,
            style = AppTheme.typography.labelSmall,
            color = AppTheme.colors.contentMuted,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        if (message != null) {
            FeedbackBanner(kind = message.kind, message = message.text)
        }

        if (onOpenReader != null) {
            AppSecondaryButton(
                text = "阅读正文",
                onClick = { onOpenReader(bookmark.id) },
                modifier = Modifier.testTag("detail.openReader"),
            )
        }

        if (onShare != null) {
            AppSecondaryButton(
                text = "分享",
                onClick = { onShare(bookmark.id) },
                modifier = Modifier.testTag("detail.share"),
            )
        }

        OutlinedTextField(
            value = title,
            onValueChange = { title = it },
            modifier = Modifier.fillMaxWidth().testTag("detail.title"),
            label = { Text("标题") },
        )
        OutlinedTextField(
            value = note,
            onValueChange = { note = it },
            modifier = Modifier.fillMaxWidth().testTag("detail.note"),
            label = { Text("备注") },
            minLines = 2,
        )

        Text(
            text = "文件夹：${folderLabel(bookmark.folderId?.value, folderIdValue, folders)}",
            style = AppTheme.typography.labelLarge,
            color = AppTheme.colors.contentSecondary,
        )
        AppTextButton(
            text = if (folderIdValue == null) "✓ 根目录" else "根目录",
            onClick = { folderIdValue = null },
            enabled = !busy,
            modifier = Modifier.testTag("detail.folder.root"),
        )
        folders.forEach { node ->
            val tag = "detail.folder.${node.folder.id.value}"
            AppTextButton(
                text = ("　".repeat(node.depth) + node.folder.name).let {
                    if (folderIdValue == node.folder.id.value) "✓ $it" else it
                },
                onClick = { folderIdValue = node.folder.id.value },
                enabled = !busy,
                modifier = Modifier.testTag(tag),
            )
        }

        OutlinedTextField(
            value = tagsText,
            onValueChange = { tagsText = it },
            modifier = Modifier.fillMaxWidth().testTag("detail.tags"),
            label = { Text("标签（逗号分隔）") },
            singleLine = true,
        )

        AppPrimaryButton(
            text = "保存",
            onClick = {
                onSave(
                    DetailEdit(
                        title = title,
                        note = note.trim().ifEmpty { null },
                        folderId = folderIdValue?.let(::FolderId),
                        tagNames = parseTagNames(tagsText),
                    ),
                )
            },
            enabled = !busy,
            modifier = Modifier.testTag("detail.save"),
        )

        Row(horizontalArrangement = Arrangement.spacedBy(AppTheme.spacing.sm)) {
            AppTextButton(
                text = if (bookmark.readState == ReadState.READ) "标记未读" else "标记已读",
                onClick = { onSetRead(bookmark.readState != ReadState.READ) },
                enabled = !busy,
                modifier = Modifier.testTag("detail.read"),
            )
            AppTextButton(
                text = if (bookmark.starred) "取消星标" else "星标",
                onClick = { onSetStar(!bookmark.starred) },
                enabled = !busy,
                modifier = Modifier.testTag("detail.star"),
            )
            AppTextButton(
                text = if (bookmark.archived) "取消归档" else "归档",
                onClick = { onSetArchive(!bookmark.archived) },
                enabled = !busy,
                modifier = Modifier.testTag("detail.archive"),
            )
        }

        AppSecondaryButton(
            text = "移入回收站",
            onClick = onSoftDelete,
            enabled = !busy,
            modifier = Modifier.testTag("detail.softDelete"),
        )
    }
}

/**
 * Recycle-bin detail for a single trashed bookmark (task 6.8 / L24 / L25). Restore keeps the original
 * folder/tags/star/archive/read state (the repository restores what is still valid). Permanently
 * deleting — and emptying the whole recycle bin — go through an explicit confirmation that states the
 * affected count and that the action is irreversible; cancelling produces zero change (no write, no
 * derived purge).
 */
@Composable
fun TrashDetailContent(
    bookmark: Bookmark,
    trashedCount: Int,
    busy: Boolean,
    message: CollectionMessage?,
    onRestore: () -> Unit,
    onPurge: () -> Unit,
    onEmptyTrash: () -> Unit,
) {
    var purgeConfirm by remember { mutableStateOf(false) }
    var emptyConfirm by remember { mutableStateOf(false) }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = AppTheme.spacing.lg, vertical = AppTheme.spacing.sm)
            .testTag("trash.detail"),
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
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        if (message != null) {
            FeedbackBanner(kind = message.kind, message = message.text)
        }

        Row(horizontalArrangement = Arrangement.spacedBy(AppTheme.spacing.md)) {
            AppPrimaryButton(
                text = "恢复",
                onClick = onRestore,
                enabled = !busy,
                modifier = Modifier.testTag("trash.restore"),
            )
            AppSecondaryButton(
                text = "彻底删除",
                onClick = { purgeConfirm = true },
                enabled = !busy,
                modifier = Modifier.testTag("trash.purge"),
            )
        }
        AppTextButton(
            text = "清空回收站",
            onClick = { emptyConfirm = true },
            enabled = !busy,
            modifier = Modifier.testTag("trash.empty"),
        )
    }

    if (purgeConfirm) {
        DeleteForeverConfirmDialog(
            title = "彻底删除",
            confirmLabel = "彻底删除",
            count = 1,
            confirmTag = "trash.purgeConfirm",
            cancelTag = "trash.purgeCancel",
            onCancel = { purgeConfirm = false },
            onConfirm = {
                purgeConfirm = false
                onPurge()
            },
        )
    }
    if (emptyConfirm) {
        DeleteForeverConfirmDialog(
            title = "清空回收站",
            confirmLabel = "清空",
            count = trashedCount,
            confirmTag = "trash.emptyConfirm",
            cancelTag = "trash.emptyCancel",
            onCancel = { emptyConfirm = false },
            onConfirm = {
                emptyConfirm = false
                onEmptyTrash()
            },
        )
    }
}

/** Irreversible-action confirmation that always states the affected count and the "不可恢复" warning. */
@Composable
private fun DeleteForeverConfirmDialog(
    title: String,
    confirmLabel: String,
    count: Int,
    confirmTag: String,
    cancelTag: String,
    onCancel: () -> Unit,
    onConfirm: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onCancel,
        title = { Text(title) },
        text = { Text("将永久删除 $count 项，不可恢复。") },
        confirmButton = {
            AppTextButton(
                text = confirmLabel,
                onClick = onConfirm,
                modifier = Modifier.testTag(confirmTag),
            )
        },
        dismissButton = {
            AppTextButton(
                text = "取消",
                onClick = onCancel,
                modifier = Modifier.testTag(cancelTag),
            )
        },
    )
}

private fun folderLabel(originalId: String?, currentId: String?, folders: List<FolderNode>): String {
    val id = currentId ?: return "根目录"
    if (id != originalId && folders.isEmpty()) return "根目录"
    return folders.firstOrNull { it.folder.id.value == id }?.folder?.name ?: "根目录"
}

private fun parseTagNames(raw: String): List<String> =
    raw.split(',', '，').map { it.trim() }.filter { it.isNotEmpty() }