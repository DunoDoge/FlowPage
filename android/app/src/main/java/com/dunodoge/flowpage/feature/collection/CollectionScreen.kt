package com.dunodoge.flowpage.feature.collection

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.createSavedStateHandle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import androidx.paging.LoadState
import androidx.paging.compose.LazyPagingItems
import androidx.paging.compose.collectAsLazyPagingItems
import androidx.paging.compose.itemKey
import com.dunodoge.flowpage.core.contracts.BookmarkSummary
import com.dunodoge.flowpage.core.contracts.Connectivity
import com.dunodoge.flowpage.core.contracts.FolderNode
import com.dunodoge.flowpage.core.contracts.LibraryCounts
import com.dunodoge.flowpage.core.contracts.LibraryFilter
import com.dunodoge.flowpage.core.contracts.LibraryViewCounts
import com.dunodoge.flowpage.core.model.BookmarkId
import com.dunodoge.flowpage.core.model.SortOrder
import com.dunodoge.flowpage.core.ui.component.AppBottomSheet
import com.dunodoge.flowpage.core.ui.component.AppPrimaryButton
import com.dunodoge.flowpage.core.ui.component.AppSecondaryButton
import com.dunodoge.flowpage.core.ui.component.AppTextButton
import com.dunodoge.flowpage.core.ui.component.EmptyState
import com.dunodoge.flowpage.core.ui.component.ErrorState
import com.dunodoge.flowpage.core.ui.component.FeedbackBanner
import com.dunodoge.flowpage.core.ui.component.FilteredEmptyState
import com.dunodoge.flowpage.core.ui.component.LoadingState
import com.dunodoge.flowpage.core.ui.component.OfflineBanner
import com.dunodoge.flowpage.core.ui.theme.AppTheme
import com.dunodoge.flowpage.core.ui.theme.FeedbackKind
import com.dunodoge.flowpage.feature.shell.FeatureDependencies
import kotlinx.coroutines.launch

/**
 * Stateful route: builds the [CollectionViewModel] from the composition root and drives the real keyset
 * Pager ([CollectionViewModel.items]) into `LazyPagingItems` so the list loads continuously instead of
 * freezing on a full-library read (tasks 5.5 / 5.6).
 */
