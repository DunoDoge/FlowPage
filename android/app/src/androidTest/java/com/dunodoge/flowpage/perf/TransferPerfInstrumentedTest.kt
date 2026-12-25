package com.dunodoge.flowpage.perf

import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.dunodoge.flowpage.core.contracts.AppResult
import com.dunodoge.flowpage.core.contracts.TransferFileFormat
import com.dunodoge.flowpage.core.model.PreviewId
import com.dunodoge.flowpage.core.transfer.ExportBookmark
import com.dunodoge.flowpage.core.transfer.ExportDataSource
import com.dunodoge.flowpage.core.transfer.ExportFolder
import com.dunodoge.flowpage.core.transfer.ExportLink
import com.dunodoge.flowpage.core.transfer.ExportTag
import com.dunodoge.flowpage.core.transfer.HtmlBookmarkParser
import com.dunodoge.flowpage.core.transfer.HtmlExportWriter
import com.dunodoge.flowpage.core.transfer.HtmlParseOutcome
import com.dunodoge.flowpage.core.transfer.ImportPreviewBuilder
import com.dunodoge.flowpage.core.transfer.JsonBookmarkParser
import com.dunodoge.flowpage.core.transfer.JsonExportWriter
import com.dunodoge.flowpage.core.transfer.JsonParseOutcome
import com.dunodoge.flowpage.core.transfer.ParsedBookmark
import com.dunodoge.flowpage.core.transfer.ParsedFolder
import com.dunodoge.flowpage.core.transfer.ParsedImport
import com.dunodoge.flowpage.core.transfer.ParsedTag
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayOutputStream
import java.io.StringReader

/**
 * Transfer performance acceptance for 1000 bookmarks + 25 folders + 30 tags (§12.4, matrix T29).
 *
 * Exercises the PRODUCTION import parsers and export writers over the shared [TransferDataset]:
 * - import preview: HTML (`HtmlBookmarkParser`) and JSON (`JsonBookmarkParser`) **parse + `ImportPreviewBuilder.build`**
 *   TIMED TOGETHER, each <= 3000ms/run, with item / folder / tag counts matching the dataset;
 * - export: `HtmlExportWriter` / `JsonExportWriter` each <= 5000ms/run;
 * - round trip: dataset -> export -> import -> export again is structurally stable (p1<->p2 diff=0) AND
 *   p1 is checked directly against the source dataset folder hierarchy + tag associations (fidelity);
 * - fault injection (§12.1 [FaultInjection]): a truncated JSON is Rejected outright (no partial import)
 *   and a failing SAF target / failing stream yields an explicit failure (no committed/partial write).
 *
 * Parse/export are real `android.util.JsonReader` / Jsoup / writer paths (instrumented, real device CPU).
 */
@RunWith(AndroidJUnit4::class)
class TransferPerfInstrumentedTest {

