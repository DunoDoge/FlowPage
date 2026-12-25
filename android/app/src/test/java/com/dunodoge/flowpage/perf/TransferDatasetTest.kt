package com.dunodoge.flowpage.perf

import com.dunodoge.flowpage.core.transfer.ExportBookmark
import com.dunodoge.flowpage.core.transfer.ExportDataSource
import com.dunodoge.flowpage.core.transfer.ExportFolder
import com.dunodoge.flowpage.core.transfer.ExportLink
import com.dunodoge.flowpage.core.transfer.ExportTag
import com.dunodoge.flowpage.core.transfer.HtmlBookmarkParser
import com.dunodoge.flowpage.core.transfer.HtmlExportWriter
import com.dunodoge.flowpage.core.transfer.HtmlParseOutcome
import com.dunodoge.flowpage.core.transfer.JsonExportWriter
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream

/**
 * §12.1 transfer dataset contract: fixed counts, deterministic regeneration, unique ids/URLs, complete
 * hierarchy + tag relations, and round-trip fidelity — HTML re-parsed with the production
 * [HtmlBookmarkParser] restores the tree, JSON re-parsed with kotlinx.serialization restores the tags,
 * relations and state (matrix T29).
 */
class TransferDatasetTest {

    private val folders = TransferDataset.folderSpecs()
    private val tags = TransferDataset.tagSpecs()
    private val bookmarks = TransferDataset.bookmarkSpecs()
    private val links = TransferDataset.linkSpecs()

    @Test
    fun fixedCountsAndVersion() {
        assertEquals(TransferDataset.BOOKMARKS, bookmarks.size)
        assertEquals(TransferDataset.FOLDERS, folders.size)
        assertEquals(TransferDataset.TAGS, tags.size)
        assertEquals(TransferDataset.BOOKMARKS * TransferDataset.TAGS_PER_BOOKMARK, links.size)
        assertEquals("transfer-bookmarks-1000", TransferDataset.DATASET_ID)
        assertEquals(1, TransferDataset.VERSION)
    }

    @Test
    fun regenerationIsDeterministic() {
        assertEquals(folders, TransferDataset.folderSpecs())
        assertEquals(tags, TransferDataset.tagSpecs())
        assertEquals(bookmarks, TransferDataset.bookmarkSpecs())
        assertEquals(links, TransferDataset.linkSpecs())
    }

    @Test
    fun idsAndUrlsAreUnique() {
        assertEquals(bookmarks.size, bookmarks.map { it.id }.distinct().size)
        assertEquals(bookmarks.size, bookmarks.map { it.url }.distinct().size)
        assertTrue(bookmarks.all { it.url.startsWith("https://example.com/transfer/") })
        assertEquals(folders.size, folders.map { it.id }.distinct().size)
        assertEquals(tags.size, tags.map { it.id }.distinct().size)
    }

    @Test
    fun hierarchyAndTagRelationsAreComplete() {
        val folderIds = folders.map { it.id }.toSet()
        val tagIds = tags.map { it.id }.toSet()
        assertTrue(folders.all { it.parentId == null || it.parentId in folderIds })
        assertEquals(TransferDataset.ROOT_FOLDERS, folders.count { it.parentId == null })

        assertTrue(bookmarks.all { it.folderId != null && it.folderId in folderIds })
        val byBookmark = links.groupBy({ it.bookmarkId }, { it.tagId })
        assertTrue(bookmarks.all { byBookmark[it.id]?.size == TransferDataset.TAGS_PER_BOOKMARK })
        assertTrue(bookmarks.all { bookmark -> byBookmark.getValue(bookmark.id).all { it in tagIds } })
        assertTrue(
            bookmarks.all { bookmark ->
                val linked = byBookmark.getValue(bookmark.id)
                linked.distinct().size == linked.size
            },
        )
    }

