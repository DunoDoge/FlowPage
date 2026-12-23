package com.dunodoge.flowpage.feature.transfer

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.dunodoge.flowpage.core.contracts.TransferFileFormat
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

/**
 * Export host as a full-height, scrollable Material3 [ModalBottomSheet] inside the Settings page context
 * (task 10.5, same shape as import). Wires the real SAF CREATE_DOCUMENT picker (mime by format, default
 * file name from the manifest) to [ExportViewModel]; a null picker result is a truthful cancel.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ExportSheetHost(
    dependencies: FeatureDependencies,
    sessionKey: Int,
    onDismiss: () -> Unit,
) {
    val transferUseCases = dependencies.transferUseCases
    val createTarget = dependencies.createExportTarget
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    if (transferUseCases == null || createTarget == null) {
        ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheetState, modifier = Modifier.testTag("export.sheet")) {
            ExportUnavailable(onDismiss)
        }
        return
    }
    val viewModel: ExportViewModel = viewModel(
        key = "export-session-$sessionKey",
        factory = viewModelFactory {
            initializer { ExportViewModel(transferUseCases = transferUseCases, createTarget = createTarget) }
        },
    )
    val selection by viewModel.selection.collectAsStateWithLifecycle()
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val mimeType = if (selection.format == TransferFileFormat.HTML) "text/html" else "application/json"
    val createDocument = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument(mimeType)) { uri ->
        viewModel.onTargetChosen(uri?.toString())
    }
    ModalBottomSheet(
        onDismissRequest = { viewModel.dismiss(); onDismiss() },
        sheetState = sheetState,
        containerColor = AppTheme.colors.surface,
        modifier = Modifier.testTag("export.sheet"),
    ) {
        ExportScreen(
            state = state,
            selection = selection,
            onFormatChange = viewModel::setFormat,
            onIncludeTrashChange = viewModel::setIncludeTrash,
            onGenerate = {
                val manifest = viewModel.currentManifest()
                if (manifest != null) createDocument.launch(manifest.defaultFileName)
            },
            onRefresh = viewModel::refresh,
            onRetry = viewModel::retry,
            onDismiss = { viewModel.dismiss(); onDismiss() },
            modifier = Modifier.fillMaxHeight(),
        )
    }
}

@Composable
private fun ExportUnavailable(onDismiss: () -> Unit) {
    Column(
        modifier = Modifier.fillMaxSize().padding(AppTheme.spacing.xl).testTag("export.unavailable"),
        verticalArrangement = Arrangement.spacedBy(AppTheme.spacing.md),
    ) {
        Text("导出暂不可用", style = AppTheme.typography.titleLarge, color = AppTheme.colors.contentPrimary)
        AppTextButton(text = "返回", onClick = onDismiss)
    }
}

/** Stateless export sheet content; a pure function of [state] + [selection] so each state is testable. */
@Composable
fun ExportScreen(
    state: ExportUiState,
    selection: ExportSelection,
    onFormatChange: (TransferFileFormat) -> Unit,
    onIncludeTrashChange: (Boolean) -> Unit,
    onGenerate: () -> Unit,
    onRefresh: () -> Unit,
    onRetry: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier.fillMaxSize().padding(AppTheme.spacing.lg),
        verticalArrangement = Arrangement.spacedBy(AppTheme.spacing.md),
    ) {
        Text("导出书签", style = AppTheme.typography.titleLarge, color = AppTheme.colors.contentPrimary)
        Text(
            "仅在确认后写入你选择的文件；离线可用、无需存储全量权限。",
            style = AppTheme.typography.bodyMedium,
            color = AppTheme.colors.contentSecondary,
        )
        Column(
            modifier = Modifier.fillMaxWidth().weight(1f).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(AppTheme.spacing.sm),
        ) {
            Text("格式", style = AppTheme.typography.labelLarge, color = AppTheme.colors.contentSecondary)
            FormatRow("HTML", "html", selection.format == TransferFileFormat.HTML) { onFormatChange(TransferFileFormat.HTML) }
            FormatRow("JSON", "json", selection.format == TransferFileFormat.JSON) { onFormatChange(TransferFileFormat.JSON) }
            Row(
                modifier = Modifier.fillMaxWidth().padding(vertical = AppTheme.spacing.xs),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text("包含回收站条目", style = AppTheme.typography.bodyMedium, color = AppTheme.colors.contentPrimary)
                Switch(
                    checked = selection.includeTrash,
                    onCheckedChange = onIncludeTrashChange,
                    modifier = Modifier.testTag("export.includeTrash"),
                )
            }

            when (state) {
                is ExportUiState.Idle, is ExportUiState.Preparing ->
                    LoadingState(message = "正在统计导出范围…", modifier = Modifier.testTag("export.preparing"))
                is ExportUiState.Saving ->
                    LoadingState(message = "正在写入文件…", modifier = Modifier.testTag("export.saving"))
                is ExportUiState.Preview -> ExportPreview(state, onGenerate)
                is ExportUiState.Written -> {
                    Text(
                        "已写入 ${state.displayName ?: "所选文件"}（${state.bytesWritten} 字节）",
                        style = AppTheme.typography.bodyMedium,
                        color = AppTheme.colors.statusSuccess,
                        modifier = Modifier.testTag("export.written"),
                    )
                }
                is ExportUiState.Failed ->
                    FeedbackBanner(
                        kind = FeedbackKind.ERROR,
                        message = "导出失败：${exportErrorLabel(state.error)}，未写入完整文件。",
                        modifier = Modifier.testTag("export.error"),
                    )
            }
        }
        ExportActions(state, onGenerate, onRefresh, onRetry, onDismiss)
    }
}