    // T29 — import preview (HTML+JSON) <= 3s/run, counts match dataset.
    @Test
    fun importPreviewUnder3s() = runBlocking<Unit> {
        val html = TransferDataset.renderHtml()
        val json = TransferDataset.renderJson()

        measure("warmup") {
            val h = parseHtml(html)
            previewParsed(TransferFileFormat.HTML, h.folders, emptyList(), h.bookmarks)
            val j = parseJson(json)
            previewParsed(TransferFileFormat.JSON, j.folders, j.tags, j.bookmarks)
        }
        repeat(RUNS) { r ->
            val htmlMs = measureMillis {
                val h = parseHtml(html)
                previewParsed(TransferFileFormat.HTML, h.folders, emptyList(), h.bookmarks)
            }
            val jsonMs = measureMillis {
                val j = parseJson(json)
                previewParsed(TransferFileFormat.JSON, j.folders, j.tags, j.bookmarks)
            }
            Log.i(TAG, "PERF_T29 importPreview(parse+build) run=${r + 1} htmlMs=$htmlMs jsonMs=$jsonMs")
            assertTrue("HTML import preview run ${r + 1} ${htmlMs}ms > 3000ms", htmlMs <= IMPORT_BUDGET_MS)
            assertTrue("JSON import preview run ${r + 1} ${jsonMs}ms > 3000ms", jsonMs <= IMPORT_BUDGET_MS)
        }

        val htmlParsed = parseHtml(html)
        val jsonParsed = parseJson(json)
        assertEquals("HTML bookmarks", TransferDataset.BOOKMARKS, htmlParsed.bookmarks.size)
        assertEquals("HTML folders", TransferDataset.FOLDERS, htmlParsed.folders.size)
        assertEquals("JSON bookmarks", TransferDataset.BOOKMARKS, jsonParsed.bookmarks.size)
        assertEquals("JSON folders", TransferDataset.FOLDERS, jsonParsed.folders.size)
        assertEquals("JSON tags", TransferDataset.TAGS, jsonParsed.tags.size)

        val htmlPreview = previewOf(htmlParsed, TransferFileFormat.HTML, emptyList())
        val jsonPreview = previewOf(jsonParsed, TransferFileFormat.JSON, jsonParsed.tags)
        assertEquals(TransferDataset.BOOKMARKS, htmlPreview.totalCount)
        assertEquals(TransferDataset.BOOKMARKS, htmlPreview.newCount)
        assertEquals(TransferDataset.FOLDERS, htmlPreview.folderCount)
        assertEquals(TransferDataset.BOOKMARKS, jsonPreview.totalCount)
        assertEquals(TransferDataset.BOOKMARKS, jsonPreview.newCount)
        assertEquals(TransferDataset.FOLDERS, jsonPreview.folderCount)
        assertEquals(TransferDataset.TAGS, jsonPreview.tagCount)
        Log.i(
            TAG,
            "PERF_T29 importCounts htmlBm=${htmlParsed.bookmarks.size} " +
                "htmlFolders=${htmlParsed.folders.size} jsonBm=${jsonParsed.bookmarks.size} " +
                "jsonFolders=${jsonParsed.folders.size} jsonTags=${jsonParsed.tags.size}",
        )
    }

    // T29 — export (HTML+JSON) <= 5s/run.
    @Test
    fun exportUnder5s() = runBlocking<Unit> {
        measure("warmup") {
            TransferDataset.renderHtml()
            TransferDataset.renderJson()
        }
        repeat(RUNS) { r ->
            val htmlMs = measureMillis { TransferDataset.renderHtml() }
            val jsonMs = measureMillis { TransferDataset.renderJson() }
            val htmlBytes = TransferDataset.renderHtml().length
            Log.i(TAG, "PERF_T29 export run=${r + 1} htmlMs=$htmlMs jsonMs=$jsonMs htmlBytes=$htmlBytes")
            assertTrue("HTML export run ${r + 1} ${htmlMs}ms > 5000ms", htmlMs <= EXPORT_BUDGET_MS)
            assertTrue("JSON export run ${r + 1} ${jsonMs}ms > 5000ms", jsonMs <= EXPORT_BUDGET_MS)
        }
    }

