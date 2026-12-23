package com.dunodoge.flowpage.core.transfer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * JVM unit tests for [HtmlBookmarkParser] (matrix T02/T04/T15). Pure Jsoup parsing — no Android deps.
 * Covers multi-level deepest ownership, root-level bookmarks, top-level toolbar/unfiled markers, deep
 * marker downgrade, same-parent same-name folder merge, ordinary-webpage/structure-invalid and empty
 * states, blank file, ADD_DATE preservation, and long / non-ASCII / HTML-entity text not being truncated.
 */
class HtmlBookmarkParserTest {

    private fun parsed(html: String): HtmlParseOutcome.Parsed =
        HtmlBookmarkParser.parse(html) as HtmlParseOutcome.Parsed

    private fun HtmlParseOutcome.Parsed.bookmark(url: String): ParsedBookmark =
        bookmarks.first { it.rawUrl == url }

    private fun HtmlParseOutcome.Parsed.folderOf(b: ParsedBookmark): ParsedFolder? =
        folders.firstOrNull { it.externalId == b.folderExternalId }

    @Test
    fun restoresNestedFoldersAndFilesByDeepestFolder() {
        val html = """
            <!DOCTYPE NETSCAPE-Bookmark-file-1>
            <DL><p>
                <DT><H3 ADD_DATE="1600000000" PERSONAL_TOOLBAR_FOLDER="true">Bookmarks bar</H3>
                <DL><p>
                    <DT><A HREF="https://example.com/top" ADD_DATE="1600000100">Top</A>
                    <DT><H3 ADD_DATE="1600000200">Work</H3>
                    <DL><p>
                        <DT><A HREF="https://example.com/work1">Work1</A>
                        <DT><H3>Sub</H3>
                        <DL><p>
                            <DT><A HREF="https://example.com/deep">Deep</A>
                        </DL><p>
                    </DL><p>
                </DL><p>
                <DT><A HREF="https://example.com/root">Root Bookmark</A>
                <DT><H3 ADD_DATE="1600000500" UNFILED_BOOKMARKS_FOLDER="true">Other bookmarks</H3>
                <DL><p>
                    <DT><A HREF="https://example.com/other">Other</A>
                </DL><p>
            </DL><p>
        """.trimIndent()

        val result = parsed(html)

        assertEquals(4, result.folders.size)
        assertEquals(5, result.bookmarks.size)

        // Top-level toolbar + unfiled markers are the two ignored semantic markers.
        assertEquals(2, result.ignoredSemanticMarkerCount)

        // Deepest ownership: Deep -> Sub, whose parent is Work.
        val deep = result.bookmark("https://example.com/deep")
        val sub = result.folderOf(deep)!!
        assertEquals("Sub", sub.name)
        assertEquals("Work", result.folders.first { it.externalId == sub.parentExternalId }.name)

        assertEquals("Work", result.folderOf(result.bookmark("https://example.com/work1"))!!.name)
        assertEquals("Bookmarks bar", result.folderOf(result.bookmark("https://example.com/top"))!!.name)

        // A root-level anchor is legitimate: no folder, not dangling.
        assertNull(result.bookmark("https://example.com/root").folderExternalId)

        // ADD_DATE (seconds) preserved as millis.
        assertEquals(1_600_000_100_000L, result.bookmark("https://example.com/top").createdAt)
    }

    @Test
    fun mergesSameParentSameFolderName() {
        val html = """
            <DL><p>
                <DT><H3>Dup</H3>
                <DL><p><DT><A HREF="https://example.com/a1">A1</A></DL><p>
                <DT><H3>Dup</H3>
                <DL><p><DT><A HREF="https://example.com/a2">A2</A></DL><p>
            </DL><p>
        """.trimIndent()

        val result = parsed(html)

        assertEquals(1, result.folders.size)
        assertEquals("Dup", result.folders.single().name)
        assertEquals(2, result.bookmarks.size)
        val folderId = result.folders.single().externalId
        assertTrue(result.bookmarks.all { it.folderExternalId == folderId })
    }

    @Test
    fun deepSemanticMarkerIsNotCounted() {
        val html = """
            <DL><p>
                <DT><H3>Top</H3>
                <DL><p>
                    <DT><H3 PERSONAL_TOOLBAR_FOLDER="true">DeepMarked</H3>
                    <DL><p><DT><A HREF="https://example.com/x">X</A></DL><p>
                </DL><p>
            </DL><p>
        """.trimIndent()

        val result = parsed(html)

        // Deep marker is downgraded to "attribute ignored only": folder/member kept, marker NOT counted.
        assertEquals(0, result.ignoredSemanticMarkerCount)
        assertEquals(2, result.folders.size)
        assertEquals(1, result.bookmarks.size)
        assertEquals("DeepMarked", result.folderOf(result.bookmarks.single())!!.name)
    }

    @Test
    fun nonBookmarkWebPageIsStructureInvalid() {
        val html = "<html><body><h1>Hello</h1><a href=\"https://example.com\">link</a></body></html>"
        assertTrue(HtmlBookmarkParser.parse(html) is HtmlParseOutcome.StructureInvalid)
    }

    @Test
    fun bookmarkListWithNoEntriesIsEmpty() {
        val html = "<DL><p><DT><H3>OnlyFolder</H3><DL><p></DL><p></DL><p>"
        assertTrue(HtmlBookmarkParser.parse(html) is HtmlParseOutcome.Empty)
    }

    @Test
    fun blankFileIsEmpty() {
        assertTrue(HtmlBookmarkParser.parse("   \n\t  ") is HtmlParseOutcome.Empty)
    }

    @Test
    fun preservesEntitiesUnicodeAndLongText() {
        val longTitle = "y".repeat(5000)
        val html = """
            <DL><p>
                <DT><A HREF="https://example.com/ent" ADD_DATE="not-a-number">A &amp; B &lt;tag&gt; &quot;q&quot; 中文</A>
                <DT><A HREF="https://example.com/long">$longTitle</A>
            </DL><p>
        """.trimIndent()

        val result = parsed(html)

        // HTML entities decode to their literal characters; text is not truncated.
        assertEquals("A & B <tag> \"q\" 中文", result.bookmark("https://example.com/ent").title)
        // Invalid ADD_DATE is ignored (0), not fabricated.
        assertEquals(0L, result.bookmark("https://example.com/ent").createdAt)
        assertEquals(5000, result.bookmark("https://example.com/long").title.length)
    }
}
