package com.dunodoge.flowpage.feature.reader.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.dunodoge.flowpage.core.model.ArticleBlock
import com.dunodoge.flowpage.core.model.ImageContent
import com.dunodoge.flowpage.core.model.TextContent
import com.dunodoge.flowpage.core.ui.theme.AppTheme
import com.dunodoge.flowpage.feature.reader.LocalReaderPalette
import com.dunodoge.flowpage.feature.reader.ReaderTextMetrics
import com.dunodoge.flowpage.feature.reader.readerScaled

/**
 * Block renderers for the reader (tasks 7.4 / 7.6 / design D14, matrix R01 / R06 / R07 / R17).
 *
 * Every block is its own composable rendered inside the caller's `LazyColumn`, so no single oversized
 * `Text` is built and nothing is truncated to a preview length. Text blocks wrap their text in a
 * [SelectionContainer]; media blocks ([ImageBlock] / [VideoBlock]) contain no selectable text and expose
 * NO open/play/viewer action (§8 owns those) — they only show the information already in the snapshot
 * (alt text, platform, title, duration) with a stable placeholder (R17 / R27).
 *
 * [metrics] applies the reader's font scale / line spacing on top of the semantic typography tokens, and
 * the article colour set comes from [LocalReaderPalette] so the reading theme is independent of the app
 * chrome (R07). Both are display-only and never touch the snapshot content.
 */
@Composable
fun ReaderBlock(
    block: ArticleBlock,
    metrics: ReaderTextMetrics,
    modifier: Modifier = Modifier,
) {
    when (block) {
        is ArticleBlock.Heading -> HeadingBlock(block, metrics, modifier)
        is ArticleBlock.Paragraph -> ParagraphBlock(block, metrics, modifier)
        is ArticleBlock.ListBlock -> ListBlockView(block, metrics, modifier)
        is ArticleBlock.Quote -> QuoteBlock(block, metrics, modifier)
        is ArticleBlock.Image -> ImageBlock(block, modifier)
        is ArticleBlock.Video -> VideoBlock(block, modifier)
        is ArticleBlock.Unknown -> UnknownBlock(block, metrics, modifier)
    }
}

@Composable
private fun HeadingBlock(block: ArticleBlock.Heading, metrics: ReaderTextMetrics, modifier: Modifier) {
    SelectableText(
        content = block.content,
        style = headingStyle(block.level).readerScaled(metrics),
        color = LocalReaderPalette.current.contentPrimary,
        // Expose the block as a heading so screen readers can jump between sections in content order.
        modifier = modifier.semantics { heading() }.testTag("reader.block.${block.blockKey}"),
    )
}

@Composable
private fun ParagraphBlock(block: ArticleBlock.Paragraph, metrics: ReaderTextMetrics, modifier: Modifier) {
    SelectableText(
        content = block.content,
        style = AppTheme.typography.bodyLarge.readerScaled(metrics),
        color = LocalReaderPalette.current.contentPrimary,
        modifier = modifier.testTag("reader.block.${block.blockKey}"),
    )
}

