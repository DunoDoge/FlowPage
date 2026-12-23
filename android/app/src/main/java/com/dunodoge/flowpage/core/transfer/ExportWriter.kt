package com.dunodoge.flowpage.core.transfer

import androidx.sqlite.db.SimpleSQLiteQuery
import com.dunodoge.flowpage.core.database.BookmarkEntity
import com.dunodoge.flowpage.core.database.FlowPageDatabase
import com.dunodoge.flowpage.core.database.ROOT_PARENT_KEY
import com.dunodoge.flowpage.core.database.ReadState as DbReadState
import kotlinx.coroutines.flow.first
import java.io.OutputStream

/**
 * Platform-neutral export model + data source (design D20). The Room-backed [RoomExportDataSource] does
 * the paged reads; writers ([HtmlExportWriter]/[JsonExportWriter]) consume this abstraction so their
 * round-trip fidelity can be unit-tested on the JVM with an in-memory fake (no Room needed).
 */

/** One folder in the export tree; [parentId] is null for a root-level folder. */
data class ExportFolder(val id: String, val parentId: String?, val name: String)

/** One declared tag. */
data class ExportTag(val id: String, val name: String)

/** One bookmark<->tag association. */
data class ExportLink(val bookmarkId: String, val tagId: String)

/** One bookmark field-set safe to export (no secrets / reading positions / diagnostics). */
data class ExportBookmark(
    val id: String,
    val url: String,
    val title: String,
    val folderId: String?,
    val summary: String?,
    val note: String?,
    val read: Boolean,
    val starred: Boolean,
    val archived: Boolean,
    val createdAt: Long,
    val rev: Long,
    val modifiedAt: Long,
    val writerId: String,
)

/** Actual counts observed while writing; compared against the manifest before a target write. */
data class ExportWriteStats(
    val bookmarkCount: Int,
    val folderCount: Int,
    val tagCount: Int,
    val rootFallbackCount: Int,
)

/** Streaming export source: folders/tags/links are small; bookmarks are streamed page by page. */
interface ExportDataSource {
    suspend fun folders(): List<ExportFolder>
    suspend fun tags(): List<ExportTag>
    suspend fun links(): List<ExportLink>
    suspend fun scanBookmarks(includeTrash: Boolean, onBookmark: (ExportBookmark) -> Unit)
}

/** Streams the scoped data to [out] and reports the actual counts it wrote. */
interface ExportWriter {
    suspend fun writeTo(out: OutputStream, includeTrash: Boolean): ExportWriteStats
}

internal const val EXPORT_PAGE_SIZE = 500

/**
 * Room-backed source. Bookmarks are read in pages OUTSIDE any Room transaction (each page is its own
 * query) so file generation never holds the database; folders/tags/links are small enough to read once.
 * Only valid (non-soft-deleted) folders form the exported tree; tags/links are read in full.
 */
class RoomExportDataSource(private val database: FlowPageDatabase) : ExportDataSource {

    override suspend fun folders(): List<ExportFolder> =
        database.folderDao().allFolders().asSequence()
            .filter { it.deletedAt == null }
            .sortedWith(compareBy({ it.nameKey }, { it.id }))
            .map { folder ->
                ExportFolder(
                    id = folder.id,
                    parentId = if (folder.parentKey == ROOT_PARENT_KEY) null else folder.parentKey,
                    name = folder.name,
                )
            }
            .toList()

    override suspend fun tags(): List<ExportTag> =
        database.tagDao().observeAll().first().map { ExportTag(it.id, it.name) }

    override suspend fun links(): List<ExportLink> =
        database.bookmarkTagDao().observeAllLinks().first().map { ExportLink(it.bookmarkId, it.tagId) }

    override suspend fun scanBookmarks(includeTrash: Boolean, onBookmark: (ExportBookmark) -> Unit) {
        val sql = if (includeTrash) {
            "SELECT * FROM bookmarks ORDER BY id ASC LIMIT ? OFFSET ?"
        } else {
            "SELECT * FROM bookmarks WHERE deletedAt IS NULL ORDER BY id ASC LIMIT ? OFFSET ?"
        }
        var offset = 0
        while (true) {
            val rows = database.bookmarkDao().rawPage(
                SimpleSQLiteQuery(sql, arrayOf<Any>(EXPORT_PAGE_SIZE, offset)),
            )
            if (rows.isEmpty()) break
            for (row in rows) onBookmark(row.toExportBookmark())
            if (rows.size < EXPORT_PAGE_SIZE) break
            offset += EXPORT_PAGE_SIZE
        }
    }

    private fun BookmarkEntity.toExportBookmark(): ExportBookmark = ExportBookmark(
        id = id,
        url = url,
        title = title,
        folderId = folderId,
        summary = summary,
        note = note,
        read = readState == DbReadState.READ,
        starred = starred,
        archived = archived,
        createdAt = createdAt,
        rev = rev,
        modifiedAt = modifiedAt,
        writerId = writerId,
    )
}

/** Unified escaping for both HTML element text and the HREF/title attributes (T15). */
internal fun escapeHtml(value: String): String = buildString(value.length + 16) {
    for (ch in value) {
        when (ch) {
            '&' -> append("&amp;")
            '<' -> append("&lt;")
            '>' -> append("&gt;")
            '"' -> append("&quot;")
            '\'' -> append("&#39;")
            else -> append(ch)
        }
    }
}

/** ADD_DATE is stored in seconds; only a positive creation time is emitted. */
internal fun htmlAddDateSeconds(createdAt: Long): Long? = if (createdAt > 0L) createdAt / 1000L else null
