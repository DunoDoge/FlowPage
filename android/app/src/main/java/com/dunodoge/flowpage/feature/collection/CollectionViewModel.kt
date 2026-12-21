package com.dunodoge.flowpage.feature.collection

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.dunodoge.flowpage.core.contracts.AppError
import com.dunodoge.flowpage.core.contracts.AppResult
import com.dunodoge.flowpage.core.contracts.BookmarkDraft
import com.dunodoge.flowpage.core.contracts.BookmarkMetadataChange
import com.dunodoge.flowpage.core.contracts.BookmarkSummary
import com.dunodoge.flowpage.core.contracts.FolderNode
import com.dunodoge.flowpage.core.contracts.LibraryCounts
import com.dunodoge.flowpage.core.contracts.LibraryFilter
import com.dunodoge.flowpage.core.contracts.LibraryQuery
import com.dunodoge.flowpage.core.contracts.LibraryRepository
import com.dunodoge.flowpage.core.contracts.OperationKind
import com.dunodoge.flowpage.core.contracts.SaveBookmarkOutcome
import com.dunodoge.flowpage.core.contracts.UiState
import com.dunodoge.flowpage.core.contracts.getOrNull
import com.dunodoge.flowpage.core.model.AppErrorCode
import com.dunodoge.flowpage.core.model.Bookmark
import com.dunodoge.flowpage.core.model.BookmarkId
import com.dunodoge.flowpage.core.model.FolderId
import com.dunodoge.flowpage.core.model.OperationId
import com.dunodoge.flowpage.core.model.SortOrder
import com.dunodoge.flowpage.core.ui.theme.FeedbackKind
import com.dunodoge.flowpage.feature.common.ConnectivitySource
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.util.UUID

/**
 * UDF ViewModel for the collection destination (design D02/D04/D10, tasks 5.7 / 7.5 / 7.6).
 *
 * - Query state (search / trash filter / sort), the selected bookmark id and the in-progress intake
 *   draft (including its persisted operationId) all live in [SavedStateHandle], so configuration
 *   change and process death restore the same destination screen, draft and pending operation.
 * - The list, the detail and the counts are pure functions of the real repository Flows: every commit
 *   refreshes the open page automatically, no manual refresh.
 * - The selected id is observed with a cancel guard: when the observed bookmark disappears the detail
 *   is vacated, but only if the current selection is still that same id (a newer selection is never
 *   cleared by an older, cancelled observation).
 * - The write paths use the repository's operationId idempotency; on failure the input is kept so the
 *   user can retry, and replaying the same operationId after process recovery returns the first result
 *   instead of writing again.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class CollectionViewModel(
    private val savedStateHandle: SavedStateHandle,
    private val library: LibraryRepository,
    private val connectivitySource: ConnectivitySource,
) : ViewModel() {

    val search: StateFlow<String> = savedStateHandle.getStateFlow(KEY_SEARCH, "")
    val isTrash: StateFlow<Boolean> = savedStateHandle.getStateFlow(KEY_TRASH, false)
    val sort: StateFlow<String> = savedStateHandle.getStateFlow(KEY_SORT, SortOrder.LATEST.name)
    val draftUrl: StateFlow<String> = savedStateHandle.getStateFlow(KEY_DRAFT_URL, "")
    val draftTitle: StateFlow<String> = savedStateHandle.getStateFlow(KEY_DRAFT_TITLE, "")
    val selectedId: StateFlow<String?> = savedStateHandle.getStateFlow<String?>(KEY_SELECTED_ID, null)

    private val savingState = MutableStateFlow(false)
    val saving: StateFlow<Boolean> = savingState.asStateFlow()

    private val actionState = MutableStateFlow(false)
    val actionBusy: StateFlow<Boolean> = actionState.asStateFlow()

    private val messageState = MutableStateFlow<CollectionMessage?>(null)
    val message: StateFlow<CollectionMessage?> = messageState.asStateFlow()

    private val retryTick = MutableStateFlow(0)
    private val streamError = MutableStateFlow<AppError?>(null)

    private val queryState: StateFlow<CollectionQueryState> =
        combine(search, isTrash, sort, retryTick) { s, trash, order, _ ->
            CollectionQueryState(
                search = s,
                filter = if (trash) LibraryFilter.TRASH else LibraryFilter.ALL,
                sort = runCatching { SortOrder.valueOf(order) }.getOrDefault(SortOrder.LATEST),
            )
        }.stateIn(viewModelScope, SharingStarted.Eagerly, CollectionQueryState())

    val uiState: StateFlow<UiState<List<BookmarkSummary>>> =
        queryState.flatMapLatest { query ->
            combine(
                library.observeBookmarks(
                    LibraryQuery(
                        filter = query.filter,
                        search = query.search.ifBlank { null },
                        sort = query.sort,
                    ),
                ).catch {
                    streamError.value = AppError(AppErrorCode.LOCAL_WRITE_FAILED, OperationKind.UNKNOWN)
                    emit(emptyList())
                },
                connectivitySource.connectivity,
                streamError,
            ) { bookmarks, connectivity, error ->
                deriveCollectionUiState(bookmarks, query, connectivity, error)
            }
        }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), UiState.Loading)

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

    init {
        // Cancel guard: vacate the detail only when the observed bookmark for the *current* selection
        // disappears. Pairing the id with its own observation means an older, cancelled id can never
        // clear a newer selection.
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
    }

    fun onSearchChange(value: String) {
        savedStateHandle[KEY_SEARCH] = value
    }

    fun onTrashFilterChange(enabled: Boolean) {
        savedStateHandle[KEY_TRASH] = enabled
    }

    fun onSortChange(order: SortOrder) {
        savedStateHandle[KEY_SORT] = order.name
    }

    fun onDraftUrlChange(value: String) {
        savedStateHandle[KEY_DRAFT_URL] = value
        // Editing the draft starts a new logical operation; drop any stale operation id.
        savedStateHandle[KEY_DRAFT_OP_ID] = null
    }

    fun onDraftTitleChange(value: String) {
        savedStateHandle[KEY_DRAFT_TITLE] = value
        savedStateHandle[KEY_DRAFT_OP_ID] = null
    }

    fun clearFilters() {
        savedStateHandle[KEY_SEARCH] = ""
        savedStateHandle[KEY_TRASH] = false
    }

    fun retry() {
        streamError.value = null
        retryTick.value += 1
    }

    fun selectBookmark(id: BookmarkId) {
        messageState.value = null
        savedStateHandle[KEY_SELECTED_ID] = id.value
    }

    fun clearSelection() {
        messageState.value = null
        savedStateHandle[KEY_SELECTED_ID] = null
    }

    /**
     * Saves the current intake draft through the real repository. A persisted operationId is reused
     * across retries/recovery so a committed-but-unacknowledged save replays its first result instead
     * of creating a duplicate; the draft is only cleared on success, so a failure keeps the input.
     */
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
        private const val KEY_TRASH = "collection_trash"
        private const val KEY_SORT = "collection_sort"
        private const val KEY_DRAFT_URL = "collection_draft_url"
        private const val KEY_DRAFT_TITLE = "collection_draft_title"
        private const val KEY_DRAFT_OP_ID = "collection_draft_op_id"
        private const val KEY_SELECTED_ID = "collection_selected_id"
    }
}