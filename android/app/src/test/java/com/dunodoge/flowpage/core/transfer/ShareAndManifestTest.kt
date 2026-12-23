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
}