@Composable
fun CollectionRoute(dependencies: FeatureDependencies, onOpenIntake: () -> Unit) {
    val viewModel: CollectionViewModel = viewModel(
        factory = viewModelFactory {
            initializer {
                CollectionViewModel(
                    savedStateHandle = createSavedStateHandle(),
                    library = dependencies.libraryRepository,
                    connectivitySource = dependencies.connectivity,
                    feed = dependencies.libraryPagingFeed,
                    settingsRepository = dependencies.settingsRepository,
                )
            }
        },
    )
    val query by viewModel.queryState.collectAsStateWithLifecycle()
    val counts by viewModel.counts.collectAsStateWithLifecycle()
    val viewCounts by viewModel.viewCounts.collectAsStateWithLifecycle()
    val connectivity by viewModel.connectivity.collectAsStateWithLifecycle()
    val selected by viewModel.selected.collectAsStateWithLifecycle()
    val folders by viewModel.folders.collectAsStateWithLifecycle()
    val message by viewModel.message.collectAsStateWithLifecycle()
    val actionBusy by viewModel.actionBusy.collectAsStateWithLifecycle()

    val items = viewModel.items.collectAsLazyPagingItems()
    val listScrollState = rememberLazyListState()
    val scope = rememberCoroutineScope()

    val refresh = items.loadState.refresh
    val readErrorMessage = if (refresh is LoadState.Error) READ_ERROR_MESSAGE else null
    val listState = classifyLibraryState(
        hasContent = items.itemCount > 0,
        query = query,
        readErrorMessage = readErrorMessage,
        offline = connectivity == Connectivity.OFFLINE,
        loading = refresh is LoadState.Loading,
    )

    // Reset the viewport to page one whenever the condition/sort generation changes ("切换排序回第一页").
    LaunchedEffect(query.queryGeneration) {
        runCatching { listScrollState.scrollToItem(0) }
    }

    CollectionScreen(
        listState = listState,
        items = items,
        listScrollState = listScrollState,
        query = query,
        counts = counts,
        viewCounts = viewCounts,
        folders = folders,
        feedbackMessage = message?.text,
        feedbackKind = message?.kind ?: FeedbackKind.INFO,
        onSearchChange = viewModel::onSearchChange,
        onSmartViewChange = viewModel::onSmartViewChange,
        onSortChange = viewModel::onSortChange,
        onClearSearch = viewModel::clearSearch,
        onClearFolder = viewModel::clearFolderFilter,
        onClearTag = viewModel::clearTagFilter,
        onClearAllConditions = viewModel::clearAllConditions,
        onRetry = {
            items.retry()
            viewModel.retry()
        },
        onOpenIntake = onOpenIntake,
        onSelect = viewModel::selectBookmark,
        onJumpToTitleGroup = viewModel::onJumpToTitleGroup,
        onLoadMoreRetry = { items.retry() },
    )

    val current = selected
    if (current != null) {
        BookmarkDetailSheet(
            bookmark = current,
            folders = folders,
            busy = actionBusy,
            message = message,
            onDismiss = viewModel::clearSelection,
            onUpdateTitle = { scope.launch { viewModel.updateSelectedTitle(it) } },
            onMoveTo = { folderId -> scope.launch { viewModel.moveSelectedTo(folderId) } },
            onReplaceTags = { tags -> scope.launch { viewModel.replaceSelectedTags(tags) } },
            onDelete = { scope.launch { viewModel.softDeleteSelected() } },
            onRestore = { scope.launch { viewModel.restoreBookmark(current.id) } },
            onPurge = { scope.launch { viewModel.purgeBookmark(current.id) } },
        )
    }
}

/**
 * Stateless collection content, reusable by tests for each representative state. It renders the
 * [LibraryListState] classification and, for [LibraryListState.Content], the real paged rows.
 */
