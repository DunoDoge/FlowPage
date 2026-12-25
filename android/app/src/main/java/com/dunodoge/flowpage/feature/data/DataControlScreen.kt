package com.dunodoge.flowpage.feature.data

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.createSavedStateHandle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.dunodoge.flowpage.core.contracts.WipeScope
import com.dunodoge.flowpage.core.ui.component.AppPrimaryButton
import com.dunodoge.flowpage.core.ui.component.AppSecondaryButton
import com.dunodoge.flowpage.core.ui.component.AppTextButton
import com.dunodoge.flowpage.core.ui.component.FeedbackBanner
import com.dunodoge.flowpage.core.ui.component.LoadingState
import com.dunodoge.flowpage.core.ui.theme.AppTheme
import com.dunodoge.flowpage.core.ui.theme.FeedbackKind
import com.dunodoge.flowpage.feature.shell.FeatureDependencies
import kotlinx.coroutines.launch

/** Decimal-word the user must type to confirm an irreversible full wipe. */
const val WIPE_CONFIRM_WORD: String = "清空"

/** Localized label for each wipe scope (only the 9 closed scopes are ever rendered). */
fun wipeScopeLabel(scope: WipeScope): String = when (scope) {
    WipeScope.SYNC_CONNECTIONS -> "同步连接"
    WipeScope.CREDENTIALS -> "同步凭据"
    WipeScope.ROOM_USER_DATA -> "收藏与关系数据"
    WipeScope.SNAPSHOTS -> "正文快照"
    WipeScope.MEDIA -> "图片缓存"
    WipeScope.READING_POSITIONS -> "阅读位置"
    WipeScope.OUTBOX -> "待同步队列"
    WipeScope.DIAGNOSTICS -> "本地诊断"
    WipeScope.PREFERENCES -> "偏好设置"
}

@Composable
fun DataControlRoute(
    dependencies: FeatureDependencies,
    onBack: () -> Unit,
) {
    val localData = dependencies.localData
    val viewModel: DataControlViewModel = viewModel(
        factory = viewModelFactory {
            initializer {
                DataControlViewModel(
                    savedStateHandle = createSavedStateHandle(),
                    clearCacheOperation = if (localData != null) {
                        { localData.maintenance.clearCache() }
                    } else {
                        null
                    },
                    wiper = dependencies.localDataWiper,
                )
            }
        },
    )
    val cache by viewModel.cache.collectAsStateWithLifecycle()
    val wipe by viewModel.wipe.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()

    DataControlScreen(
        cacheAvailable = viewModel.cacheAvailable,
        wipeAvailable = viewModel.wipeAvailable,
        cacheState = cache,
        wipeState = wipe,
        onBack = onBack,
        onRequestClearCache = viewModel::requestClearCache,
        onCancelClearCache = viewModel::cancelClearCache,
        onConfirmClearCache = { scope.launch { viewModel.confirmClearCache() } },
        onResetCache = viewModel::resetCache,
        onStartWipePreview = { scope.launch { viewModel.startWipePreview() } },
        onCancelWipePreview = viewModel::cancelWipePreview,
        onConfirmWipe = { token -> scope.launch { viewModel.confirmWipe(token) } },
        onRetryWipe = { scope.launch { viewModel.retryWipe() } },
        onResetWipe = viewModel::resetWipe,
    )
}

