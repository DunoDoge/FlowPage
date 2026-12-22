package com.dunodoge.flowpage.feature.tags

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.dunodoge.flowpage.core.contracts.TagCount
import com.dunodoge.flowpage.core.model.TagId
import com.dunodoge.flowpage.core.ui.component.AppTextButton
import com.dunodoge.flowpage.core.ui.component.FeedbackBanner
import com.dunodoge.flowpage.core.ui.theme.AppTheme
import com.dunodoge.flowpage.feature.collection.CollectionMessage
import com.dunodoge.flowpage.feature.collection.OrganizerViewModel
import com.dunodoge.flowpage.feature.shell.FeatureDependencies

/**
 * 标签 destination (product IA): the tag management page moved out of the retired organizer page.
 *
 * Data + writes come from the same [OrganizerViewModel] surface the sidebar and the folder tree use
 * (no parallel query): `observeTagCounts` for the live list and create/rename/merge/delete for the
 * commands. A merge still emits its `filterMigration` on the shared bus, so the collection's active tag
 * filter follows the retargeted tag (L20).
 */
@Composable
fun TagsRoute(dependencies: FeatureDependencies) {
    val viewModel: OrganizerViewModel = viewModel(
        factory = viewModelFactory {
            initializer { OrganizerViewModel(repository = dependencies.organizerRepository) }
        },
    )
    val tags by viewModel.tags.collectAsStateWithLifecycle()
    val message by viewModel.message.collectAsStateWithLifecycle()

    TagsScreen(
        tags = tags,
        available = viewModel.organizerAvailable,
        message = message,
        onCreate = viewModel::createTag,
        onRename = viewModel::renameTag,
        onMerge = viewModel::mergeTag,
        onDelete = viewModel::deleteTag,
    )
}

@Composable
fun TagsScreen(
    tags: List<TagCount>,
    available: Boolean,
    message: CollectionMessage?,
    onCreate: (String) -> Unit,
    onRename: (TagId, String) -> Unit,
    onMerge: (TagId, TagId) -> Unit,
    onDelete: (TagId) -> Unit,
    modifier: Modifier = Modifier,
) {
    var newName by rememberSaveable { mutableStateOf("") }
    var renameTarget by remember { mutableStateOf<TagCount?>(null) }
    var mergeSource by remember { mutableStateOf<TagCount?>(null) }

    Column(
        modifier = modifier.fillMaxSize().padding(AppTheme.spacing.lg),
        verticalArrangement = Arrangement.spacedBy(AppTheme.spacing.sm),
    ) {
        Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
            Text(
                text = "标签",
                fontSize = 34.sp,
                fontWeight = FontWeight.Bold,
                color = AppTheme.colors.contentPrimary,
                modifier = Modifier.weight(1f).testTag("tags.title"),
            )
            Text(
                text = "${tags.size} 个标签",
                style = AppTheme.typography.labelSmall,
                color = AppTheme.colors.contentMuted,
            )
        }

        if (!available) {
            Text(
                text = "标签管理不可用。",
                style = AppTheme.typography.bodyMedium,
                color = AppTheme.colors.contentMuted,
                modifier = Modifier.testTag("tags.unavailable"),
            )
            return@Column
        }

        if (message != null) {
            FeedbackBanner(kind = message.kind, message = message.text)
        }

        Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(
                value = newName,
                onValueChange = { newName = it },
                modifier = Modifier.weight(1f).testTag("tags.new"),
                label = { Text("新建标签") },
                singleLine = true,
            )
            AppTextButton(
                text = "新建",
                onClick = {
                    if (newName.isNotBlank()) {
                        onCreate(newName.trim())
                        newName = ""
                    }
                },
                modifier = Modifier.testTag("tags.create"),
            )
        }

        HorizontalDivider(color = AppTheme.colors.border)

        if (tags.isEmpty()) {
            Text(
                text = "还没有标签。给书签加标签后会显示在这里。",
                style = AppTheme.typography.bodyMedium,
                color = AppTheme.colors.contentMuted,
                modifier = Modifier.padding(vertical = AppTheme.spacing.lg).testTag("tags.empty"),
            )
        } else {
            LazyColumn(modifier = Modifier.fillMaxSize().testTag("tags.list")) {
                items(tags, key = { it.tag.id.value }) { row ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .padding(vertical = AppTheme.spacing.xs)
                            .testTag("tags.row.${row.tag.id.value}"),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(AppTheme.spacing.xs),
                    ) {
                        Text(
                            text = row.tag.name,
                            style = AppTheme.typography.bodyMedium,
                            color = AppTheme.colors.contentPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f).testTag("tags.name.${row.tag.id.value}"),
                        )
                        Text(
                            text = row.count.toString(),
                            style = AppTheme.typography.labelSmall,
                            color = AppTheme.colors.contentMuted,
                            modifier = Modifier.testTag("tags.count.${row.tag.id.value}"),
                        )
                        AppTextButton(
                            text = "改名",
                            onClick = { renameTarget = row },
                            modifier = Modifier.testTag("tags.rename.${row.tag.id.value}"),
                        )
                        AppTextButton(
                            text = "合并",
                            onClick = { mergeSource = row },
                            modifier = Modifier.testTag("tags.merge.${row.tag.id.value}"),
                        )
                        AppTextButton(
                            text = "删除",
                            onClick = { onDelete(row.tag.id) },
                            modifier = Modifier.testTag("tags.delete.${row.tag.id.value}"),
                        )
                    }
                }
            }
        }
    }

    renameTarget?.let { target ->
        var text by remember(target) { mutableStateOf(target.tag.name) }
        AlertDialog(
            onDismissRequest = { renameTarget = null },
            title = { Text("重命名标签") },
            text = {
                OutlinedTextField(
                    value = text,
                    onValueChange = { text = it },
                    singleLine = true,
                    modifier = Modifier.testTag("tags.renameInput"),
                )
            },
            confirmButton = {
                AppTextButton(
                    text = "确定",
                    onClick = { if (text.isNotBlank()) { onRename(target.tag.id, text.trim()); renameTarget = null } },
                    modifier = Modifier.testTag("tags.renameConfirm"),
                )
            },
            dismissButton = { AppTextButton(text = "取消", onClick = { renameTarget = null }) },
        )
    }

    mergeSource?.let { source ->
        AlertDialog(
            onDismissRequest = { mergeSource = null },
            title = { Text("合并「${source.tag.name}」到…") },
            text = {
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    tags.filter { it.tag.id != source.tag.id }.forEach { target ->
                        Text(
                            text = target.tag.name,
                            style = AppTheme.typography.bodyMedium,
                            color = AppTheme.colors.contentPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { onMerge(source.tag.id, target.tag.id); mergeSource = null }
                                .padding(vertical = AppTheme.spacing.sm)
                                .testTag("tags.mergeTarget.${target.tag.id.value}"),
                        )
                    }
                }
            },
            confirmButton = { AppTextButton(text = "取消", onClick = { mergeSource = null }) },
        )
    }
}