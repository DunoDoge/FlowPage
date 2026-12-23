package com.dunodoge.flowpage.feature.transfer

import android.content.ContentResolver

import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll

import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.dunodoge.flowpage.core.contracts.ImportMetadataField
import com.dunodoge.flowpage.core.contracts.ImportPreview
import com.dunodoge.flowpage.core.model.AppErrorCode
import com.dunodoge.flowpage.core.ui.component.AppPrimaryButton
import com.dunodoge.flowpage.core.ui.component.AppSecondaryButton
import com.dunodoge.flowpage.core.ui.component.AppTextButton
import com.dunodoge.flowpage.core.ui.component.EmptyState
import com.dunodoge.flowpage.core.ui.component.FeedbackBanner
import com.dunodoge.flowpage.core.ui.component.LoadingState
import com.dunodoge.flowpage.core.ui.theme.AppTheme
import com.dunodoge.flowpage.core.ui.theme.FeedbackKind
import com.dunodoge.flowpage.feature.shell.FeatureDependencies

/** MIME types claimed by the in-app SAF picker (task 9.5) — matches the manifest entry points. */
private val IMPORT_MIME_TYPES = arrayOf("text/html", "application/xhtml+xml", "application/json")

/**
 * Import host rendered as a full-height, scrollable Material3 [ModalBottomSheet] inside the Settings page
 * context (task 15 — information-architecture alignment with the reference product). It builds the
 * [ImportViewModel] from the composition root, wires the SAF OpenDocument picker, and hosts the existing
 * stateless [ImportScreen]. Closing the sheet cancels (never writes). [sessionKey] makes a fresh ViewModel
 * per sheet open so state never leaks across openings. The production root always supplies
 * [FeatureDependencies.transferUseCases] and [FeatureDependencies.importSourceHolder]; a missing
 * dependency surfaces honestly (no fake entry).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ImportSheetHost(
    dependencies: FeatureDependencies,
    initialUri: String?,
    sessionKey: Int,
    onDismiss: () -> Unit,
) {
    val transferUseCases = dependencies.transferUseCases
    val sourceHolder = dependencies.importSourceHolder
    if (transferUseCases == null || sourceHolder == null) {
        val unavailableSheet = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        ModalBottomSheet(
            onDismissRequest = onDismiss,
            sheetState = unavailableSheet,
            modifier = Modifier.testTag("import.sheet"),
        ) {
            ImportUnavailable(onDismiss)
        }
        return
    }
    val context = LocalContext.current
    val viewModel: ImportViewModel = viewModel(
        key = "import-session-$sessionKey",
        factory = viewModelFactory {
            initializer {
                ImportViewModel(
                    transferUseCases = transferUseCases,
                    sourceHolder = sourceHolder,
                    metadataResolver = AndroidImportFileMetadataResolver(context.contentResolver),
                )
            }
        },
    )
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        viewModel.onPickFile(uri?.toString())
    }
    LaunchedEffect(initialUri) {
        if (!initialUri.isNullOrBlank()) viewModel.onStart(initialUri)
    }
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    // Read the latest state inside the sheet callbacks without re-creating the remembered sheet state.
    val latestState by rememberUpdatedState(state)
    val sheetState = rememberModalBottomSheetState(
        skipPartiallyExpanded = true,
        confirmValueChange = { target ->
            // While confirming, the sheet must not hide (a hidden sheet would keep writing with no UI).
            latestState !is ImportUiState.Confirming || target != SheetValue.Hidden
        },
    )
    ModalBottomSheet(
        onDismissRequest = {
            if (latestState !is ImportUiState.Confirming) {
                viewModel.onCancel()
                onDismiss()
            }
        },
        sheetState = sheetState,
        containerColor = AppTheme.colors.surface,
        modifier = Modifier.testTag("import.sheet"),
    ) {
        ImportScreen(
            state = state,
            onConfirm = viewModel::onConfirm,
            onToggleMergeFolder = viewModel::setMergeFolderAssignment,
            onToggleMetadata = viewModel::setMetadataField,
            onTogglePreserveCreatedAt = viewModel::setPreserveCreatedAt,
            onRetryFailed = viewModel::onRetryFailed,
            onPickFile = { picker.launch(IMPORT_MIME_TYPES) },
            onCancel = { viewModel.onCancel(); onDismiss() },
            modifier = Modifier.fillMaxHeight(),
        )
    }
}

@Composable
private fun ImportUnavailable(onClose: () -> Unit) {
    Column(
        modifier = Modifier.fillMaxSize().padding(AppTheme.spacing.xl).testTag("import.unavailable"),
        verticalArrangement = Arrangement.spacedBy(AppTheme.spacing.md),
    ) {
        Text("导入暂不可用", style = AppTheme.typography.titleLarge, color = AppTheme.colors.contentPrimary)
        Text(
            "导入组件未完成装配，请稍后重试。",
            style = AppTheme.typography.bodyMedium,
            color = AppTheme.colors.contentSecondary,
        )
        AppTextButton(text = "返回", onClick = onClose)
    }
}

/** Stateless import screen; a pure function of [state] so every representative state is testable. */
@Composable
fun ImportScreen(
    state: ImportUiState,
    onConfirm: () -> Unit,
    onToggleMergeFolder: (Boolean) -> Unit,
    onToggleMetadata: (ImportMetadataField, Boolean) -> Unit,
    onTogglePreserveCreatedAt: (Boolean) -> Unit,
    onRetryFailed: () -> Unit,
    onPickFile: () -> Unit,
    onCancel: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier.fillMaxSize().padding(AppTheme.spacing.lg),
        verticalArrangement = Arrangement.spacedBy(AppTheme.spacing.md),
    ) {
        Text("导入书签", style = AppTheme.typography.titleLarge, color = AppTheme.colors.contentPrimary)
        Text(
            "确认后才会写入本地库；取消不会写入任何内容。",
            style = AppTheme.typography.bodyMedium,
            color = AppTheme.colors.contentSecondary,
        )
        Box(modifier = Modifier.fillMaxWidth().weight(1f)) {
            when (state) {
                is ImportUiState.Idle -> IdleContent(onPickFile, onCancel)
                is ImportUiState.Loading -> LoadingState(message = "正在读取并解析文件…", modifier = Modifier.testTag("import.loading"))
                is ImportUiState.Preview -> PreviewContent(
                    state = state,
                    onConfirm = onConfirm,
                    onToggleMergeFolder = onToggleMergeFolder,
                    onToggleMetadata = onToggleMetadata,
                    onTogglePreserveCreatedAt = onTogglePreserveCreatedAt,
                    onPickFile = onPickFile,
                    onCancel = onCancel,
                )
                is ImportUiState.Confirming -> ConfirmingContent(state)
                is ImportUiState.Result -> ResultContent(state, onRetryFailed, onPickFile, onCancel)
                is ImportUiState.Empty -> EmptyContent(state, onPickFile, onCancel)
                is ImportUiState.Error -> ErrorContent(state, onPickFile, onCancel)
            }
        }
    }
}

