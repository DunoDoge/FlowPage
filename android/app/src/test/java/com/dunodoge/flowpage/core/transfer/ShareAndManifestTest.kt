package com.dunodoge.flowpage.core.transfer

import com.dunodoge.flowpage.core.contracts.ExportManifest
import com.dunodoge.flowpage.core.contracts.ExportManifestInvariants
import com.dunodoge.flowpage.core.contracts.ShareText
import com.dunodoge.flowpage.core.contracts.TransferFileFormat
import com.dunodoge.flowpage.core.model.BookmarkId
import com.dunodoge.flowpage.core.model.ManifestId
import com.dunodoge.flowpage.core.model.NormalizedUrl
import com.dunodoge.flowpage.core.model.VersionStamp
import com.dunodoge.flowpage.core.model.WriterId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Pure share-text (T16/T17) and export-manifest invariants (T10) — no IO. */
class ShareAndManifestTest {

    private fun url(value: String) = NormalizedUrl.requireValid(value)

    @Test
    fun batchTextIsSingleLineSingleSpace() {
        val text = ShareText.compose(
            listOf(url("https://example.com/a"), url("https://example.com/b"), url("https://example.com/c")),
        )
        assertEquals("https://example.com/a https://example.com/b https://example.com/c", text)
        assertFalse(text.contains("\n"))
        assertFalse(text.contains("  "))
    }

    @Test
    fun singleTitleFallsBackToUrlWhenBlank() {
        val u = url("https://example.com/x")
        assertEquals("https://example.com/x", ShareText.singleTitle("", u))
        assertEquals("https://example.com/x", ShareText.singleTitle("   ", u))
        assertEquals("Real title", ShareText.singleTitle("Real title", u))
    }

    @Test
    fun manifestInvariantsConserveRootFallback() {
        val v = mapOf(BookmarkId("b1") to VersionStamp(1, 1, WriterId("w")))
        val ok = ExportManifest(
            manifestId = ManifestId("m"),
            format = TransferFileFormat.HTML,
            fileVersion = 0,
            includeTrash = false,
            bookmarkCount = 1,
            folderCount = 0,
            tagCount = 0,
            rootFallbackCount = 1,
            expectedVersions = v,
            rangeGeneration = 0,
            defaultFileName = "flowpage-bookmarks-20260101.html",
        )
        assertTrue(ExportManifestInvariants.conserves(ok))
        assertFalse(ExportManifestInvariants.conserves(ok.copy(rootFallbackCount = 2)))
    }

    @Test
    fun emptyScopeManifestCountsAreZero() {
        val manifest = ExportManifest(
            manifestId = ManifestId("m"),
            format = TransferFileFormat.JSON,
            fileVersion = 1,
            includeTrash = false,
            bookmarkCount = 0,
            folderCount = 0,
            tagCount = 0,
            rootFallbackCount = 0,
            expectedVersions = emptyMap(),
            rangeGeneration = 0,
            defaultFileName = "flowpage-bookmarks-20260101.json",
        )
        assertTrue(ExportManifestInvariants.conserves(manifest))
        assertTrue(manifest.expectedVersions.isEmpty())
    }

    @Test
    fun defaultExportFileNamesUseBasicIsoDateAndFormatExtension() {
        val utc = java.time.ZoneId.of("UTC")
        // 2026-12-25T08:30:00Z -> 20261225
        val instantMillis = java.time.Instant.parse("2026-12-25T08:30:00Z").toEpochMilli()
        val htmlName = defaultExportFileName(TransferFileFormat.HTML, { instantMillis }, utc)
        val jsonName = defaultExportFileName(TransferFileFormat.JSON, { instantMillis }, utc)

        assertEquals("flowpage-bookmarks-20261225.html", htmlName)
        assertEquals("flowpage-bookmarks-20261225.json", jsonName)
        assertTrue(htmlName.matches(Regex("flowpage-bookmarks-\\d{8}\\.html")))
        assertTrue(jsonName.matches(Regex("flowpage-bookmarks-\\d{8}\\.json")))
    }

    @Test
    fun defaultExportFileNamesWithDefaultZoneMatchTodayWithoutMidnightFlake() {
        // 默认时区走系统时区；读前后两次本地日期，前后一致才比对，消除跨午夜边界抖动。
        val zone = java.time.ZoneId.systemDefault()
        val beforeDate = java.time.Instant.ofEpochMilli(System.currentTimeMillis()).atZone(zone).toLocalDate()
        val htmlName = defaultExportFileName(TransferFileFormat.HTML, { System.currentTimeMillis() })
        val jsonName = defaultExportFileName(TransferFileFormat.JSON, { System.currentTimeMillis() })
        val afterDate = java.time.Instant.ofEpochMilli(System.currentTimeMillis()).atZone(zone).toLocalDate()
        val formatter = java.time.format.DateTimeFormatter.BASIC_ISO_DATE

        assertTrue(htmlName.matches(Regex("flowpage-bookmarks-\\d{8}\\.html")))
        assertTrue(jsonName.matches(Regex("flowpage-bookmarks-\\d{8}\\.json")))
        if (beforeDate == afterDate) {
            assertEquals("flowpage-bookmarks-${beforeDate.format(formatter)}.html", htmlName)
            assertEquals("flowpage-bookmarks-${beforeDate.format(formatter)}.json", jsonName)
        }
    }
}