@Composable
private fun ExportPreview(state: ExportUiState.Preview, onGenerate: () -> Unit) {
    val manifest = state.manifest
    if (state.notice == ExportNotice.RANGE_CHANGED) {
        FeedbackBanner(kind = FeedbackKind.WARNING, message = "范围已变化，已刷新预览，请重新选择保存目标并再次确认。", modifier = Modifier.testTag("export.rangeChanged"))
    }
    if (state.notice == ExportNotice.CANCELLED) {
        FeedbackBanner(kind = FeedbackKind.INFO, message = "已取消保存，未写入任何内容。", modifier = Modifier.testTag("export.cancelled"))
    }
    Text(
        "书签 ${manifest.bookmarkCount} · 文件夹 ${manifest.folderCount} · 标签 ${manifest.tagCount}\n" +
            "文件名 ${manifest.defaultFileName}",
        style = AppTheme.typography.bodyMedium,
        color = AppTheme.colors.contentPrimary,
        modifier = Modifier.testTag("export.counts"),
    )
    if (manifest.rootFallbackCount > 0) {
        FeedbackBanner(
            kind = FeedbackKind.INFO,
            message = "${manifest.rootFallbackCount} 条书签的文件夹归属不可还原，将置于根级（不丢弃）。",
            modifier = Modifier.testTag("export.rootFallback"),
        )
    }
    if (state.isEmpty) {
        Text(
            "空范围：没有可导出的书签，无法生成文件。",
            style = AppTheme.typography.bodyMedium,
            color = AppTheme.colors.contentMuted,
            modifier = Modifier.testTag("export.empty"),
        )
    }
}

@Composable
private fun ExportActions(
    state: ExportUiState,
    onGenerate: () -> Unit,
    onRefresh: () -> Unit,
    onRetry: () -> Unit,
    onDismiss: () -> Unit,
) {
    when (state) {
        is ExportUiState.Preview -> {
            AppPrimaryButton(
                text = "生成文件",
                onClick = onGenerate,
                enabled = !state.isEmpty,
                modifier = Modifier.testTag("export.generate"),
            )
            Row(horizontalArrangement = Arrangement.spacedBy(AppTheme.spacing.sm)) {
                AppTextButton(text = "刷新", onClick = onRefresh, modifier = Modifier.testTag("export.refresh"))
                AppTextButton(text = "取消", onClick = onDismiss, modifier = Modifier.testTag("export.cancel"))
            }
        }
        is ExportUiState.Written -> {
            AppPrimaryButton(text = "完成", onClick = onDismiss, modifier = Modifier.testTag("export.done"))
        }
        is ExportUiState.Failed -> {
            AppPrimaryButton(text = "重试", onClick = onRetry, modifier = Modifier.testTag("export.retry"))
            AppTextButton(text = "取消", onClick = onDismiss, modifier = Modifier.testTag("export.cancel"))
        }
        else -> {
            AppTextButton(text = "取消", onClick = onDismiss, modifier = Modifier.testTag("export.cancel"))
        }
    }
}

@Composable
private fun FormatRow(label: String, tagSuffix: String, selected: Boolean, onSelect: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .selectable(selected = selected, role = Role.RadioButton, onClick = onSelect)
            .padding(vertical = AppTheme.spacing.xs)
            .testTag("export.format.$tagSuffix"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(AppTheme.spacing.sm),
    ) {
        RadioButton(selected = selected, onClick = null)
        Text(label, style = AppTheme.typography.bodyMedium, color = AppTheme.colors.contentPrimary)
    }
}

private fun exportErrorLabel(error: AppErrorCode): String = when (error) {
    AppErrorCode.PERMISSION_DENIED -> "没有写入该位置的授权"
    AppErrorCode.LOCAL_WRITE_FAILED -> "本地写入失败"
    AppErrorCode.CANCELLED -> "已取消"
    else -> error.name
}