package com.dunodoge.flowpage.core.transfer

import com.dunodoge.flowpage.core.contracts.TransferFileFormatVersion
import java.io.BufferedWriter
import java.io.OutputStream
import java.io.OutputStreamWriter

/**
 * Streams the export to the frozen versioned JSON envelope (design D20 / T12/T15). Restores declared
 * metadata/tree/tags/state (readState/starred/archived/createdAt/note). A dangling folder reference is
 * written as `folderId: null` (root, never a bad raw id). Only whitelisted fields are written — no
 * secrets, reading positions, diagnostics or local settings.
 *
 * The [JsonTextWriter] is a small platform-neutral streaming writer (proper string escaping) so the SAME
 * code runs in production and is unit-testable on the JVM.
 *
 * JSON 导出 → 真实 JsonBookmarkParser 解析 → 真实导入落库的全链路往返由测试类
 * `com.dunodoge.flowpage.core.transfer.JsonExportRoundTripInstrumentedTest` 的
 * `jsonExportParseAndImportRoundTripPreservesTreeNoteStateAndTags` 方法覆盖（设备实测结论以 connected 运行结果为准）。
 */
class JsonExportWriter(private val source: ExportDataSource) : ExportWriter {

    override suspend fun writeTo(out: OutputStream, includeTrash: Boolean): ExportWriteStats {
        val folders = source.folders()
        val folderIds = folders.mapTo(HashSet()) { it.id }
        val tags = source.tags()
        val tagIds = tags.mapTo(HashSet()) { it.id }
        val linksByBookmark = source.links().groupBy({ it.bookmarkId }, { it.tagId })

        val buffered = BufferedWriter(OutputStreamWriter(out, Charsets.UTF_8))
        val writer = JsonTextWriter(buffered)
        writer.beginObject()
        writer.name("version")
        writer.value(TransferFileFormatVersion.CURRENT_JSON_VERSION.toLong())

        writer.name("folders")
        writer.beginArray()
        for (folder in folders) {
            writer.beginObject()
            writer.name("id")
            writer.value(folder.id)
            writer.name("name")
            writer.value(folder.name)
            writer.name("parentId")
            folder.parentId?.let { writer.value(it) } ?: writer.nullValue()
            writer.endObject()
        }
        writer.endArray()

        writer.name("tags")
        writer.beginArray()
        for (tag in tags) {
            writer.beginObject()
            writer.name("id")
            writer.value(tag.id)
            writer.name("name")
            writer.value(tag.name)
            writer.endObject()
        }
        writer.endArray()

        var total = 0
        var fallback = 0
        writer.name("bookmarks")
        writer.beginArray()
        source.scanBookmarks(includeTrash) { bookmark ->
            total += 1
            val resolvedFolderId =
                if (bookmark.folderId != null && bookmark.folderId in folderIds) bookmark.folderId else null
            if (bookmark.folderId != null && resolvedFolderId == null) fallback += 1

            writer.beginObject()
            writer.name("url")
            writer.value(bookmark.url)
            writer.name("title")
            writer.value(bookmark.title)
            writer.name("folderId")
            resolvedFolderId?.let { writer.value(it) } ?: writer.nullValue()
            writer.name("tagIds")
            writer.beginArray()
            linksByBookmark[bookmark.id].orEmpty().filter { it in tagIds }.forEach { writer.value(it) }
            writer.endArray()
            writer.name("createdAt")
            writer.value(bookmark.createdAt)
            writer.name("readState")
            writer.value(if (bookmark.read) "READ" else "UNREAD")
            writer.name("starred")
            writer.value(bookmark.starred)
            writer.name("archived")
            writer.value(bookmark.archived)
            bookmark.note?.let {
                writer.name("note")
                writer.value(it)
            }
            writer.endObject()
        }
        writer.endArray()

        writer.endObject()
        buffered.flush()

        return ExportWriteStats(
            bookmarkCount = total,
            folderCount = folders.size,
            tagCount = tags.size,
            rootFallbackCount = fallback,
        )
    }
}

/** Minimal streaming JSON writer with correct string escaping; no Android dependencies. */
private class JsonTextWriter(private val out: Appendable) {

    private val stack = ArrayList<Char>()
    private val itemCount = ArrayList<Int>()
    private var afterName = false

    fun beginObject() {
        beforeValue()
        out.append('{')
        stack.add('{')
        itemCount.add(0)
    }

    fun endObject() = closeContainer('}')

    fun beginArray() {
        beforeValue()
        out.append('[')
        stack.add('[')
        itemCount.add(0)
    }

    fun endArray() = closeContainer(']')

    fun name(name: String) {
        beforeName()
        out.append(quote(name))
        out.append(':')
        afterName = true
    }

    fun value(value: String) {
        beforeValue()
        out.append(quote(value))
    }

    fun value(value: Long) {
        beforeValue()
        out.append(value.toString())
    }

    fun value(value: Boolean) {
        beforeValue()
        out.append(value.toString())
    }

    fun nullValue() {
        beforeValue()
        out.append("null")
    }

    private fun closeContainer(close: Char) {
        val index = stack.size - 1
        val hadItems = itemCount[index] > 0
        stack.removeAt(index)
        itemCount.removeAt(index)
        if (hadItems) {
            out.append('\n')
            repeat(stack.size) { out.append("  ") }
        }
        out.append(close)
    }

    private fun beforeValue() {
        if (afterName) {
            afterName = false
            return
        }
        if (stack.isEmpty()) return
        val index = stack.size - 1
        if (itemCount[index] > 0) out.append(',')
        itemCount[index] += 1
        newlineIndent()
    }

    private fun beforeName() {
        if (stack.isEmpty()) return
        val index = stack.size - 1
        if (itemCount[index] > 0) out.append(',')
        itemCount[index] += 1
        newlineIndent()
    }

    private fun newlineIndent() {
        out.append('\n')
        repeat(stack.size) { out.append("  ") }
    }

    private fun quote(value: String): String = buildString(value.length + 2) {
        append('"')
        for (ch in value) {
            when (ch) {
                '"' -> append("\\\"")
                '\\' -> append("\\\\")
                '\n' -> append("\\n")
                '\r' -> append("\\r")
                '\t' -> append("\\t")
                '\b' -> append("\\b")
                '\u000C' -> append("\\f")
                else ->
                    if (ch < ' ') {
                        append("\\u")
                        append("%04x".format(ch.code))
                    } else {
                        append(ch)
                    }
            }
        }
        append('"')
    }
}
