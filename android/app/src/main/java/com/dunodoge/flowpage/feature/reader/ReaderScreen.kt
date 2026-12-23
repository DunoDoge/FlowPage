package com.dunodoge.flowpage.feature.reader

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import com.dunodoge.flowpage.core.contracts.ImageRepository
import com.dunodoge.flowpage.core.contracts.ReaderAction
import com.dunodoge.flowpage.core.contracts.ReaderState
import com.dunodoge.flowpage.core.contracts.SnapshotUnavailableReason
import com.dunodoge.flowpage.core.media.ReaderVisibilityTracker
import com.dunodoge.flowpage.core.model.ArticleText
import com.dunodoge.flowpage.core.model.ImageId
import com.dunodoge.flowpage.core.model.ReadingSettings
import com.dunodoge.flowpage.core.model.VideoContent
import com.dunodoge.flowpage.core.ui.component.AppPrimaryButton
import com.dunodoge.flowpage.core.ui.component.AppSecondaryButton
import com.dunodoge.flowpage.core.ui.component.AppTextButton
import com.dunodoge.flowpage.core.ui.component.FeedbackBanner
import com.dunodoge.flowpage.core.ui.theme.AppTheme
import com.dunodoge.flowpage.core.ui.theme.FeedbackKind
import com.dunodoge.flowpage.feature.reader.components.ReaderBlock
import kotlinx.coroutines.launch