@Composable
fun DataControlScreen(
    cacheAvailable: Boolean,
    wipeAvailable: Boolean,
    cacheState: CacheUiState,
    wipeState: WipeUiState,
    onBack: () -> Unit,
    onRequestClearCache: () -> Unit,
    onCancelClearCache: () -> Unit,
    onConfirmClearCache: () -> Unit,
    onResetCache: () -> Unit,
    onStartWipePreview: () -> Unit,
    onCancelWipePreview: () -> Unit,
    onConfirmWipe: (String) -> Unit,
    onRetryWipe: () -> Unit,
    onResetWipe: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(
                start = AppTheme.spacing.lg,
                top = AppTheme.spacing.lg,
                end = AppTheme.spacing.lg,
                bottom = 88.dp,
            ),
        verticalArrangement = Arrangement.spacedBy(AppTheme.spacing.md),
    ) {
        Text(
            text = "数据控制",
            style = AppTheme.typography.titleLarge,
            color = AppTheme.colors.contentPrimary,
            modifier = Modifier.testTag("data_control_title"),
        )
        AppTextButton(
            text = "返回",
            onClick = onBack,
            modifier = Modifier
                .testTag("data_control_back")
                .semantics { contentDescription = "返回设置" },
        )

        if (cacheAvailable) {
            CacheSection(
                state = cacheState,
                onRequest = onRequestClearCache,
                onConfirm = onConfirmClearCache,
                onCancel = onCancelClearCache,
                onReset = onResetCache,
            )
        }
        if (wipeAvailable) {
            WipeSection(
                state = wipeState,
                onStartPreview = onStartWipePreview,
                onCancelPreview = onCancelWipePreview,
                onConfirm = onConfirmWipe,
                onRetry = onRetryWipe,
                onReset = onResetWipe,
            )
        }
    }

    if (cacheState is CacheUiState.Confirming) {
        AlertDialog(
            onDismissRequest = onCancelClearCache,
            title = { Text("清理缓存") },
            text = {
                Text(
                    "仅清理可重建的图片缓存与临时文件。收藏、正文快照、阅读位置、设置与待同步队列都会保留，" +
                        "未保留的图片需联网重新获取。",
                )
            },
            confirmButton = { TextButton(onClick = onConfirmClearCache) { Text("清理") } },
            dismissButton = { TextButton(onClick = onCancelClearCache) { Text("取消") } },
        )
    }
}

@Composable
private fun CacheSection(
    state: CacheUiState,
    onRequest: () -> Unit,
    onConfirm: () -> Unit,
    onCancel: () -> Unit,
    onReset: () -> Unit,
) {
    Column(
        modifier = Modifier.fillMaxWidth().testTag("cache_section"),
        verticalArrangement = Arrangement.spacedBy(AppTheme.spacing.sm),
    ) {
        Text(
            text = "清理缓存（可重建）",
            style = AppTheme.typography.labelLarge,
            color = AppTheme.colors.contentSecondary,
        )
        Text(
            text = "仅清除可重建的图片缓存与临时文件；收藏、正文快照、阅读位置、设置与待同步队列保留。",
            style = AppTheme.typography.labelSmall,
            color = AppTheme.colors.contentMuted,
        )
        when (state) {
            is CacheUiState.Idle, is CacheUiState.Confirming ->
                AppPrimaryButton(text = "清理缓存", onClick = onRequest, modifier = Modifier.testTag("clear_cache_button"))
            is CacheUiState.Clearing -> LoadingState(message = "正在清理缓存…")
            is CacheUiState.Done -> {
                FeedbackBanner(
                    kind = FeedbackKind.SUCCESS,
                    message = "已清理图片缓存 ${state.removedImages} 项、临时文件 ${state.removedTempFiles} 项；" +
                        "收藏、正文快照、阅读位置与设置均保留，未保留的图片需联网重新获取。",
                )
                AppSecondaryButton(text = "完成", onClick = onReset)
            }
            is CacheUiState.Error -> {
                FeedbackBanner(kind = FeedbackKind.ERROR, message = state.message)
                AppSecondaryButton(text = "重试", onClick = onRequest)
            }
        }
    }
}

