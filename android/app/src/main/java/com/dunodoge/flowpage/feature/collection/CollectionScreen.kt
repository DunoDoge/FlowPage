package com.dunodoge.flowpage.feature.collection

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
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
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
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
import com.dunodoge.flowpage.core.contracts.BatchAction
import com.dunodoge.flowpage.core.contracts.AppResult
import com.dunodoge.flowpage.core.contracts.BookmarkSummary
import com.dunodoge.flowpage.core.contracts.Connectivity
import com.dunodoge.flowpage.core.contracts.FolderNode
import com.dunodoge.flowpage.core.contracts.LibraryCounts
import com.dunodoge.flowpage.core.contracts.LibraryFilter
import com.dunodoge.flowpage.core.contracts.LibraryViewCounts
import com.dunodoge.flowpage.core.model.BookmarkId
import com.dunodoge.flowpage.core.model.FolderId
import com.dunodoge.flowpage.core.model.SortOrder
import com.dunodoge.flowpage.core.ui.component.AppBottomSheet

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
import androidx.compose.foundation.layout.BoxWithConstraints

import com.dunodoge.flowpage.core.contracts.DeletionGroupMember
import com.dunodoge.flowpage.core.contracts.DeletionGroupSummary
import com.dunodoge.flowpage.core.contracts.TagCount
import com.dunodoge.flowpage.core.model.DeletionGroupId
import com.dunodoge.flowpage.core.model.TagId
import com.dunodoge.flowpage.core.ui.component.AppInkButton
import com.dunodoge.flowpage.feature.collection.components.LibrarySidebar
import com.dunodoge.flowpage.feature.collection.components.LibrarySidebarHost
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch

/**
 * Stateful route: builds the [CollectionViewModel] from the composition root and drives the real keyset
 * Pager ([CollectionViewModel.items]) into `LazyPagingItems` so the list loads continuously instead of
 * freezing on a full-library read (tasks 5.5 / 5.6).
 *
 * Batch selection (task 6.6 / L14 / L15 / L29 / L31): the route owns the transient dialog/picker layer so
 * a single [BackHandler] can enforce the return priority — dismiss dialog/picker, then exit the batch
 * state, then (unhandled) fall through to detail/page history — while the list keeps its scroll context.
 */