    // T29 — full relation round trip must be structurally identical.
    @Test
    fun roundTripConsistent() = runBlocking<Unit> {
        val json1 = TransferDataset.renderJson()
        val p1 = parseJson(json1)
        assertEquals(TransferDataset.BOOKMARKS, p1.bookmarks.size)
        assertEquals(TransferDataset.FOLDERS, p1.folders.size)
        assertEquals(TransferDataset.TAGS, p1.tags.size)

        // Fidelity to the SOURCE dataset (not just stability): p1's folder hierarchy and per-bookmark tag
        // associations must equal the TransferDataset specs.
        val tagNameById = TransferDataset.tagSpecs().associate { it.id to it.name }
        val linksByBookmark = TransferDataset.linkSpecs().groupBy({ it.bookmarkId }, { it.tagId })
        val sourceHierarchy = TransferDataset.folderSpecs().associate { it.id to it.parentId }
        val sourceTagAssoc = TransferDataset.bookmarkSpecs().associate { bm ->
            bm.url to (linksByBookmark[bm.id]?.mapNotNull { tagNameById[it] }?.toSet() ?: emptySet())
        }
        assertEquals("folder hierarchy matches source dataset", sourceHierarchy, hierarchyOf(p1.folders))
        assertEquals("tag associations match source dataset", sourceTagAssoc, tagAssoc(p1.bookmarks))

        val rebuilt = exportSourceFrom(p1.folders, p1.tags, p1.bookmarks)
        val json2 = renderJson(rebuilt)
        val p2 = parseJson(json2)
        assertEquals("re-import bookmarks count", TransferDataset.BOOKMARKS, p2.bookmarks.size)
        assertEquals("re-import folders count", TransferDataset.FOLDERS, p2.folders.size)
        assertEquals("re-import tags count", TransferDataset.TAGS, p2.tags.size)

        val urls1 = p1.bookmarks.map { it.rawUrl }
        val urls2 = p2.bookmarks.map { it.rawUrl }
        assertEquals("no duplicate urls in source", urls1.size, urls1.distinct().size)
        assertEquals("no duplicate urls after round trip", urls2.size, urls2.distinct().size)
        assertEquals("bookmark url set preserved", urls1.toSet(), urls2.toSet())
        assertEquals("folder count preserved", p1.folders.size, p2.folders.size)
        assertEquals("folder hierarchy preserved", hierarchyOf(p1.folders), hierarchyOf(p2.folders))
        assertEquals("tag associations preserved", tagAssoc(p1.bookmarks), tagAssoc(p2.bookmarks))

        val html1 = TransferDataset.renderHtml()
        val h1 = parseHtml(html1)
        val htmlRebuilt = exportSourceFrom(h1.folders, emptyList(), h1.bookmarks)
        val h2 = parseHtml(renderHtml(htmlRebuilt))
        assertEquals(
            "HTML bookmark url set preserved",
            h1.bookmarks.map { it.rawUrl }.toSet(),
            h2.bookmarks.map { it.rawUrl }.toSet(),
        )
        assertEquals("HTML folder hierarchy preserved", hierarchyOf(h1.folders), hierarchyOf(h2.folders))

        val urlSet1 = urls1.toSet()
        val urlSet2 = urls2.toSet()
        val diff = (urlSet1 - urlSet2).size + (urlSet2 - urlSet1).size +
            (if (hierarchyOf(p1.folders) == hierarchyOf(p2.folders)) 0 else 1) +
            (if (tagAssoc(p1.bookmarks) == tagAssoc(p2.bookmarks)) 0 else 1)
        Log.i(
            TAG,
            "PERF_T29 roundTrip jsonBm=${p1.bookmarks.size}->${p2.bookmarks.size} " +
                "folders=${p1.folders.size}->${p2.folders.size} tags=${p1.tags.size} diff=$diff",
        )
        assertEquals("round-trip diff must be zero", 0, diff)
    }

    // T29 — fault injection: truncated JSON rejected outright; failing target/stream yields explicit failure.
    @Test
    fun faultInjectionStrictAndSafe() = runBlocking<Unit> {
        val json = TransferDataset.renderJson()
        val truncated = FaultInjection.truncate(json, 0.4)
        val outcome = JsonBookmarkParser.parse(StringReader(truncated))
        assertTrue("truncated JSON must be rejected outright (no partial import)", outcome is JsonParseOutcome.Rejected)
        val rejection = (outcome as JsonParseOutcome.Rejected).rejection
        Log.i(TAG, "PERF_T29 fault jsonTruncated rejected=$rejection (zero partial import)")

        val garbage = JsonBookmarkParser.parse(StringReader("{ not json"))
        assertTrue("garbage JSON must be rejected", garbage is JsonParseOutcome.Rejected)

        val failedTarget = FaultInjection.failingSafTarget().write(json.toByteArray())
        assertTrue("failing SAF target must return Failure (no file written)", failedTarget is AppResult.Failure)
        Log.i(TAG, "PERF_T29 fault safTarget failure=(no committed write)")

        val failingSource = FaultInjection.faultySource(TransferDataset, FaultInjection.FaultMode.TRANSPORT_FAILURE)
        val threw = try {
            renderJson(failingSource)
            false
        } catch (expected: IllegalStateException) {
            true
        }
        assertTrue("injected transport failure must surface as an explicit failure (no silent partial export)", threw)
        Log.i(TAG, "PERF_T29 fault transportFailure surfaced=explicit (no silent success)")
    }

    // region helpers

