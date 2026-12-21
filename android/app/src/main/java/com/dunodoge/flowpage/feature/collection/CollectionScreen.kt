package com.dunodoge.flowpage.feature.collection

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.selectable
import androidx.compose.material3.Checkbox
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.createSavedStateHandle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.dunodoge.flowpage.core.contracts.BookmarkSummary
import com.dunodoge.flowpage.core.contracts.Connectivity
import com.dunodoge.flowpage.core.contracts.LibraryCounts
import com.dunodoge.flowpage.core.contracts.UiState
import com.dunodoge.flowpage.core.model.BookmarkId
import com.dunodoge.flowpage.core.model.SortOrder
import com.dunodoge.flowpage.core.ui.component.AppBottomSheet
import com.dunodoge.flowpage.core.ui.component.AppPrimaryButton
import com.dunodoge.flowpage.core.ui.component.AppTextButton
import com.dunodoge.flowpage.core.ui.component.EmptyState
import com.dunodoge.flowpage.core.ui.component.ErrorState
import com.dunodoge.flowpage.core.ui.component.FeedbackBanner
import com.dunodoge.flowpage.core.ui.component.FilteredEmptyState
import com.dunodoge.flowpage.core.ui.component.LoadingState
import com.dunodoge.flowpage.core.ui.component.OfflineBanner
import com.dunodoge.flowpage.core.ui.component.OfflineState
import com.dunodoge.flowpage.core.ui.theme.AppTheme
import com.dunodoge.flowpage.core.ui.theme.FeedbackKind
import com.dunodoge.flowpage.core.ui.theme.feedbackKindFor
import com.dunodoge.flowpage.feature.shell.FeatureDependencies
import kotlinx.coroutines.launch

