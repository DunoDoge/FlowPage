package com.dunodoge.flowpage.core.reader

import com.dunodoge.flowpage.core.contracts.AppResult
import com.dunodoge.flowpage.core.contracts.SnapshotHandle
import com.dunodoge.flowpage.core.files.sha256Hex
import com.dunodoge.flowpage.core.model.AppErrorCode
import com.dunodoge.flowpage.core.model.ArticleBlock
import com.dunodoge.flowpage.core.model.ArticleText
import com.dunodoge.flowpage.core.model.BookmarkId
import com.dunodoge.flowpage.core.model.SnapshotDocument
import com.dunodoge.flowpage.core.testing.Fixtures
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

/**
 * Text-semantics white-list for [FileSnapshotParser] / [SnapshotCodec] (reader 7.1 / R01-R03-R17).
 *
 * Each test pins one boundary of the parser contract: normal block-by-block parse, unknown-block
 * degrade without reordering, corrupt hash / truncation / future major version taking the WHOLE
 * document down (never a prefix), codepoint-safe link intervals, and media fields excluded from text.
 */
class SnapshotParserTest {

    @Test
    fun validSnapshotParsesEveryBlockInOrderWithoutMediaText() {
        val json = Fixtures.parseJsonObject("json/snapshot_parse_valid_v1.json")
        val expected = json.getValue("expected").jsonObject
        val document = parseOrThrow(Fixtures.readBytes("json/snapshot_parse_valid_v1.json"), "bm-valid")

        assertEquals(strings(expected.getValue("blockOrder").jsonArray.map { it.jsonPrimitive.content }),
            document.blocks.map { it.blockKey })
        assertEquals(expected.getValue("textBlockCount").jsonPrimitive.int, document.textBlockCount)
        assertEquals(expected.getValue("mediaBlockCount").jsonPrimitive.int, document.mediaBlockCount)
        assertEquals(expected.getValue("textBody").jsonPrimitive.content, ArticleText.bodyOf(document))
        assertEquals(
            expected.getValue("validLinkCount").jsonPrimitive.int,
            document.blocks.filterIsInstance<ArticleBlock.Paragraph>().sumOf { it.content.validLinks().size },
        )

        val body = ArticleText.bodyOf(document)
        for (token in expected.getValue("mediaExcludedTokens").jsonArray.map { it.jsonPrimitive.content }) {
            assertFalse("media token leaked into body: $token", body.contains(token))
        }
        assertNull(ArticleText.of(document.blocks.first { it.blockKey == "b5" }))
        assertNull(ArticleText.of(document.blocks.first { it.blockKey == "b6" }))
        assertEquals("Example article", document.title)
        assertEquals(1, document.schemaVersion)
    }

    @Test
    fun unknownBlockWithFallbackBecomesTextWithoutReordering() {
        val json = Fixtures.parseJsonObject("json/snapshot_parse_unknown_v1.json")
        val expected = json.getValue("expected").jsonObject
        val document = parseOrThrow(Fixtures.readBytes("json/snapshot_parse_unknown_v1.json"), "bm-unknown")

        assertEquals(strings(expected.getValue("blockOrder").jsonArray.map { it.jsonPrimitive.content }),
            document.blocks.map { it.blockKey })
        assertEquals(expected.getValue("textBody").jsonPrimitive.content, ArticleText.bodyOf(document))
        assertEquals(expected.getValue("textBlockCount").jsonPrimitive.int, document.textBlockCount)
        val fallbackBlock = document.blocks.first { it.blockKey == "u2" }
        assertEquals("note text", ArticleText.of(fallbackBlock))
        assertTrue("unknown without fallback must be skipped", document.blocks.none { it.blockKey == "u3" })
    }

    @Test
    fun corruptHashMakesWholeDocumentUnavailable() {
        val json = Fixtures.parseJsonObject("json/snapshot_parse_corrupt_hash_v1.json")
        val declared = json.getValue("expected").jsonObject.getValue("declaredContentHash").jsonPrimitive.content
        val bytes = Fixtures.readBytes("json/snapshot_parse_corrupt_hash_v1.json")

        assertFailure(SnapshotCodec.parse(handleFor(bytes, "bm-corrupt-hash", declared), bytes),
            AppErrorCode.SNAPSHOT_CORRUPT)
    }