@Composable
fun CollectionScreen(
    listState: LibraryListState,
    items: LazyPagingItems<BookmarkSummary>,
    listScrollState: LazyListState,
    query: CollectionQueryState,
    counts: LibraryCounts?,
    viewCounts: LibraryViewCounts?,
    folders: List<FolderNode>,
    feedbackMessage: String?,
    feedbackKind: FeedbackKind,
    onSearchChange: (String) -> Unit,
    onSmartViewChange: (LibraryFilter) -> Unit,
    onSortChange: (SortOrder) -> Unit,
    onClearSearch: () -> Unit,
    onClearFolder: () -> Unit,
    onClearTag: () -> Unit,
    onClearAllConditions: () -> Unit,
    onRetry: () -> Unit,
    onOpenIntake: () -> Unit,
    onSelect: (BookmarkId) -> Unit,
    onJumpToTitleGroup: (String) -> Unit,
    onLoadMoreRetry: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var sortSheetVisible by rememberSaveable { mutableStateOf(false) }

    Column(
        modifier = modifier.fillMaxSize().padding(AppTheme.spacing.lg),
        verticalArrangement = Arrangement.spacedBy(AppTheme.spacing.sm),
    ) {
        Text(
            text = "笺流",
            style = AppTheme.typography.titleLarge,
            color = AppTheme.colors.contentPrimary,
        )
        if (counts != null) {
            Text(
                text = "${counts.bookmarkCount} 条 · 回收站 ${counts.trashedCount}",
                style = AppTheme.typography.labelSmall,
                color = AppTheme.colors.contentMuted,
                modifier = Modifier.testTag("collection.counts"),
            )
        }

        AppPrimaryButton(
            text = "收下链接",
            onClick = onOpenIntake,
            modifier = Modifier.fillMaxWidth().testTag("collection.openIntake"),
        )

        if (feedbackMessage != null) {
            FeedbackBanner(kind = feedbackKind, message = feedbackMessage)
        }

        OutlinedTextField(
            value = query.search,
            onValueChange = onSearchChange,
            modifier = Modifier.fillMaxWidth().testTag("collection.search"),
            label = { Text("搜索") },
            singleLine = true,
        )

        SmartViewChips(active = query.filter, viewCounts = viewCounts, onSelect = onSmartViewChange)
        ConditionChips(
            query = query,
            folderName = folders.firstOrNull { it.folder.id == query.folderId }?.folder?.name,
            onClearSearch = onClearSearch,
            onClearFolder = onClearFolder,
            onClearTag = onClearTag,
            onClearAll = onClearAllConditions,
        )

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = "排序：${sortOrderLabel(query.sort)}",
                style = AppTheme.typography.bodyMedium,
                color = AppTheme.colors.contentSecondary,
            )
            AppTextButton(
                text = "排序",
                onClick = { sortSheetVisible = true },
                modifier = Modifier.testTag("collection.sort"),
            )
        }

        HorizontalDivider(color = AppTheme.colors.border)

        Box(modifier = Modifier.fillMaxWidth().weight(1f)) {
            when (listState) {
                is LibraryListState.Loading -> LoadingState()

                is LibraryListState.EmptyLibrary -> EmptyState(
                    title = "还没有收藏",
                    message = "收下第一条链接后，它会显示在这里。",
                    modifier = Modifier.testTag("collection.empty"),

                )

                is LibraryListState.NoResults -> NoResultsState(
                    search = query.search,
                    onClearSearch = onClearSearch,
                    modifier = Modifier.testTag("collection.noResults"),
                )

                is LibraryListState.FilteredEmpty -> FilteredEmptyState(
                    onClearFilter = onClearAllConditions,
                    modifier = Modifier.testTag("collection.filteredEmpty"),
                )

                is LibraryListState.ReadError -> Box(modifier = Modifier.testTag("collection.readError")) {
                    ErrorState(message = listState.message, onRetry = onRetry)
                }

                is LibraryListState.Content -> CollectionContentList(
                    items = items,
                    listScrollState = listScrollState,
                    query = query,
                    offline = listState.offline,
                    softErrorMessage = listState.softErrorMessage,
                    onRetry = onRetry,
                    onLoadMoreRetry = onLoadMoreRetry,
                    onSelect = onSelect,
                    onJumpToTitleGroup = onJumpToTitleGroup,
                )
            }
        }
    }

    if (sortSheetVisible) {
        AppBottomSheet(onDismiss = { sortSheetVisible = false }) {
            Text(
                text = "排序方式",
                style = AppTheme.typography.titleMedium,
                color = AppTheme.colors.contentPrimary,
                modifier = Modifier.padding(
                    horizontal = AppTheme.spacing.lg,
                    vertical = AppTheme.spacing.sm,
                ),
            )
            SortOrder.values().forEach { order ->
                val selected = query.sort == order
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .selectable(
                            selected = selected,
                            role = Role.RadioButton,
                            onClick = {
                                onSortChange(order)
                                sortSheetVisible = false
                            },
                        )
                        .padding(horizontal = AppTheme.spacing.lg, vertical = AppTheme.spacing.md),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = sortOrderLabel(order),
                        style = AppTheme.typography.bodyMedium,
                        color = if (selected) AppTheme.colors.actionPrimary else AppTheme.colors.contentPrimary,
                    )
                }
            }
        }
    }
}

@Composable
private fun SmartViewChips(
    active: LibraryFilter,
    viewCounts: LibraryViewCounts?,
    onSelect: (LibraryFilter) -> Unit,
) {
    val entries = listOf(
        Triple(LibraryFilter.ALL, "全部", viewCounts?.all),
        Triple(LibraryFilter.UNREAD, "未读", viewCounts?.unread),
        Triple(LibraryFilter.STARRED, "星标", viewCounts?.starred),
        Triple(LibraryFilter.ARCHIVED, "归档", viewCounts?.archived),
        Triple(LibraryFilter.TRASH, "回收站", viewCounts?.trash),
    )
    Row(
        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(AppTheme.spacing.sm),
    ) {
        entries.forEach { (filter, label, count) ->
            FilterChip(
                selected = active == filter,
                onClick = { onSelect(filter) },
                label = { Text(if (count != null) "$label $count" else label) },
                modifier = Modifier.testTag("collection.smartView.${filter.name}"),
            )
        }
    }
}