    @Test
    fun renderingsAreDeterministic() = runBlocking {
        // Determinism premise: every value derives only from the row index + a fixed base time and the
        // writers are pure, so no clock/random can leak in. Guard it structurally by rendering through
        // TWO independent source+writer instances and requiring byte-identical output — this catches an
        // accidental same-instance/idempotency illusion better than comparing one singleton to itself.
        assertEquals(renderHtmlWith(freshSource()), renderHtmlWith(freshSource()))
        assertEquals(renderJsonWith(freshSource()), renderJsonWith(freshSource()))
        // The shared singleton must render identically to a freshly built equivalent source.
        assertEquals(TransferDataset.renderHtml(), renderHtmlWith(freshSource()))
        assertEquals(TransferDataset.renderJson(), renderJsonWith(freshSource()))
    }

    @Test
    fun htmlRoundTripsTreeAndBookmarks() = runBlocking {
        val parsed = HtmlBookmarkParser.parse(TransferDataset.renderHtml()) as HtmlParseOutcome.Parsed
        assertEquals(TransferDataset.BOOKMARKS, parsed.bookmarks.size)
        assertEquals(TransferDataset.FOLDERS, parsed.folders.size)
        assertEquals(TransferDataset.BOOKMARKS, parsed.bookmarks.map { it.rawUrl }.distinct().size)

        val root = parsed.folders.first { it.name == "Transfer Group 1" }
        val child = parsed.folders.first { it.name == "Transfer Group 1.1" }
        assertEquals(root.externalId, child.parentExternalId)

        val sampleUrl = bookmarks.first { it.folderId == TransferDataset.leafFolderIds().first() }.url
        assertEquals(child.externalId, parsed.bookmarks.first { it.rawUrl == sampleUrl }.folderExternalId)
    }

    @Test
    fun jsonRoundTripsEnvelopeRelationsAndState() = runBlocking {
        val root = Json.parseToJsonElement(TransferDataset.renderJson()).jsonObject
        assertEquals(1, root["version"]!!.jsonPrimitive.int)
        val jsonFolders = root["folders"]!!.jsonArray.map { it.jsonObject }
        val jsonTags = root["tags"]!!.jsonArray.map { it.jsonObject }
        val jsonBookmarks = root["bookmarks"]!!.jsonArray.map { it.jsonObject }
        assertEquals(TransferDataset.FOLDERS, jsonFolders.size)
        assertEquals(TransferDataset.TAGS, jsonTags.size)
        assertEquals(TransferDataset.BOOKMARKS, jsonBookmarks.size)

        val folderIds = jsonFolders.map { it["id"]!!.jsonPrimitive.content }.toSet()
        val tagIds = jsonTags.map { it["id"]!!.jsonPrimitive.content }.toSet()
        assertTrue(jsonBookmarks.all { it["folderId"]!!.jsonPrimitive.content in folderIds })
        assertTrue(
            jsonBookmarks.all { bookmark ->
                val linked = bookmark["tagIds"]!!.jsonArray.map { it.jsonPrimitive.content }
                linked.size == TransferDataset.TAGS_PER_BOOKMARK && linked.all { it in tagIds }
            },
        )
    }

    @Test
    fun noPrivacyLeakInRenderedFiles() = runBlocking {
        for (text in listOf(TransferDataset.renderHtml(), TransferDataset.renderJson())) {
            for (forbidden in listOf("password", "token", "reading", "diagnostic", "/data/", "secret")) {
                assertTrue("must not leak $forbidden", !text.contains(forbidden, ignoreCase = true))
            }
        }
    }

    private fun freshSource(): ExportDataSource = object : ExportDataSource {
        override suspend fun folders(): List<ExportFolder> = TransferDataset.folderSpecs()

        override suspend fun tags(): List<ExportTag> = TransferDataset.tagSpecs()

        override suspend fun links(): List<ExportLink> = TransferDataset.linkSpecs()

        override suspend fun scanBookmarks(includeTrash: Boolean, onBookmark: (ExportBookmark) -> Unit) {
            TransferDataset.bookmarkSpecs().forEach(onBookmark)
        }
    }

    private suspend fun renderHtmlWith(source: ExportDataSource): String {
        val out = ByteArrayOutputStream()
        HtmlExportWriter(source).writeTo(out, includeTrash = false)
        return out.toString("UTF-8")
    }

    private suspend fun renderJsonWith(source: ExportDataSource): String {
        val out = ByteArrayOutputStream()
        JsonExportWriter(source).writeTo(out, includeTrash = false)
        return out.toString("UTF-8")
    }
}