    @Test
    fun truncatedBodyMakesWholeDocumentCorruptWithoutPrefix() {
        val plan = Fixtures.parseJsonObject("json/snapshot_parse_truncated_v1.json")
        val source = Fixtures.readBytes(plan.getValue("source").jsonPrimitive.content)
        val truncated = source.copyOf(plan.getValue("truncateAt").jsonPrimitive.int)
        assertFalse("fixture truncation must not stay valid JSON", truncated.contentEquals(source))

        assertFailure(SnapshotCodec.parse(handleFor(truncated, "bm-valid"), truncated),
            AppErrorCode.SNAPSHOT_CORRUPT)
    }

    @Test
    fun futureMajorVersionIsUnsupportedNotPartial() {
        val bytes = Fixtures.readBytes("json/snapshot_parse_future_version_v1.json")
        assertFailure(SnapshotCodec.parse(handleFor(bytes, "bm-future"), bytes), AppErrorCode.UNSUPPORTED_SCHEMA)
    }

    @Test
    fun invalidLinkRangesAreDroppedWithoutBreakingCodepoints() {
        val json = Fixtures.parseJsonObject("json/snapshot_parse_links_v1.json")
        val expected = json.getValue("expected").jsonObject
        val document = parseOrThrow(Fixtures.readBytes("json/snapshot_parse_links_v1.json"), "bm-links")
        val paragraphs = document.blocks.filterIsInstance<ArticleBlock.Paragraph>()

        assertEquals(strings(expected.getValue("texts").jsonArray.map { it.jsonPrimitive.content }),
            paragraphs.map { it.content.text })
        assertEquals(expected.getValue("validLinkCount").jsonPrimitive.int,
            paragraphs.sumOf { it.content.validLinks().size })

        val keptEnds = expected.getValue("keptLinkEnds").jsonArray.map { row ->
            row.jsonArray.map { it.jsonPrimitive.int }
        }
        paragraphs.forEachIndexed { index, paragraph ->
            assertEquals(keptEnds[index], paragraph.content.validLinks().map { it.endExclusive })
        }
        // The emoji stays a single codepoint pair (4 UTF-16 units) and the combining mark is preserved.
        assertEquals(4, paragraphs[0].content.text.length)
        assertEquals(3, paragraphs[1].content.text.length)
    }

    @Test
    fun mediaFieldsNeverEnterTextSemantics() {
        val json = Fixtures.parseJsonObject("json/snapshot_parse_media_words_v1.json")
        val expected = json.getValue("expected").jsonObject
        val document = parseOrThrow(Fixtures.readBytes("json/snapshot_parse_media_words_v1.json"), "bm-media")

        assertEquals(expected.getValue("textBody").jsonPrimitive.content, ArticleText.bodyOf(document))
        assertEquals(expected.getValue("textBlockCount").jsonPrimitive.int, document.textBlockCount)
        assertEquals(expected.getValue("mediaBlockCount").jsonPrimitive.int, document.mediaBlockCount)
        val body = ArticleText.bodyOf(document)
        for (token in expected.getValue("mediaTokens").jsonArray.map { it.jsonPrimitive.content }) {
            assertFalse("media token leaked into body: $token", body.contains(token))
        }
        assertNull(ArticleText.of(document.blocks.first { it.blockKey == "m2" }))
        assertNull(ArticleText.of(document.blocks.first { it.blockKey == "m3" }))
    }

    @Test
    fun graphemeBoundariesDoNotSplitEmojiSequences() {
        val json = Fixtures.parseJsonObject("json/snapshot_parse_grapheme_v1.json")
        val expected = json.getValue("expected").jsonObject
        val document = parseOrThrow(Fixtures.readBytes("json/snapshot_parse_grapheme_v1.json"), "bm-grapheme")
        val paragraphs = document.blocks.filterIsInstance<ArticleBlock.Paragraph>()

        assertEquals(strings(expected.getValue("texts").jsonArray.map { it.jsonPrimitive.content }),
            paragraphs.map { it.content.text })
        assertEquals(expected.getValue("textLengths").jsonArray.map { it.jsonPrimitive.int },
            paragraphs.map { it.content.text.length })
        val keptEnds = expected.getValue("keptLinkEnds").jsonArray.map { row ->
            row.jsonArray.map { it.jsonPrimitive.int }
        }
        paragraphs.forEachIndexed { index, paragraph ->
            assertEquals(keptEnds[index], paragraph.content.validLinks().map { it.endExclusive })
        }
        assertEquals(expected.getValue("validLinkCount").jsonPrimitive.int,
            paragraphs.sumOf { it.content.validLinks().size })
    }

