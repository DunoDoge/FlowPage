package com.dunodoge.flowpage.feature.intake

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.createSavedStateHandle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.dunodoge.flowpage.core.contracts.Connectivity
import com.dunodoge.flowpage.core.contracts.ExistingBookmarkLocation
import com.dunodoge.flowpage.core.contracts.IntakeItem
import com.dunodoge.flowpage.core.contracts.IntakeValidation
import com.dunodoge.flowpage.core.model.IntakeItemId
import com.dunodoge.flowpage.core.ui.component.AppPrimaryButton
import com.dunodoge.flowpage.core.ui.component.AppSecondaryButton
import com.dunodoge.flowpage.core.ui.component.AppTextButton
import com.dunodoge.flowpage.core.ui.component.FeedbackBanner
import com.dunodoge.flowpage.core.ui.component.LoadingState
import com.dunodoge.flowpage.core.ui.theme.AppTheme
import com.dunodoge.flowpage.core.ui.theme.FeedbackKind
import com.dunodoge.flowpage.feature.shell.FeatureDependencies

/**
 * Stateful route: builds the [IntakeViewModel] from the composition root and binds its state. The
 * production composition root always supplies the intake use cases; a missing dependency is a wiring
 * bug surfaced honestly instead of a fake screen (spec: no placeholder intake entry).
 */
@Composable
fun IntakeRoute(
    dependencies: FeatureDependencies,
    onClose: () -> Unit,
    initialLaunch: IntakeLaunch? = null,
) {
    val intakeUseCases = dependencies.intakeUseCases
    val previewUseCase = dependencies.intakePreviewUseCase
    if (intakeUseCases == null || previewUseCase == null) {
        IntakeUnavailable(onClose)
        return
    }
    val context = LocalContext.current
    val viewModel: IntakeViewModel = viewModel(
        factory = viewModelFactory {
            initializer {
                IntakeViewModel(
                    savedStateHandle = createSavedStateHandle(),
                    intakeUseCases = intakeUseCases,
                    previewUseCase = previewUseCase,
                    clipboardReader = { readClipboardText(context) },
                    captureUseCase = dependencies.captureUseCase,
                    connectivitySource = dependencies.connectivity,
                )
            }
        },
    )
    val launchToken = initialLaunch?.token
    LaunchedEffect(launchToken) {
        if (initialLaunch != null && launchToken != null) {
            viewModel.applyExternalLaunch(initialLaunch.source, initialLaunch.rawText)
        }
    }
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    IntakeScreen(
        state = state,
        onInputChange = viewModel::onInputChange,
        onPreview = viewModel::onPreview,
        onRemoveItem = viewModel::onRemoveItem,
        onConfirm = viewModel::onConfirm,
        onRetryFailed = viewModel::onRetryFailed,
        onBackToEdit = viewModel::onBackToEdit,
        onCancel = { viewModel.onCancel(); onClose() },
        onComplete = { viewModel.onComplete(); onClose() },
        onPaste = viewModel::onPaste,
        onRetryCapture = viewModel::onRetryCapture,
        onOpenOriginal = { url -> openInBrowser(context, url) },
    )
}

@Composable
private fun IntakeUnavailable(onClose: () -> Unit) {
    Column(
        modifier = Modifier.fillMaxSize().padding(AppTheme.spacing.xl),
        verticalArrangement = Arrangement.spacedBy(AppTheme.spacing.md),
    ) {
        Text(
            text = "收笺暂不可用",
            style = AppTheme.typography.titleLarge,
            color = AppTheme.colors.contentPrimary,
        )
        Text(
            text = "收笺组件未完成装配，请稍后重试。",
            style = AppTheme.typography.bodyMedium,
            color = AppTheme.colors.contentSecondary,
        )
        AppTextButton(text = "返回", onClick = onClose)
    }
}

