package com.dunodoge.flowpage.feature.collection

import com.dunodoge.flowpage.core.contracts.AppError
import com.dunodoge.flowpage.core.contracts.BatchOperationReport
import com.dunodoge.flowpage.core.contracts.BookmarkSummary
import com.dunodoge.flowpage.core.contracts.Connectivity
import com.dunodoge.flowpage.core.contracts.LibraryFilter
import com.dunodoge.flowpage.core.contracts.LibraryQuery
import com.dunodoge.flowpage.core.contracts.LibraryViewCounts
import com.dunodoge.flowpage.core.contracts.UiState
import com.dunodoge.flowpage.core.model.AppErrorCode
import com.dunodoge.flowpage.core.model.BookmarkId
import com.dunodoge.flowpage.core.model.FolderId
import com.dunodoge.flowpage.core.model.SortOrder
import com.dunodoge.flowpage.core.model.TagId
import com.dunodoge.flowpage.core.ui.theme.FeedbackKind

/**
 * Restorable query state for the collection destination (persisted field-by-field via SavedStateHandle).
 *
 * The [LibraryFilter] smart view, folder, tag and keyword all compose on ONE result set (design D07 /
 * L05/L06); the closed filter enum makes the smart views mutually exclusive by construction. The
 * [queryGeneration] is bumped by the ViewModel whenever a condition changes so stale paged results can
 * never be appended to a newer condition set (L27).
 */
data class CollectionQueryState(
    val search: String = "",
    val filter: LibraryFilter = LibraryFilter.ALL,
    val sort: SortOrder = SortOrder.LATEST,
    val folderId: FolderId? = null,
    val tagId: TagId? = null,
    val queryGeneration: Long = 0,
) {
    val isSearching: Boolean get() = search.isNotBlank()

    val hasNonSmartCondition: Boolean get() = folderId != null || tagId != null

    /** True when any condition narrows the result set (search / folder / tag / non-ALL smart view). */
    val isFiltered: Boolean get() = isSearching || hasNonSmartCondition || filter != LibraryFilter.ALL

    /** Projects to the single core [LibraryQuery] consumed by the repository/pager (no parallel query). */
    fun toLibraryQuery(): LibraryQuery = LibraryQuery(
        filter = filter,
        search = search.takeIf { it.isNotBlank() },
        sort = sort,
        folderId = folderId,
        tagId = tagId,
        queryGeneration = queryGeneration,
    )
}

/** A transient user-facing message with its feedback tone (success / info / error). */
data class CollectionMessage(
    val text: String,
    val kind: FeedbackKind,
)

/** One row of the library sidebar's smart-view group: the closed filter, its label and live count. */
data class SmartViewEntry(
    val filter: LibraryFilter,
    val label: String,
    val count: Int?,
)

/**
 * Projects the live per-view counts to the sidebar's smart-view rows (design L05). Pure so the label
 * set and count wiring are unit-tested without a Compose runtime; the order matches the product IA
 * (全部 / 未读 / 星标 / 归档 / 回收站).
 */
fun smartViewEntries(viewCounts: LibraryViewCounts?): List<SmartViewEntry> = listOf(
    SmartViewEntry(LibraryFilter.ALL, "全部", viewCounts?.all),
    SmartViewEntry(LibraryFilter.UNREAD, "未读", viewCounts?.unread),
    SmartViewEntry(LibraryFilter.STARRED, "星标", viewCounts?.starred),
    SmartViewEntry(LibraryFilter.ARCHIVED, "归档", viewCounts?.archived),
    SmartViewEntry(LibraryFilter.TRASH, "回收站", viewCounts?.trash),
)

/**
 * Sealed presentation state for the collection list (design 2.4 / L01–L04). It distinguishes the
 * initial empty library ([EmptyLibrary]) from a keyword that matched nothing ([NoResults]) and from a
 * filter that matched nothing ([FilteredEmpty]); a read failure is [ReadError] and is NEVER shown as an
 * empty library (READ_ERROR must not masquerade as "no data"). [Content] keeps local rows visible and
 * carries offline/soft-error as NON-BLOCKING annotations so an existing list and its scroll position
 * are never replaced by an error screen.
 */
sealed interface LibraryListState {

    data object Loading : LibraryListState

    /** No rows and no active condition: prompt the user to collect the first link. */
    data object EmptyLibrary : LibraryListState

