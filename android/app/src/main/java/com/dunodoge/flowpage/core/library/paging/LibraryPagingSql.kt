package com.dunodoge.flowpage.core.library.paging

import com.dunodoge.flowpage.core.contracts.LibraryFilter
import com.dunodoge.flowpage.core.contracts.LibraryQuery
import com.dunodoge.flowpage.core.contracts.SortCursor
import com.dunodoge.flowpage.core.model.SortOrder
import com.dunodoge.flowpage.core.text.SqlLike
import java.util.Locale

/** A ready-to-bind `SELECT` statement: [sql] with positional `?` placeholders and [args] in order. */
internal data class SqlPart(val sql: String, val args: List<Any>)

/**
 * Pure builder for the keyset pagination SQL (design D08 / task 5.4).
 *
 * This is the single place that turns a [LibraryQuery] plus a [SortCursor] into one indexed page
 * query. It pushes the whole filter set down to SQLite (smart view + folder + tag + metadata/body
 * keyword) and appends a strict keyset boundary so a page never re-reads rows already emitted — no
 * `OFFSET`, no "load the whole library then slice".
 *
 * The `ORDER BY` columns are chosen to match an exported index exactly (see the v4 migration):
 * - LATEST: `createdAt DESC, id ASC`     -> `(createdAt DESC, id ASC)` index
 * - EARLIEST: `createdAt ASC, id ASC`    -> `(createdAt ASC, id ASC)` index
 * - TITLE: `titleInitial, titleSortKey, id` per section -> `(titleInitial, titleSortKey, id)` index
 * - DOMAIN: `domainSortKey, id`          -> `(domainSortKey, id)` index
 *
 * Body substring search (task 5.3 / L10) is pushed down as `id IN (SELECT bookmarkId FROM
 * bookmark_body_index WHERE searchText LIKE ?)` so it narrows the SAME ordered result without breaking
 * cursor continuity (the ordering keys are untouched by the predicate).
 */
internal object LibraryPagingSql {

    /** The full page `SELECT` for the non-TITLE sorts. */
    fun page(
        query: LibraryQuery,
        cursor: SortCursor?,
        limit: Int,
        inclusive: Boolean = false,
    ): SqlPart = page(query, cursor, limit, inclusive, titleSection = null)

    /**
     * The page `SELECT`, optionally scoped to one TITLE section. [titleSection] is ignored for the
     * other sorts (TITLE is loaded A–Z first, then `#`, by [RoomKeysetPageStore]).
     */
    fun page(
        query: LibraryQuery,
        cursor: SortCursor?,
        limit: Int,
        inclusive: Boolean,
        titleSection: TitleSection?,
    ): SqlPart {
        val args = mutableListOf<Any>()
        val where = mutableListOf<String>()
        where += filters(query, args)
        if (titleSection != null) where += sectionPredicate(titleSection)
        if (cursor != null) where += keyset(cursor, inclusive, args)
        val sql = buildString {
            append("SELECT * FROM bookmarks WHERE ")
            append(where.joinToString(" AND "))
            append(" ORDER BY ")
            append(orderBy(query.sort))
            append(" LIMIT ?")
        }
        args += limit.toLong()
        return SqlPart(sql, args)
    }

    /** `LIMIT 1` query locating the first row of a TITLE group (A–Z letter or `#`), for group jumps. */
    fun titleGroupFirst(query: LibraryQuery, initial: String): SqlPart {
        val args = mutableListOf<Any>()
        val where = mutableListOf<String>()
        where += filters(query, args)
        where += "titleInitial = ?"
        args += initial
        val sql = buildString {
            append("SELECT * FROM bookmarks WHERE ")
            append(where.joinToString(" AND "))
            append(" ORDER BY ")
            append(orderBy(SortOrder.TITLE))
            append(" LIMIT 1")
        }
        return SqlPart(sql, args)
    }