@Composable
private fun IdleContent(onPickFile: () -> Unit, onCancel: () -> Unit) {
    Column(
        modifier = Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(AppTheme.spacing.md),
    ) {
        EmptyState(
            title = "导入书签",
            message = "选择浏览器书签导出的 HTML 或流笺 JSON 文件；确认前不会写入任何内容。",
            actionLabel = "选择文件",
            onAction = onPickFile,
            modifier = Modifier.testTag("import.idle"),
        )
        AppTextButton(text = "返回", onClick = onCancel, modifier = Modifier.testTag("import.cancel"))
    }
}

@Composable
private fun PreviewContent(
    state: ImportUiState.Preview,
    onConfirm: () -> Unit,
    onToggleMergeFolder: (Boolean) -> Unit,
    onToggleMetadata: (ImportMetadataField, Boolean) -> Unit,
    onTogglePreserveCreatedAt: (Boolean) -> Unit,
    onPickFile: () -> Unit,
    onCancel: () -> Unit,
) {
    val preview = state.preview
    val supported = preview.supportedMerge
    Column(
        modifier = Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(AppTheme.spacing.md),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().weight(1f).verticalScroll(rememberScrollState()).testTag("import.preview"),
            verticalArrangement = Arrangement.spacedBy(AppTheme.spacing.sm),
        ) {
            state.displayName?.let { name ->
                Text(name, style = AppTheme.typography.labelSmall, color = AppTheme.colors.contentMuted)
            }
            Text(
                previewSummary(preview),
                style = AppTheme.typography.bodyMedium,
                color = AppTheme.colors.contentPrimary,
                modifier = Modifier.testTag("import.counts"),
            )
            if (preview.ignoredSemanticMarkerCount > 0) {
                FeedbackBanner(
                    kind = FeedbackKind.INFO,
                    message = "已忽略 ${preview.ignoredSemanticMarkerCount} 个工具栏/未归组语义标记（不影响导入）。",
                    modifier = Modifier.testTag("import.ignoredMarkers"),
                )
            }
            if (preview.folderReferenceIssues.isNotEmpty()) {
                Column(
                    modifier = Modifier.fillMaxWidth().testTag("import.danglingRefs"),
                    verticalArrangement = Arrangement.spacedBy(AppTheme.spacing.xxs),
                ) {
                    Text(
                        "悬空文件夹引用（文件内缺失，将跳过/归属无效）",
                        style = AppTheme.typography.labelLarge,
                        color = AppTheme.colors.contentSecondary,
                    )
                    preview.folderReferenceIssues.forEach { issue ->
                        Text(
                            "条目 ${issue.itemKey} · 文件夹 ${issue.externalFolderId} · 将跳过（归属无效）",
                            style = AppTheme.typography.labelSmall,
                            color = AppTheme.colors.statusError,
                            modifier = Modifier.testTag("import.danglingRef.${issue.itemKey}"),
                        )
                    }
                }
            }
            Text("合并选项（默认不改动已有书签）", style = AppTheme.typography.labelLarge, color = AppTheme.colors.contentSecondary)
            if (supported.mergeFolderAssignment) {
                MergeSwitchRow(
                    label = "按文件合并文件夹归属",
                    checked = state.options.mergeFolderAssignment,
                    onCheckedChange = onToggleMergeFolder,
                    tag = "import.mergeFolder",
                )
            }
            if (ImportMetadataField.TITLE in supported.metadataFields) {
                MergeSwitchRow(
                    label = "合并标题",
                    checked = state.options.title,
                    onCheckedChange = { onToggleMetadata(ImportMetadataField.TITLE, it) },
                    tag = "import.mergeTitle",
                )
            }
            if (ImportMetadataField.NOTE in supported.metadataFields) {
                MergeSwitchRow(
                    label = "合并备注",
                    checked = state.options.note,
                    onCheckedChange = { onToggleMetadata(ImportMetadataField.NOTE, it) },
                    tag = "import.mergeNote",
                )
            }
            MergeSwitchRow(
                label = "保留文件中的创建时间（仅新增条目）",
                checked = state.options.preserveFileCreatedAt,
                onCheckedChange = onTogglePreserveCreatedAt,
                tag = "import.preserveCreated",
            )
        }
        AppPrimaryButton(text = "确认导入", onClick = onConfirm, modifier = Modifier.testTag("import.confirm"))
        Row(horizontalArrangement = Arrangement.spacedBy(AppTheme.spacing.sm)) {
            AppTextButton(text = "重新选择", onClick = onPickFile, modifier = Modifier.testTag("import.repick"))
            AppTextButton(text = "取消", onClick = onCancel, modifier = Modifier.testTag("import.cancel"))
        }
    }
}

