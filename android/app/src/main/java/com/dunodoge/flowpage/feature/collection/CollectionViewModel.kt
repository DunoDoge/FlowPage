package com.dunodoge.flowpage.feature.collection

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.paging.PagingData
import androidx.paging.cachedIn
import com.dunodoge.flowpage.core.contracts.AppError
import com.dunodoge.flowpage.core.contracts.AppResult
import com.dunodoge.flowpage.core.contracts.BatchAction
import com.dunodoge.flowpage.core.contracts.BatchBookmarkCommand
import com.dunodoge.flowpage.core.contracts.BatchOperationReport
import com.dunodoge.flowpage.core.contracts.BatchWriteRepository
import com.dunodoge.flowpage.core.contracts.BookmarkDraft
import com.dunodoge.flowpage.core.contracts.BookmarkMetadataChange
import com.dunodoge.flowpage.core.contracts.BookmarkSummary
import com.dunodoge.flowpage.core.contracts.Connectivity
import com.dunodoge.flowpage.core.contracts.FolderNode
import com.dunodoge.flowpage.core.contracts.LibraryCounts
import com.dunodoge.flowpage.core.contracts.LibraryFilter
import com.dunodoge.flowpage.core.contracts.LibraryQuery
import com.dunodoge.flowpage.core.contracts.LibraryQueryReducer
import com.dunodoge.flowpage.core.contracts.LibraryRepository
import com.dunodoge.flowpage.core.contracts.LibraryViewCounts
import com.dunodoge.flowpage.core.contracts.OperationKind
import com.dunodoge.flowpage.core.contracts.OrganizerRepository
import com.dunodoge.flowpage.core.contracts.SaveBookmarkOutcome
import com.dunodoge.flowpage.core.contracts.SettingsRepository
import com.dunodoge.flowpage.core.contracts.SortCursor
import com.dunodoge.flowpage.core.contracts.TagFilterMigration
import com.dunodoge.flowpage.core.contracts.getOrNull
import com.dunodoge.flowpage.core.library.LibraryPagingFeed
import com.dunodoge.flowpage.core.library.TagFilterMigrationBus
import com.dunodoge.flowpage.core.model.AppErrorCode
import com.dunodoge.flowpage.core.model.Bookmark
import com.dunodoge.flowpage.core.model.BatchId
import com.dunodoge.flowpage.core.model.BookmarkId
import com.dunodoge.flowpage.core.model.FolderId
import com.dunodoge.flowpage.core.model.OperationId
import com.dunodoge.flowpage.core.model.SortOrder
import com.dunodoge.flowpage.core.model.SortSettings
import com.dunodoge.flowpage.core.model.TagId
import com.dunodoge.flowpage.core.ui.theme.FeedbackKind
import com.dunodoge.flowpage.feature.common.ConnectivitySource
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.util.UUID

/**
 * UDF ViewModel for the collection (library) destination — tasks 5.5 / 5.6.
 *
 * - Query state (smart view / search / sort / folder / tag / generation) lives field-by-field in
 *   [SavedStateHandle], so configuration change and process death restore the same destination screen.
 * - The list is the REAL keyset Pager from [LibraryPagingFeed] (`LazyPagingItems` upstream): pages load
 *   continuously and are never a full-library freeze. A condition change cancels the previous Pager via
 *   `flatMapLatest` and bumps [CollectionQueryState.queryGeneration], so a late page from an older query
 *   can never be appended to the newer one (L27).
 * - Counts and per-view badges come from the same repository Flows; nothing is stored or estimated.
 * - The selected id is observed with a cancel guard: the detail is vacated only when that same selection
 *   disappears (a newer selection is never cleared by an older, cancelled observation).
 */
