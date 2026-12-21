package com.dunodoge.flowpage.core.library.paging

import androidx.paging.PagingSource
import androidx.paging.PagingState
import com.dunodoge.flowpage.core.contracts.BookmarkSummary
import com.dunodoge.flowpage.core.contracts.LibraryQuery
import com.dunodoge.flowpage.core.contracts.SortCursor

/**
 * Keyset [PagingSource] over the local library (design D08 / task 5.4).
 *
 * - Loads one ordered page strictly after the current [SortCursor]; never loads the whole library.
 * - A cursor or page tagged with a different `queryGeneration` than the captured [query] yields
 *   [PagingSource.LoadResult.Invalid], so stale results from a previous condition set are dropped and
 *   cannot be appended to the new one (L27).
 * - When seeded with an [initialCursor] (group jump), the first refresh starts *at* that row
 *   (inclusive) so a title group jump lands on the group's first entry rather than scanning past it.
 *
 * Prepend is intentionally unsupported (prevKey is always null): the list grows downward only, which is
 * enough for continuous scrolling and group-pinned jumps while keeping the keyset simple.
 */
internal class KeysetLibraryPagingSource(
    private val store: KeysetPageStore,
    private val query: LibraryQuery,
    private val initialCursor: SortCursor? = null,
    private val initialInclusive: Boolean = false,
) : PagingSource<SortCursor, BookmarkSummary>() {

    override suspend fun load(params: LoadParams<SortCursor>): LoadResult<SortCursor, BookmarkSummary> {
        val cursor = params.key ?: initialCursor
        val inclusive = params is LoadParams.Refresh &&
            initialCursor != null &&
            cursor != null &&
            cursor == initialCursor &&
            initialInclusive
        if (cursor != null && cursor.queryGeneration != query.queryGeneration) return invalid()

        return try {
            val page = store.loadPage(query, cursor, params.loadSize, inclusive)
            if (page.generation != query.queryGeneration) return invalid()
            LoadResult.Page(
                data = page.items,
                prevKey = null,
                nextKey = page.nextCursor,
            )
        } catch (error: Exception) {
            LoadResult.Error(error)
        }
    }

    override fun getRefreshKey(state: PagingState<SortCursor, BookmarkSummary>): SortCursor? = initialCursor

    private fun invalid(): LoadResult<SortCursor, BookmarkSummary> =
        LoadResult.Invalid<SortCursor, BookmarkSummary>()
}