package com.dunodoge.flowpage.feature.reader

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.dunodoge.flowpage.core.contracts.ReaderAction
import com.dunodoge.flowpage.core.contracts.ReaderState
import com.dunodoge.flowpage.core.contracts.SnapshotUnavailableReason
import com.dunodoge.flowpage.core.model.ArticleText
import com.dunodoge.flowpage.core.model.SnapshotDocument
import com.dunodoge.flowpage.core.ui.component.AppPrimaryButton
import com.dunodoge.flowpage.core.ui.component.AppSecondaryButton
import com.dunodoge.flowpage.core.ui.component.AppTextButton
import com.dunodoge.flowpage.core.ui.component.FeedbackBanner
import com.dunodoge.flowpage.core.ui.component.LoadingState
import com.dunodoge.flowpage.core.ui.theme.AppTheme
import com.dunodoge.flowpage.core.ui.theme.FeedbackKind
import com.dunodoge.flowpage.feature.reader.components.ReaderBlock

/**
 * Reader screen (tasks 7.4 / 7.5, design D12 / D14, matrix R01–R06 / R17 / R27).
 *
 * Renders the [ReaderState] contract faithfully — no state is faked:
 * - [ReaderState.Content] → a [LazyColumn] over the snapshot blocks with a stable `blockKey` key and a
 *   text/media `contentType`; long articles stay fully reachable and media arrival never moves text.
 * - [ReaderState.NoSnapshot] → the real empty state with only the actions the state actually offers
 *   (R02/R27): fetch only when [ReaderAction.FETCH_SNAPSHOT] is present, original only when a real URL is
 *   known, and no button at all when neither is available.
 * - [ReaderState.Unavailable] → a distinct message per reason plus retry / original (R03).
 * - [ReaderState.Gone] → renders nothing (the route pops); no residue of deleted content (R05).
 * - [ReaderState.Loading] → progress.
 */
@Composable
fun ReaderScreen(
    state: ReaderState,
    bookmarkTitle: String?,
    fetching: Boolean,
    message: ReaderMessage?,
    onBack: () -> Unit,
    onFetchArticle: () -> Unit,
    onRetrySnapshot: () -> Unit,
    onOpenOriginal: (() -> Unit)?,
    onDismissMessage: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier = modifier.fillMaxSize().testTag("reader.screen")) {
        ReaderTopBar(title = titleOf(state, bookmarkTitle), onBack = onBack)

        if (message != null) {
            FeedbackBanner(
                kind = message.kind,
                message = message.text,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = AppTheme.spacing.lg, vertical = AppTheme.spacing.xs)
                    .testTag("reader.message"),
                actionLabel = "知道了",
                onAction = onDismissMessage,
            )
        }

        when (state) {
            is ReaderState.Loading -> LoadingState(message = "正在打开正文…")
            is ReaderState.Content -> ReaderContent(document = state.document, bookmarkTitle = bookmarkTitle)
            is ReaderState.NoSnapshot -> NoSnapshotView(
                state = state,
                fetching = fetching,
                onFetchArticle = onFetchArticle,
                onOpenOriginal = onOpenOriginal,
            )

            is ReaderState.Unavailable -> UnavailableView(
                state = state,
                onRetrySnapshot = onRetrySnapshot,
                onOpenOriginal = onOpenOriginal,
            )

            is ReaderState.Gone -> Unit
        }
    }
}

@Composable
private fun ReaderTopBar(title: String, onBack: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = AppTheme.spacing.sm, top = AppTheme.spacing.sm, end = AppTheme.spacing.lg),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(AppTheme.spacing.sm),
    ) {
        AppTextButton(text = "返回", onClick = onBack, modifier = Modifier.testTag("reader.back"))
        Text(
            text = title,
            style = AppTheme.typography.labelLarge,
            color = AppTheme.colors.contentSecondary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f).testTag("reader.title"),
        )
    }
}