/** Stateless intake screen; a pure function of [state] so every representative state is testable. */
@Composable
fun IntakeScreen(
    state: IntakeUiState,
    onInputChange: (String) -> Unit,
    onPreview: () -> Unit,
    onRemoveItem: (IntakeItemId) -> Unit,
    onConfirm: () -> Unit,
    onRetryFailed: () -> Unit,
    onBackToEdit: () -> Unit,
    onCancel: () -> Unit,
    onComplete: () -> Unit,
    modifier: Modifier = Modifier,
    onPaste: (() -> Unit)? = null,
    onRetryCapture: (IntakeItemId) -> Unit = {},
    onOpenOriginal: (String) -> Unit = {},
) {
    Column(
        modifier = modifier.fillMaxSize().padding(AppTheme.spacing.lg),
        verticalArrangement = Arrangement.spacedBy(AppTheme.spacing.md),
    ) {
        Text(
            text = "收下链接",
            style = AppTheme.typography.titleLarge,
            color = AppTheme.colors.contentPrimary,
        )
        Text(
            text = "确认后才会保存到本地库；取消不会写入任何内容。",
            style = AppTheme.typography.bodyMedium,
            color = AppTheme.colors.contentSecondary,
        )
        if (state.connectivity == Connectivity.OFFLINE) {
            FeedbackBanner(
                kind = FeedbackKind.WARNING,
                message = "当前离线：链接会先保存到本地，元数据与同步待联网后继续。",
                modifier = Modifier.testTag("intake.offline"),
            )
        }
        Box(modifier = Modifier.fillMaxWidth().weight(1f)) {
            when (state) {
                is IntakeUiState.Editing -> EditingContent(state, onInputChange, onPreview, onCancel, onPaste)
                is IntakeUiState.Preview -> PreviewContent(state, onRemoveItem, onConfirm, onBackToEdit, onCancel)
                is IntakeUiState.Confirming -> ConfirmingContent(state)
                is IntakeUiState.Result ->
                    ResultContent(state, onRetryFailed, onComplete, onRetryCapture, onOpenOriginal)
            }
        }
    }
}

@Composable
private fun EditingContent(
    state: IntakeUiState.Editing,
    onInputChange: (String) -> Unit,
    onPreview: () -> Unit,
    onCancel: () -> Unit,
    onPaste: (() -> Unit)?,
) {
    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(AppTheme.spacing.md),
    ) {
        if (onPaste != null) {
            AppTextButton(
                text = "从剪贴板粘贴",
                onClick = onPaste,
                enabled = !state.preparing,
                modifier = Modifier.testTag("intake.paste"),
            )
        }
        OutlinedTextField(
            value = state.rawInput,
            onValueChange = onInputChange,
            modifier = Modifier.fillMaxWidth().testTag("intake.input"),
            label = { Text("链接或文本（可包含多个链接）") },
            minLines = 4,
            enabled = !state.preparing,
        )
        if (state.isEmpty) {
            Text(
                text = "输入至少一个 http(s) 链接后可预览。",
                style = AppTheme.typography.labelSmall,
                color = AppTheme.colors.contentMuted,
                modifier = Modifier.testTag("intake.empty"),
            )
        }
        state.issue?.let { issue ->
            FeedbackBanner(
                kind = FeedbackKind.ERROR,
                message = issueMessage(issue),
                modifier = Modifier.testTag("intake.inputIssue"),
            )
        }
        state.error?.let { error ->
            FeedbackBanner(kind = FeedbackKind.ERROR, message = error.message)
        }
        if (state.preparing) {
            LoadingState(message = "正在识别链接…")
        }
        AppPrimaryButton(
            text = "预览",
            onClick = onPreview,
            enabled = state.canPreview,
            modifier = Modifier.testTag("intake.preview"),
        )
        AppTextButton(text = "取消", onClick = onCancel, modifier = Modifier.testTag("intake.cancel"))
    }
}