    /** Rows exist in the library but the active keyword matched none. */
    data object NoResults : LibraryListState

    /** Rows exist but the active smart view / folder / tag matched none. */
    data object FilteredEmpty : LibraryListState

    /** A read failed and there is no usable local content: show the error with retry, keep conditions. */
    data class ReadError(val message: String) : LibraryListState

    /** Local content is present; offline and a soft read error stay non-blocking on top of it. */
    data class Content(
        val offline: Boolean = false,
        val softErrorMessage: String? = null,
    ) : LibraryListState
}

/**
 * Pure classifier mapping the observed list facts to a [LibraryListState]. Kept side-effect free so the
 * exact predicate is unit-tested (JVM) and the screen only renders the result.
 *
 * Precedence: content always wins (offline/soft error annotated non-blockingly); a read error with no
 * content beats the empty states so READ_ERROR is never disguised as empty; only then do we fall back to
 * Loading / NoResults / FilteredEmpty / EmptyLibrary based on the active conditions.
 */
fun classifyLibraryState(
    hasContent: Boolean,
    query: CollectionQueryState,
    readErrorMessage: String? = null,
    offline: Boolean = false,
    loading: Boolean = false,
): LibraryListState = when {
    hasContent -> LibraryListState.Content(offline = offline, softErrorMessage = readErrorMessage)
    readErrorMessage != null -> LibraryListState.ReadError(readErrorMessage)
    loading -> LibraryListState.Loading
    query.isSearching -> LibraryListState.NoResults
    query.isFiltered -> LibraryListState.FilteredEmpty
    else -> LibraryListState.EmptyLibrary
}

/**
 * Legacy [UiState] projection kept for the task-5.3 shell contract (and its shipped tests). It now
 * delegates the empty/error classification to [classifyLibraryState] so the two never drift, while still
 * distinguishing the standalone offline state and preserving the caller's content on a soft error.
 */
fun deriveCollectionUiState(
    bookmarks: List<BookmarkSummary>,
    query: CollectionQueryState,
    connectivity: Connectivity = Connectivity.ONLINE,
    error: AppError? = null,
): UiState<List<BookmarkSummary>> {
    if (bookmarks.isNotEmpty()) {
        return UiState.Content(data = bookmarks, connectivity = connectivity, nonBlockingError = error)
    }
    val classified = classifyLibraryState(
        hasContent = false,
        query = query,
        readErrorMessage = error?.userMessage,
        offline = connectivity == Connectivity.OFFLINE,
    )
    return when (classified) {
        is LibraryListState.ReadError -> UiState.Error(error ?: AppError(AppErrorCode.LOCAL_WRITE_FAILED))
        is LibraryListState.NoResults, is LibraryListState.FilteredEmpty -> UiState.FilteredEmpty
        is LibraryListState.Loading -> UiState.Loading
        is LibraryListState.EmptyLibrary ->
            if (connectivity == Connectivity.OFFLINE) UiState.Offline else UiState.Empty
        is LibraryListState.Content -> UiState.Empty
    }
}
/**
 * Batch multi-select state (task 6.6 / L14). The selection keeps ONLY bookmark IDs — never full objects —
 * so a refreshed object can never leave a stale selection behind. Selection converges to still-existing IDs.
 */
sealed interface BatchSelectionState {

    data object Idle : BatchSelectionState

    data class Active(val selectedIds: Set<BookmarkId>) : BatchSelectionState {
        val count: Int get() = selectedIds.size
        fun contains(id: BookmarkId): Boolean = id in selectedIds
    }
}

/**
 * Maps a real [BatchOperationReport] to a user message + feedback tone (task 6.6 / L14 / L15). A failure is
 * NEVER reported as plain success: any failed item uses ERROR tone, skipped items use INFO only when there
 * is no failure, and only a fully-applied batch is SUCCESS. The text always carries the real counts.
 */
fun BatchOperationReport.toCollectionMessage(): CollectionMessage {
    val kind = when {
        failed > 0 -> FeedbackKind.ERROR
        skipped > 0 -> FeedbackKind.INFO
        else -> FeedbackKind.SUCCESS
    }
    val text = buildString {
        append("成功 $applied")
        if (skipped > 0) append(" · 跳过 $skipped")
        if (failed > 0) append(" · 失败 $failed")
    }
    return CollectionMessage(text, kind)
}