package com.dunodoge.flowpage.core.library.paging

import com.dunodoge.flowpage.core.contracts.SortCursor
import com.dunodoge.flowpage.core.database.BookmarkEntity
import com.dunodoge.flowpage.core.model.BookmarkId
import com.dunodoge.flowpage.core.model.SortOrder

/**
 * The two ordered sections of the TITLE sort (design D07 / task 5.4): the A–Z letter groups come
 * first, the trailing `#` bucket (digits/symbols/other) comes last — matching the in-memory
 * `sortBookmarks` total order while staying index-scannable per section.
 */
internal enum class TitleSection { AZ, HASH }

/** A decoded keyset boundary: the primary sort value(s) plus the id tie-break of the last emitted row. */
internal sealed interface SortBoundary {
    val id: String

    data class CreatedAt(val createdAt: Long, override val id: String) : SortBoundary

    data class Title(
        val section: TitleSection,
        val titleInitial: String,
        val titleSortKey: String,
        override val id: String,
    ) : SortBoundary

    data class Domain(val domainSortKey: String, override val id: String) : SortBoundary
}

/**
 * Encodes/decodes the opaque [SortCursor] used as the Paging key (design D08 / task 5.4). The cursor
 * carries the full sort tie-break (primary sort value(s) + [BookmarkId]) and the query generation, so a
 * page produced under one generation/filter can never be appended to another.
 *
 * `primaryKey` encoding (design 4.2 leaves the concrete encoding to the implementation):
 * - LATEST / EARLIEST: `createdAt` as a decimal string (compared as a Long, not lexically).
 * - TITLE: `titleInitial` + `\u0001` + `titleSortKey`.
 * - DOMAIN: `domainSortKey`.
 */
internal object SortCursorCodec {

    private const val SEP = '\u0001'
    internal const val HASH_INITIAL = "#"

    fun of(sort: SortOrder, entity: BookmarkEntity, generation: Long): SortCursor {
        val primary = when (sort) {
            SortOrder.LATEST, SortOrder.EARLIEST -> entity.createdAt.toString()
            SortOrder.TITLE -> "${entity.titleInitial}$SEP${entity.titleSortKey}"
            SortOrder.DOMAIN -> entity.domainSortKey
        }
        return SortCursor(
            sort = sort,
            primaryKey = primary,
            bookmarkId = BookmarkId(entity.id),
            queryGeneration = generation,
            descending = sort == SortOrder.LATEST,
        )
    }

    fun boundary(cursor: SortCursor): SortBoundary = when (cursor.sort) {
        SortOrder.LATEST, SortOrder.EARLIEST ->
            SortBoundary.CreatedAt(cursor.primaryKey.toLong(), cursor.bookmarkId.value)

        SortOrder.TITLE -> {
            val parts = cursor.primaryKey.split(SEP, limit = 2)
            val initial = parts.getOrElse(0) { HASH_INITIAL }
            val key = parts.getOrElse(1) { "" }
            val section = if (initial == HASH_INITIAL) TitleSection.HASH else TitleSection.AZ
            SortBoundary.Title(section, initial, key, cursor.bookmarkId.value)
        }

        SortOrder.DOMAIN -> SortBoundary.Domain(cursor.primaryKey, cursor.bookmarkId.value)
    }

    /** The section a TITLE cursor falls in (only meaningful for [SortOrder.TITLE]). */
    fun titleSection(cursor: SortCursor): TitleSection =
        (boundary(cursor) as SortBoundary.Title).section

    /**
     * Position of [entity] relative to a decoded [boundary] in the sort's total order: a positive value
     * means the entity comes AFTER the boundary, so it belongs on a later page. Used by the in-memory
     * store/fake to mirror the SQL keyset boundary exactly.
     */
    fun compareToBoundary(sort: SortOrder, entity: BookmarkEntity, boundary: SortBoundary): Int =
        when (sort) {
            SortOrder.LATEST -> {
                val b = boundary as SortBoundary.CreatedAt
                val c = compareValues(b.createdAt, entity.createdAt)
                if (c != 0) c else compareValues(entity.id, b.id)
            }

            SortOrder.EARLIEST -> {
                val b = boundary as SortBoundary.CreatedAt
                val c = compareValues(entity.createdAt, b.createdAt)
                if (c != 0) c else compareValues(entity.id, b.id)
            }

            SortOrder.TITLE -> {
                val b = boundary as SortBoundary.Title
                val eHash = if (entity.titleInitial == HASH_INITIAL) 1 else 0
                val bHash = if (b.titleInitial == HASH_INITIAL) 1 else 0
                val c = compareValues(eHash, bHash)
                if (c != 0) {
                    c
                } else {
                    val k = compareValues(entity.titleSortKey, b.titleSortKey)
                    if (k != 0) k else compareValues(entity.id, b.id)
                }
            }

            SortOrder.DOMAIN -> {
                val b = boundary as SortBoundary.Domain
                val c = compareValues(entity.domainSortKey, b.domainSortKey)
                if (c != 0) c else compareValues(entity.id, b.id)
            }
        }

    /** True when [entity] belongs strictly after [cursor] (or at it, when [inclusive]). */
    fun isAfter(sort: SortOrder, entity: BookmarkEntity, cursor: SortCursor, inclusive: Boolean): Boolean {
        val cmp = compareToBoundary(sort, entity, boundary(cursor))
        return if (inclusive) cmp >= 0 else cmp > 0
    }
}