    @Test
    fun nonStringPrimitivesAreNotCoercedForStringFields() {
        val numericBlockKey = buildDocument("""{ "type":"paragraph", "blockKey": 7, "text":"t" }""", "bm-x")
        assertFailure(parseBytes(numericBlockKey, "bm-x"), AppErrorCode.SNAPSHOT_CORRUPT)

        val numericText = buildDocument("""{ "type":"paragraph", "blockKey":"k", "text": 123 }""", "bm-x")
        assertFailure(parseBytes(numericText, "bm-x"), AppErrorCode.SNAPSHOT_CORRUPT)

        val numericFormat = """{ "format": 1, "schemaVersion":1, "snapshotId":"s", "bookmarkId":"bm-x",
            "blocks":[] }"""
        assertFailure(parseBytes(numericFormat, "bm-x"), AppErrorCode.SNAPSHOT_CORRUPT)

        val stringSchema = """{ "format":"FLOWPAGE-SNAPSHOT", "schemaVersion":"1", "snapshotId":"s",
            "bookmarkId":"bm-x", "blocks":[] }"""
        assertFailure(parseBytes(stringSchema, "bm-x"), AppErrorCode.SNAPSHOT_CORRUPT)

        val stringLevel = buildDocument("""{ "type":"heading", "blockKey":"h", "level":"1", "text":"t" }""", "bm-x")
        assertFailure(parseBytes(stringLevel, "bm-x"), AppErrorCode.SNAPSHOT_CORRUPT)

        val stringOrdered =
            buildDocument("""{ "type":"list", "blockKey":"L", "ordered":"false", "items":["a"] }""", "bm-x")
        assertFailure(parseBytes(stringOrdered, "bm-x"), AppErrorCode.SNAPSHOT_CORRUPT)
    }

    @Test
    fun manifestFreezesSnapshotWireAuthorityAndLimits() {
        val wire = Fixtures.parseJsonObject("manifest.json").getValue("snapshotWire").jsonObject
        assertEquals(SnapshotCodec.FORMAT_MARKER, wire.getValue("format").jsonPrimitive.content)

        val limits = wire.getValue("limits").jsonObject
        assertEquals(SnapshotLimits.DEFAULT.maxBytes, limits.getValue("maxBytes").jsonPrimitive.long)
        assertEquals(SnapshotLimits.DEFAULT.maxBlocks.toLong(), limits.getValue("maxBlocks").jsonPrimitive.long)
        assertEquals(SnapshotLimits.DEFAULT.maxBlockChars.toLong(),
            limits.getValue("maxBlockChars").jsonPrimitive.long)
        assertEquals(SnapshotLimits.DEFAULT.maxLinksPerBlock.toLong(),
            limits.getValue("maxLinksPerBlock").jsonPrimitive.long)

        // The 3.5 block-semantics golden shares the same authoritative wire header.
        val golden = Fixtures.parseJsonObject("json/snapshot_v1.json")
        assertEquals(SnapshotCodec.FORMAT_MARKER, golden.getValue("format").jsonPrimitive.content)
    }

    @Test
    fun structuralIntegrityFailuresYieldCorrupt() {
        val noFormat = """{ "schemaVersion":1, "snapshotId":"s", "bookmarkId":"bm-x",
            "blocks":[{"type":"paragraph","blockKey":"a","text":"t"}] }"""
        assertFailure(parseBytes(noFormat, "bm-x"), AppErrorCode.SNAPSHOT_CORRUPT)

        val noBlockKey = buildDocument("""{ "type":"paragraph", "text":"t" }""", "bm-x")
        assertFailure(parseBytes(noBlockKey, "bm-x"), AppErrorCode.SNAPSHOT_CORRUPT)

        val duplicateKeys = buildDocument(
            """{ "type":"paragraph", "blockKey":"d", "text":"t" },
               { "type":"paragraph", "blockKey":"d", "text":"u" }""",
            "bm-x",
        )
        assertFailure(parseBytes(duplicateKeys, "bm-x"), AppErrorCode.SNAPSHOT_CORRUPT)
    }