@Composable
private fun PreviewContent(
    state: IntakeUiState.Preview,
    onRemoveItem: (IntakeItemId) -> Unit,
    onConfirm: () -> Unit,
    onBackToEdit: () -> Unit,
    onCancel: () -> Unit,
) {
    Column(
        modifier = Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(AppTheme.spacing.md),
    ) {
        Text(
            text = "识别 ${state.recognizedCount} 个链接 · 有效 ${state.validCount} · 无效 ${state.invalidCount}",
            style = AppTheme.typography.labelSmall,
            color = AppTheme.colors.contentSecondary,
            modifier = Modifier.testTag("intake.summary"),
        )
        if (state.existingCount > 0) {
            Text(
                text = "其中 ${state.existingCount} 个已在库中",
                style = AppTheme.typography.labelSmall,
                color = AppTheme.colors.contentMuted,
            )
        }
        state.error?.let { error ->
            FeedbackBanner(kind = FeedbackKind.ERROR, message = error.message)
        }
        LazyColumn(
            modifier = Modifier.fillMaxWidth().weight(1f).testTag("intake.preview.list"),
            verticalArrangement = Arrangement.spacedBy(AppTheme.spacing.sm),
        ) {
            items(items = state.items, key = { it.itemId.value }) { item ->
                PreviewItemRow(
                    item = item,
                    removing = state.removingItemId == item.itemId,
                    onRemove = { onRemoveItem(item.itemId) },
                )
            }
        }
        AppPrimaryButton(
            text = if (state.isBatch) "确认收下（${state.validCount}）" else "确认收下",
            onClick = onConfirm,
            enabled = state.canConfirm && state.removingItemId == null,
            modifier = Modifier.testTag("intake.confirm"),
        )
        Row(horizontalArrangement = Arrangement.spacedBy(AppTheme.spacing.sm)) {
            AppTextButton(text = "返回修改", onClick = onBackToEdit, modifier = Modifier.testTag("intake.backToEdit"))
            AppTextButton(text = "取消", onClick = onCancel, modifier = Modifier.testTag("intake.cancel"))
        }
    }
}

@Composable
private fun PreviewItemRow(item: IntakeItem, removing: Boolean, onRemove: () -> Unit) {
    var expanded by rememberSaveable(item.itemId.value) { mutableStateOf(false) }
    val fullUrl = item.normalizedUrl?.value ?: item.candidateUrl ?: item.rawText
    Column(
        modifier = Modifier.fillMaxWidth().padding(vertical = AppTheme.spacing.sm),
        verticalArrangement = Arrangement.spacedBy(AppTheme.spacing.xxs),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = statusLabel(item),
                style = AppTheme.typography.labelSmall,
                color = statusColor(item),
            )
            TextButton(
                onClick = onRemove,
                enabled = !removing,
                modifier = Modifier.testTag("intake.item.remove.${item.itemId.value}"),
            ) {
                Text(text = "移除", style = AppTheme.typography.labelSmall)
            }
        }
        Text(
            text = fullUrl,
            style = AppTheme.typography.bodyMedium,
            color = if (item.validation == IntakeValidation.OK) {
                AppTheme.colors.contentPrimary
            } else {
                AppTheme.colors.contentMuted
            },
            maxLines = if (expanded) Int.MAX_VALUE else 1,
            overflow = if (expanded) TextOverflow.Clip else TextOverflow.Ellipsis,
            modifier = Modifier.fillMaxWidth().testTag("intake.item.url.${item.itemId.value}"),
        )
        TextButton(
            onClick = { expanded = !expanded },
            modifier = Modifier.testTag("intake.item.fullUrl.${item.itemId.value}"),
        ) {
            Text(
                text = if (expanded) "收起完整链接" else "查看完整链接",
                style = AppTheme.typography.labelSmall,
                color = AppTheme.colors.actionPrimary,
            )
        }
        item.existingLocation?.let { location ->
            Text(
                text = existingLabel(location),
                style = AppTheme.typography.labelSmall,
                color = AppTheme.colors.statusInfo,
            )
        }
        HorizontalDivider(color = AppTheme.colors.border)
    }
}