@Composable
fun CollectionRoute(
    dependencies: FeatureDependencies,
    onOpenIntake: () -> Unit,
    onOpenReader: ((BookmarkId) -> Unit)? = null,
    onShareBookmark: ((BookmarkId) -> Unit)? = null,
    onShareSelected: ((Set<BookmarkId>) -> Unit)? = null,
) {
    val viewModel: CollectionViewModel = viewModel(
        factory = viewModelFactory {
            initializer {
                CollectionViewModel(
                    savedStateHandle = createSavedStateHandle(),
                    library = dependencies.libraryRepository,
                    connectivitySource = dependencies.connectivity,
                    feed = dependencies.libraryPagingFeed,
                    settingsRepository = dependencies.settingsRepository,
                    batchRepository = dependencies.batchRepository,
                )
            }
        },
    )
    val query by viewModel.queryState.collectAsStateWithLifecycle()
    val counts by viewModel.counts.collectAsStateWithLifecycle()
    val viewCounts by viewModel.viewCounts.collectAsStateWithLifecycle()
    val connectivity by viewModel.connectivity.collectAsStateWithLifecycle()
    val selectedId by viewModel.selectedId.collectAsStateWithLifecycle()
    val selected by viewModel.selected.collectAsStateWithLifecycle()
    val folders by viewModel.folders.collectAsStateWithLifecycle()
    val message by viewModel.message.collectAsStateWithLifecycle()
    val actionBusy by viewModel.actionBusy.collectAsStateWithLifecycle()
    val selection by viewModel.selection.collectAsStateWithLifecycle()

    // Library sidebar data (product IA): the folder tree + tag counts + CRUD come from the SAME organizer
    // ViewModel surface the 标签 page uses, and the smart views write this collection's single query filter.
    // No parallel query or data layer is introduced.
    val organizerViewModel: OrganizerViewModel = viewModel(
        factory = viewModelFactory { initializer { OrganizerViewModel(repository = dependencies.organizerRepository) } },
    )
    val allFolders by organizerViewModel.folders.collectAsStateWithLifecycle()
    val visibleFolders by organizerViewModel.visibleFolders.collectAsStateWithLifecycle()
    val expandedFolders by organizerViewModel.expandedFolders.collectAsStateWithLifecycle()
    val tagCounts by organizerViewModel.tags.collectAsStateWithLifecycle()
    val organizerMessage by organizerViewModel.message.collectAsStateWithLifecycle()
    // Recycle-bin deletion-group management (L18 / L25) kept reachable from the 回收站 smart view.
    val trashGroups by organizerViewModel.trashGroups.collectAsStateWithLifecycle()
    val trashExpandedGroups by organizerViewModel.expandedGroups.collectAsStateWithLifecycle()
    val trashGroupMembers by organizerViewModel.groupMembers.collectAsStateWithLifecycle()
    val purgePrompt by organizerViewModel.purgePrompt.collectAsStateWithLifecycle()
    val emptyTrashPrompt by organizerViewModel.emptyTrashPrompt.collectAsStateWithLifecycle()
    val restoreConflict by organizerViewModel.restoreConflict.collectAsStateWithLifecycle()

    var railOpen by rememberSaveable { mutableStateOf(true) }
    var drawerOpen by rememberSaveable { mutableStateOf(false) }
    var trashManagerOpen by remember { mutableStateOf(false) }

    // Detail destination (task 6.8 / D12): the SAME selection source as the list (CollectionViewModel's
    // persisted selectedId) drives a DetailViewModel that owns the object lifecycle + stale-response guard.
    // There is no second selection write path: row clicks write selectedId, and a bridge mirrors it onto
    // the DetailViewModel's generation so a late result for an old object can never overwrite a newer one.
    val detailRepository = dependencies.detailRepository
    val detailViewModel: DetailViewModel? = if (detailRepository != null) {
        viewModel(factory = viewModelFactory { initializer { DetailViewModel(detailRepository) } })
    } else {
        null
    }
    val emptyDetailState = remember { MutableStateFlow<DetailState>(DetailState.Unavailable) }
    val detailState by (detailViewModel?.detail ?: emptyDetailState).collectAsStateWithLifecycle()
    var detailBusy by remember { mutableStateOf(false) }
    var detailMessage by remember { mutableStateOf<CollectionMessage?>(null) }

    LaunchedEffect(selectedId) {
        detailMessage = null
        val id = selectedId
        if (id == null) detailViewModel?.clearSelection() else detailViewModel?.selectBookmark(BookmarkId(id))
    }
    // L26: if the open object is removed while we are NOT browsing the recycle bin (soft-delete from the
    // detail, batch delete, or a synced tombstone), vacate the selection so the ordinary sheet closes with
    // no residual title/body/action entry. (Purging already nulls the id through the list cancel guard.)
    val selectedDeleted = selected?.isDeleted == true
    val inTrashView = query.filter == LibraryFilter.TRASH
    LaunchedEffect(selectedId, inTrashView, selectedDeleted) {
        if (selectedDeleted && !inTrashView) viewModel.clearSelection()
    }

    val items = viewModel.items.collectAsLazyPagingItems()
    val listScrollState = rememberLazyListState()
    val scope = rememberCoroutineScope()


    var movePickerVisible by remember { mutableStateOf(false) }
    var deleteConfirmVisible by remember { mutableStateOf(false) }

    fun runBatch(action: BatchAction, folderId: FolderId?) {
        scope.launch { viewModel.runBatch(action, folderId) }
    }

    // Single back handler enforces the L29 priority: dismiss dialog/picker → exit batch state → unhandled
    // (falls through to navigation so detail/page history still work).
    BackHandler(
        enabled = resolveCollectionBackTarget(
            deleteConfirmVisible,
            movePickerVisible,
            selection is BatchSelectionState.Active,
        ) != CollectionBackTarget.NONE,
    ) {
        when (
            resolveCollectionBackTarget(
                deleteConfirmVisible,
                movePickerVisible,
                selection is BatchSelectionState.Active,
            )
        ) {
            CollectionBackTarget.DISMISS_DELETE_CONFIRM -> deleteConfirmVisible = false
            CollectionBackTarget.DISMISS_MOVE_PICKER -> movePickerVisible = false
            CollectionBackTarget.EXIT_SELECTION -> viewModel.exitSelectionMode()
            CollectionBackTarget.NONE -> Unit
        }
    }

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

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val isWide = maxWidth >= 1000.dp
        LibrarySidebarHost(
            isWide = isWide,
            dockedOpen = railOpen,
            drawerOpen = drawerOpen,
            onCloseDrawer = { drawerOpen = false },
            sidebar = {
                LibrarySidebar(
                    activeFilter = query.filter,
                    viewCounts = viewCounts,
                    activeTagId = query.tagId,
                    activeFolderId = query.folderId,
                    folders = visibleFolders,
                    allFolders = allFolders,
                    expandedFolders = expandedFolders,
                    tags = tagCounts,
                    onFilterSelect = { filter ->
                        viewModel.onSmartViewChange(filter)
                        drawerOpen = false
                    },
                    onFolderOpen = { folderId ->
                        viewModel.applyFolderFilter(folderId)
                        drawerOpen = false
                    },
                    onToggleFolder = organizerViewModel::toggleFolder,
                    onCreateFolder = organizerViewModel::createFolder,
                    onRenameFolder = organizerViewModel::renameFolder,
                    onMoveFolder = organizerViewModel::moveFolder,
                    onDeleteFolder = organizerViewModel::deleteFolder,
                    onTagSelect = { tagId ->
                        viewModel.onTagFilterChange(tagId)
                        drawerOpen = false
                    },
                )
            },
            content = {
                CollectionScreen(
                    listState = listState,
                    items = items,
                    listScrollState = listScrollState,
                    query = query,
                    counts = counts,
                    viewCounts = viewCounts,
                    folders = folders,
                    feedbackMessage = (message ?: organizerMessage)?.text,
                    feedbackKind = (message ?: organizerMessage)?.kind ?: FeedbackKind.INFO,
                    isWide = isWide,
                    sidebarOpen = if (isWide) railOpen else drawerOpen,
                    onToggleSidebar = {
                        if (isWide) railOpen = !railOpen else drawerOpen = !drawerOpen
                    },
                    onOpenTrashManager = if (
                        query.filter == LibraryFilter.TRASH && dependencies.organizerRepository != null
                    ) {
                        { trashManagerOpen = true }
                    } else {
                        null
                    },
                    onSearchChange = viewModel::onSearchChange,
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
                    onShareSelected = onShareSelected,
                    onSelect = viewModel::selectBookmark,
                    onJumpToTitleGroup = viewModel::onJumpToTitleGroup,
                    onLoadMoreRetry = { items.retry() },
                    batchAvailable = viewModel.batchAvailable,
                    selection = selection,
                    movePickerVisible = movePickerVisible,
                    deleteConfirmVisible = deleteConfirmVisible,
                    onEnterSelection = viewModel::enterSelectionMode,
                    onToggleSelection = viewModel::toggleSelection,
                    onSelectAllVisible = {
                        val visible = (0 until items.itemCount).mapNotNull { items.peek(it)?.id }.toSet()
                        viewModel.selectAll(visible)
                    },
                    onExitSelection = viewModel::exitSelectionMode,
                    onBatchActionRequested = { spec ->
                        when {
                            spec.requiresFolder -> movePickerVisible = true
                            spec.requiresConfirm -> deleteConfirmVisible = true
                            else -> runBatch(spec.action, null)
                        }
                    },
                    onDismissMovePicker = { movePickerVisible = false },
                    onDismissDeleteConfirm = { deleteConfirmVisible = false },
                    onMoveToFolder = { folderId ->
                        movePickerVisible = false
                        runBatch(BatchAction.MOVE, folderId)
                    },
                    onConfirmDelete = {
                        deleteConfirmVisible = false
                        runBatch(BatchAction.DELETE, null)
                    },
                )
            },
        )
    }

    if (trashManagerOpen) {
        AppBottomSheet(onDismiss = { trashManagerOpen = false }) {
            TrashManagementContent(
                trashGroups = trashGroups,
                expandedGroups = trashExpandedGroups,
                groupMembers = trashGroupMembers,
                message = organizerMessage,
                purgePrompt = purgePrompt,
                emptyTrashPrompt = emptyTrashPrompt,
                restoreConflict = restoreConflict,
                onToggleGroup = organizerViewModel::toggleGroup,
                onRestoreSingle = organizerViewModel::restoreSingle,
                onRestoreGroup = organizerViewModel::restoreGroup,
                onRequestPurgeGroup = organizerViewModel::requestPurgeGroup,
                onConfirmPurgeGroup = organizerViewModel::confirmPurgeGroup,
                onDismissPurgeGroup = organizerViewModel::dismissPurgeGroup,
                onRequestEmptyTrash = organizerViewModel::requestEmptyTrash,
                onConfirmEmptyTrash = organizerViewModel::confirmEmptyTrash,
                onDismissEmptyTrash = organizerViewModel::dismissEmptyTrash,
                onCancelRestoreConflict = organizerViewModel::dismissRestoreConflict,
                onRenameConflictAndRetry = organizerViewModel::renameConflictAndRetry,
            )
        }
    }


    val trashTarget = selected?.takeIf { it.isDeleted && inTrashView }
    val vm = detailViewModel
    if (trashTarget != null) {
        AppBottomSheet(onDismiss = viewModel::clearSelection) {
            TrashDetailContent(
                bookmark = trashTarget,
                trashedCount = counts?.trashedCount ?: 1,
                busy = actionBusy,
                message = message,
                onRestore = { scope.launch { viewModel.restoreBookmark(trashTarget.id) } },
                onPurge = { scope.launch { viewModel.purgeBookmark(trashTarget.id) } },
                onEmptyTrash = { scope.launch { viewModel.emptyTrash() } },
            )
        }
    } else if (vm != null && (detailState is DetailState.Available || detailState is DetailState.Loading)) {
        AppBottomSheet(onDismiss = viewModel::clearSelection) {
            DetailScreen(
                state = detailState,
                folders = folders,
                busy = detailBusy,
                message = detailMessage,
                onSave = { edit ->
                    scope.launch {
                        detailBusy = true
                        detailMessage = vm.updateDetail(edit).toDetailMessage("已保存")
                        detailBusy = false
                    }
                },
                onSetRead = { read ->
                    scope.launch { detailMessage = vm.setRead(read).toDetailMessage("已更新") }
                },
                onSetStar = { starred ->
                    scope.launch { detailMessage = vm.setStar(starred).toDetailMessage("已更新") }
                },
                onSetArchive = { archived ->
                    scope.launch { detailMessage = vm.setArchive(archived).toDetailMessage("已更新") }
                },
                onSoftDelete = { scope.launch { viewModel.softDeleteSelected() } },
                onOpenReader = onOpenReader,
                onShare = onShareBookmark,
            )
        }
    }
}

