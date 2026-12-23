package com.dunodoge.flowpage.core.reader

import com.dunodoge.flowpage.core.contracts.AppResult
import com.dunodoge.flowpage.core.contracts.SnapshotHandle
import com.dunodoge.flowpage.core.files.sha256Hex
import com.dunodoge.flowpage.core.model.ArticleBlock
import com.dunodoge.flowpage.core.model.ArticleText
import com.dunodoge.flowpage.core.model.BookmarkId
import com.dunodoge.flowpage.core.model.SnapshotDocument
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Reader 7.2: [SnapshotWireWriter] must emit the authoritative `FLOWPAGE-SNAPSHOT` wire that
 * [SnapshotCodec] parses back into ordered paragraph blocks (the 7.1 prerequisite).
 */
class SnapshotWireWriterTest {

    private val bookmark = BookmarkId("b1")

    @Test
    fun writtenWireParsesBackToOrderedParagraphBlocks() {
        val bytes = SnapshotWireWriter.write(
            bookmarkId = bookmark,
            title = "Example",
            plainText = "First paragraph.\n\nSecond paragraph.\n\nThird.",
        )

        val document = parseOrThrow(bytes, bookmark)
        val paragraphs = document.blocks.filterIsInstance<ArticleBlock.Paragraph>()

        assertEquals(listOf("First paragraph.", "Second paragraph.", "Third."), paragraphs.map { it.content.text })
        assertEquals(listOf("p1", "p2", "p3"), paragraphs.map { it.blockKey })
        assertEquals("Example", document.title)
        assertEquals(SnapshotDocument.CURRENT_SCHEMA_VERSION, document.schemaVersion)
        assertEquals("First paragraph.\nSecond paragraph.\nThird.", ArticleText.bodyOf(document))
    }

    @Test
    fun blockKeysAreUniqueAndStable() {
        val bytes = SnapshotWireWriter.write(bookmark, null, "a\n\nb\n\nc\n\nd")
        val keys = parseOrThrow(bytes, bookmark).blocks.map { it.blockKey }

        assertEquals(keys.size, keys.toSet().size)
        assertEquals(listOf("p1", "p2", "p3", "p4"), keys)
    }

    @Test
    fun singleNewlinesStayInOneParagraphButBlankLinesSplit() {
        val document = parseOrThrow(SnapshotWireWriter.write(bookmark, null, "line1\nline2\n\npara2"), bookmark)
        val paragraphs = document.blocks.filterIsInstance<ArticleBlock.Paragraph>()

        assertEquals(2, paragraphs.size)
        assertEquals("line1\nline2", paragraphs[0].content.text)
        assertEquals("para2", paragraphs[1].content.text)
    }

    @Test
    fun emptyPlainTextYieldsZeroBlocksAndStillParses() {
        val document = parseOrThrow(SnapshotWireWriter.write(bookmark, null, "   \n\n  "), bookmark)

        assertTrue(document.blocks.isEmpty())
        assertEquals(0, document.textBlockCount)
    }

    @Test
    fun snapshotIdIsContentDerivedAndDeterministic() {
        val a = SnapshotWireWriter.write(bookmark, "T", "same body")
        val b = SnapshotWireWriter.write(bookmark, "T", "same body")
        val c = SnapshotWireWriter.write(bookmark, "T", "different body")

        assertTrue("equal bodies must produce identical bytes", a.contentEquals(b))
        assertTrue("different bodies must differ", !a.contentEquals(c))
    }

    private fun parseOrThrow(bytes: ByteArray, bookmarkId: BookmarkId): SnapshotDocument {
        val handle = SnapshotHandle(
            bookmarkId = bookmarkId,
            relativePath = "snapshots/${bookmarkId.value}.txt",
            formatVersion = SnapshotDocument.CURRENT_SCHEMA_VERSION,
            contentHash = sha256Hex(bytes),
            byteCount = bytes.size.toLong(),
        )
        val result = SnapshotCodec.parse(handle, bytes)
        assertTrue("writer output must parse as a valid snapshot: $result", result is AppResult.Success)
        return (result as AppResult.Success<SnapshotDocument>).value
    }
}