    @Test
    fun blockCountAndBlockCharLimitsRejectWholeDocument() {
        val manyBlocks = (1..10).joinToString(",") { """{ "type":"paragraph", "blockKey":"p$it", "text":"x" }""" }
        val tooMany = buildDocument(manyBlocks, "bm-limits")
        assertFailure(parseBytes(tooMany, "bm-limits", SnapshotLimits(maxBlocks = 5)), AppErrorCode.SNAPSHOT_CORRUPT)

        val oversizedText = "a".repeat(50)
        val oversized = buildDocument(
            """{ "type":"paragraph", "blockKey":"p1", "text":"$oversizedText" }""",
            "bm-limits",
        )
        assertFailure(parseBytes(oversized, "bm-limits", SnapshotLimits(maxBlockChars = 10)),
            AppErrorCode.SNAPSHOT_CORRUPT)
    }

    @Test
    fun emptyBytesAreTreatedAsMissing() {
        val empty = ByteArray(0)
        assertFailure(SnapshotCodec.parse(handleFor(empty, "bm-x"), empty), AppErrorCode.SNAPSHOT_MISSING)
    }

    @Test
    fun fileParserReadsBoundedFileAndReportsMissing() = runTest {
        val root = Files.createTempDirectory("snapshot-parser").toFile()
        try {
            val bookmarkId = "bm-valid"
            val relativePath = "snapshots/$bookmarkId.txt"
            val bytes = Fixtures.readBytes("json/snapshot_parse_valid_v1.json")
            val target = File(root, relativePath)
            target.parentFile?.mkdirs()
            target.writeBytes(bytes)

            val parser = FileSnapshotParser(root)
            val handle = SnapshotHandle(BookmarkId(bookmarkId), relativePath, 1, sha256Hex(bytes), bytes.size.toLong())
            assertTrue(parser.parse(handle) is AppResult.Success)

            val missing = parser.parse(handle.copy(relativePath = "snapshots/none.txt"))
            assertFailure(missing, AppErrorCode.SNAPSHOT_MISSING)

            val strict = FileSnapshotParser(root, SnapshotLimits(maxBytes = 32))
            assertFailure(strict.parse(handle), AppErrorCode.SNAPSHOT_CORRUPT)
        } finally {
            root.deleteRecursively()
        }
    }

    private fun parseOrThrow(bytes: ByteArray, bookmarkId: String): SnapshotDocument {
        val result = SnapshotCodec.parse(handleFor(bytes, bookmarkId), bytes)
        return (result as AppResult.Success<SnapshotDocument>).value
    }

    private fun parseBytes(
        json: String,
        bookmarkId: String,
        limits: SnapshotLimits = SnapshotLimits.DEFAULT,
    ): AppResult<SnapshotDocument> {
        val bytes = json.toByteArray(Charsets.UTF_8)
        return SnapshotCodec.parse(handleFor(bytes, bookmarkId), bytes, limits)
    }

    private fun handleFor(
        bytes: ByteArray,
        bookmarkId: String,
        declaredHash: String = sha256Hex(bytes),
    ): SnapshotHandle = SnapshotHandle(
        bookmarkId = BookmarkId(bookmarkId),
        relativePath = "snapshots/$bookmarkId.txt",
        formatVersion = 1,
        contentHash = declaredHash,
        byteCount = bytes.size.toLong(),
    )

    private fun buildDocument(blocks: String, bookmarkId: String): String =
        """{
            "format":"FLOWPAGE-SNAPSHOT",
            "schemaVersion":1,
            "snapshotId":"snap-limits",
            "bookmarkId":"$bookmarkId",
            "title":null,
            "blocks":[ $blocks ]
        }"""

    private fun strings(values: List<String>): List<String> = values

    private fun assertFailure(result: AppResult<SnapshotDocument>, code: AppErrorCode) {
        assertTrue("expected failure $code but was $result", result is AppResult.Failure)
        assertEquals(code, (result as AppResult.Failure).error.code)
    }
}