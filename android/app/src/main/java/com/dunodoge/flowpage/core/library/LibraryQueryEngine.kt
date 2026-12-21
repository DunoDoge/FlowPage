package com.dunodoge.flowpage.core.library

import com.dunodoge.flowpage.core.contracts.LibraryFilter
import com.dunodoge.flowpage.core.contracts.LibraryQuery
import com.dunodoge.flowpage.core.contracts.LibraryViewCounts
import com.dunodoge.flowpage.core.database.BookmarkEntity
import com.dunodoge.flowpage.core.database.ReadState as DbReadState

/**
 * Pure, side-effect-free evaluation of the single [LibraryQuery] (design D07 / task 5.1).
 *
 * This is the ONE source of truth for smart-view ranges and folder/tag/keyword composition and is
 * exercised directly by the JVM unit tests; [RoomLibraryRepository] only loads the committed rows and
 * their tag links and feeds them here, so the tested predicate is exactly the production predicate
 * (no parallel SQL copy that could drift).
 *
 * Smart-view ranges (D07): ALL / UNREAD / STARRED exclude archived and trashed rows; ARCHIVED and
 * TRASH each show only their own scope. Folder matches directly (not descendants); tag and keyword are
 * intersected with the view and folder.
 */
internal object LibraryQueryEngine {

    fun matchesSmartView(row: BookmarkEntity, view: LibraryFilter): Boolean = when (view) {
        LibraryFilter.ALL -> row.deletedAt == null && !row.archived
        LibraryFilter.UNREAD -> row.deletedAt == null && !row.archived && row.readState == DbReadState.UNREAD
        LibraryFilter.STARRED -> row.deletedAt == null && !row.archived && row.starred
        LibraryFilter.ARCHIVED -> row.deletedAt == null && row.archived
        LibraryFilter.TRASH -> row.deletedAt != null
    }

    /** Full condition match: smart view AND folder AND tag AND keyword, i.e. their intersection. */
    fun matches(
        row: BookmarkEntity,
        tagIds: Set<String>,
        query: LibraryQuery,
        bodyHitIds: Set<String> = emptySet(),
    ): Boolean {
        if (!matchesSmartView(row, query.filter)) return false
        if (query.folderId != null && row.folderId != query.folderId.value) return false
        if (query.tagId != null && query.tagId.value !in tagIds) return false
        val keyword = query.search?.trim().orEmpty()
        if (keyword.isNotEmpty() && !matchesKeyword(row, keyword, bodyHitIds)) return false
        return true
    }

    fun select(
        rows: List<BookmarkEntity>,
        tagIdsOf: Map<String, Set<String>>,
        query: LibraryQuery,
        bodyHitIds: Set<String> = emptySet(),
    ): List<BookmarkEntity> =
        rows.filter { matches(it, tagIdsOf[it.id].orEmpty(), query, bodyHitIds) }

    /**
     * Real per-view counts for the sidebar/smart-view badges (L05): every view is counted under the
     * query's folder/tag/keyword conditions with only the smart-view dimension swapped, so a badge can
     * never disagree with the rows its view would show. Computed from the live facts passed in — never a
     * stored or estimated placeholder.
     */
    fun viewCounts(
        rows: List<BookmarkEntity>,
        tagIdsOf: Map<String, Set<String>>,
        base: LibraryQuery,
        bodyHitIds: Set<String> = emptySet(),
    ): LibraryViewCounts {
        fun count(view: LibraryFilter): Int {
            val scoped = base.copy(filter = view)
            return rows.count { matches(it, tagIdsOf[it.id].orEmpty(), scoped, bodyHitIds) }
        }
        return LibraryViewCounts(
            all = count(LibraryFilter.ALL),
            unread = count(LibraryFilter.UNREAD),
            starred = count(LibraryFilter.STARRED),
            archived = count(LibraryFilter.ARCHIVED),
            trash = count(LibraryFilter.TRASH),
        )
    }

    /**
     * Case-insensitive substring over the metadata fields (title, url, summary, note) OR — for a bookmark
     * whose indexed body matched the same keyword — [bodyHitIds] (design D09 / L10). Body matching itself
     * is performed by the escaped SQL query over `bookmark_body_index`; the engine only composes the
     * "metadata OR body" decision here so view/folder/tag and metadata rules stay in one tested predicate.
     */
    private fun matchesKeyword(row: BookmarkEntity, keyword: String, bodyHitIds: Set<String>): Boolean =
        matchesMetadata(row, keyword) || row.id in bodyHitIds

    private fun matchesMetadata(row: BookmarkEntity, keyword: String): Boolean =
        row.title.contains(keyword, ignoreCase = true) ||
            row.url.contains(keyword, ignoreCase = true) ||
            (row.summary?.contains(keyword, ignoreCase = true) ?: false) ||
            (row.note?.contains(keyword, ignoreCase = true) ?: false)
}