/**
 * Reader screen (tasks 7.4 / 7.5 / 7.6, design D12 / D14 / D15).
 *
 * Renders the [ReaderState] contract faithfully — no state is faked:
 * - [ReaderState.Content] → a [LazyColumn] over the snapshot blocks with a stable `blockKey` key and a
 *   text/media `contentType`; text uses the [reading] font scale / line spacing and the [reading] theme
 *   palette (R07). The body is scrolled once to the resolved [restore] anchor (R08) — into the block at
 *   its saved in-block offset — and shows the "位置已调整" hint when the anchor had to fall back (R09).
 * - [ReaderState.NoSnapshot] → the real empty state with only the actions the state actually offers.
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
    reading: ReadingSettings = ReadingSettings(),
    restore: ReaderRestore? = null,
    onUpdateReading: (ReadingSettings) -> Unit = {},
    onFirstVisibleIndex: (Int, Int) -> Unit = { _, _ -> },
    imageRepository: ImageRepository? = null,
    onOpenImage: (ImageId) -> Unit = {},
    onOpenVideo: (VideoContent) -> Unit = {},
    onOpenLink: (String) -> Unit = {},
    onShare: (() -> Unit)? = null,
) {
    val palette = paletteFor(reading.theme)
    val metrics = ReaderTextMetrics.of(reading)
    val content = state as? ReaderState.Content
    val contentHash = content?.document?.contentHash
    var showSettings by remember { mutableStateOf(false) }
    var hintDismissed by remember(contentHash) { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val onRetryImage: (ImageId) -> Unit = { imageId -> scope.launch { imageRepository?.retry(imageId) } }
    val showAdjustedHint = content != null && restore?.adjusted == true && !hintDismissed

    CompositionLocalProvider(LocalReaderPalette provides palette) {
        Column(
            modifier = modifier
                .fillMaxSize()
                .testTag("reader.screen"),
        ) {
            ReaderTopBar(
                title = titleOf(state, bookmarkTitle),
                onBack = onBack,
                onOpenSettings = if (content != null) ({ showSettings = true }) else null,
                onShare = onShare,
            )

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

            if (showAdjustedHint) {
                FeedbackBanner(
                    kind = FeedbackKind.INFO,
                    message = "位置已调整到最近可读位置",
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = AppTheme.spacing.lg, vertical = AppTheme.spacing.xs)
                        .testTag("reader.positionAdjusted"),
                    actionLabel = "知道了",
                    onAction = { hintDismissed = true },
                )
            }

            // The reading theme paints the article area only; the top bar / banners stay on the app
            // chrome so their controls remain readable in every reading theme (including dark).
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .background(palette.background),
            ) {
                when (state) {
                    is ReaderState.Loading -> ReaderLoading(message = "正在打开正文…")
                    is ReaderState.Content -> ReaderContent(
                        content = state,
                        metrics = metrics,
                        restore = restore,
                        onFirstVisibleIndex = onFirstVisibleIndex,
                        imageRepository = imageRepository,
                        onRetryImage = onRetryImage,
                        onOpenImage = onOpenImage,
                        onOpenVideo = onOpenVideo,
                        onOpenLink = onOpenLink,
                    )

                    is ReaderState.NoSnapshot -> NoSnapshotView(
                        state = state,
                        fetching = fetching,
                        onFetchArticle = onFetchArticle,
                        onOpenOriginal = onOpenOriginal,
                    )

                    is ReaderState.Unavailable -> UnavailableView(
                        state = state,
                        fetching = fetching,
                        onRetrySnapshot = onRetrySnapshot,
                        onOpenOriginal = onOpenOriginal,
                    )

                    is ReaderState.Gone -> Unit
                }
            }
        }
    }

    if (showSettings) {
        ReaderSettingsSheet(
            reading = reading,
            onReadingChange = onUpdateReading,
            onDismiss = { showSettings = false },
        )
    }
}

@Composable
private fun ReaderTopBar(title: String, onBack: () -> Unit, onOpenSettings: (() -> Unit)?, onShare: (() -> Unit)?) {
    // The top bar sits on the app chrome (not the reading surface), so it uses the app colours — not the
    // reading palette — to stay readable when a dark reading theme runs inside a light app shell (R07).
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
            // Two lines so a 200% system font never clips the title to an unreadable stub (R25).
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f).testTag("reader.title"),
        )
        if (onOpenSettings != null) {
            AppTextButton(
                text = "阅读设置",
                onClick = onOpenSettings,
                modifier = Modifier.testTag("reader.settings"),
            )
        }
        if (onShare != null) {
            AppTextButton(
                text = "分享",
                onClick = onShare,
                modifier = Modifier.testTag("reader.share"),
            )
        }
    }
}

@Composable
private fun ReaderContent(
    content: ReaderState.Content,
    metrics: ReaderTextMetrics,
    restore: ReaderRestore?,
    onFirstVisibleIndex: (Int, Int) -> Unit,
    imageRepository: ImageRepository?,
    onRetryImage: (ImageId) -> Unit,
    onOpenImage: (ImageId) -> Unit,
    onOpenVideo: (VideoContent) -> Unit,
    onOpenLink: (String) -> Unit,
) {
    val document = content.document
    val listState = rememberLazyListState()
    var restored by remember(document.contentHash) { mutableStateOf(false) }
    var visibleBlockKeys by remember(document.contentHash) { mutableStateOf(emptySet<String>()) }

    // Real viewport gate (R12): only blocks intersecting the viewport may create an image request, so
    // LazyColumn's off-screen prefetch composition can never trigger a download.
    LaunchedEffect(listState, document.contentHash) {
        snapshotFlow {
            val info = listState.layoutInfo
            ReaderVisibilityTracker.visibleKeys(
                viewportStart = info.viewportStartOffset,
                viewportEnd = info.viewportEndOffset,
                blocks = info.visibleItemsInfo.map { item ->
                    ReaderVisibilityTracker.VisibleBlock(
                        key = item.key as? String ?: "",
                        offset = item.offset,
                        size = item.size,
                    )
                },
            )
        }.collect { visibleBlockKeys = it }
    }

    // Position once per snapshot identity (R08/D15): land inside the anchor block at the saved in-block
    // offset; media arriving later re-emits blocks but never re-jumps.
    LaunchedEffect(document.contentHash, restore) {
        if (!restored && restore != null) {
            val index = restore.blockKey
                ?.let { key -> document.blocks.indexOfFirst { it.blockKey == key } }
                ?: -1
            if (index >= 0) listState.scrollToItem(index, restore.textOffset.coerceAtLeast(0))
            restored = true
        }
    }

    LaunchedEffect(listState, document.contentHash, onFirstVisibleIndex) {
        snapshotFlow { listState.firstVisibleItemIndex to listState.firstVisibleItemScrollOffset }
            .collect { (index, offset) -> onFirstVisibleIndex(index, offset) }
    }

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
        items(
            items = document.blocks,
            key = { block -> block.blockKey },
            contentType = { block -> if (ArticleText.isMedia(block)) "media" else "text" },
        ) { block ->
            ReaderBlock(
                block = block,
                metrics = metrics,
                imageRepository = imageRepository,
                imageVisible = block.blockKey in visibleBlockKeys,
                ownerBookmarkId = document.bookmarkId,
                onRetryImage = onRetryImage,
                onOpenImage = onOpenImage,
                onOpenVideo = onOpenVideo,
                onOpenLink = onOpenLink,
            )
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
    val palette = LocalReaderPalette.current
    val canFetch = ReaderAction.FETCH_SNAPSHOT in state.availableActions
    val canOpenOriginal = ReaderAction.OPEN_ORIGINAL in state.availableActions && onOpenOriginal != null
    // Centred when it fits, scrollable when a 200% font makes it taller than the screen (R25).
    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(AppTheme.spacing.xl)
                .testTag("reader.noSnapshot"),
            verticalArrangement = Arrangement.spacedBy(AppTheme.spacing.md, Alignment.CenterVertically),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(
                text = "还没有本地正文",
                style = AppTheme.typography.titleMedium,
                color = palette.contentPrimary,
            )
            Text(
                text = "这篇收藏目前只保存了链接，尚未获取正文。",
                style = AppTheme.typography.bodyMedium,
                color = palette.contentSecondary,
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
}

@Composable
private fun UnavailableView(
    state: ReaderState.Unavailable,
    fetching: Boolean,
    onRetrySnapshot: () -> Unit,
    onOpenOriginal: (() -> Unit)?,
) {
    val palette = LocalReaderPalette.current
    val (title, detail) = when (state.reason) {
        SnapshotUnavailableReason.CORRUPT ->
            "正文不可用" to "本地正文快照校验失败或已损坏，无法展示完整内容。收藏仍然保留，可重试或打开原文。"

        SnapshotUnavailableReason.UNSUPPORTED_SCHEMA ->
            "正文版本暂不支持" to "这篇正文由更新的版本生成，当前应用无法完整解析。收藏仍然保留，可稍后重试或打开原文。"

        SnapshotUnavailableReason.MISSING ->
            "正文缺失" to "本地未找到这篇正文快照。收藏仍然保留，可重试或打开原文。"
    }
    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(AppTheme.spacing.xl)
                .testTag("reader.unavailable"),
            verticalArrangement = Arrangement.spacedBy(AppTheme.spacing.md, Alignment.CenterVertically),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(title, style = AppTheme.typography.titleMedium, color = palette.contentPrimary)
            Text(detail, style = AppTheme.typography.bodyMedium, color = palette.contentSecondary)
            AppPrimaryButton(
                text = if (fetching) "重试中…" else "重试",
                onClick = onRetrySnapshot,
                enabled = !fetching,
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
}

@Composable
private fun ReaderLoading(message: String) {
    val palette = LocalReaderPalette.current
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(AppTheme.spacing.xl)
            .testTag("reader.loading"),
        verticalArrangement = Arrangement.spacedBy(AppTheme.spacing.md, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        CircularProgressIndicator(color = palette.contentSecondary)
        Text(
            text = message,
            style = AppTheme.typography.bodyMedium,
            color = palette.contentSecondary,
            textAlign = TextAlign.Center,
        )
    }
}

private fun titleOf(state: ReaderState, bookmarkTitle: String?): String = when (state) {
    is ReaderState.Content -> state.document.title?.takeIf { it.isNotBlank() }
        ?: bookmarkTitle?.takeIf { it.isNotBlank() }
        ?: "阅读"

    else -> bookmarkTitle?.takeIf { it.isNotBlank() } ?: "阅读"
}