@Composable
private fun ConfirmingContent(state: IntakeUiState.Confirming) {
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
        Text(
            text = "正在收下…",
            style = AppTheme.typography.titleMedium,
            color = AppTheme.colors.contentPrimary,
        )
        LinearProgressIndicator(
            progress = { fraction },
            modifier = Modifier.fillMaxWidth().testTag("intake.progress"),
        )
        Text(
            text = "已处理 ${progress.processed}/${progress.total}",
            style = AppTheme.typography.bodyMedium,
            color = AppTheme.colors.contentSecondary,
            modifier = Modifier.testTag("intake.progress.text"),
        )
        Text(
            text = progressCountsText(progress),
            style = AppTheme.typography.labelSmall,
            color = AppTheme.colors.contentMuted,
            modifier = Modifier.testTag("intake.progress.counts"),
        )
    }
}

@Composable
private fun ResultContent(
    state: IntakeUiState.Result,
    onRetryFailed: () -> Unit,
    onComplete: () -> Unit,
    onRetryCapture: (IntakeItemId) -> Unit,
    onOpenOriginal: (String) -> Unit,
) {
    val result = state.result
    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(AppTheme.spacing.md),
    ) {
        Text(
            text = "收下完成",
            style = AppTheme.typography.titleMedium,
            color = AppTheme.colors.contentPrimary,
            modifier = Modifier.testTag("intake.result"),
        )
        Text(
            text = "新增 ${result.newCount} · 已存在 ${result.existingCount} · " +
                "无效 ${result.invalidCount} · 失败 ${result.failedCount}（共 ${result.total}）",
            style = AppTheme.typography.bodyMedium,
            color = AppTheme.colors.contentSecondary,
            modifier = Modifier.testTag("intake.result.counts"),
        )
        if (state.connectivity == Connectivity.OFFLINE && result.savedItems.isNotEmpty()) {
            FeedbackBanner(
                kind = FeedbackKind.INFO,
                message = "当前离线：已保存的书签待同步，元数据待联网后获取。",
                modifier = Modifier.testTag("intake.result.offline"),
            )
        }
        if (result.hasFailed) {
            FeedbackBanner(
                kind = FeedbackKind.WARNING,
                message = "${result.failedCount} 个链接未收藏（本地保存失败），输入与预览已保留，可重试。",
                modifier = Modifier.testTag("intake.result.failedBanner"),
            )
            AppSecondaryButton(
                text = "重试失败项（${result.failedCount}）",
                onClick = onRetryFailed,
                modifier = Modifier.testTag("intake.retryFailed"),
            )
        }
        if (result.savedItems.isNotEmpty()) {
            Text(
                text = "已保存条目",
                style = AppTheme.typography.labelSmall,
                color = AppTheme.colors.contentMuted,
            )
            result.savedItems.forEach { saved ->
                SavedItemRow(saved, onRetryCapture, onOpenOriginal)
            }
        }
        AppPrimaryButton(
            text = "完成",
            onClick = onComplete,
            modifier = Modifier.testTag("intake.done"),
        )
    }
}

