package com.dunodoge.flowpage.core.reader

import com.dunodoge.flowpage.core.model.ArticleBlock
import com.dunodoge.flowpage.core.model.BookmarkId
import com.dunodoge.flowpage.core.model.ImageContent
import com.dunodoge.flowpage.core.model.ImageId
import com.dunodoge.flowpage.core.model.LocatorType
import com.dunodoge.flowpage.core.model.ReadingPosition
import com.dunodoge.flowpage.core.model.SnapshotDocument
import com.dunodoge.flowpage.core.model.SnapshotId
import com.dunodoge.flowpage.core.model.TextContent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Reader 7.2 / matrix R08 + R09: the blockKey → ordinal → start fallback chain. Same snapshot restores
 * the exact block+offset; a changed snapshot / missing block / media anchor falls back by ordinal to a
 * text block; no text blocks fall to the start; every offset is clamped.
 */
class ReadingPositionResolverTest {

    private val bookmark = BookmarkId("b1")

    private fun document(hash: String, blocks: List<ArticleBlock>): SnapshotDocument = SnapshotDocument(
        schemaVersion = SnapshotDocument.CURRENT_SCHEMA_VERSION,
        snapshotId = SnapshotId("snap-$hash"),
        bookmarkId = bookmark,
        contentHash = hash,
        title = "T",
        blocks = blocks,
    )

    private fun paragraph(key: String, text: String): ArticleBlock = ArticleBlock.Paragraph(key, TextContent(text))

    private fun image(key: String): ArticleBlock =
        ArticleBlock.Image(key, ImageContent(ImageId("i-$key"), "https://x/y.png", null, null, null))

    private fun position(
        snapshotHash: String?,
        blockKey: String?,
        ordinal: Int,
        offset: Int,
        locatorValue: String = "",
    ) = ReadingPosition(
        bookmarkId = bookmark,
        locatorType = LocatorType.UNSPECIFIED,
        locatorValue = locatorValue,
        updatedAt = 1L,
        snapshotHash = snapshotHash,
        blockKey = blockKey,
        blockOrdinal = ordinal,
        textOffset = offset,
    )

    @Test
    fun sameSnapshotExactRestoresBlockAndClampsOffset() {
        val doc = document("h1", listOf(paragraph("p1", "hello"), paragraph("p2", "worldwide")))
        val result = ReadingPositionResolver.resolve(position("h1", "p2", 0, 4), doc)

        assertTrue(result is ResolvedPosition.Exact)
        val exact = result as ResolvedPosition.Exact
        assertEquals("p2", exact.blockKey)
        assertEquals(4, exact.textOffset)
        assertFalse("an exact hit must not be flagged as adjusted", result.adjusted)
    }

    @Test
    fun exactOffsetIsClampedToBlockLength() {
        val doc = document("h1", listOf(paragraph("p1", "hello")))
        val result = ReadingPositionResolver.resolve(position("h1", "p1", 0, 999), doc)

        assertEquals(5, (result as ResolvedPosition.Exact).textOffset)
    }

    @Test
    fun differentSnapshotFallsBackToOrdinalTextBlockAndFlagsAdjusted() {
        val doc = document("h2", listOf(paragraph("p1", "aaa"), paragraph("p2", "bbbbb"), paragraph("p3", "cc")))
        val result = ReadingPositionResolver.resolve(position("h1", "p2", 1, 3), doc)

        assertTrue(result is ResolvedPosition.Fallback)
        val fallback = result as ResolvedPosition.Fallback
        assertEquals("p2", fallback.blockKey)
        assertEquals(3, fallback.textOffset)
        assertEquals(AdjustmentReason.CONTENT_CHANGED, fallback.reason)
        assertTrue(fallback.adjusted)
    }