/**
 * Stateless collection content, reusable by tests for each representative state. It renders the
 * [LibraryListState] classification and, for [LibraryListState.Content], the real paged rows.
 *
 * The batch-selection parameters default to an idle/absent configuration so the 5.6 screen tests keep
 * rendering the plain list; [batchAvailable] hides the multi-select entry entirely when the batch
 * repository is not wired (L31).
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
    isWide: Boolean = false,
    sidebarOpen: Boolean = false,
    onToggleSidebar: () -> Unit = {},
    onOpenTrashManager: (() -> Unit)? = null,
    batchAvailable: Boolean = false,
    selection: BatchSelectionState = BatchSelectionState.Idle,
    registeredActions: List<BatchActionSpec> = BatchActionRegistry.actions,
    movePickerVisible: Boolean = false,
    deleteConfirmVisible: Boolean = false,
    onEnterSelection: (BookmarkId) -> Unit = {},
    onToggleSelection: (BookmarkId) -> Unit = {},
    onSelectAllVisible: () -> Unit = {},
    onExitSelection: () -> Unit = {},
    onBatchActionRequested: (BatchActionSpec) -> Unit = {},
    onShareSelected: ((Set<BookmarkId>) -> Unit)? = null,
    onDismissMovePicker: () -> Unit = {},
    onDismissDeleteConfirm: () -> Unit = {},
    onMoveToFolder: (FolderId?) -> Unit = {},
    onConfirmDelete: () -> Unit = {},

) {
    var sortSheetVisible by rememberSaveable { mutableStateOf(false) }
    val selectionActive = batchAvailable && selection is BatchSelectionState.Active

    Column(
        modifier = modifier.fillMaxSize().padding(AppTheme.spacing.lg),
        verticalArrangement = Arrangement.spacedBy(AppTheme.spacing.sm),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            AppTextButton(
                text = "☰ 资料库",
                onClick = onToggleSidebar,
                modifier = Modifier.testTag("collection.libraryEntry"),
            )
            Spacer(modifier = Modifier.weight(1f))
            if (counts != null) {
                Text(
                    text = "${counts.bookmarkCount} 条",
                    style = AppTheme.typography.labelSmall,
                    color = AppTheme.colors.contentMuted,
                    modifier = Modifier.testTag("collection.counts"),
                )
            }
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.Top,
        ) {
            Text(
                text = "流笺",
                style = AppTheme.typography.titleLarge,
                color = AppTheme.colors.contentPrimary,
                modifier = Modifier.weight(1f).testTag("collection.title"),
            )
            AppInkButton(
                text = "收笺",
                onClick = onOpenIntake,
                modifier = Modifier.testTag("collection.openIntake"),
            )
        }

        if (selectionActive) {
            val active = selection as BatchSelectionState.Active
            BatchSelectionBar(
                count = active.count,
                actions = registeredActions,
                onSelectAll = onSelectAllVisible,
                onExit = onExitSelection,
                onAction = onBatchActionRequested,
                // 回收站视图不提供批量分享动作（T17/T30）。
                onShare = onShareSelected?.takeIf { query.filter != LibraryFilter.TRASH }?.let { share -> { share(active.selectedIds) } },
            )
        }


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

        if (onOpenTrashManager != null) {
            AppTextButton(
                text = "回收站管理",
                onClick = onOpenTrashManager,
                modifier = Modifier.testTag("collection.trashManager"),
            )
        }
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
                    batchSelectionEnabled = batchAvailable,
                    selection = selection,
                    onEnterSelection = onEnterSelection,
                    onToggleSelection = onToggleSelection,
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
                        color = if (selected) AppTheme.colors.contentPrimary else AppTheme.colors.contentSecondary,
                    )
                }
            }
        }
    }

    if (movePickerVisible) {
        MovePickerSheet(
            folders = folders,
            onDismiss = onDismissMovePicker,
            onPick = onMoveToFolder,
        )
    }

    if (deleteConfirmVisible) {
        val count = (selection as? BatchSelectionState.Active)?.count ?: 0
        DeleteBatchConfirmDialog(count = count, onCancel = onDismissDeleteConfirm, onConfirm = onConfirmDelete)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun BatchSelectionBar(
    count: Int,
    actions: List<BatchActionSpec>,
    onSelectAll: () -> Unit,
    onExit: () -> Unit,
    onAction: (BatchActionSpec) -> Unit,
    onShare: (() -> Unit)? = null,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(AppTheme.colors.surfaceAlt)
            .padding(AppTheme.spacing.sm)
            .testTag("collection.selectionBar"),
        verticalArrangement = Arrangement.spacedBy(AppTheme.spacing.sm),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = "已选 $count",
                style = AppTheme.typography.bodyMedium,
                color = AppTheme.colors.contentPrimary,
                modifier = Modifier.testTag("collection.selectionCount"),
            )
            Row(horizontalArrangement = Arrangement.spacedBy(AppTheme.spacing.sm)) {
                if (onShare != null) {
                    AppTextButton(
                        text = "分享",
                        onClick = onShare,
                        modifier = Modifier.testTag("collection.batch.share"),
                    )
                }
                AppTextButton(
                    text = "全选",
                    onClick = onSelectAll,
                    modifier = Modifier.testTag("collection.selectAll"),
                )
                AppTextButton(
                    text = "取消",
                    onClick = onExit,
                    modifier = Modifier.testTag("collection.exitSelection"),
                )
            }
        }
        FlowRow(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .testTag("collection.batchActions"),
            horizontalArrangement = Arrangement.spacedBy(AppTheme.spacing.sm),
            verticalArrangement = Arrangement.spacedBy(AppTheme.spacing.xs),
        ) {
            actions.forEach { spec ->
                AppTextButton(
                    text = spec.label,
                    onClick = { onAction(spec) },
                    modifier = Modifier.testTag("collection.batch.${spec.action.name}"),
                )
            }
        }
    }
}

@Composable
private fun MovePickerSheet(
    folders: List<FolderNode>,
    onDismiss: () -> Unit,
    onPick: (FolderId?) -> Unit,
) {
    AppBottomSheet(onDismiss = onDismiss) {
        Text(
            text = "移动到文件夹",
            style = AppTheme.typography.titleMedium,
            color = AppTheme.colors.contentPrimary,
            modifier = Modifier.padding(horizontal = AppTheme.spacing.lg, vertical = AppTheme.spacing.sm),
        )
        MoveTargetRow(label = "根目录", tag = "collection.moveToRoot", onClick = { onPick(null) })
        folders.forEach { node ->
            MoveTargetRow(
                label = "　".repeat(node.depth) + node.folder.name,
                tag = "collection.moveTo.${node.folder.id.value}",
                onClick = { onPick(node.folder.id) },
            )
        }
    }
}

@Composable
private fun MoveTargetRow(label: String, tag: String, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = AppTheme.spacing.lg, vertical = AppTheme.spacing.md)
            .testTag(tag),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(text = label, style = AppTheme.typography.bodyMedium, color = AppTheme.colors.contentPrimary)
    }
}

@Composable
private fun DeleteBatchConfirmDialog(count: Int, onCancel: () -> Unit, onConfirm: () -> Unit) {
    AlertDialog(
        onDismissRequest = onCancel,
        title = { Text("移入回收站") },
        text = { Text("将把所选 $count 条书签移入回收站，可稍后恢复。") },
        confirmButton = {
            AppTextButton(
                text = "删除",
                onClick = onConfirm,
                modifier = Modifier.testTag("collection.batchConfirm"),
            )
        },
        dismissButton = {
            AppTextButton(
                text = "取消",
                onClick = onCancel,
                modifier = Modifier.testTag("collection.batchCancel"),
            )
        },
    )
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
    batchSelectionEnabled: Boolean,
    selection: BatchSelectionState,
    onEnterSelection: (BookmarkId) -> Unit,
    onToggleSelection: (BookmarkId) -> Unit,
) {
    val selectionActive = batchSelectionEnabled && selection is BatchSelectionState.Active
    val selectedIds = (selection as? BatchSelectionState.Active)?.selectedIds ?: emptySet()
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
                        BookmarkRow(
                            bookmark = bookmark,
                            selected = bookmark.id in selectedIds,
                            selectionActive = selectionActive,
                            onClick = {
                                if (selectionActive) onToggleSelection(bookmark.id) else onSelect(bookmark.id)
                            },
                            onLongClick = { if (batchSelectionEnabled) onEnterSelection(bookmark.id) },
                        )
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

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun BookmarkRow(
    bookmark: BookmarkSummary,
    selected: Boolean,
    selectionActive: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .background(if (selected) AppTheme.colors.surfaceAlt else AppTheme.colors.surface)
            .combinedClickable(onClick = onClick, onLongClick = onLongClick)
            .padding(vertical = AppTheme.spacing.sm)
            .testTag("collection.row.${bookmark.id.value}"),
        verticalArrangement = Arrangement.spacedBy(AppTheme.spacing.xxs),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(AppTheme.spacing.sm),
        ) {
            if (selectionActive) {
                Text(
                    text = if (selected) "✓" else "○",
                    style = AppTheme.typography.bodyLarge,
                    color = if (selected) AppTheme.colors.actionPrimary else AppTheme.colors.contentMuted,
                    modifier = Modifier.testTag("collection.rowCheck.${bookmark.id.value}"),
                )
            }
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

/** Maps a detail write result to a user-facing feedback message (never reports a failure as success). */
private fun AppResult<*>.toDetailMessage(successText: String): CollectionMessage = when (this) {
    is AppResult.Success -> CollectionMessage(successText, FeedbackKind.SUCCESS)
    is AppResult.Failure -> CollectionMessage(error.userMessage, FeedbackKind.ERROR)
}

private const val READ_ERROR_MESSAGE = "列表读取失败，请重试。"