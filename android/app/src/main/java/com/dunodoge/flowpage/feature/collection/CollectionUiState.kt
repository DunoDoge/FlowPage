package com.dunodoge.flowpage.feature.collection

import com.dunodoge.flowpage.core.contracts.AppError
import com.dunodoge.flowpage.core.contracts.BookmarkSummary
import com.dunodoge.flowpage.core.contracts.Connectivity
import com.dunodoge.flowpage.core.contracts.LibraryFilter
import com.dunodoge.flowpage.core.contracts.UiState
import com.dunodoge.flowpage.core.model.SortOrder
import com.dunodoge.flowpage.core.ui.theme.FeedbackKind

/** Restorable query state for the collection destination (persisted via SavedStateHandle). */
data class CollectionQueryState(
    val search: String = "",
    val filter: LibraryFilter = LibraryFilter.ALL,
    val sort: SortOrder = SortOrder.LATEST,
) {
    val isFiltered: Boolean get() = search.isNotBlank() || filter == LibraryFilter.TRASH
}

/** A transient user-facing message with its feedback tone (success / info / error). */
data class CollectionMessage(
    val text: String,
    val kind: FeedbackKind,
)

/**
 * Pure reducer mapping observed bookmarks + query + connectivity + load error to a [UiState]. It
 * encodes the state distinctions required by the shell spec:
 * - non-empty result -> [UiState.Content] (offline / soft error stay NON-BLOCKING on the content),
 * - empty result with an active filter/search -> [UiState.FilteredEmpty],
 * - empty result with an unrecoverable read error -> [UiState.Error],
 * - empty result while offline -> [UiState.Offline],
 * - otherwise the initial empty library -> [UiState.Empty].
 */
fun deriveCollectionUiState(
    bookmarks: List<BookmarkSummary>,
    query: CollectionQueryState,
    connectivity: Connectivity = Connectivity.ONLINE,
    error: AppError? = null,
): UiState<List<BookmarkSummary>> {
    if (bookmarks.isNotEmpty()) {
        return UiState.Content(
            data = bookmarks,
            connectivity = connectivity,
            nonBlockingError = error,
        )
    }
    return when {
        query.isFiltered -> UiState.FilteredEmpty
        error != null -> UiState.Error(error)
        connectivity == Connectivity.OFFLINE -> UiState.Offline
        else -> UiState.Empty
    }
}