package com.dunodoge.flowpage.feature.share

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.dunodoge.flowpage.core.contracts.AppResult
import com.dunodoge.flowpage.core.ui.component.AppPrimaryButton
import com.dunodoge.flowpage.core.ui.component.AppSecondaryButton
import com.dunodoge.flowpage.core.ui.component.AppTextButton
import com.dunodoge.flowpage.core.ui.component.FeedbackBanner
import com.dunodoge.flowpage.core.ui.component.LoadingState
import com.dunodoge.flowpage.core.ui.theme.AppTheme
import com.dunodoge.flowpage.core.ui.theme.FeedbackKind
import kotlinx.coroutines.launch

@Composable
fun ShareIntakeRoute(
    viewModel: ShareIntakeViewModel,
    onFinished: () -> Unit,
    onCancel: () -> Unit,
) {
    val url by viewModel.url.collectAsStateWithLifecycle()
    val title by viewModel.title.collectAsStateWithLifecycle()
    val status by viewModel.status.collectAsStateWithLifecycle()
    val message by viewModel.message.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    val context = LocalContext.current

    ShareIntakeScreen(
        url = url,
        title = title,
        status = status,
        message = message,
        onUrlChange = viewModel::onUrlChange,
        onTitleChange = viewModel::onTitleChange,
        onSave = {
            scope.launch {
                if (viewModel.confirm() is AppResult.Success) onFinished()
            }
        },
        onSaveAndShare = {
            scope.launch {
                if (viewModel.confirm() is AppResult.Success) {
                    ShareOut.launch(context, viewModel.sharePayload())
                    onFinished()
                }
            }
        },
        onCancel = onCancel,
    )
}

@Composable
fun ShareIntakeScreen(
    url: String,
    title: String,
    status: ShareIntakeStatus,
    message: String?,
    onUrlChange: (String) -> Unit,
    onTitleChange: (String) -> Unit,
    onSave: () -> Unit,
    onSaveAndShare: () -> Unit,
    onCancel: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier.fillMaxSize().padding(AppTheme.spacing.xl),
        verticalArrangement = Arrangement.spacedBy(AppTheme.spacing.md),
    ) {
        Text(
            text = "收下分享的链接",
            style = AppTheme.typography.titleLarge,
            color = AppTheme.colors.contentPrimary,
        )
        Text(
            text = "确认后才会保存到本地库；取消不会写入任何内容。",
            style = AppTheme.typography.bodyMedium,
            color = AppTheme.colors.contentSecondary,
        )
        OutlinedTextField(
            value = url,
            onValueChange = onUrlChange,
            modifier = Modifier.fillMaxWidth().testTag("share.url"),
            label = { Text("链接") },
            singleLine = true,
        )
        OutlinedTextField(
            value = title,
            onValueChange = onTitleChange,
            modifier = Modifier.fillMaxWidth().testTag("share.title"),
            label = { Text("标题（可选）") },
            singleLine = true,
        )
        if (message != null) {
            FeedbackBanner(kind = FeedbackKind.ERROR, message = message)
        }
        if (status == ShareIntakeStatus.SAVING) {
            LoadingState(message = "正在保存…")
        }
        Row(horizontalArrangement = Arrangement.spacedBy(AppTheme.spacing.md)) {
            AppPrimaryButton(
                text = "收下",
                onClick = onSave,
                enabled = url.isNotBlank() && status != ShareIntakeStatus.SAVING,
            )
            AppSecondaryButton(
                text = "收下并分享",
                onClick = onSaveAndShare,
                enabled = url.isNotBlank() && status != ShareIntakeStatus.SAVING,
            )
        }
        AppTextButton(text = "取消", onClick = onCancel)
    }
}