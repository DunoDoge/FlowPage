package com.dunodoge.flowpage.core.transfer

import com.dunodoge.flowpage.core.contracts.TransferFileFormat
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.OutputStream

/**
 * JVM round-trip tests for [HtmlExportWriter] / [JsonExportWriter] over a fake [ExportDataSource]
 * (matrix T11/T12/T15). HTML is re-parsed with [HtmlBookmarkParser]; JSON is parsed with
 * kotlinx.serialization. Verifies tree/root/dangling-to-root/createdAt/tags/state/long+escaping and that
 * no secrets/positions/diagnostics are written.
 */
class ExportWriterTest {

    private class FakeSource(
        private val folders: List<ExportFolder>,
        private val tags: List<ExportTag>,
        private val links: List<ExportLink>,
        private val bookmarks: List<ExportBookmark>,
    ) : ExportDataSource {
        override suspend fun folders() = folders
        override suspend fun tags() = tags
        override suspend fun links() = links
        override suspend fun scanBookmarks(includeTrash: Boolean, onBookmark: (ExportBookmark) -> Unit) {
            bookmarks.forEach(onBookmark)
        }
    }

    private val longTitle = "长" + "x".repeat(1500)
    private val bookmarks = listOf(
        ExportBookmark(
            id = "b1", url = "https://example.com/1", title = "Alpha & <b>", folderId = "A",
            summary = "s1", note = "note-b1", read = true, starred = true, archived = false,
            createdAt = 1_600_000_000_000L, rev = 3, modifiedAt = 1_600_000_000_500L, writerId = "w",
        ),
        ExportBookmark("b2", "https://example.com/2", "Beta 中文", "B", null, null, false, false, false, 1_600_000_100_000L, 1, 1_600_000_100_000L, "w"),
        ExportBookmark("b3", "https://example.com/3", "Root", null, null, null, false, false, false, 0, 1, 1, "w"),
        ExportBookmark("b4", "https://example.com/4", "Dangling", "ghost", null, null, false, false, false, 0, 1, 1, "w"),
        ExportBookmark("b5", "https://example.com/5", longTitle, null, null, null, false, false, false, 0, 1, 1, "w"),
    )
    private val folders = listOf(ExportFolder("A", null, "A"), ExportFolder("B", "A", "B"))
    private val tags = listOf(ExportTag("t1", "Tag1"))
    private val links = listOf(ExportLink("b1", "t1"))
    private val source = FakeSource(folders, tags, links, bookmarks)

    private suspend fun runWriter(writer: ExportWriter): Pair<String, ExportWriteStats> {
        val out = ByteArrayOutputStream()
        val stats = writer.writeTo(out as OutputStream, includeTrash = false)
        return out.toString(Charsets.UTF_8.name()) to stats
    }

    private fun HtmlParseOutcome.Parsed.bookmarkOn(url: String) = this.bookmarks.first { it.rawUrl == url }

    @Test
    fun htmlRoundTripPreservesTreeRootFallbackTimeAndEscaping() {
        val (text, stats) = kotlinx.coroutines.runBlocking { runWriter(HtmlExportWriter(source)) }
        assertEquals(ExportWriteStats(bookmarkCount = 5, folderCount = 2, tagCount = 0, rootFallbackCount = 1), stats)

        val parsed = HtmlBookmarkParser.parse(text) as HtmlParseOutcome.Parsed
        assertEquals(2, parsed.folders.size)
        val folderA = parsed.folders.first { it.name == "A" }
        val folderB = parsed.folders.first { it.name == "B" }
        assertEquals(folderA.externalId, folderB.parentExternalId)

        assertEquals(5, parsed.bookmarks.size)
        val b1 = parsed.bookmarkOn("https://example.com/1")
        assertEquals("Alpha & <b>", b1.title)
        assertEquals(1_600_000_000_000L, b1.createdAt)
        // b1 filed under A, b2 under B.
        assertEquals(folderA.externalId, b1.folderExternalId)
        assertEquals(folderB.externalId, parsed.bookmarkOn("https://example.com/2").folderExternalId)
        // Root + dangling are both at root; no placeholder folder.
        assertNull(parsed.bookmarkOn("https://example.com/3").folderExternalId)
        assertNull(parsed.bookmarkOn("https://example.com/4").folderExternalId)
        assertEquals(longTitle, parsed.bookmarkOn("https://example.com/5").title)
    }

    @Test
    fun jsonRoundTripPreservesRelationsStateAndOmitsSecrets() {
        val (text, stats) = kotlinx.coroutines.runBlocking { runWriter(JsonExportWriter(source)) }
        assertEquals(ExportWriteStats(bookmarkCount = 5, folderCount = 2, tagCount = 1, rootFallbackCount = 1), stats)

        val root = Json.parseToJsonElement(text).jsonObject
        assertEquals(1, root["version"]!!.jsonPrimitive.int)
        val jsonFolders = root["folders"]!!.jsonArray
        assertEquals(2, jsonFolders.size)
        val folderAId = jsonFolders.map { it.jsonObject }.first { it["name"]!!.jsonPrimitive.content == "A" }["id"]!!.jsonPrimitive.content
        val folderB = jsonFolders.map { it.jsonObject }.first { it["name"]!!.jsonPrimitive.content == "B" }
        assertEquals(folderAId, folderB["parentId"]!!.jsonPrimitive.content)
        assertEquals("Tag1", root["tags"]!!.jsonArray.map { it.jsonObject }[0]["name"]!!.jsonPrimitive.content)

        val jsonBookmarks = root["bookmarks"]!!.jsonArray.map { it.jsonObject }
        assertEquals(5, jsonBookmarks.size)
        fun byUrl(id: String) = jsonBookmarks.first { it["url"]!!.jsonPrimitive.content == "https://example.com/$id" }
        val b1 = byUrl("1")
        assertEquals(folderAId, b1["folderId"]!!.jsonPrimitive.content)
        assertEquals("READ", b1["readState"]!!.jsonPrimitive.content)
        assertEquals(true, b1["starred"]!!.jsonPrimitive.content.toBoolean())
        assertEquals("note-b1", b1["note"]!!.jsonPrimitive.content)
        assertEquals(listOf("t1"), b1["tagIds"]!!.jsonArray.map { it.jsonPrimitive.content })
        // Dangling id -> folderId null (never a bad id); true root also null.
        assertTrue(byUrl("4")["folderId"] is JsonNull)
        assertTrue(byUrl("3")["folderId"] is JsonNull)
        assertEquals(longTitle, byUrl("5")["title"]!!.jsonPrimitive.content)

        for (forbidden in listOf("password", "token", "snapshot", "reading", "diagnostic", "/data/")) {
            assertFalse("must not leak $forbidden", text.contains(forbidden, ignoreCase = true))
        }
    }

