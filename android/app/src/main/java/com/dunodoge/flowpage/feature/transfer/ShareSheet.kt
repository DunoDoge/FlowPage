package com.dunodoge.flowpage.feature.transfer

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.dunodoge.flowpage.core.contracts.AppError
import com.dunodoge.flowpage.core.contracts.ShareOutcome
import com.dunodoge.flowpage.core.contracts.SharePreview
import com.dunodoge.flowpage.core.model.AppErrorCode
import com.dunodoge.flowpage.core.model.BookmarkId
import com.dunodoge.flowpage.core.ui.component.AppPrimaryButton
import com.dunodoge.flowpage.core.ui.component.AppTextButton
import com.dunodoge.flowpage.core.ui.component.EmptyState
import com.dunodoge.flowpage.core.ui.component.FeedbackBanner
import com.dunodoge.flowpage.core.ui.component.LoadingState
import com.dunodoge.flowpage.core.ui.theme.AppTheme
import com.dunodoge.flowpage.core.ui.theme.FeedbackKind
import com.dunodoge.flowpage.feature.share.ShareOut
import com.dunodoge.flowpage.feature.share.SharePayload
import com.dunodoge.flowpage.feature.shell.FeatureDependencies

/** Android system-sharesheet launcher: reports only started/error, never a fabricated "success". */
class AndroidShareLauncher(private val context: Context) : ShareLauncher {
    override fun share(payload: SharePayload): ShareOutcome = try {
        // This launcher holds the application context (AppContainer), so startActivity needs
        // FLAG_ACTIVITY_NEW_TASK; without it Android throws "outside of an Activity context requires
        // the FLAG_ACTIVITY_NEW_TASK flag" and the system chooser never launches on real devices.
        context.startActivity(
            Intent.createChooser(ShareOut.buildSendIntent(payload), null)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        )
        ShareOutcome(started = true)
    } catch (missing: ActivityNotFoundException) {
        ShareOutcome(started = false, error = AppError(AppErrorCode.EXTERNAL_APP_MISSING))
    } catch (failure: Exception) {
        ShareOutcome(started = false, error = AppError(AppErrorCode.LOCAL_WRITE_FAILED))
    }
}

/**
 * Share host as a Material3 [ModalBottomSheet] (task 10.6). Loads the truthful [SharePreview] via the core
 * use case, previews it, then launches the real system sharesheet on confirm.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ShareSheetHost(
    dependencies: FeatureDependencies,
    bookmarkIds: Set<BookmarkId>,
    sessionKey: Int,
    onDismiss: () -> Unit,
) {
    val transferUseCases = dependencies.transferUseCases
    val shareLauncher = dependencies.shareLauncher
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    if (transferUseCases == null || shareLauncher == null) {
        ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheetState, modifier = Modifier.testTag("share.sheet")) {
            ShareUnavailable(onDismiss)
        }
        return
    }
    val viewModel: ShareViewModel = viewModel(
        key = "share-session-$sessionKey",
        factory = viewModelFactory {
            initializer { ShareViewModel(transferUseCases = transferUseCases, shareLauncher = shareLauncher) }
        },
    )
    LaunchedEffect(bookmarkIds) { viewModel.load(bookmarkIds) }
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = AppTheme.colors.surface,
        modifier = Modifier.testTag("share.sheet"),
    ) {
        ShareSheet(state = state, onConfirm = viewModel::confirm, onDismiss = onDismiss, modifier = Modifier.fillMaxHeight())
    }
}

@Composable
private fun ShareUnavailable(onDismiss: () -> Unit) {
    Column(
        modifier = Modifier.fillMaxSize().padding(AppTheme.spacing.xl).testTag("share.unavailable"),
        verticalArrangement = Arrangement.spacedBy(AppTheme.spacing.md),
    ) {
        Text("分享暂不可用", style = AppTheme.typography.titleLarge, color = AppTheme.colors.contentPrimary)
        AppTextButton(text = "返回", onClick = onDismiss)
    }
}

/** Stateless share sheet content (testable per state). */
@Composable
fun ShareSheet(
    state: ShareUiState,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier.fillMaxSize().padding(AppTheme.spacing.lg),
        verticalArrangement = Arrangement.spacedBy(AppTheme.spacing.md),
    ) {
        Text("分享", style = AppTheme.typography.titleLarge, color = AppTheme.colors.contentPrimary)
        Column(
            modifier = Modifier.fillMaxWidth().weight(1f).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(AppTheme.spacing.sm),
        ) {
            when (state) {
                is ShareUiState.Loading -> LoadingState(message = "正在准备分享…", modifier = Modifier.testTag("share.loading"))
                is ShareUiState.Preview -> when (val preview = state.preview) {
                    is SharePreview.Single -> {
                        Text(preview.title, style = AppTheme.typography.titleMedium, color = AppTheme.colors.contentPrimary, modifier = Modifier.testTag("share.single"))
                        preview.summary?.takeIf { it.isNotBlank() }?.let {
                            Text(it, style = AppTheme.typography.bodyMedium, color = AppTheme.colors.contentSecondary)
                        }
                        Text(preview.url.value, style = AppTheme.typography.labelSmall, color = AppTheme.colors.contentMuted)
                    }
                    is SharePreview.Batch -> Text(
                        preview.aggregatedText,
                        style = AppTheme.typography.bodyMedium,
                        color = AppTheme.colors.contentPrimary,
                        modifier = Modifier.testTag("share.batch"),
                    )
                }
                is ShareUiState.Result -> {
                    val outcome = state.outcome
                    when {
                        outcome.error != null -> FeedbackBanner(
                            kind = FeedbackKind.ERROR,
                            message = "无法拉起系统分享：${shareErrorLabel(outcome.error!!.code)}。",
                            modifier = Modifier.testTag("share.error"),
                        )
                        outcome.started -> Text(
                            "已打开系统分享面板（由系统应用完成，未确认结果）。",
                            style = AppTheme.typography.bodyMedium,
                            color = AppTheme.colors.contentSecondary,
                            modifier = Modifier.testTag("share.started"),
                        )
                        else -> Text(
                            "未分享（已取消）。",
                            style = AppTheme.typography.bodyMedium,
                            color = AppTheme.colors.contentSecondary,
                            modifier = Modifier.testTag("share.cancelled"),
                        )
                    }
                }
                is ShareUiState.Empty -> EmptyState(
                    title = "无可分享内容",
                    message = "所选书签已删除或在回收站，或未选择任何书签。",
                    modifier = Modifier.testTag("share.empty"),
                )
            }
        }
        ShareActions(state, onConfirm, onDismiss)
    }
}

@Composable
private fun ShareActions(state: ShareUiState, onConfirm: () -> Unit, onDismiss: () -> Unit) {
    when (state) {
        is ShareUiState.Preview -> {
            AppPrimaryButton(text = "分享", onClick = onConfirm, modifier = Modifier.testTag("share.confirm"))
            AppTextButton(text = "取消", onClick = onDismiss, modifier = Modifier.testTag("share.cancel"))
        }
        is ShareUiState.Result -> AppPrimaryButton(text = "完成", onClick = onDismiss, modifier = Modifier.testTag("share.done"))
        else -> AppTextButton(text = "关闭", onClick = onDismiss, modifier = Modifier.testTag("share.cancel"))
    }
}

private fun shareErrorLabel(error: AppErrorCode): String = when (error) {
    AppErrorCode.EXTERNAL_APP_MISSING -> "设备没有可处理分享的应用"
    else -> "分享启动失败"
}