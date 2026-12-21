package com.dunodoge.flowpage.core.model

/**
 * Versioned, structured article snapshot (design D13 / 4.3).
 *
 * A [SnapshotDocument] only ever represents a COMPLETE, integrity-verified article: the parser reads
 * bounded input, verifies the content hash / structure / supported major version, and returns this
 * type only when the whole document is valid. Truncated, corrupt or unknown-major snapshots surface as
 * a reader "unavailable" state, never as a partial prefix masquerading as the full text.
 *
 * [schemaVersion], [snapshotId] and [contentHash] are the mandatory snapshot identity; there is no
 * constructor without them. Blocks preserve document order and carry a stable [ArticleBlock.blockKey]
 * used for lazy rendering and reading anchors.
 */
data class SnapshotDocument(
    val schemaVersion: Int,
    val snapshotId: SnapshotId,
    val bookmarkId: BookmarkId,
    val contentHash: String,
    val title: String?,
    val blocks: List<ArticleBlock>,
) {
    init {
        require(schemaVersion > 0) { "SnapshotDocument.schemaVersion must be positive" }
        require(contentHash.isNotBlank()) { "SnapshotDocument.contentHash must not be blank" }
    }

    val textBlockCount: Int get() = blocks.count { ArticleText.of(it) != null }
    val mediaBlockCount: Int get() = blocks.count { ArticleText.isMedia(it) }

    companion object {
        /** Current supported snapshot major version (B-05 / D13). */
        const val CURRENT_SCHEMA_VERSION: Int = 1
    }
}

/**
 * Ordered, typed content block (design 4.3). Media blocks ([Image]/[Video]) carry only media fields;
 * their addresses, alt text, cover, title, duration and description MUST NOT enter character counts,
 * summaries, text selection, body search indexing or truncation budgets. [Unknown] safely degrades:
 * its [Unknown.fallbackText] is shown/indexed as text when verifiable, otherwise the block is ignored
 * without disturbing the order of the remaining blocks.
 */
sealed interface ArticleBlock {

    val blockKey: String

    data class Heading(
        override val blockKey: String,
        val level: Int,
        val content: TextContent,
    ) : ArticleBlock

    data class Paragraph(
        override val blockKey: String,
        val content: TextContent,
    ) : ArticleBlock

    data class ListBlock(
        override val blockKey: String,
        val ordered: Boolean,
        val items: List<TextContent>,
    ) : ArticleBlock

    data class Quote(
        override val blockKey: String,
        val content: TextContent,
    ) : ArticleBlock

    data class Image(
        override val blockKey: String,
        val image: ImageContent,
    ) : ArticleBlock

    data class Video(
        override val blockKey: String,
        val video: VideoContent,
    ) : ArticleBlock

    data class Unknown(
        override val blockKey: String,
        val fallbackText: String?,
    ) : ArticleBlock
}

/** Text plus link intervals (codepoint boundaries). Invalid links are ignored, text is kept. */
data class TextContent(
    val text: String,
    val links: List<TextLink> = emptyList(),
) {
    /** Only links whose range lies within [text] (0 <= start < endExclusive <= text.length). */
    fun validLinks(): List<TextLink> =
        links.filter { it.start >= 0 && it.endExclusive > it.start && it.endExclusive <= text.length }
}

/** A link interval inside a [TextContent]; ranges are codepoint-exclusive at [endExclusive]. */
data class TextLink(
    val start: Int,
    val endExclusive: Int,
    val target: String,
)

/** Image media block fields — none of these are text semantics. */
data class ImageContent(
    val imageId: ImageId,
    val url: String,
    val altText: String?,
    val width: Int?,
    val height: Int?,
)

/** Video media block fields — none of these are text semantics. Only [playPageUrl] enables playback. */
data class VideoContent(
    val videoId: VideoId,
    val playPageUrl: String?,
    val platform: String?,
    val coverUrl: String?,
    val title: String?,
    val durationText: String?,
    val description: String?,
)

/**
 * Pure text-semantics projection of blocks (design D13 / R17). Media blocks return null so they never
 * contribute to character counts, summaries, copies or body indexing; unknown blocks contribute their
 * verifiable fallback text only.
 */
object ArticleText {

    fun isMedia(block: ArticleBlock): Boolean =
        block is ArticleBlock.Image || block is ArticleBlock.Video

    fun of(block: ArticleBlock): String? = when (block) {
        is ArticleBlock.Heading -> block.content.text
        is ArticleBlock.Paragraph -> block.content.text
        is ArticleBlock.ListBlock -> block.items.joinToString("\n") { it.text }
        is ArticleBlock.Quote -> block.content.text
        is ArticleBlock.Image -> null
        is ArticleBlock.Video -> null
        is ArticleBlock.Unknown -> block.fallbackText
    }

    /** Concatenated text-only body of a whole document; media blocks are excluded. */
    fun bodyOf(document: SnapshotDocument): String =
        document.blocks.mapNotNull { of(it) }.filter { it.isNotEmpty() }.joinToString("\n")
}