    @Test
    fun emptyScopeWritesExplicitEmptyStructure() {
        val empty = FakeSource(emptyList(), emptyList(), emptyList(), emptyList())
        val (html, htmlStats) = kotlinx.coroutines.runBlocking { runWriter(HtmlExportWriter(empty)) }
        assertEquals(ExportWriteStats(0, 0, 0, 0), htmlStats)
        assertTrue(HtmlBookmarkParser.parse(html) is HtmlParseOutcome.Empty)

        val (json, jsonStats) = kotlinx.coroutines.runBlocking { runWriter(JsonExportWriter(empty)) }
        assertEquals(ExportWriteStats(0, 0, 0, 0), jsonStats)
        assertEquals(1, Json.parseToJsonElement(json).jsonObject["version"]!!.jsonPrimitive.int)
        assertEquals(0, Json.parseToJsonElement(json).jsonObject["bookmarks"]!!.jsonArray.size)
    }

    @Test
    fun formatEnumHasBothExports() {
        assertEquals(setOf(TransferFileFormat.HTML, TransferFileFormat.JSON), TransferFileFormat.values().toSet())
    }

    @Test
    fun htmlExportDropsToolbarAndUnfiledMarkerAttributesButKeepsFoldersAndMembers() {
        val inputHtml = """
            <!DOCTYPE NETSCAPE-Bookmark-file-1>
            <META HTTP-EQUIV="Content-Type" CONTENT="text/html; charset=UTF-8">
            <TITLE>Bookmarks</TITLE>
            <H1>Bookmarks</H1>
            <DL><p>
                <DT><H3 PERSONAL_TOOLBAR_FOLDER="true">工具栏目录</H3>
                <DL><p>
                    <DT><A HREF="https://example.com/tool">工具目录成员</A>
                </DL><p>
                <DT><H3 UNFILED_BOOKMARKS_FOLDER="true">未归组目录</H3>
                <DL><p>
                    <DT><A HREF="https://example.com/unfiled">未归组目录成员</A>
                </DL><p>
            </DL><p>
        """.trimIndent()

        val parsed = HtmlBookmarkParser.parse(inputHtml) as HtmlParseOutcome.Parsed
        // 正控：解析器确实识别并计数了 2 个顶层语义标记，且保留了两个普通文件夹与各自成员。
        assertEquals(2, parsed.ignoredSemanticMarkerCount)
        assertEquals(setOf("工具栏目录", "未归组目录"), parsed.folders.map { it.name }.toSet())
        assertEquals(2, parsed.bookmarks.size)
        assertTrue(parsed.bookmarks.all { it.folderExternalId != null })

        val exportFolders = parsed.folders.map { ExportFolder(id = it.externalId, parentId = it.parentExternalId, name = it.name) }
        val exportBookmarks = parsed.bookmarks.map { item ->
            ExportBookmark(
                id = item.itemKey,
                url = item.rawUrl,
                title = item.title,
                folderId = item.folderExternalId,
                summary = null,
                note = null,
                read = false,
                starred = false,
                archived = false,
                createdAt = item.createdAt,
                rev = 1,
                modifiedAt = item.createdAt,
                writerId = "w",
            )
        }
        val (exportedHtml, stats) = kotlinx.coroutines.runBlocking {
            runWriter(HtmlExportWriter(FakeSource(exportFolders, emptyList(), emptyList(), exportBookmarks)))
        }

        assertEquals(2, stats.folderCount)
        assertEquals(2, stats.bookmarkCount)
        assertFalse(exportedHtml.contains("PERSONAL_TOOLBAR_FOLDER", ignoreCase = true))
        assertFalse(exportedHtml.contains("UNFILED_BOOKMARKS_FOLDER", ignoreCase = true))
        assertTrue(exportedHtml.contains("工具栏目录"))
        assertTrue(exportedHtml.contains("未归组目录"))

        val reparsed = HtmlBookmarkParser.parse(exportedHtml) as HtmlParseOutcome.Parsed
        assertEquals(setOf("工具栏目录", "未归组目录"), reparsed.folders.map { it.name }.toSet())
        assertEquals(0, reparsed.ignoredSemanticMarkerCount)
        assertEquals(2, reparsed.bookmarks.size)
        val folderNameByExt = reparsed.folders.associate { it.externalId to it.name }
        val toolRow = reparsed.bookmarks.first { it.rawUrl == "https://example.com/tool" }
        val unfiledRow = reparsed.bookmarks.first { it.rawUrl == "https://example.com/unfiled" }
        assertEquals("工具栏目录", folderNameByExt[toolRow.folderExternalId])
        assertEquals("未归组目录", folderNameByExt[unfiledRow.folderExternalId])
    }
}