    private fun parseHtml(html: String): HtmlParseOutcome.Parsed =
        HtmlBookmarkParser.parse(html) as HtmlParseOutcome.Parsed

    private fun parseJson(json: String): JsonParseOutcome.Parsed =
        JsonBookmarkParser.parse(StringReader(json)) as JsonParseOutcome.Parsed

    private suspend fun renderHtml(source: ExportDataSource): String {
        val out = ByteArrayOutputStream()
        HtmlExportWriter(source).writeTo(out, includeTrash = false)
        return out.toString("UTF-8")
    }

    private suspend fun renderJson(source: ExportDataSource): String {
        val out = ByteArrayOutputStream()
        JsonExportWriter(source).writeTo(out, includeTrash = false)
        return out.toString("UTF-8")
    }

    private suspend fun previewOf(
        parsed: JsonParseOutcome.Parsed,
        format: TransferFileFormat,
        tags: List<ParsedTag>,
    ) = previewParsed(format, parsed.folders, tags, parsed.bookmarks)

    private suspend fun previewOf(
        parsed: HtmlParseOutcome.Parsed,
        format: TransferFileFormat,
        tags: List<ParsedTag>,
    ) = previewParsed(format, parsed.folders, tags, parsed.bookmarks)

    private suspend fun previewParsed(
        format: TransferFileFormat,
        folders: List<ParsedFolder>,
        tags: List<ParsedTag>,
        bookmarks: List<ParsedBookmark>,
    ) = ImportPreviewBuilder().build(
        previewId = PreviewId("perf-t29"),
        sourceFingerprint = "perf-fingerprint",
        parsed = ParsedImport(
            format = format, fileVersion = 1, folders = folders, tags = tags,
            bookmarks = bookmarks, ignoredSemanticMarkerCount = 0,
        ),
        existingUrl = { false },
    )

    private fun exportSourceFrom(
        folders: List<ParsedFolder>,
        tags: List<ParsedTag>,
        bookmarks: List<ParsedBookmark>,
    ): ExportDataSource {
        val tagIdByName = tags.associate { it.name to it.externalId }
        val exportFolders = folders.map {
            ExportFolder(id = it.externalId, parentId = it.parentExternalId, name = it.name)
        }
        val exportTags = tags.map { ExportTag(id = it.externalId, name = it.name) }
        val exportBookmarks = bookmarks.map { b ->
            ExportBookmark(
                id = b.itemKey, url = b.rawUrl, title = b.title, folderId = b.folderExternalId,
                summary = null, note = b.note, read = b.read, starred = b.starred, archived = b.archived,
                createdAt = b.createdAt, rev = 1L, modifiedAt = b.createdAt, writerId = TransferDataset.WRITER_ID,
            )
        }
        val exportLinks = bookmarks.flatMap { b ->
            b.tagNames.mapNotNull { name -> tagIdByName[name]?.let { ExportLink(bookmarkId = b.itemKey, tagId = it) } }
        }
        return object : ExportDataSource {
            override suspend fun folders(): List<ExportFolder> = exportFolders
            override suspend fun tags(): List<ExportTag> = exportTags
            override suspend fun links(): List<ExportLink> = exportLinks
            override suspend fun scanBookmarks(includeTrash: Boolean, onBookmark: (ExportBookmark) -> Unit) {
                exportBookmarks.forEach(onBookmark)
            }
        }
    }

    private fun hierarchyOf(folders: List<ParsedFolder>): Map<String, String?> =
        folders.associate { it.externalId to it.parentExternalId }

    private fun tagAssoc(bookmarks: List<ParsedBookmark>): Map<String, Set<String>> =
        bookmarks.associate { it.rawUrl to it.tagNames.toSet() }

    private inline fun measure(label: String, block: () -> Unit) {
        val ms = measureMillis(block)
        Log.i(TAG, "PERF_T29 $label ms=$ms")
    }

    private inline fun measureMillis(block: () -> Unit): Long {
        val start = System.nanoTime()
        block()
        return (System.nanoTime() - start) / 1_000_000
    }

    // endregion

    private companion object {
        const val TAG = "PERF_T29"
        const val RUNS = 3
        const val IMPORT_BUDGET_MS = 3_000L
        const val EXPORT_BUDGET_MS = 5_000L
    }
}