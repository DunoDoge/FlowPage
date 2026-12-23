package com.dunodoge.flowpage.core.transfer


import com.dunodoge.flowpage.core.contracts.ImportPreviewInvariants
import com.dunodoge.flowpage.core.contracts.TransferFileFormat
import com.dunodoge.flowpage.core.model.PreviewId
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * JVM unit tests for [ImportPreviewBuilder] (matrix T08/T02/T03). Verifies count conservation and the
 * default-safe dangling / existing / invalid classification. Pure — the existing-URL lookup is injected.
 */
class ImportPreviewBuilderTest {

    private val builder = ImportPreviewBuilder()

    private fun bookmark(key: String, url: String, folder: String? = null) =
        ParsedBookmark(itemKey = key, rawUrl = url, title = "T", folderExternalId = folder, tagNames = emptyList(), createdAt = 0L)

    private fun parsed(
        bookmarks: List<ParsedBookmark>,
        folders: List<ParsedFolder> = emptyList(),
    ) = ParsedImport(TransferFileFormat.JSON, 1, folders, emptyList(), bookmarks, 0)

    private suspend fun build(parsed: ParsedImport, existing: Set<String>) =
        builder.build(PreviewId("p1"), "fp", parsed) { url -> url in existing }

    @Test
    fun countsConserveTotalAndClassifyEachItem() = runTest {
        val data = parsed(
            listOf(
                bookmark("b0", "https://example.com/new"),
                bookmark("b1", "https://example.com/existing"),
                bookmark("b2", "https://example.com/dangling", folder = "missing-folder"),
                bookmark("b3", "javascript:alert(1)"),
            ),
        )
        val preview = build(data, existing = setOf("https://example.com/existing"))

        assertEquals(4, preview.totalCount)
        assertEquals(1, preview.newCount)
        assertEquals(1, preview.existingCount)
        assertEquals(1, preview.skippedCount)
        assertEquals(1, preview.invalidCount)
        assertTrue(ImportPreviewInvariants.conserves(preview))
        // The dangling reference is disclosed once and its item counted as skipped.
        assertEquals(1, preview.folderReferenceIssues.size)
        assertEquals("b2", preview.folderReferenceIssues.single().itemKey)
    }

    @Test
    fun danglingOnExistingIsExistingWithIssueNotSkipped() = runTest {
        val data = parsed(
            listOf(bookmark("b0", "https://example.com/e", folder = "missing-folder")),
        )
        val preview = build(data, existing = setOf("https://example.com/e"))

        assertEquals(1, preview.existingCount)
        assertEquals(0, preview.skippedCount)
        assertEquals(1, preview.folderReferenceIssues.size)
        assertEquals("b0", preview.folderReferenceIssues.single().itemKey)
        assertTrue(ImportPreviewInvariants.conserves(preview))
    }

    @Test
    fun invalidUrlCountsInvalidNotSkipped() = runTest {
        val data = parsed(listOf(bookmark("b0", "javascript:alert(1)")))
        val preview = build(data, existing = emptySet())

        assertEquals(1, preview.invalidCount)
        assertEquals(0, preview.skippedCount)
        assertEquals(0, preview.newCount)
        assertTrue(ImportPreviewInvariants.conserves(preview))
        // A malformed URL is not a dangling-folder issue.
        assertEquals(0, preview.folderReferenceIssues.size)
        assertTrue(preview.supportedMerge.mergeFolderAssignment)
    }
}
