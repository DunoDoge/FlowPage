package com.dunodoge.flowpage.perf

import com.dunodoge.flowpage.core.model.ArticleBlock
import com.dunodoge.flowpage.core.model.BookmarkId
import com.dunodoge.flowpage.core.model.ImageContent
import com.dunodoge.flowpage.core.model.ImageId
import com.dunodoge.flowpage.core.model.SnapshotDocument
import com.dunodoge.flowpage.core.model.SnapshotId
import com.dunodoge.flowpage.core.model.TextContent
import com.dunodoge.flowpage.core.model.TextLink
import com.dunodoge.flowpage.core.model.VideoContent
import com.dunodoge.flowpage.core.model.VideoId
import java.util.Locale

/**
 * Deterministic single-article reader dataset of 1000 ordered blocks (tasks §12.1 / matrix R26).
 *
 * One structured [SnapshotDocument] with a fixed, reproducible block sequence: text blocks
 * (heading/paragraph/list/quote) plus image and video media blocks. Block keys are `blk-0000` …
 * `blk-0999`, so block order and lazy-render anchors are verifiable. Media counts are fixed by a
 * modular rule: an image every 25th block (remainder 12) and a video every 100th block (remainder 50).
 *
 * Pure Kotlin: `core.model` carries no Android dependency, so the fixture drives both JVM block tests
 * and the instrumented reader first-screen/scroll tests.
 */
object ReaderDataset {

    const val DATASET_ID = "reader-blocks-1000"
    const val VERSION = 1

    const val TOTAL_BLOCKS = 1000
    const val BOOKMARK_ID = "RB-0001"
    const val SNAPSHOT_ID = "RS-0001"
    const val CONTENT_HASH = "perf-reader-1000-content-hash"

    const val IMAGE_MODULUS = 25
    const val IMAGE_REMAINDER = 12
    const val VIDEO_MODULUS = 100
    const val VIDEO_REMAINDER = 50

    fun document(): SnapshotDocument = SnapshotDocument(
        schemaVersion = SnapshotDocument.CURRENT_SCHEMA_VERSION,
        snapshotId = SnapshotId(SNAPSHOT_ID),
        bookmarkId = BookmarkId(BOOKMARK_ID),
        contentHash = CONTENT_HASH,
        title = "性能长文 $TOTAL_BLOCKS 块",
        blocks = (0 until TOTAL_BLOCKS).map { block(it) },
    )

    fun blockKeys(): List<String> = (0 until TOTAL_BLOCKS).map { key(it) }

    fun imageCount(): Int = (0 until TOTAL_BLOCKS).count { isImage(it) }

    fun videoCount(): Int = (0 until TOTAL_BLOCKS).count { isVideo(it) }

    fun textCount(): Int = TOTAL_BLOCKS - imageCount() - videoCount()

    private fun isVideo(i: Int): Boolean = i % VIDEO_MODULUS == VIDEO_REMAINDER

    private fun isImage(i: Int): Boolean = !isVideo(i) && i % IMAGE_MODULUS == IMAGE_REMAINDER

    private fun key(i: Int): String = String.format(Locale.ROOT, "blk-%04d", i)

    private fun index(i: Int): String = String.format(Locale.ROOT, "%04d", i)

    private fun block(i: Int): ArticleBlock {
        val k = key(i)
        val idx = index(i)
        return when {
            isVideo(i) -> ArticleBlock.Video(
                blockKey = k,
                video = VideoContent(
                    videoId = VideoId("V-$idx"),
                    playPageUrl = "https://example.com/video/$idx",
                    platform = "example",
                    coverUrl = "https://example.com/cover/$idx.jpg",
                    title = "Video $idx",
                    durationText = "1:23",
                    description = "Video description $idx",
                ),
            )
            isImage(i) -> ArticleBlock.Image(
                blockKey = k,
                image = ImageContent(
                    imageId = ImageId("I-$idx"),
                    url = "https://example.com/image/$idx.jpg",
                    altText = "Image $idx",
                    width = 1200,
                    height = 800,
                ),
            )
            else -> textBlock(i, k, idx)
        }
    }

    private fun textBlock(i: Int, k: String, idx: String): ArticleBlock = when (i % 4) {
        0 -> ArticleBlock.Heading(
            blockKey = k,
            level = if (i % 8 == 0) 2 else 3,
            content = TextContent("Heading $idx"),
        )
        1 -> {
            val body = "Paragraph $idx body with link"
            ArticleBlock.Paragraph(
                blockKey = k,
                content = TextContent(
                    text = body,
                    links = listOf(TextLink(0, "Paragraph".length, "https://example.com/link/$idx")),
                ),
            )
        }
        2 -> ArticleBlock.ListBlock(
            blockKey = k,
            ordered = i % 2 == 0,
            items = listOf(TextContent("item a $idx"), TextContent("item b $idx")),
        )
        else -> ArticleBlock.Quote(blockKey = k, content = TextContent("Quote $idx"))
    }
}