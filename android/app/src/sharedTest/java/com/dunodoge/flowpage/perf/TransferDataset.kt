package com.dunodoge.flowpage.perf

import com.dunodoge.flowpage.core.transfer.ExportBookmark
import com.dunodoge.flowpage.core.transfer.ExportDataSource
import com.dunodoge.flowpage.core.transfer.ExportFolder
import com.dunodoge.flowpage.core.transfer.ExportLink
import com.dunodoge.flowpage.core.transfer.ExportTag
import com.dunodoge.flowpage.core.transfer.HtmlExportWriter
import com.dunodoge.flowpage.core.transfer.JsonExportWriter
import java.io.ByteArrayOutputStream
import java.util.Locale

/**
 * Deterministic 1000-bookmark transfer dataset (tasks §12.1 / matrix T29).
 *
 * A hierarchical bookmark tree (5 root folders, each with 4 sub-folders = 25 folders), 30 tags with 2
 * tag links per bookmark, and 1000 bookmarks all filed into the leaf folders. The HTML/JSON payloads
 * are produced through the SAME production writers used by export, so the fixture is a genuine
 * round-trippable import source: HTML restores tree + members, JSON restores tree + tags + state.
 *
 * Pure Kotlin (writers + `java.io` only, no Android), shared by JVM round-trip tests and the
 * instrumented import/export timing tests. Every URL is an `example.com` placeholder; each value
 * derives from the row index + a fixed base time, so both the model and the rendered files regenerate
 * byte-for-byte identically.
 */
object TransferDataset : ExportDataSource {

    const val DATASET_ID = "transfer-bookmarks-1000"
    const val VERSION = 1

    const val BOOKMARKS = 1000
    const val ROOT_FOLDERS = 5
    const val CHILDREN_PER_ROOT = 4
    const val FOLDERS = ROOT_FOLDERS * (1 + CHILDREN_PER_ROOT)
    const val TAGS = 30
    const val TAGS_PER_BOOKMARK = 2
    const val BASE_CREATED_AT = 1_700_000_000_000L
    const val WRITER_ID = "perf-writer"

    fun folderSpecs(): List<ExportFolder> {
        val out = ArrayList<ExportFolder>(FOLDERS)
        for (r in 0 until ROOT_FOLDERS) {
            val rootId = String.format(Locale.ROOT, "TR-%02d", r)
            out += ExportFolder(id = rootId, parentId = null, name = "Transfer Group ${r + 1}")
            for (c in 0 until CHILDREN_PER_ROOT) {
                val childId = String.format(Locale.ROOT, "TR-%02d-%02d", r, c)
                out += ExportFolder(
                    id = childId,
                    parentId = rootId,
                    name = "Transfer Group ${r + 1}.${c + 1}",
                )
            }
        }
        return out
    }

    fun leafFolderIds(): List<String> = folderSpecs().filter { it.parentId != null }.map { it.id }

    fun tagSpecs(): List<ExportTag> = (0 until TAGS).map { t ->
        val n = String.format(Locale.ROOT, "%03d", t)
        ExportTag(id = "TG-$n", name = "transfer-tag-$n")
    }

    fun bookmarkSpecs(): List<ExportBookmark> {
        val leaves = leafFolderIds()
        return (0 until BOOKMARKS).map { i ->
            val idx = String.format(Locale.ROOT, "%04d", i)
            ExportBookmark(
                id = "TB-$idx",
                url = "https://example.com/transfer/$idx",
                title = "Transfer $idx",
                folderId = leaves[i % leaves.size],
                summary = null,
                note = null,
                read = i % 3 == 0,
                starred = i % 5 == 0,
                archived = i % 7 == 0,
                createdAt = BASE_CREATED_AT + i,
                rev = 1L,
                modifiedAt = BASE_CREATED_AT + i,
                writerId = WRITER_ID,
            )
        }
    }

    fun linkSpecs(): List<ExportLink> = bookmarkSpecs().flatMap { bookmark ->
        val i = bookmark.id.substringAfterLast('-').toInt()
        tagIdsFor(i).map { ExportLink(bookmarkId = bookmark.id, tagId = it) }
    }

    override suspend fun folders(): List<ExportFolder> = folderSpecs()

    override suspend fun tags(): List<ExportTag> = tagSpecs()

    override suspend fun links(): List<ExportLink> = linkSpecs()

    override suspend fun scanBookmarks(includeTrash: Boolean, onBookmark: (ExportBookmark) -> Unit) {
        bookmarkSpecs().forEach(onBookmark)
    }

    suspend fun renderHtml(): String {
        val out = ByteArrayOutputStream()
        HtmlExportWriter(this).writeTo(out, includeTrash = false)
        return out.toString("UTF-8")
    }

    suspend fun renderJson(): String {
        val out = ByteArrayOutputStream()
        JsonExportWriter(this).writeTo(out, includeTrash = false)
        return out.toString("UTF-8")
    }

    private fun tagIdsFor(i: Int): List<String> {
        val ids = tagSpecs().map { it.id }
        val t1 = ids[i % TAGS]
        var t2 = ids[(i * 7 + 3) % TAGS]
        if (t2 == t1) t2 = ids[(i * 7 + 4) % TAGS]
        return listOf(t1, t2)
    }
}