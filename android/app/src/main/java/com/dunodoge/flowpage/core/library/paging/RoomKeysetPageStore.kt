package com.dunodoge.flowpage.core.library.paging

import androidx.sqlite.db.SimpleSQLiteQuery
import com.dunodoge.flowpage.core.contracts.BookmarkSummary
import com.dunodoge.flowpage.core.contracts.LibraryQuery
import com.dunodoge.flowpage.core.contracts.SortCursor
import com.dunodoge.flowpage.core.database.BookmarkEntity
import com.dunodoge.flowpage.core.database.FlowPageDatabase
import com.dunodoge.flowpage.core.library.LibrarySearch
import com.dunodoge.flowpage.core.model.BookmarkId
import com.dunodoge.flowpage.core.model.FolderId
import com.dunodoge.flowpage.core.model.NormalizedUrl
import com.dunodoge.flowpage.core.model.ReadState as ModelReadState
import com.dunodoge.flowpage.core.model.SortOrder
import com.dunodoge.flowpage.core.text.SqlLike
import java.util.Locale

/**
 * Room/SQLite-backed [KeysetPageStore] (design D08 / task 5.4). Each page is one indexed keyset
 * `SELECT` (never a full-library load + in-memory slice); TITLE pages span two index sections (A–Z then
 * `#`) so the trailing `#` bucket is honored without a table scan or temp sort.
 */
internal class RoomKeysetPageStore(private val database: FlowPageDatabase) : KeysetPageStore {

    override suspend fun loadPage(
        query: LibraryQuery,
        cursor: SortCursor?,
        limit: Int,
        inclusive: Boolean,
    ): KeysetPage {
        if (limit <= 0) return KeysetPage(emptyList(), cursor, query.queryGeneration)
        val entities = if (query.sort == SortOrder.TITLE) {
            loadTitlePage(query, cursor, limit, inclusive)
        } else {
            val part = LibraryPagingSql.page(query, cursor, limit, inclusive)
            database.bookmarkDao().rawPage(SimpleSQLiteQuery(part.sql, part.args.toTypedArray()))
        }
        val nextCursor = entities.lastOrNull()?.let { SortCursorCodec.of(query.sort, it, query.queryGeneration) }
        return KeysetPage(toSummaries(query, entities), nextCursor, query.queryGeneration)
    }

    /**
     * TITLE is ordered A–Z first then `#` (matching `sortBookmarks`). A page loads the current A–Z
     * remainder and, when it under-fills, spills into the start of the `#` section. `#` cursor pages
     * continue within the `#` section only.
     */
    private suspend fun loadTitlePage(
        query: LibraryQuery,
        cursor: SortCursor?,
        limit: Int,
        inclusive: Boolean,
    ): List<BookmarkEntity> {
        val startInHash = cursor != null && SortCursorCodec.titleSection(cursor) == TitleSection.HASH
        return if (startInHash) {
            val part = LibraryPagingSql.page(query, cursor, limit, inclusive, TitleSection.HASH)
            database.bookmarkDao().rawPage(SimpleSQLiteQuery(part.sql, part.args.toTypedArray()))
        } else {
            val az = LibraryPagingSql.page(query, cursor, limit, inclusive, TitleSection.AZ)
            val rows = database.bookmarkDao().rawPage(SimpleSQLiteQuery(az.sql, az.args.toTypedArray())).toMutableList()
            if (rows.size < limit) {
                val hash = LibraryPagingSql.page(query, null, limit - rows.size, false, TitleSection.HASH)
                rows += database.bookmarkDao().rawPage(SimpleSQLiteQuery(hash.sql, hash.args.toTypedArray()))
            }
            rows
        }
    }

    override suspend fun firstCursorOfTitleGroup(query: LibraryQuery, initial: String): SortCursor? {
        val part = LibraryPagingSql.titleGroupFirst(query, initial)
        val row = database.bookmarkDao().rawFirst(SimpleSQLiteQuery(part.sql, part.args.toTypedArray()))
        return row?.let { SortCursorCodec.of(SortOrder.TITLE, it, query.queryGeneration) }
    }

    /** Maps the page's rows to summaries, deriving the body-hit marker/snippet for just these rows. */
    private suspend fun toSummaries(query: LibraryQuery, rows: List<BookmarkEntity>): List<BookmarkSummary> {
        if (rows.isEmpty()) return emptyList()
        val keyword = query.search?.trim().orEmpty()
        val bodyHitIds: Set<String>
        val bodies: Map<String, String>
        if (keyword.isEmpty()) {
            bodyHitIds = emptySet()
            bodies = emptyMap()
        } else {
            val pattern = SqlLike.containsPattern(keyword.lowercase(Locale.ROOT))
            bodyHitIds = database.bookmarkBodyIndexDao()
                .searchBookmarkIdsAmong(rows.map { it.id }, pattern)
                .toSet()
            bodies = if (bodyHitIds.isEmpty()) {
                emptyMap()
            } else {
                database.bookmarkBodyIndexDao().bodyTextsFor(bodyHitIds.toList())
                    .associate { it.bookmarkId to it.bodyText }
            }
        }
        return rows.map { entity ->
            val bodyMatch = LibrarySearch.bodyMatch(entity.id in bodyHitIds, bodies[entity.id], keyword)
            BookmarkSummary(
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
}