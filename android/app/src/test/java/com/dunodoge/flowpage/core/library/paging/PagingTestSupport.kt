package com.dunodoge.flowpage.core.library.paging

import com.dunodoge.flowpage.core.database.BookmarkEntity
import com.dunodoge.flowpage.core.database.ReadState

/** Small builder for paging tests: derives TITLE keys from the title exactly like `BookmarkSortKeys` for ASCII. */
internal object PagingTestSupport {

    fun deriveInitial(title: String): String {
        val first = title.trim().firstOrNull()?.lowercaseChar() ?: return "#"
        return if (first in 'a'..'z') first.uppercase() else "#"
    }

    fun deriveSortKey(title: String): String = title.trim().lowercase()

    @Suppress("LongParameterList")
    fun bookmark(
        id: String,
        title: String,
        createdAt: Long,
        domain: String = "example.com",
        archived: Boolean = false,
        deleted: Boolean = false,
        folderId: String? = null,
        readState: ReadState = ReadState.UNREAD,
        starred: Boolean = false,
        summary: String? = null,
        note: String? = null,
        titleInitial: String = deriveInitial(title),
        titleSortKey: String = deriveSortKey(title),
        domainSortKey: String = domain,
    ): BookmarkEntity = BookmarkEntity(
        id = id,
        url = "https://$domain/$id",
        title = title,
        folderId = folderId,
        rev = 1,
        modifiedAt = createdAt,
        writerId = "w",
        deletedAt = if (deleted) 900L else null,
        purgeAfter = null,
        summary = summary,
        note = note,
        readState = readState,
        starred = starred,
        archived = archived,
        titleInitial = titleInitial,
        titleSortKey = titleSortKey,
        domainSortKey = domainSortKey,
        createdAt = createdAt,
    )
}