@Composable
private fun WipeSection(
    state: WipeUiState,
    onStartPreview: () -> Unit,
    onCancelPreview: () -> Unit,
    onConfirm: (String) -> Unit,
    onRetry: () -> Unit,
    onReset: () -> Unit,
) {
    var confirmText by remember { mutableStateOf("") }
    Column(
        modifier = Modifier.fillMaxWidth().testTag("wipe_section"),
        verticalArrangement = Arrangement.spacedBy(AppTheme.spacing.sm),
    ) {
        Text(
            text = "清空全部本机数据",
            style = AppTheme.typography.labelLarge,
            color = AppTheme.colors.statusError,
        )
        Text(
            text = "此操作不可恢复。先预览受影响数量，再输入确认词清空本机数据。",
            style = AppTheme.typography.labelSmall,
            color = AppTheme.colors.contentMuted,
        )
        when (state) {
            is WipeUiState.Idle -> AppPrimaryButton(
                text = "查看将清空的内容",
                onClick = onStartPreview,
                modifier = Modifier.testTag("wipe_preview_button"),
            )
            is WipeUiState.Previewing -> LoadingState(message = "正在统计…")
            is WipeUiState.Confirming -> {
                ScopeCountList(state.preview.scopeCounts)
                // Remote-deletion copy is DATA-DRIVEN from the preview, never asserted unconditionally.
                val remoteNotice =
                    if (state.preview.remoteDeleted) "远端数据可能同时被删除。" else "远端数据默认不删除。"
                Text(
                    text = "不可恢复；${remoteNotice}请输入「$WIPE_CONFIRM_WORD」以确认。",
                    style = AppTheme.typography.labelSmall,
                    color = AppTheme.colors.statusError,
                )
                OutlinedTextField(
                    value = confirmText,
                    onValueChange = { confirmText = it },
                    singleLine = true,
                    label = { Text("输入「$WIPE_CONFIRM_WORD」确认") },
                    modifier = Modifier.fillMaxWidth().testTag("wipe_confirm_input"),
                )
                AppPrimaryButton(
                    text = "确认清空",
                    onClick = { onConfirm(confirmText) },
                    enabled = confirmText == WIPE_CONFIRM_WORD,
                    modifier = Modifier.testTag("wipe_confirm_button"),
                )
                AppSecondaryButton(text = "取消", onClick = onCancelPreview)
            }
            is WipeUiState.Executing -> LoadingState(message = "正在清理…")
            is WipeUiState.Done -> {
                FeedbackBanner(kind = FeedbackKind.SUCCESS, message = "本地数据已清空。")
                AppSecondaryButton(text = "完成", onClick = onReset)
            }
            is WipeUiState.Incomplete -> {
                FeedbackBanner(kind = FeedbackKind.ERROR, message = "清理未完成：仍有本地数据残留。")
                Text(
                    text = "仍需清理：",
                    style = AppTheme.typography.labelSmall,
                    color = AppTheme.colors.contentSecondary,
                )
                ScopeLabelList(state.remainingScopes, tagPrefix = "wipe_remaining")
                AppPrimaryButton(
                    text = "重试清理",
                    onClick = onRetry,
                    modifier = Modifier.testTag("wipe_retry_button"),
                )
                AppSecondaryButton(text = "稍后", onClick = onReset)
            }
            is WipeUiState.Error -> {
                FeedbackBanner(kind = FeedbackKind.ERROR, message = state.message)
                AppSecondaryButton(text = "返回", onClick = onReset)
            }
        }
    }
}

@Composable
private fun ScopeCountList(counts: Map<WipeScope, Int>) {
    Column(modifier = Modifier.fillMaxWidth().testTag("wipe_scope_list")) {
        WipeScope.values().forEach { scope ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .testTag("wipe_scope_${scope.name}"),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = wipeScopeLabel(scope),
                    style = AppTheme.typography.bodyMedium,
                    color = AppTheme.colors.contentPrimary,
                )
                Text(
                    text = "${counts[scope] ?: 0} 项",
                    style = AppTheme.typography.bodyMedium,
                    color = AppTheme.colors.contentSecondary,
                )
            }
        }
    }
}

@Composable
private fun ScopeLabelList(scopes: Set<WipeScope>, tagPrefix: String) {
    Column(modifier = Modifier.fillMaxWidth()) {
        WipeScope.values().filter { it in scopes }.forEach { scope ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .testTag("${tagPrefix}_${scope.name}"),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = wipeScopeLabel(scope),
                    style = AppTheme.typography.bodyMedium,
                    color = AppTheme.colors.contentPrimary,
                )
            }
        }
    }
}