@Composable
private fun MergeSwitchRow(
    label: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    tag: String,
) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = AppTheme.spacing.xs),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(label, style = AppTheme.typography.bodyMedium, color = AppTheme.colors.contentPrimary)
        Switch(checked = checked, onCheckedChange = onCheckedChange, modifier = Modifier.testTag(tag))
    }
}

@Composable
private fun ConfirmingContent(state: ImportUiState.Confirming) {
    val progress = state.progress
    val fraction = if (progress.total > 0) {
        (progress.processed.toFloat() / progress.total.toFloat()).coerceIn(0f, 1f)
    } else {
        0f
    }
    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(AppTheme.spacing.md),
    ) {
        Text("正在导入…", style = AppTheme.typography.titleMedium, color = AppTheme.colors.contentPrimary)
        LinearProgressIndicator(
            progress = { fraction },
            modifier = Modifier.fillMaxWidth().testTag("import.progress"),
        )
        Text(
            "已处理 ${progress.processed}/${progress.total}",
            style = AppTheme.typography.bodyMedium,
            color = AppTheme.colors.contentSecondary,
            modifier = Modifier.testTag("import.progress.text"),
        )
    }
}

@Composable
private fun ResultContent(
    state: ImportUiState.Result,
    onRetryFailed: () -> Unit,
    onPickFile: () -> Unit,
    onCancel: () -> Unit,
) {
    val result = state.result
    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).testTag("import.result"),
        verticalArrangement = Arrangement.spacedBy(AppTheme.spacing.md),
    ) {
        Text("导入完成", style = AppTheme.typography.titleMedium, color = AppTheme.colors.contentPrimary)
        Text(
            resultSummary(result),
            style = AppTheme.typography.bodyMedium,
            color = AppTheme.colors.contentSecondary,
            modifier = Modifier.testTag("import.result.counts"),
        )
        if (result.hasFailed) {
            FeedbackBanner(
                kind = FeedbackKind.WARNING,
                message = "${result.failedCount} 个条目导入失败（本地写入失败），可重试（幂等，不会重复写入）。",
                modifier = Modifier.testTag("import.result.failedBanner"),
            )
            Text("失败项", style = AppTheme.typography.labelLarge, color = AppTheme.colors.contentSecondary)
            result.failedItems.forEach { failed ->
                Text(
                    "条目 ${failed.itemKey} · ${errorLabel(failed.error)}",
                    style = AppTheme.typography.labelSmall,
                    color = AppTheme.colors.statusError,
                    modifier = Modifier.testTag("import.result.failed.${failed.itemKey}"),
                )
            }
            AppSecondaryButton(
                text = "重试失败项（${result.failedCount}）",
                onClick = onRetryFailed,
                modifier = Modifier.testTag("import.retryFailed"),
            )
        }
        AppPrimaryButton(text = "完成", onClick = onCancel, modifier = Modifier.testTag("import.done"))
        AppTextButton(text = "重新选择文件", onClick = onPickFile, modifier = Modifier.testTag("import.repick"))
    }
}