@OptIn(ExperimentalCoroutinesApi::class)
class CollectionViewModel(
    private val savedStateHandle: SavedStateHandle,
    private val library: LibraryRepository,
    private val connectivitySource: ConnectivitySource,
    private val feed: LibraryPagingFeed? = null,
    private val settingsRepository: SettingsRepository? = null,
    private val batchRepository: BatchWriteRepository? = null,
    /** L20 cross-screen: tag-filter migration directives emitted by the Organizer on merge. */
    private val tagFilterMigrations: Flow<TagFilterMigration> = TagFilterMigrationBus.shared.events,
) : ViewModel() {

    private val search = savedStateHandle.getStateFlow(KEY_SEARCH, "")
    private val filterName = savedStateHandle.getStateFlow(KEY_FILTER, LibraryFilter.ALL.name)
    private val sortName = savedStateHandle.getStateFlow(KEY_SORT, SortOrder.LATEST.name)
    private val folderIdValue = savedStateHandle.getStateFlow<String?>(KEY_FOLDER, null)
    private val tagIdValue = savedStateHandle.getStateFlow<String?>(KEY_TAG, null)

    private val generation = MutableStateFlow(0L)
    private val jump = MutableStateFlow<SortCursor?>(null)

    val draftUrl: StateFlow<String> = savedStateHandle.getStateFlow(KEY_DRAFT_URL, "")
    val draftTitle: StateFlow<String> = savedStateHandle.getStateFlow(KEY_DRAFT_TITLE, "")
    val selectedId: StateFlow<String?> = savedStateHandle.getStateFlow<String?>(KEY_SELECTED_ID, null)

    private val savingState = MutableStateFlow(false)
    val saving: StateFlow<Boolean> = savingState.asStateFlow()

    private val actionState = MutableStateFlow(false)
    val actionBusy: StateFlow<Boolean> = actionState.asStateFlow()

    private val messageState = MutableStateFlow<CollectionMessage?>(null)
    val message: StateFlow<CollectionMessage?> = messageState.asStateFlow()

    val connectivity: StateFlow<Connectivity> = connectivitySource.connectivity

    private val baseQuery = combine(
        search, filterName, sortName, folderIdValue, tagIdValue,
    ) { s, filterRaw, sortRaw, folderRaw, tagRaw ->
        CollectionQueryState(
            search = s,
            filter = runCatching { LibraryFilter.valueOf(filterRaw) }.getOrDefault(LibraryFilter.ALL),
            sort = runCatching { SortOrder.valueOf(sortRaw) }.getOrDefault(SortOrder.LATEST),
            folderId = folderRaw?.let(::FolderId),
            tagId = tagRaw?.let(::TagId),
        )
    }

    /** The single restorable query state shared by the pager, the counts and the condition chips. */
    val queryState: StateFlow<CollectionQueryState> =
        combine(baseQuery, generation) { q, gen -> q.copy(queryGeneration = gen) }
            .stateIn(viewModelScope, SharingStarted.Eagerly, CollectionQueryState())

    /**
     * Continuous keyset paging for the current conditions (or, when [feed] is absent — only in pure
     * in-memory tests — a plain non-paged read so the screen still renders honestly, never faked pages).
     */
    val items: Flow<PagingData<BookmarkSummary>> =
        combine(queryState, jump) { q, cursor -> q to cursor }
            .flatMapLatest { (q, cursor) -> pagerFor(q, cursor) }
            .cachedIn(viewModelScope)

    /** Live per-smart-view badge counts derived from the same query (L05); null when paging is absent. */
    val viewCounts: StateFlow<LibraryViewCounts?> =
        queryState.flatMapLatest { q ->
            val feed = feed
            if (feed == null) flowOf<LibraryViewCounts?>(null) else feed.observeViewCounts(q.toLibraryQuery())
        }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    /** Aggregate library counts (real facts) for the header summary. */
    val counts: StateFlow<LibraryCounts?> = library.observeCounts()
        .catch { emit(LibraryCounts(0, 0, 0, 0)) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    val folders: StateFlow<List<FolderNode>> = library.observeFolders()
        .catch { emit(emptyList()) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val selected: StateFlow<Bookmark?> = selectedId.flatMapLatest<String?, Bookmark?> { id ->
        if (id == null) {
            flowOf<Bookmark?>(null)
        } else {
            library.observeBookmark(BookmarkId(id)).catch { emit(null) }
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    // Batch multi-select (task 6.6 / L14): IDs only, never objects. Absent batchRepository leaves the
    // batch entry hidden (L31 gate) — the screen must not render a placeholder action bar.
    private val selectionState = MutableStateFlow<BatchSelectionState>(BatchSelectionState.Idle)
    val selection: StateFlow<BatchSelectionState> = selectionState.asStateFlow()
    val batchAvailable: Boolean get() = batchRepository != null

    init {
        // Seed the persisted sort preference on a fresh session (no in-session choice yet). This is the
        // single device preference source (L09); it never touches the query/result semantics.
        viewModelScope.launch {
            if (savedStateHandle.get<String>(KEY_SORT) == null) {
                val persisted = runCatching { settingsRepository?.settings?.first()?.sort?.order }.getOrNull()
                if (persisted != null) savedStateHandle[KEY_SORT] = persisted.name
            }
        }
        // Cancel guard: vacate the detail only when the observation for the *current* selection disappears.
        viewModelScope.launch {
            selectedId.flatMapLatest<String?, Pair<String?, Bookmark?>> { id ->
                if (id == null) {
                    flowOf<Pair<String?, Bookmark?>>(null to null)
                } else {
                    library.observeBookmark(BookmarkId(id))
                        .map { bookmark -> id to bookmark }
                        .catch { emit(id to null) }
                }
            }.collect { (id, bookmark) ->
                if (id != null && bookmark == null && savedStateHandle.get<String>(KEY_SELECTED_ID) == id) {
                    savedStateHandle[KEY_SELECTED_ID] = null
                }
            }
        }
        // L20: when the Organizer merges/renames the currently-filtering tag, migrate this query so the
        // active tag filter follows the retargeted tag instead of silently becoming empty.
        viewModelScope.launch {
            tagFilterMigrations.collect { migration -> applyTagFilterMigration(migration) }
        }
    }

    private fun applyTagFilterMigration(migration: TagFilterMigration) {
        val currentTag = savedStateHandle.get<String>(KEY_TAG)?.let(::TagId)
        val query = LibraryQuery(tagId = currentTag, queryGeneration = generation.value)
        val migrated = LibraryQueryReducer.onTagMerged(query, migration.from, migration.to)
        if (migrated.tagId != query.tagId) {
            savedStateHandle[KEY_TAG] = migrated.tagId?.value
            generation.value = migrated.queryGeneration
        }
    }

    private fun pagerFor(
        query: CollectionQueryState,
        cursor: SortCursor?,
    ): Flow<PagingData<BookmarkSummary>> {
        val libraryQuery = query.toLibraryQuery()
        val feed = feed
        return when {
            feed == null -> library.observeBookmarks(libraryQuery).map { PagingData.from(it) }
            cursor != null &&
                cursor.queryGeneration == libraryQuery.queryGeneration &&
                libraryQuery.sort == SortOrder.TITLE ->
                feed.libraryPagingStartingAt(libraryQuery, cursor)
            else -> feed.libraryPaging(flowOf(libraryQuery))
        }
    }

    // ---- Condition editing (each change bumps the generation to invalidate stale pages) -----------

    fun onSearchChange(value: String) {
        savedStateHandle[KEY_SEARCH] = value
        bumpGeneration()
    }

    fun onSmartViewChange(view: LibraryFilter) {
        if (queryState.value.filter == view) return
        savedStateHandle[KEY_FILTER] = view.name
        bumpGeneration()
    }

    fun onSortChange(order: SortOrder) {
        if (queryState.value.sort == order) return
        savedStateHandle[KEY_SORT] = order.name
        jump.value = null
        bumpGeneration()
        settingsRepository?.let { repo ->
            viewModelScope.launch { repo.updateSorting(SortSettings(order)) }
        }
    }

    fun onFolderFilterChange(folderId: FolderId?) {
        savedStateHandle[KEY_FOLDER] = folderId?.value
        bumpGeneration()
    }

    fun onTagFilterChange(tagId: TagId?) {
        savedStateHandle[KEY_TAG] = tagId?.value
        bumpGeneration()
    }

    fun clearSearch() {
        savedStateHandle[KEY_SEARCH] = ""
        bumpGeneration()
    }

    fun clearFolderFilter() {
        savedStateHandle[KEY_FOLDER] = null
        bumpGeneration()
    }

    fun clearTagFilter() {
        savedStateHandle[KEY_TAG] = null
        bumpGeneration()
    }

    /** Clears every condition at once, keeping the sort preference; a single generation bump discards in-flight results. */
    fun clearAllConditions() {
        savedStateHandle[KEY_SEARCH] = ""
        savedStateHandle[KEY_FILTER] = LibraryFilter.ALL.name
        savedStateHandle[KEY_FOLDER] = null
        savedStateHandle[KEY_TAG] = null
        jump.value = null
        bumpGeneration()
    }

    /** Rebuilds the Pager for the current query (retry after a read error); no fabricated state. */
    fun retry() {
        bumpGeneration()
    }

    /** Jumps to the first row of a TITLE group (`A`–`Z`/`#`) via a real cursor; no-op when empty. */
    fun onJumpToTitleGroup(initial: String) {
        val feed = feed ?: return
        viewModelScope.launch {
            val libraryQuery = queryState.value.toLibraryQuery()
            val cursor = runCatching { feed.firstCursorOfTitleGroup(libraryQuery, initial) }.getOrNull()
            jump.value = cursor?.copy(queryGeneration = libraryQuery.queryGeneration)
        }
    }

    private fun bumpGeneration() {
        generation.value += 1
    }

    // ---- Selection / write paths ------------------------------------------------------------------

    fun selectBookmark(id: BookmarkId) {
        messageState.value = null
        savedStateHandle[KEY_SELECTED_ID] = id.value
    }

    fun clearSelection() {
        messageState.value = null
        savedStateHandle[KEY_SELECTED_ID] = null
    }

    /** Applies a folder filter requested by another screen (e.g. an Organizer tree click). */
    fun applyFolderFilter(folderId: FolderId?) {
        savedStateHandle[KEY_FOLDER] = folderId?.value
        bumpGeneration()
    }

    // ---- Batch selection (task 6.6 / L14 / L15 / L29) --------------------------------------------

    /** Enters selection mode, optionally seeding the long-pressed id. */
    fun enterSelectionMode(seedId: BookmarkId? = null) {
        val currentIds = (selectionState.value as? BatchSelectionState.Active)?.selectedIds ?: emptySet()
        selectionState.value = BatchSelectionState.Active(if (seedId != null) currentIds + seedId else currentIds)
        messageState.value = null
    }

    /** Toggles one row's membership; entering selection mode implicitly when idle. */
    fun toggleSelection(id: BookmarkId) {
        val ids = (selectionState.value as? BatchSelectionState.Active)?.selectedIds ?: emptySet()
        selectionState.value = BatchSelectionState.Active(if (id in ids) ids - id else ids + id)
    }

    /** Replaces the selection with every currently-visible id (全选). */
    fun selectAll(visibleIds: Set<BookmarkId>) {
        selectionState.value = BatchSelectionState.Active(visibleIds)
    }

    fun exitSelectionMode() {
        selectionState.value = BatchSelectionState.Idle
    }

    /** Intersects the selection with still-existing ids so vanished rows leave the selection (L14). */
    fun pruneSelection(existingIds: Set<BookmarkId>) {
        val current = selectionState.value as? BatchSelectionState.Active ?: return
        selectionState.value = BatchSelectionState.Active(current.selectedIds intersect existingIds)
    }

    /**
     * Runs one batch action over the current selection and maps the real [BatchOperationReport] to a
     * user message (L14/L15). A failed item never reads as success. On a committed report the selection
     * mode exits (its rows have been acted on). Returns the report for the caller, or null when no batch
     * repository is wired / nothing is selected / the command itself failed.
     */
    suspend fun runBatch(action: BatchAction, targetFolderId: FolderId? = null): BatchOperationReport? {
        val repository = batchRepository ?: return null
        val active = selectionState.value as? BatchSelectionState.Active ?: return null
        if (active.selectedIds.isEmpty() || actionState.value) return null
        actionState.value = true
        return try {
            val command = BatchBookmarkCommand(
                batchId = BatchId("batch-${UUID.randomUUID()}"),
                selectedIds = active.selectedIds,
                action = action,
                targetFolderId = targetFolderId,
            )
            val result = repository.executeBatch(command)
            val report = result.getOrNull()
            if (report == null) {
                messageState.value = CollectionMessage((result as AppResult.Failure).error.userMessage, FeedbackKind.ERROR)
                null
            } else {
                messageState.value = report.toCollectionMessage()
                selectionState.value = BatchSelectionState.Idle
                report
            }
        } finally {
            actionState.value = false
        }
    }

    fun onDraftUrlChange(value: String) {
        savedStateHandle[KEY_DRAFT_URL] = value
        savedStateHandle[KEY_DRAFT_OP_ID] = null
    }

    fun onDraftTitleChange(value: String) {
        savedStateHandle[KEY_DRAFT_TITLE] = value
        savedStateHandle[KEY_DRAFT_OP_ID] = null
    }

    suspend fun saveDraft(): AppResult<SaveBookmarkOutcome> {
        if (savingState.value) {
            return AppResult.Failure(AppError(AppErrorCode.LOCAL_WRITE_FAILED, OperationKind.SAVE_BOOKMARK))
        }
        savingState.value = true
        return try {
            val result = library.saveBookmark(
                draft = BookmarkDraft(
                    rawUrl = draftUrl.value.trim(),
                    title = draftTitle.value.trim(),
                ),
                operationId = persistedDraftOperationId(),
            )
            val outcome = result.getOrNull()
            if (outcome != null) {
                when (outcome) {
                    is SaveBookmarkOutcome.Created ->
                        messageState.value = CollectionMessage("已收下这条链接。", FeedbackKind.SUCCESS)

                    is SaveBookmarkOutcome.Existing -> {
                        val location = outcome.folderPath.joinToString("/") { it.name }.ifBlank { "根目录" }
                        messageState.value = CollectionMessage("已在库中 · 位于 $location", FeedbackKind.INFO)
                        savedStateHandle[KEY_SELECTED_ID] = outcome.bookmarkId.value
                    }
                }
                savedStateHandle[KEY_DRAFT_URL] = ""
                savedStateHandle[KEY_DRAFT_TITLE] = ""
                savedStateHandle[KEY_DRAFT_OP_ID] = null
            } else {
                val error = (result as AppResult.Failure).error
                messageState.value = CollectionMessage(error.userMessage, FeedbackKind.ERROR)
            }
            result
        } finally {
            savingState.value = false
        }
    }

    suspend fun updateSelectedTitle(newTitle: String) {
        val id = selectedBookmarkId() ?: return
        perform({ library.updateBookmark(id, BookmarkMetadataChange(newTitle), newOperationId()) }, "标题已更新")
    }

    suspend fun moveSelectedTo(folderId: FolderId?) {
        val id = selectedBookmarkId() ?: return
        perform({ library.moveBookmark(id, folderId, newOperationId()) }, "已移动")
    }

    suspend fun replaceSelectedTags(tagNames: List<String>) {
        val id = selectedBookmarkId() ?: return
        perform({ library.replaceTags(id, tagNames, newOperationId()) }, "标签已更新")
    }

    suspend fun softDeleteSelected() {
        val id = selectedBookmarkId() ?: return
        if (actionState.value) return
        actionState.value = true
        try {
            val result = library.softDeleteBookmark(id, newOperationId())
            if (result is AppResult.Success) {
                savedStateHandle[KEY_SELECTED_ID] = null
                messageState.value = CollectionMessage("已移入回收站", FeedbackKind.SUCCESS)
            } else {
                messageState.value = CollectionMessage((result as AppResult.Failure).error.userMessage, FeedbackKind.ERROR)
            }
        } finally {
            actionState.value = false
        }
    }

    suspend fun restoreBookmark(id: BookmarkId) {
        perform({ library.restoreBookmark(id, newOperationId()) }, "已恢复")
    }

    suspend fun purgeBookmark(id: BookmarkId) {
        perform({ library.purgeBookmark(id, newOperationId()) }, "已彻底删除")
    }

    /**
     * Empties the recycle bin (L25). Available only when the backing store also exposes the organizer
     * trash surface; returns the number of purged rows, or null when unavailable/blocked by another write.
     */
    suspend fun emptyTrash(): Int? {
        val repository = library as? OrganizerRepository ?: return null
        if (actionState.value) return null
        actionState.value = true
        return try {
            when (val result = repository.emptyTrash(newOperationId())) {
                is AppResult.Success -> {
                    messageState.value = CollectionMessage("已清空回收站", FeedbackKind.SUCCESS)
                    result.value
                }
                is AppResult.Failure -> {
                    messageState.value = CollectionMessage(result.error.userMessage, FeedbackKind.ERROR)
                    null
                }
            }
        } finally {
            actionState.value = false
        }
    }

    private suspend fun <T> perform(action: suspend () -> AppResult<T>, successText: String) {
        if (actionState.value) return
        actionState.value = true
        try {
            val result = action()
            messageState.value = when (result) {
                is AppResult.Success -> CollectionMessage(successText, FeedbackKind.SUCCESS)
                is AppResult.Failure -> CollectionMessage(result.error.userMessage, FeedbackKind.ERROR)
            }
        } finally {
            actionState.value = false
        }
    }

    private fun selectedBookmarkId(): BookmarkId? =
        savedStateHandle.get<String>(KEY_SELECTED_ID)?.let(::BookmarkId)

    private fun newOperationId(): OperationId = OperationId(UUID.randomUUID().toString())

    private fun persistedDraftOperationId(): OperationId {
        val existing = savedStateHandle.get<String>(KEY_DRAFT_OP_ID)
        if (existing != null) return OperationId(existing)
        val id = UUID.randomUUID().toString()
        savedStateHandle[KEY_DRAFT_OP_ID] = id
        return OperationId(id)
    }

    companion object {
        private const val KEY_SEARCH = "collection_search"
        private const val KEY_FILTER = "collection_filter"
        private const val KEY_SORT = "collection_sort"
        private const val KEY_FOLDER = "collection_folder"
        private const val KEY_TAG = "collection_tag"
        private const val KEY_DRAFT_URL = "collection_draft_url"
        private const val KEY_DRAFT_TITLE = "collection_draft_title"
        private const val KEY_DRAFT_OP_ID = "collection_draft_op_id"
        private const val KEY_SELECTED_ID = "collection_selected_id"
    }
}