@Composable
private fun ListBlockView(block: ArticleBlock.ListBlock, metrics: ReaderTextMetrics, modifier: Modifier) {
    val palette = LocalReaderPalette.current
    val itemStyle = AppTheme.typography.bodyLarge.readerScaled(metrics)
    SelectionContainer {
        Column(
            modifier = modifier.testTag("reader.block.${block.blockKey}"),
            verticalArrangement = Arrangement.spacedBy(AppTheme.spacing.xs),
        ) {
            block.items.forEachIndexed { index, item ->
                Row {
                    Text(
                        text = if (block.ordered) "${index + 1}." else "•",
                        style = itemStyle,
                        color = palette.contentSecondary,
                        modifier = Modifier.width(24.dp),
                    )
                    Text(
                        text = annotated(item, palette.link),
                        style = itemStyle,
                        color = palette.contentPrimary,
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }
    }
}

@Composable
private fun QuoteBlock(block: ArticleBlock.Quote, metrics: ReaderTextMetrics, modifier: Modifier) {
    val palette = LocalReaderPalette.current
    Row(
        modifier = modifier.height(IntrinsicSize.Min).testTag("reader.block.${block.blockKey}"),
        horizontalArrangement = Arrangement.spacedBy(AppTheme.spacing.md),
    ) {
        Box(
            modifier = Modifier
                .width(3.dp)
                .fillMaxHeight()
                .background(palette.border),
        )
        SelectionContainer {
            Text(
                text = annotated(block.content, palette.link),
                style = AppTheme.typography.bodyLarge.readerScaled(metrics).copy(fontStyle = FontStyle.Italic),
                color = palette.contentSecondary,
                modifier = Modifier.weight(1f),
            )
        }
    }
}

@Composable
private fun ImageBlock(block: ArticleBlock.Image, modifier: Modifier) {
    val palette = LocalReaderPalette.current
    val image = block.image
    val ratio = aspectRatioOf(image)
    val description = image.altText?.takeIf { it.isNotBlank() } ?: "图片占位"
    Box(
        modifier = modifier
            .fillMaxWidth()
            .aspectRatio(ratio)
            .clip(AppTheme.shapes.medium)
            .background(palette.surfaceAlt)
            .border(1.dp, palette.border, AppTheme.shapes.medium)
            // A readable image description (alt text or a placeholder label) for screen readers.
            .semantics {
                this.contentDescription = description
                role = Role.Image
            }
            .testTag("reader.image.${block.blockKey}"),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = description,
            style = AppTheme.typography.labelSmall,
            color = palette.contentMuted,
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(AppTheme.spacing.md),
        )
    }
}

@Composable
private fun VideoBlock(block: ArticleBlock.Video, modifier: Modifier) {
    val palette = LocalReaderPalette.current
    val video = block.video
    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(AppTheme.shapes.medium)
            .background(palette.surfaceAlt)
            // A readable video-card description; there is no play action yet (§8), so the role is media.
            .semantics {
                this.contentDescription = videoDescription(video)
                role = Role.Image
            }
            .testTag("reader.video.${block.blockKey}"),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(16f / 9f)
                .background(palette.border),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = "视频封面",
                style = AppTheme.typography.labelSmall,
                color = palette.contentMuted,
            )
        }
        Column(
            modifier = Modifier.padding(AppTheme.spacing.md),
            verticalArrangement = Arrangement.spacedBy(AppTheme.spacing.xs),
        ) {
            video.platform?.takeIf { it.isNotBlank() }?.let {
                Text(
                    text = it,
                    style = AppTheme.typography.labelSmall,
                    color = palette.contentSecondary,
                )
            }
            video.title?.takeIf { it.isNotBlank() }?.let {
                Text(
                    text = it,
                    style = AppTheme.typography.bodyMedium,
                    color = palette.contentPrimary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            video.durationText?.takeIf { it.isNotBlank() }?.let {
                Text(
                    text = it,
                    style = AppTheme.typography.labelSmall,
                    color = palette.contentMuted,
                )
            }
        }
    }
}

@Composable
private fun UnknownBlock(block: ArticleBlock.Unknown, metrics: ReaderTextMetrics, modifier: Modifier) {
    val fallback = block.fallbackText?.takeIf { it.isNotBlank() } ?: return
    SelectableText(
        content = TextContent(fallback),
        style = AppTheme.typography.bodyMedium.readerScaled(metrics),
        color = LocalReaderPalette.current.contentSecondary,
        modifier = modifier.testTag("reader.block.${block.blockKey}"),
    )
}

@Composable
private fun SelectableText(
    content: TextContent,
    style: TextStyle,
    color: Color,
    modifier: Modifier = Modifier,
) {
    val linkColor = LocalReaderPalette.current.link
    SelectionContainer {
        Text(
            text = annotated(content, linkColor),
            style = style,
            color = color,
            modifier = modifier,
        )
    }
}

/**
 * Builds an [AnnotatedString] that carries the block's link intervals as styled spans plus a `reader-link`
 * annotation holding the target. §8 wires the actual open action; here no click is attached so the reader
 * never shows a fake link button (R27).
 */
@Composable
private fun annotated(content: TextContent, linkColor: Color): AnnotatedString = remember(content, linkColor) {
    buildAnnotatedString {
        append(content.text)
        content.validLinks().forEach { link ->
            // Colour only, no underline: the open action is wired in §8, so no affordance that implies a
            // tappable link is shown yet (R27). The `reader-link` annotation carries the target.
            addStyle(SpanStyle(color = linkColor), link.start, link.endExclusive)
            addStringAnnotation(
                tag = "reader-link",
                annotation = link.target,
                start = link.start,
                end = link.endExclusive,
            )
        }
    }
}

@Composable
private fun headingStyle(level: Int): TextStyle = when {
    level <= 1 -> AppTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold)
    level == 2 -> AppTheme.typography.bodyLarge.copy(fontWeight = FontWeight.SemiBold)
    else -> AppTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold)
}

/** Screen-reader description of a video card built only from the snapshot's own fields. */
private fun videoDescription(video: com.dunodoge.flowpage.core.model.VideoContent): String {
    val parts = buildList {
        add("视频")
        video.platform?.takeIf { it.isNotBlank() }?.let { add(it) }
        video.title?.takeIf { it.isNotBlank() }?.let { add(it) }
        video.durationText?.takeIf { it.isNotBlank() }?.let { add(it) }
    }
    return parts.joinToString(" ")
}

/** Stable aspect ratio for an image placeholder: real dimensions when known, else 16:9. */
private fun aspectRatioOf(image: ImageContent): Float {
    val width = image.width
    val height = image.height
    return if (width != null && height != null && width > 0 && height > 0) {
        width.toFloat() / height.toFloat()
    } else {
        16f / 9f
    }
}