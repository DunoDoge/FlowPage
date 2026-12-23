package com.dunodoge.flowpage.core.transfer

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.dunodoge.flowpage.core.contracts.ImportRejection
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.StringReader

/**
 * Instrumented tests for [JsonBookmarkParser] on a real Android runtime (android.util.JsonReader exists
 * only on-device). Matrix T03/T04/T05/T15: version gating, required arrays, empty, relations, long text,
 * and the entity-count bound.
 */
@RunWith(AndroidJUnit4::class)
class JsonBookmarkParserInstrumentedTest {

    private fun parse(json: String, maxItems: Int = ImportLimits.MAX_IMPORT_ITEMS) =
        JsonBookmarkParser.parse(StringReader(json), maxItems)

    private fun rejectionOf(json: String, maxItems: Int = ImportLimits.MAX_IMPORT_ITEMS): ImportRejection {
        val outcome = parse(json, maxItems)
        assertTrue("expected Rejected but was $outcome", outcome is JsonParseOutcome.Rejected)
        return (outcome as JsonParseOutcome.Rejected).rejection
    }

    @Test
    fun futureVersionIsRejected() {
        assertEquals(ImportRejection.FUTURE_VERSION, rejectionOf("""{"version":2,"bookmarks":[]}"""))
    }

    @Test
    fun currentVersionIsAccepted() {
        val outcome = parse("""{"version":1,"bookmarks":[{"url":"https://example.com/a"}]}""")
        assertTrue(outcome is JsonParseOutcome.Parsed)
        val parsed = outcome as JsonParseOutcome.Parsed
        assertEquals(1, parsed.fileVersion)
        assertEquals(1, parsed.bookmarks.size)
        assertEquals("https://example.com/a", parsed.bookmarks.single().rawUrl)
    }

    @Test
    fun malformedStructureIsRejected() {
        assertEquals(ImportRejection.STRUCTURE_INVALID, rejectionOf("""{"version":1,"bookmarks":["""))
        assertEquals(ImportRejection.STRUCTURE_INVALID, rejectionOf("""[{"version":1}]"""))
        assertEquals(ImportRejection.STRUCTURE_INVALID, rejectionOf("""{"version":"x","bookmarks":[]}"""))
    }

    @Test
    fun missingBookmarksArrayIsRejected() {
        assertEquals(ImportRejection.STRUCTURE_INVALID, rejectionOf("""{"version":1}"""))
    }

    @Test
    fun emptyBookmarksIsEmpty() {
        assertEquals(ImportRejection.EMPTY, rejectionOf("""{"version":1,"bookmarks":[]}"""))
    }

    @Test
    fun resolvesFolderAndTagRelationsAndIgnoresUnknownTag() {
        val json = """
            {
              "version": 1,
              "folders": [{"id":"f1","name":"Work"}],
              "tags": [{"id":"t1","name":"Tag1"}],
              "bookmarks": [{"url":"https://example.com/a","folderId":"f1","tagIds":["t1","unknown"]}]
            }
        """.trimIndent()
        val parsed = parse(json) as JsonParseOutcome.Parsed
        val bookmark = parsed.bookmarks.single()
        assertEquals("f1", bookmark.folderExternalId)
        assertEquals(listOf("Tag1"), bookmark.tagNames)
    }

    @Test
    fun preservesLongText() {
        val longTitle = "z".repeat(5000)
        val json = """{"version":1,"bookmarks":[{"url":"https://example.com/long","title":"$longTitle"}]}"""
        val parsed = parse(json) as JsonParseOutcome.Parsed
        assertEquals(5000, parsed.bookmarks.single().title.length)
    }

    @Test
    fun exceedingMaxItemsIsTooLarge() {
        val json = """
            {"version":1,"bookmarks":[
              {"url":"https://example.com/1"},
              {"url":"https://example.com/2"},
              {"url":"https://example.com/3"}
            ]}
        """.trimIndent()
        assertEquals(ImportRejection.TOO_LARGE, rejectionOf(json, maxItems = 2))
    }
}