    fun orderBy(sort: SortOrder): String = when (sort) {
        SortOrder.LATEST -> "createdAt DESC, id ASC"
        SortOrder.EARLIEST -> "createdAt ASC, id ASC"
        SortOrder.TITLE -> "titleInitial ASC, titleSortKey ASC, id ASC"
        SortOrder.DOMAIN -> "domainSortKey ASC, id ASC"
    }

    private fun sectionPredicate(section: TitleSection): String = when (section) {
        TitleSection.AZ -> "titleInitial <> '#'"
        TitleSection.HASH -> "titleInitial = '#'"
    }

    /** Smart-view + folder + tag + keyword (metadata OR body) filters, appending their bind args. */
    private fun filters(query: LibraryQuery, args: MutableList<Any>): List<String> {
        val clauses = mutableListOf<String>()
        clauses += when (query.filter) {
            LibraryFilter.ALL -> "deletedAt IS NULL AND archived = 0"
            LibraryFilter.UNREAD -> "deletedAt IS NULL AND archived = 0 AND readState = 'UNREAD'"
            LibraryFilter.STARRED -> "deletedAt IS NULL AND archived = 0 AND starred = 1"
            LibraryFilter.ARCHIVED -> "deletedAt IS NULL AND archived = 1"
            LibraryFilter.TRASH -> "deletedAt IS NOT NULL"
        }
        query.folderId?.let {
            clauses += "folderId = ?"
            args += it.value
        }
        query.tagId?.let {
            clauses += "id IN (SELECT bookmarkId FROM bookmark_tags WHERE tagId = ?)"
            args += it.value
        }
        val keyword = query.search?.trim().orEmpty()
        if (keyword.isNotEmpty()) {
            // Metadata: SQLite LIKE is case-insensitive for ASCII; the pattern is escaped so %/_/\ are
            // literal. Body: matched against the Locale.ROOT-lowercased index text (task 5.3 / L10).
            val meta = SqlLike.containsPattern(keyword)
            val body = SqlLike.containsPattern(keyword.lowercase(Locale.ROOT))
            clauses += "(" +
                "title LIKE ? ESCAPE '\\' OR " +
                "url LIKE ? ESCAPE '\\' OR " +
                "summary LIKE ? ESCAPE '\\' OR " +
                "note LIKE ? ESCAPE '\\' OR " +
                "id IN (SELECT bookmarkId FROM bookmark_body_index WHERE searchText LIKE ? ESCAPE '\\')" +
                ")"
            args += meta
            args += meta
            args += meta
            args += meta
            args += body
        }
        return clauses
    }

    /** The strict (or inclusive) keyset boundary predicate for the cursor's sort order. */
    private fun keyset(cursor: SortCursor, inclusive: Boolean, args: MutableList<Any>): String {
        val b = SortCursorCodec.boundary(cursor)
        return when (cursor.sort) {
            SortOrder.LATEST -> {
                b as SortBoundary.CreatedAt
                args += b.createdAt
                args += b.createdAt
                args += b.id
                if (inclusive) {
                    "(createdAt < ? OR (createdAt = ? AND id >= ?))"
                } else {
                    "(createdAt < ? OR (createdAt = ? AND id > ?))"
                }
            }

            SortOrder.EARLIEST -> {
                b as SortBoundary.CreatedAt
                args += b.createdAt
                args += b.createdAt
                args += b.id
                if (inclusive) {
                    "(createdAt > ? OR (createdAt = ? AND id >= ?))"
                } else {
                    "(createdAt > ? OR (createdAt = ? AND id > ?))"
                }
            }

            SortOrder.TITLE -> {
                b as SortBoundary.Title
                args += b.titleInitial
                args += b.titleSortKey
                args += b.id
                if (inclusive) {
                    "(titleInitial, titleSortKey, id) >= (?, ?, ?)"
                } else {
                    "(titleInitial, titleSortKey, id) > (?, ?, ?)"
                }
            }

            SortOrder.DOMAIN -> {
                b as SortBoundary.Domain
                args += b.domainSortKey
                args += b.id
                if (inclusive) "(domainSortKey, id) >= (?, ?)" else "(domainSortKey, id) > (?, ?)"
            }
        }
    }
}