@Composable
private fun ReaderContent(document: SnapshotDocument, bookmarkTitle: String?) {
    val listState = rememberLazyListState()
    val header = document.title?.takeIf { it.isNotBlank() } ?: bookmarkTitle
    LazyColumn(
        state = listState,
        modifier = Modifier.fillMaxSize().testTag("reader.list"),
        contentPadding = PaddingValues(
            start = AppTheme.spacing.lg,
            end = AppTheme.spacing.lg,
            top = AppTheme.spacing.sm,
            bottom = AppTheme.spacing.xxl,
        ),
        verticalArrangement = Arrangement.spacedBy(AppTheme.spacing.md),
    ) {
        if (header != null) {
            item(key = "reader:title", contentType = "title") {
                Text(
                    text = header,
                    style = AppTheme.typography.titleLarge,
                    color = AppTheme.colors.contentPrimary,
                )
            }
        }
        items(
            items = document.blocks,
            key = { block -> block.blockKey },
            contentType = { block -> if (ArticleText.isMedia(block)) "media" else "text" },
        ) { block ->
            ReaderBlock(block = block)
        }
    }
}

@Composable
private fun NoSnapshotView(
    state: ReaderState.NoSnapshot,
    fetching: Boolean,
    onFetchArticle: () -> Unit,
    onOpenOriginal: (() -> Unit)?,
) {
    val canFetch = ReaderAction.FETCH_SNAPSHOT in state.availableActions
    val canOpenOriginal = ReaderAction.OPEN_ORIGINAL in state.availableActions && onOpenOriginal != null
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(AppTheme.spacing.xl)
            .testTag("reader.noSnapshot"),
        verticalArrangement = Arrangement.spacedBy(AppTheme.spacing.md, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            text = "还没有本地正文",
            style = AppTheme.typography.titleMedium,
            color = AppTheme.colors.contentPrimary,
        )
        Text(
            text = "这篇收藏目前只保存了链接，尚未获取正文。",
            style = AppTheme.typography.bodyMedium,
            color = AppTheme.colors.contentSecondary,
        )
        if (canFetch) {
            AppPrimaryButton(
                text = if (fetching) "正在获取…" else "获取正文",
                onClick = onFetchArticle,
                enabled = !fetching,
                modifier = Modifier.testTag("reader.fetch"),
            )
        }
        if (canOpenOriginal) {
            AppSecondaryButton(
                text = "打开原文",
                onClick = { onOpenOriginal?.invoke() },
                modifier = Modifier.testTag("reader.openOriginal"),
            )
        }
    }
}

@Composable
private fun UnavailableView(
    state: ReaderState.Unavailable,
    onRetrySnapshot: () -> Unit,
    onOpenOriginal: (() -> Unit)?,
) {
    val (title, detail) = when (state.reason) {
        SnapshotUnavailableReason.CORRUPT ->
            "正文不可用" to "本地正文快照校验失败或已损坏，无法展示完整内容。收藏仍然保留，可重试或打开原文。"

        SnapshotUnavailableReason.UNSUPPORTED_SCHEMA ->
            "正文版本暂不支持" to "这篇正文由更新的版本生成，当前应用无法完整解析。收藏仍然保留，可稍后重试或打开原文。"

        SnapshotUnavailableReason.MISSING ->
            "正文缺失" to "本地未找到这篇正文快照。收藏仍然保留，可重试或打开原文。"
    }
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(AppTheme.spacing.xl)
            .testTag("reader.unavailable"),
        verticalArrangement = Arrangement.spacedBy(AppTheme.spacing.md, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(title, style = AppTheme.typography.titleMedium, color = AppTheme.colors.contentPrimary)
        Text(detail, style = AppTheme.typography.bodyMedium, color = AppTheme.colors.contentSecondary)
        AppPrimaryButton(
            text = "重试",
            onClick = onRetrySnapshot,
            modifier = Modifier.testTag("reader.retry"),
        )
        if (onOpenOriginal != null) {
            AppSecondaryButton(
                text = "打开原文",
                onClick = onOpenOriginal,
                modifier = Modifier.testTag("reader.openOriginal"),
            )
        }
    }
}

private fun titleOf(state: ReaderState, bookmarkTitle: String?): String = when (state) {
    is ReaderState.Content -> state.document.title?.takeIf { it.isNotBlank() }
        ?: bookmarkTitle?.takeIf { it.isNotBlank() }
        ?: "阅读"

    else -> bookmarkTitle?.takeIf { it.isNotBlank() } ?: "阅读"
}