@Composable
private fun EmptyContent(state: ImportUiState.Empty, onPickFile: () -> Unit, onCancel: () -> Unit) {
    Column(
        modifier = Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(AppTheme.spacing.md),
    ) {
        EmptyState(
            title = state.failure.title,
            message = state.failure.message,
            actionLabel = "重新选择",
            onAction = onPickFile,
            modifier = Modifier.testTag("import.empty"),
        )
        AppTextButton(text = "返回", onClick = onCancel, modifier = Modifier.testTag("import.cancel"))
    }
}

@Composable
private fun ErrorContent(state: ImportUiState.Error, onPickFile: () -> Unit, onCancel: () -> Unit) {
    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(AppTheme.spacing.md),
    ) {
        Text(state.failure.title, style = AppTheme.typography.titleMedium, color = AppTheme.colors.contentPrimary)
        FeedbackBanner(
            kind = FeedbackKind.ERROR,
            message = state.message,
            modifier = Modifier.testTag("import.error"),
        )
        AppSecondaryButton(text = "重新选择文件", onClick = onPickFile, modifier = Modifier.testTag("import.repick"))
        AppTextButton(text = "返回", onClick = onCancel, modifier = Modifier.testTag("import.cancel"))
    }
}

private fun previewSummary(preview: ImportPreview): String = buildString {
    append("格式 ${preview.format.name} · 版本 ${preview.fileVersion}\n")
    append("总数 ${preview.totalCount} · 有效 ${preview.validCount} · 无效 ${preview.invalidCount}\n")
    append("新增 ${preview.newCount} · 合并 ${preview.mergedCount} · 已存在 ${preview.existingCount} · 跳过 ${preview.skippedCount}\n")
    append("文件夹 ${preview.folderCount} · 标签 ${preview.tagCount}")
}

private fun resultSummary(result: ImportResult): String =
    "新增 ${result.newCount} · 合并 ${result.mergedCount} · 已存在 ${result.existingCount} · " +
        "跳过 ${result.skippedCount} · 无效 ${result.invalidCount} · 失败 ${result.failedCount}（共 ${result.total}）"

private fun errorLabel(error: AppErrorCode?): String = when (error) {
    null -> "未分类"
    AppErrorCode.LOCAL_WRITE_FAILED -> "本地写入失败"
    AppErrorCode.OPERATION_ID_CONFLICT -> "操作冲突"
    AppErrorCode.IMPORT_ITEM_INVALID -> "条目无效"
    else -> error.name
}

/**
 * Production metadata reader backed by [ContentResolver] (OpenableColumns). Its blocking query is always
 * invoked from [ImportViewModel] on the IO dispatcher, never on the main thread.
 */
class AndroidImportFileMetadataResolver(
    private val resolver: ContentResolver,
) : ImportFileMetadataResolver {

    override fun sizeBytes(uriString: String): Long {
        val uri = uriString.toUri()
        val queried = runCatching {
            resolver.query(uri, arrayOf(OpenableColumns.SIZE), null, null, null)?.use { cursor ->
                if (cursor.moveToFirst() && !cursor.isNull(0)) cursor.getLong(0) else null
            }
        }.getOrNull()
        if (queried != null && queried >= 0L) return queried
        return runCatching {
            resolver.openAssetFileDescriptor(uri, "r")?.use { it.length }?.takeIf { length -> length >= 0L } ?: 0L
        }.getOrDefault(0L)
    }

    override fun displayName(uriString: String): String? = runCatching {
        resolver.query(uriString.toUri(), arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) cursor.getString(0) else null
        }
    }.getOrNull()
}