    @Test
    fun missingBlockKeyOnSameSnapshotFallsBackByOrdinal() {
        val doc = document("h1", listOf(paragraph("p1", "aaa"), paragraph("p2", "bbb")))
        val result = ReadingPositionResolver.resolve(position("h1", "gone", 1, 0), doc)

        assertTrue(result is ResolvedPosition.Fallback)
        assertEquals("p2", (result as ResolvedPosition.Fallback).blockKey)
    }

    @Test
    fun blockKeyOnMediaBlockIsNotAnAnchor() {
        val doc = document("h1", listOf(paragraph("p1", "aaa"), image("m1"), paragraph("p2", "bbb")))
        val result = ReadingPositionResolver.resolve(position("h1", "m1", 1, 0), doc)

        assertTrue(result is ResolvedPosition.Fallback)
        assertEquals("p2", (result as ResolvedPosition.Fallback).blockKey)
    }

    @Test
    fun outOfRangeOrdinalClampsToLastTextBlock() {
        val doc = document("h2", listOf(paragraph("p1", "aaa"), image("m1"), paragraph("p2", "bbb")))
        val result = ReadingPositionResolver.resolve(position("h1", null, 99, 0), doc)

        assertTrue(result is ResolvedPosition.Fallback)
        assertEquals("p2", (result as ResolvedPosition.Fallback).blockKey)
    }

    @Test
    fun mediaBlocksDoNotOccupyTextOrdinals() {
        // Two text blocks and one media block: ordinal 1 must land on the SECOND text block (p2), not the image.
        val doc = document("h2", listOf(paragraph("p1", "aaa"), image("m1"), paragraph("p2", "bbb")))
        val result = ReadingPositionResolver.resolve(position("h1", null, 1, 0), doc)

        assertTrue(result is ResolvedPosition.Fallback)
        assertEquals("p2", (result as ResolvedPosition.Fallback).blockKey)
    }

    @Test
    fun noTextBlocksStartsWithAdjustedTrueWhenPositionExists() {
        val doc = document("h1", listOf(image("m1")))
        val result = ReadingPositionResolver.resolve(position("h1", "m1", 0, 0), doc)

        assertTrue(result is ResolvedPosition.Start)
        assertTrue("a dropped position on a media-only doc must be flagged", result.adjusted)
    }

    @Test
    fun nullPositionStartsWithoutAdjustment() {
        val doc = document("h1", listOf(paragraph("p1", "aaa")))
        val result = ReadingPositionResolver.resolve(null, doc)

        assertTrue(result is ResolvedPosition.Start)
        assertFalse(result.adjusted)
    }

    @Test
    fun changedSnapshotPrefersSurvivingBlockKeyOverOrdinal() {
        // D15 (M1): a snapshot update that STILL carries the anchor blockKey must land on that same block,
        // not a coarse ordinal guess. Here ordinal 0 would be p1, but the surviving blockKey p3 must win.
        val doc = document("h2", listOf(paragraph("p1", "aaa"), paragraph("p2", "bbbbb"), paragraph("p3", "cc")))
        val result = ReadingPositionResolver.resolve(position("h1", "p3", 0, 1), doc)

        assertTrue(result is ResolvedPosition.Fallback)
        val fallback = result as ResolvedPosition.Fallback
        assertEquals("p3", fallback.blockKey)
        assertEquals(1, fallback.textOffset)
        assertTrue(fallback.adjusted)
    }

    @Test
    fun nullSnapshotHashStillPrefersBlockKeyAndFlagsAdjusted() {
        // No recorded snapshot identity, but the anchor key survives → use the same block (adjusted, not
        // exact), rather than a coarse ordinal guess.
        val doc = document("h1", listOf(paragraph("p1", "aaa"), paragraph("p2", "bbb")))
        val result = ReadingPositionResolver.resolve(position(null, "p1", 1, 0), doc)

        assertTrue(result is ResolvedPosition.Fallback)
        assertEquals("p1", (result as ResolvedPosition.Fallback).blockKey)
        assertTrue(result.adjusted)
    }
}