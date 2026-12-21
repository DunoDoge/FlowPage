package com.dunodoge.flowpage.core.library.paging

import com.dunodoge.flowpage.core.contracts.BookmarkSummary
import com.dunodoge.flowpage.core.contracts.LibraryQuery
import com.dunodoge.flowpage.core.contracts.SortCursor
import com.dunodoge.flowpage.core.database.BookmarkEntity
import com.dunodoge.flowpage.core.library.LibraryQueryEngine
import com.dunodoge.flowpage.core.library.LibrarySearch
import com.dunodoge.flowpage.core.library.sortBookmarks
import com.dunodoge.flowpage.core.model.BookmarkId
import com.dunodoge.flowpage.core.model.FolderId
import com.dunodoge.flowpage.core.model.NormalizedUrl
import com.dunodoge.flowpage.core.model.ReadState as ModelReadState
import com.dunodoge.flowpage.core.model.SortOrder
import kotlinx.coroutines.delay

/**
 * In-memory [KeysetPageStore] that mirrors the production keyset contract using the exact same filter
 * predicate ([LibraryQueryEngine]) and total order (`sortBookmarks`) the production SQL reproduces
 * (design D08 / task 5.4).
 *
 * It backs the JVM property tests (random insert/delete vs. a full ordered snapshot, no duplicates/
 * omissions) and the "delayed fake" tests for generation dropping. [reportGeneration] can be set to a
 * stale value to simulate a page produced under an older query generation; [loadDelayMs] adds latency so
 * a late old result can be exercised against a newer query.
 */
internal class InMemoryKeysetPageStore(
    private val rowsProvider: () -> List<BookmarkEntity>,
    private val tagIdsOf: Map<String, Set<String>> = emptyMap(),
    private val bodyHitIdsFor: (String) -> Set<String> = { emptySet() },
    var reportGeneration: Long = 0,
    private val loadDelayMs: Long = 0,
) : KeysetPageStore {

    override suspend fun loadPage(
        query: LibraryQuery,
        cursor: SortCursor?,
        limit: Int,
        inclusive: Boolean,
    ): KeysetPage {
        if (loadDelayMs > 0) delay(loadDelayMs)
        if (limit <= 0) return KeysetPage(emptyList(), cursor, reportGeneration)
        val keyword = query.search?.trim().orEmpty()
        val bodyHits = if (keyword.isEmpty()) emptySet() else bodyHitIdsFor(keyword)
        val matched = LibraryQueryEngine.select(rowsProvider(), tagIdsOf, query, bodyHits)
        val ordered = sortBookmarks(matched, query.sort)
        val window = if (cursor == null) {
            ordered
        } else {
            ordered.filter { SortCursorCodec.isAfter(query.sort, it, cursor, inclusive) }
        }
        val page = window.take(limit)
        val next = page.lastOrNull()?.let { SortCursorCodec.of(query.sort, it, query.queryGeneration) }
        return KeysetPage(page.map { toSummary(it, keyword, bodyHits) }, next, reportGeneration)
    }

    override suspend fun firstCursorOfTitleGroup(query: LibraryQuery, initial: String): SortCursor? {
        val keyword = query.search?.trim().orEmpty()
        val bodyHits = if (keyword.isEmpty()) emptySet() else bodyHitIdsFor(keyword)
        val matched = LibraryQueryEngine.select(rowsProvider(), tagIdsOf, query, bodyHits)
        val first = sortBookmarks(matched, SortOrder.TITLE).firstOrNull { it.titleInitial == initial }
        return first?.let { SortCursorCodec.of(SortOrder.TITLE, it, query.queryGeneration) }
    }

    private fun toSummary(entity: BookmarkEntity, keyword: String, bodyHits: Set<String>): BookmarkSummary {
        val bodyMatch = LibrarySearch.bodyMatch(entity.id in bodyHits, bodyText = null, keyword = keyword)
        return BookmarkSummary(
            id = BookmarkId(entity.id),
            url = NormalizedUrl.requireValid(entity.url),
            title = entity.title,
            folderId = entity.folderId?.let(::FolderId),
            deletedAt = entity.deletedAt,
            readState = ModelReadState.valueOf(entity.readState.name),
            starred = entity.starred,
            archived = entity.archived,
            summary = entity.summary,
            titleInitial = entity.titleInitial,
            domainSortKey = entity.domainSortKey,
            bodyHit = bodyMatch.hit,
            bodySnippet = bodyMatch.snippet,
        )
    }
}