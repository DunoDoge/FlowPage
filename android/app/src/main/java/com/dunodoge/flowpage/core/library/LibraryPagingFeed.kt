package com.dunodoge.flowpage.core.library

import androidx.paging.PagingData
import com.dunodoge.flowpage.core.contracts.BookmarkSummary
import com.dunodoge.flowpage.core.contracts.LibraryCounts
import com.dunodoge.flowpage.core.contracts.LibraryQuery
import com.dunodoge.flowpage.core.contracts.LibraryViewCounts
import com.dunodoge.flowpage.core.contracts.SortCursor
import kotlinx.coroutines.flow.Flow

/**
 * Read-only paging + live-count capability layered on top of the plain
 * [com.dunodoge.flowpage.core.contracts.LibraryRepository] (design D08 / tasks 5.4–5.6).
 *
 * The frozen `core/contracts` boundary stays Paging-free; this side interface exposes the keyset Pager
 * and the per-view counts so the collection UI consumes the SAME implementation it reads rows from —
 * it must never introduce a second, parallel query. Production implementation: [RoomLibraryRepository],
 * the single Room-backed store. Pure fakes that do not provide paging simply omit this interface, and
 * the UI then falls back to a plain (non-paged) list instead of fabricating pages.
 */
interface LibraryPagingFeed {

    /** Reactive keyset pager: a new [LibraryQuery] cancels the previous Pager via `flatMapLatest`. */
    fun libraryPaging(queryFlow: Flow<LibraryQuery>): Flow<PagingData<BookmarkSummary>>

    /** Keyset pager seeded to start *at* [startCursor] (inclusive), for title A–Z/`#` group jumps. */
    fun libraryPagingStartingAt(query: LibraryQuery, startCursor: SortCursor): Flow<PagingData<BookmarkSummary>>

    /** Counts scoped to the rows [query] returns (bookmark/trash reflect the query, not the totals). */
    fun observeLibraryCounts(query: LibraryQuery): Flow<LibraryCounts>

    /** Live per-smart-view badge counts under the query's folder/tag/keyword conditions (never estimated). */
    fun observeViewCounts(query: LibraryQuery): Flow<LibraryViewCounts>

    /** First TITLE-group row cursor for `A`–`Z`/`#`, or null when that group is empty in this query. */
    suspend fun firstCursorOfTitleGroup(query: LibraryQuery, initial: String): SortCursor?
}