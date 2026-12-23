package com.dunodoge.flowpage.core.transfer

import com.dunodoge.flowpage.core.database.ROOT_PARENT_KEY
import java.io.BufferedWriter
import java.io.OutputStream
import java.io.OutputStreamWriter

/**
 * Streams the export to a Netscape bookmark HTML file (design D20 / T11/T15). Rebuilds the folder tree
 * with ADD_DATE creation times; bookmarks with no folder OR a dangling folder id are written at the ROOT
 * (dangling ones counted as root fallback, never dropped, never as a placeholder H3). No tag preferences,
 * no toolbar/unfiled attributes. Long/Non-ASCII/markup text is escaped, never truncated.
 */
class HtmlExportWriter(private val source: ExportDataSource) : ExportWriter {

    override suspend fun writeTo(out: OutputStream, includeTrash: Boolean): ExportWriteStats {
        val folders = source.folders()
        val folderIds = folders.mapTo(HashSet()) { it.id }
        val childrenByParent = folders.groupBy { it.parentId ?: ROOT_PARENT_KEY }
        val bookmarksByFolder = HashMap<String, MutableList<ExportBookmark>>()
        val rootBookmarks = ArrayList<ExportBookmark>()
        var total = 0
        var fallback = 0

        source.scanBookmarks(includeTrash) { bookmark ->
            total += 1
            val folderId = bookmark.folderId
            if (folderId != null && folderId in folderIds) {
                bookmarksByFolder.getOrPut(folderId) { ArrayList() }.add(bookmark)
            } else {
                if (folderId != null) fallback += 1
                rootBookmarks.add(bookmark)
            }
        }

        val writer = BufferedWriter(OutputStreamWriter(out, Charsets.UTF_8))
        writer.write(HTML_HEADER)
        writer.write("<DL><p>\n")
        renderLevel(writer, ROOT_PARENT_KEY, rootBookmarks, childrenByParent, bookmarksByFolder)
        writer.write("</DL><p>\n")
        writer.flush()

        return ExportWriteStats(
            bookmarkCount = total,
            folderCount = folders.size,
            tagCount = 0,
            rootFallbackCount = fallback,
        )
    }

    private fun renderLevel(
        writer: BufferedWriter,
        parentKey: String,
        levelBookmarks: List<ExportBookmark>,
        childrenByParent: Map<String, List<ExportFolder>>,
        bookmarksByFolder: Map<String, List<ExportBookmark>>,
    ) {
        childrenByParent[parentKey]?.forEach { folder ->
            writer.write("<DT><H3>")
            writer.write(escapeHtml(folder.name))
            writer.write("</H3>\n")
            writer.write("<DL><p>\n")
            renderLevel(writer, folder.id, bookmarksByFolder[folder.id].orEmpty(), childrenByParent, bookmarksByFolder)
            writer.write("</DL><p>\n")
        }
        levelBookmarks.forEach { bookmark -> writeAnchor(writer, bookmark) }
    }

    private fun writeAnchor(writer: BufferedWriter, bookmark: ExportBookmark) {
        writer.write("<DT><A HREF=\"")
        writer.write(escapeHtml(bookmark.url))
        writer.write("\"")
        htmlAddDateSeconds(bookmark.createdAt)?.let { seconds ->
            writer.write(" ADD_DATE=\"")
            writer.write(seconds.toString())
            writer.write("\"")
        }
        writer.write(">")
        writer.write(escapeHtml(bookmark.title))
        writer.write("</A>\n")
    }

    private companion object {
        const val HTML_HEADER =
            "<!DOCTYPE NETSCAPE-Bookmark-file-1>\n" +
                "<META HTTP-EQUIV=\"Content-Type\" CONTENT=\"text/html; charset=UTF-8\">\n" +
                "<TITLE>Bookmarks</TITLE>\n" +
                "<H1>Bookmarks</H1>\n"
    }
}
