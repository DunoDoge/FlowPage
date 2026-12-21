package com.dunodoge.flowpage.core.ui.component

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.dunodoge.flowpage.core.ui.theme.AppTheme
import com.dunodoge.flowpage.core.ui.theme.FeedbackKind

/**
 * Reusable status containers (design D03 / task 5.3). Each one maps a specific screen state to a
 * consistent, accessible presentation. Keeping them here means the collection, sync and settings
 * pages never re-implement empty / filtered / offline / error styling or wording on their own.
 */
@Composable
fun EmptyState(
    title: String,
    message: String,
    modifier: Modifier = Modifier,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null,
) {
    Column(
        modifier = modifier.fillMaxWidth().padding(AppTheme.spacing.xl),
        verticalArrangement = Arrangement.spacedBy(AppTheme.spacing.md, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            text = title,
            style = AppTheme.typography.titleMedium,
            color = AppTheme.colors.contentPrimary,
            textAlign = TextAlign.Center,
        )
        Text(
            text = message,
            style = AppTheme.typography.bodyMedium,
            color = AppTheme.colors.contentSecondary,
            textAlign = TextAlign.Center,
        )
        if (actionLabel != null && onAction != null) {
            AppPrimaryButton(text = actionLabel, onClick = onAction)
        }
    }
}

@Composable
fun FilteredEmptyState(
    onClearFilter: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier.fillMaxWidth().padding(AppTheme.spacing.xl),
        verticalArrangement = Arrangement.spacedBy(AppTheme.spacing.md, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            text = "当前筛选没有结果",
            style = AppTheme.typography.titleMedium,
            color = AppTheme.colors.contentPrimary,
            textAlign = TextAlign.Center,
        )
        Text(
            text = "换个关键词或清除筛选后再试试。",
            style = AppTheme.typography.bodyMedium,
            color = AppTheme.colors.contentSecondary,
            textAlign = TextAlign.Center,
        )
        AppSecondaryButton(text = "清除筛选", onClick = onClearFilter)
    }
}

@Composable
fun OfflineState(
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier.fillMaxWidth().padding(AppTheme.spacing.lg),
        verticalArrangement = Arrangement.spacedBy(AppTheme.spacing.md),
    ) {
        FeedbackBanner(
            kind = FeedbackKind.WARNING,
            message = "当前处于离线状态，本地内容仍可浏览和编辑。",
        )
        AppSecondaryButton(text = "重试", onClick = onRetry)
    }
}

/** A slim, in-content offline indicator used when local content is still shown. */
@Composable
fun OfflineBanner(
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
) {
    FeedbackBanner(
        kind = FeedbackKind.WARNING,
        message = "当前离线，已显示本地内容。",
        modifier = modifier,
        actionLabel = "重试",
        onAction = onRetry,
    )
}

@Composable
fun ErrorState(
    message: String,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier.fillMaxWidth().padding(AppTheme.spacing.lg),
        verticalArrangement = Arrangement.spacedBy(AppTheme.spacing.md),
    ) {
        FeedbackBanner(kind = FeedbackKind.ERROR, message = message)
        AppSecondaryButton(text = "重试", onClick = onRetry)
    }
}