/** Stateful route: builds the [CollectionViewModel] from the composition root and binds its state. */
@Composable
fun CollectionRoute(dependencies: FeatureDependencies) {
    val viewModel: CollectionViewModel = viewModel(
        factory = viewModelFactory {
            initializer {
                CollectionViewModel(
                    savedStateHandle = createSavedStateHandle(),
                    library = dependencies.libraryRepository,
                    connectivitySource = dependencies.connectivity,
                )
            }
        },
    )
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val search by viewModel.search.collectAsStateWithLifecycle()
    val trash by viewModel.isTrash.collectAsStateWithLifecycle()
    val sort by viewModel.sort.collectAsStateWithLifecycle()
    val draftUrl by viewModel.draftUrl.collectAsStateWithLifecycle()
    val draftTitle by viewModel.draftTitle.collectAsStateWithLifecycle()
    val saving by viewModel.saving.collectAsStateWithLifecycle()
    val counts by viewModel.counts.collectAsStateWithLifecycle()
    val selected by viewModel.selected.collectAsStateWithLifecycle()
    val folders by viewModel.folders.collectAsStateWithLifecycle()
    val message by viewModel.message.collectAsStateWithLifecycle()
    val actionBusy by viewModel.actionBusy.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()

    CollectionScreen(
        state = state,
        search = search,
        trashActive = trash,
        sortOrder = runCatching { SortOrder.valueOf(sort) }.getOrDefault(SortOrder.LATEST),
        draftUrl = draftUrl,
        draftTitle = draftTitle,
        saving = saving,
        counts = counts,
        feedbackMessage = message?.text,
        feedbackKind = message?.kind ?: FeedbackKind.INFO,
        onSearchChange = viewModel::onSearchChange,
        onTrashFilterChange = viewModel::onTrashFilterChange,
        onSortChange = viewModel::onSortChange,
        onDraftUrlChange = viewModel::onDraftUrlChange,
        onDraftTitleChange = viewModel::onDraftTitleChange,
        onClearFilter = viewModel::clearFilters,
        onRetry = viewModel::retry,
        onSelect = viewModel::selectBookmark,
        onSave = { scope.launch { viewModel.saveDraft() } },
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

/** Stateless collection content, reusable by tests for each representative state. */
@Composable
fun CollectionScreen(
    state: UiState<List<BookmarkSummary>>,
    search: String,
    trashActive: Boolean,
    sortOrder: SortOrder,
    draftUrl: String,
    draftTitle: String,
    saving: Boolean,
    feedbackMessage: String?,
    feedbackKind: FeedbackKind,
    onSearchChange: (String) -> Unit,
    onTrashFilterChange: (Boolean) -> Unit,
    onSortChange: (SortOrder) -> Unit,
    onDraftUrlChange: (String) -> Unit,
    onDraftTitleChange: (String) -> Unit,
    onClearFilter: () -> Unit,
    onRetry: () -> Unit,
    onSave: () -> Unit,
    counts: LibraryCounts? = null,
    onSelect: (BookmarkId) -> Unit = {},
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
            )
        }

        OutlinedTextField(
            value = draftUrl,
            onValueChange = onDraftUrlChange,
            modifier = Modifier.fillMaxWidth().testTag("collection.draft.url"),
            label = { Text("链接") },
            singleLine = true,
        )
        OutlinedTextField(
            value = draftTitle,
            onValueChange = onDraftTitleChange,
            modifier = Modifier.fillMaxWidth().testTag("collection.draft.title"),
            label = { Text("标题（可选）") },
            singleLine = true,
        )
        Row(
            horizontalArrangement = Arrangement.spacedBy(AppTheme.spacing.md),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            AppPrimaryButton(
                text = "收下",
                onClick = onSave,
                enabled = !saving && draftUrl.isNotBlank(),
            )
            if (saving) {
                Text(
                    text = "保存中…",
                    style = AppTheme.typography.labelSmall,
                    color = AppTheme.colors.contentSecondary,
                )
            }
        }

        if (feedbackMessage != null) {
            FeedbackBanner(kind = feedbackKind, message = feedbackMessage)
        }

        OutlinedTextField(
            value = search,
            onValueChange = onSearchChange,
            modifier = Modifier.fillMaxWidth().testTag("collection.search"),
            label = { Text("搜索") },
            singleLine = true,
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Checkbox(checked = trashActive, onCheckedChange = onTrashFilterChange)
                Text(
                    text = "回收站",
                    style = AppTheme.typography.bodyMedium,
                    color = AppTheme.colors.contentSecondary,
                )
            }
            AppTextButton(text = "排序", onClick = { sortSheetVisible = true })
        }

        HorizontalDivider(color = AppTheme.colors.border)

        Box(modifier = Modifier.fillMaxWidth().weight(1f)) {
            when (state) {
                is UiState.Loading -> LoadingState()
                is UiState.Empty -> EmptyState(
                    title = "还没有收藏",
                    message = "收下第一条链接后，它会显示在这里。",
                    modifier = Modifier.testTag("collection.empty"),
                )

                is UiState.FilteredEmpty -> FilteredEmptyState(
                    onClearFilter = onClearFilter,
                    modifier = Modifier.testTag("collection.filteredEmpty"),
                )

                is UiState.Offline -> OfflineState(onRetry = onRetry)
                is UiState.Error -> ErrorState(message = state.error.userMessage, onRetry = onRetry)
                is UiState.Content -> CollectionContent(state = state, onRetry = onRetry, onSelect = onSelect)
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
                val selected = sortOrder == order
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
private fun CollectionContent(
    state: UiState.Content<List<BookmarkSummary>>,
    onRetry: () -> Unit,
    onSelect: (BookmarkId) -> Unit,
) {
    val listState = rememberLazyListState()
    Column(
        modifier = Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(AppTheme.spacing.sm),
    ) {
        if (state.connectivity == Connectivity.OFFLINE) {
            OfflineBanner(onRetry = onRetry)
        }
        val error = state.nonBlockingError
        if (error != null) {
            FeedbackBanner(kind = feedbackKindFor(error.code), message = error.userMessage)
        }
        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize().testTag("collection.list"),
            verticalArrangement = Arrangement.spacedBy(AppTheme.spacing.sm),
        ) {
            items(items = state.data, key = { it.id.value }) { bookmark ->
                BookmarkRow(bookmark = bookmark, onClick = { onSelect(bookmark.id) })
            }
        }
    }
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
        Text(
            text = bookmark.title.ifBlank { bookmark.url.value },
            style = AppTheme.typography.bodyLarge,
            color = AppTheme.colors.contentPrimary,
        )
        Text(
            text = bookmark.url.value,
            style = AppTheme.typography.labelSmall,
            color = AppTheme.colors.contentMuted,
        )
    }
}

private fun sortOrderLabel(order: SortOrder): String = when (order) {
    SortOrder.LATEST -> "最新"
    SortOrder.EARLIEST -> "最早"
    SortOrder.TITLE -> "标题 A–Z"
    SortOrder.DOMAIN -> "域名"
}