@Composable
private fun SavedItemRow(
    item: IntakeSavedItem,
    onRetryCapture: (IntakeItemId) -> Unit,
    onOpenOriginal: (String) -> Unit,
) {
    Column(
        modifier = Modifier.fillMaxWidth().padding(vertical = AppTheme.spacing.sm),
        verticalArrangement = Arrangement.spacedBy(AppTheme.spacing.xxs),
    ) {
        Text(
            text = enrichmentLabel(item),
            style = AppTheme.typography.labelSmall,
            color = enrichmentColor(item),
            modifier = Modifier.testTag("intake.saved.status.${item.itemId.value}"),
        )
        Text(
            text = item.fallbackTitle,
            style = AppTheme.typography.bodyMedium,
            color = AppTheme.colors.contentPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            text = item.url,
            style = AppTheme.typography.labelSmall,
            color = AppTheme.colors.contentMuted,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(AppTheme.spacing.sm)) {
            if (item.canOpenOriginal) {
                AppTextButton(
                    text = "打开原文",
                    onClick = { onOpenOriginal(item.url) },
                    modifier = Modifier.testTag("intake.saved.openOriginal.${item.itemId.value}"),
                )
            }
            if (item.canRetryCapture) {
                AppTextButton(
                    text = "稍后重试抓取",
                    onClick = { onRetryCapture(item.itemId) },
                    modifier = Modifier.testTag("intake.saved.retryCapture.${item.itemId.value}"),
                )
            }
        }
        HorizontalDivider(color = AppTheme.colors.border)
    }
}

private fun progressCountsText(progress: IntakeProgressSnapshot): String =
    "新增 ${progress.newCount} · 已存在 ${progress.existingCount} · " +
        "无效 ${progress.invalidCount} · 失败 ${progress.failedCount}"

private fun issueMessage(issue: IntakeInputIssue): String = when (issue) {
    IntakeInputIssue.EMPTY -> "请输入链接后再预览。"
    IntakeInputIssue.NO_SAFE_URL -> "未识别到 http(s) 链接，请补全协议后重试。"
    IntakeInputIssue.UNSAFE_SCHEME -> "仅支持 http/https 链接，请移除不安全的协议。"
    IntakeInputIssue.MALFORMED -> "链接格式有误，请检查后修改。"
    IntakeInputIssue.CLIPBOARD_UNAVAILABLE -> "未能读取剪贴板内容，请手动输入链接。"
}

private fun statusLabel(item: IntakeItem): String = when {
    item.validation != IntakeValidation.OK -> "无效"
    item.existingLocation != null -> "已在库中"
    else -> "新增"
}

@Composable
private fun statusColor(item: IntakeItem) = when {
    item.validation != IntakeValidation.OK -> AppTheme.colors.statusError
    item.existingLocation != null -> AppTheme.colors.statusInfo
    else -> AppTheme.colors.statusSuccess
}

private fun enrichmentLabel(item: IntakeSavedItem): String = when (item.status) {
    IntakeEnrichmentStatus.PENDING -> "已保存 · 元数据待获取"
    IntakeEnrichmentStatus.CAPTURED -> "已保存 · 已获取元数据"
    IntakeEnrichmentStatus.UNSUPPORTED -> "已保存 · 暂无可用增强"
    IntakeEnrichmentStatus.FAILED -> "已保存 · 抓取失败（可用回退标题）"
    IntakeEnrichmentStatus.STALE -> "已保存 · 条目已变更，未覆盖"
    IntakeEnrichmentStatus.ALREADY_PRESENT -> "已在库中"
    IntakeEnrichmentStatus.NOT_SAVED -> "未收藏"
}

@Composable
private fun enrichmentColor(item: IntakeSavedItem) = when (item.status) {
    IntakeEnrichmentStatus.PENDING -> AppTheme.colors.statusInfo
    IntakeEnrichmentStatus.FAILED -> AppTheme.colors.statusError
    IntakeEnrichmentStatus.STALE -> AppTheme.colors.contentMuted
    IntakeEnrichmentStatus.UNSUPPORTED -> AppTheme.colors.contentMuted
    IntakeEnrichmentStatus.ALREADY_PRESENT -> AppTheme.colors.statusInfo
    IntakeEnrichmentStatus.CAPTURED -> AppTheme.colors.statusSuccess
    IntakeEnrichmentStatus.NOT_SAVED -> AppTheme.colors.statusError
}

private fun existingLabel(location: ExistingBookmarkLocation): String {
    if (location.inTrash) return "已在库中 · 回收站"
    val path = location.folderPath.joinToString("/") { it.name }.ifBlank { "根目录" }
    return "已在库中 · $path"
}