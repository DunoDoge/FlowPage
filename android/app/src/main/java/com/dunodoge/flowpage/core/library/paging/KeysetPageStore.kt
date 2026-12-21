package com.dunodoge.flowpage.core.library.paging

import com.dunodoge.flowpage.core.contracts.BookmarkSummary
import com.dunodoge.flowpage.core.contracts.LibraryQuery
import com.dunodoge.flowpage.core.contracts.SortCursor

/**
 * One loaded page plus the cursor to continue from (design D08 / task 5.4). [generation] echoes the
 * query generation the page was produced under; the [KeysetLibraryPagingSource] returns
 * `LoadResult.Invalid` when it no longer matches the live query, so an old page can never be appended
 * to a newer condition set.
 */
internal data class KeysetPage(
    val items: List<BookmarkSummary>,
    val nextCursor: SortCursor?,
    val generation: Long,
)

/**
 * Abstraction over "load one ordered, filtered page strictly after [cursor]". The production
 * implementation is [RoomKeysetPageStore] (keyset SQL); the in-memory fake in `sharedTest` mirrors the
 * exact same contract for JVM property/latency tests.
 */
internal interface KeysetPageStore {

    suspend fun loadPage(
        query: LibraryQuery,
        cursor: SortCursor?,
        limit: Int,
        inclusive: Boolean,
    ): KeysetPage

    /** Cursor of the first row in the TITLE group [initial] (`A`–`Z` or `#`), for group jumps. */
    suspend fun firstCursorOfTitleGroup(query: LibraryQuery, initial: String): SortCursor?
}