@Composable
private fun ConditionChips(
    query: CollectionQueryState,
    folderName: String?,
    onClearSearch: () -> Unit,
    onClearFolder: () -> Unit,
    onClearTag: () -> Unit,
    onClearAll: () -> Unit,
) {
    val dismissChips = buildList {
        if (query.isSearching) add(("搜索：${query.search}" to "collection.condition.search") to onClearSearch)
        if (query.folderId != null) {
            add(("文件夹：${folderName.orEmpty()}" to "collection.condition.folder") to onClearFolder)
        }
        if (query.tagId != null) add(("标签" to "collection.condition.tag") to onClearTag)
    }
    if (dismissChips.isEmpty() && !query.isFiltered) return
    Row(
        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(AppTheme.spacing.sm),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        dismissChips.forEach { (entry, onDismiss) ->
            FilterChip(
                selected = true,
                onClick = onDismiss,
                label = {
                    Text(
                        text = "${entry.first}  ✕",
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                },
                modifier = Modifier.testTag(entry.second),
            )
        }
        if (query.isFiltered) {
            FilterChip(
                selected = false,
                onClick = onClearAll,
                label = { Text("清除全部") },
                modifier = Modifier.testTag("collection.clearAll"),
            )
        }
    }
}

@Composable
private fun NoResultsState(search: String, onClearSearch: () -> Unit, modifier: Modifier = Modifier) {
    Column(
        modifier = modifier.fillMaxWidth().padding(AppTheme.spacing.xl),
        verticalArrangement = Arrangement.spacedBy(AppTheme.spacing.md, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            text = "没有匹配的结果",
            style = AppTheme.typography.titleMedium,
            color = AppTheme.colors.contentPrimary,
        )
        Text(
            text = if (search.isBlank()) "换个条件再试试。" else "没有包含「$search」的内容，换个关键词再试试。",
            style = AppTheme.typography.bodyMedium,
            color = AppTheme.colors.contentSecondary,
        )
        AppSecondaryButton(text = "清除搜索", onClick = onClearSearch)
    }
}

@Composable
private fun CollectionContentList(
    items: LazyPagingItems<BookmarkSummary>,
    listScrollState: LazyListState,
    query: CollectionQueryState,
    offline: Boolean,
    softErrorMessage: String?,
    onRetry: () -> Unit,
    onLoadMoreRetry: () -> Unit,
    onSelect: (BookmarkId) -> Unit,
    onJumpToTitleGroup: (String) -> Unit,
) {
    Column(
        modifier = Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(AppTheme.spacing.sm),
    ) {
        if (offline) {
            OfflineBanner(onRetry = onRetry)
        }
        if (softErrorMessage != null) {
            FeedbackBanner(
                kind = FeedbackKind.ERROR,
                message = softErrorMessage,
                actionLabel = "重试",
                onAction = onRetry,
            )
        }
        Box(modifier = Modifier.fillMaxSize()) {
            LazyColumn(
                state = listScrollState,
                modifier = Modifier.fillMaxSize().testTag("collection.list"),
                verticalArrangement = Arrangement.spacedBy(AppTheme.spacing.sm),
            ) {
                items(count = items.itemCount, key = items.itemKey { it.id.value }) { index ->
                    val bookmark = items[index]
                    if (bookmark != null) {
                        if (query.sort == SortOrder.TITLE) {
                            val previous = if (index > 0) items.peek(index - 1) else null
                            if (previous == null || previous.titleInitial != bookmark.titleInitial) {
                                TitleGroupHeader(bookmark.titleInitial)
                            }
                        }
                        BookmarkRow(bookmark = bookmark, onClick = { onSelect(bookmark.id) })
                    }
                }
                when (val append = items.loadState.append) {
                    is LoadState.Loading -> item { LoadMoreIndicator() }
                    is LoadState.Error -> item { LoadMoreError(onRetry = onLoadMoreRetry) }
                    else -> Unit
                }
            }
            if (query.sort == SortOrder.TITLE) {
                TitleIndexStrip(
                    modifier = Modifier.align(Alignment.CenterEnd).fillMaxHeight(),
                    onJump = onJumpToTitleGroup,
                )
            }
        }
    }
}

@Composable
private fun TitleGroupHeader(initial: String) {
    Text(
        text = initial,
        style = AppTheme.typography.labelLarge,
        color = AppTheme.colors.actionPrimary,
        modifier = Modifier
            .fillMaxWidth()
            .background(AppTheme.colors.surfaceAlt)
            .padding(horizontal = AppTheme.spacing.lg, vertical = AppTheme.spacing.xs)
            .testTag("collection.group.$initial"),
    )
}

@Composable
private fun BookmarkRow(bookmark: BookmarkSummary, onClick: () -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .clickable(onClick = onClick)
            .padding(vertical = AppTheme.spacing.sm),
        verticalArrangement = Arrangement.spacedBy(AppTheme.spacing.xxs),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(AppTheme.spacing.sm),
        ) {
            Text(
                text = bookmark.title.ifBlank { bookmark.url.value },
                style = AppTheme.typography.bodyLarge,
                color = AppTheme.colors.contentPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            if (bookmark.bodyHit) {
                Text(
                    text = "正文命中",
                    style = AppTheme.typography.labelSmall,
                    color = AppTheme.colors.statusInfo,
                    modifier = Modifier
                        .background(AppTheme.colors.surfaceAlt)
                        .padding(horizontal = AppTheme.spacing.xs, vertical = AppTheme.spacing.xxs)
                        .testTag("collection.bodyHit"),
                )
            }
        }
        Text(
            text = bookmark.url.value,
            style = AppTheme.typography.labelSmall,
            color = AppTheme.colors.contentMuted,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        // Body snippet is preferred; when a hit has no produced snippet we fall back to the summary while
        // the "正文命中" badge above already proves the body matched (a failed snippet never drops the hit).
        val context = bookmark.bodySnippet ?: bookmark.summary
        if (!context.isNullOrBlank()) {
            Text(
                text = context,
                style = AppTheme.typography.bodyMedium,
                color = AppTheme.colors.contentSecondary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun TitleIndexStrip(modifier: Modifier = Modifier, onJump: (String) -> Unit) {
    Column(
        modifier = modifier
            .width(28.dp)
            .verticalScroll(rememberScrollState())
            .testTag("collection.titleIndex"),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        ('A'..'Z').map { it.toString() }.plus("#").forEach { initial ->
            Text(
                text = initial,
                style = AppTheme.typography.labelSmall,
                color = AppTheme.colors.contentMuted,
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { onJump(initial) }
                    .padding(vertical = AppTheme.spacing.xxs)
                    .testTag("collection.index.$initial"),
            )
        }
    }
}

@Composable
private fun LoadMoreIndicator() {
    Box(modifier = Modifier.fillMaxWidth().padding(AppTheme.spacing.md), contentAlignment = Alignment.Center) {
        Text(
            text = "正在加载更多…",
            style = AppTheme.typography.labelSmall,
            color = AppTheme.colors.contentMuted,
        )
    }
}

@Composable
private fun LoadMoreError(onRetry: () -> Unit) {
    Box(modifier = Modifier.fillMaxWidth().padding(AppTheme.spacing.md), contentAlignment = Alignment.Center) {
        AppTextButton(text = "加载失败，重试", onClick = onRetry)
    }
}

private fun sortOrderLabel(order: SortOrder): String = when (order) {
    SortOrder.LATEST -> "最新"
    SortOrder.EARLIEST -> "最早"
    SortOrder.TITLE -> "标题 A–Z"
    SortOrder.DOMAIN -> "域名"
}

private const val READ_ERROR_MESSAGE = "列表读取失败，请重试。"