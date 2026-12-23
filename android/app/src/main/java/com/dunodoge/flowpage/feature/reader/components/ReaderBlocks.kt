package com.dunodoge.flowpage.feature.reader.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import com.dunodoge.flowpage.core.contracts.ExternalContentTarget
import com.dunodoge.flowpage.core.contracts.ExternalTargetPolicy
import com.dunodoge.flowpage.core.media.VideoOpenPolicy
import com.dunodoge.flowpage.core.contracts.ImageRepository
import com.dunodoge.flowpage.core.contracts.MediaErrorKind
import com.dunodoge.flowpage.core.contracts.ReaderImageRequest
import com.dunodoge.flowpage.core.contracts.ReaderImageState
import com.dunodoge.flowpage.core.model.ArticleBlock
import com.dunodoge.flowpage.core.model.BookmarkId
import com.dunodoge.flowpage.core.model.ImageContent
import com.dunodoge.flowpage.core.model.ImageId
import com.dunodoge.flowpage.core.model.TextContent
import com.dunodoge.flowpage.core.model.VideoContent
import com.dunodoge.flowpage.core.ui.component.AppTextButton
import com.dunodoge.flowpage.core.ui.theme.AppTheme
import com.dunodoge.flowpage.feature.reader.LocalReaderPalette
import com.dunodoge.flowpage.feature.reader.ReaderTextMetrics
import com.dunodoge.flowpage.feature.reader.readerScaled
import java.io.File

/**
 * Block renderers for the reader (tasks 7.4 / 7.6 / 8.1 / design D14 / D16, matrix R01 / R06 / R07 /
 * R12-R17).
 *
 * Every block is its own composable rendered inside the caller's `LazyColumn`, so no single oversized
 * `Text` is built and nothing is truncated to a preview length. Text blocks wrap their text in a
 * [SelectionContainer]; media blocks ([ImageBlock] / [VideoBlock]) contain no selectable text. Images now
 * actually load — but only when the block is visible AND the reading image switch is on — through the
 * [ImageRepository]; when no repository is wired (pure UI tests) or the block is off-screen they keep the
 * static placeholder and issue no request (R12/R15). Video still exposes no play action (§8.2/8.5).
 */
@Composable
fun ReaderBlock(
    block: ArticleBlock,
    metrics: ReaderTextMetrics,
    modifier: Modifier = Modifier,
    imageRepository: ImageRepository? = null,
    imageVisible: Boolean = false,
    ownerBookmarkId: BookmarkId? = null,
    onRetryImage: (ImageId) -> Unit = {},
    onOpenImage: (ImageId) -> Unit = {},
    onOpenVideo: (VideoContent) -> Unit = {},
    onOpenLink: (String) -> Unit = {},
) {
    when (block) {
        is ArticleBlock.Heading -> HeadingBlock(block, metrics, modifier, onOpenLink)
        is ArticleBlock.Paragraph -> ParagraphBlock(block, metrics, modifier, onOpenLink)
        is ArticleBlock.ListBlock -> ListBlockView(block, metrics, modifier, onOpenLink)
        is ArticleBlock.Quote -> QuoteBlock(block, metrics, modifier, onOpenLink)
        is ArticleBlock.Image -> ImageBlock(
            block = block,
            modifier = modifier,
            imageRepository = imageRepository,
            imageVisible = imageVisible,
            ownerBookmarkId = ownerBookmarkId,
            onRetryImage = onRetryImage,
            onOpenImage = onOpenImage,
        )
        is ArticleBlock.Video -> VideoBlock(block, modifier, onOpenVideo)
        is ArticleBlock.Unknown -> UnknownBlock(block, metrics, modifier, onOpenLink)
    }
}

@Composable
private fun HeadingBlock(
    block: ArticleBlock.Heading,
    metrics: ReaderTextMetrics,
    modifier: Modifier,
    onOpenLink: (String) -> Unit,
) {
    SelectableText(
        content = block.content,
        style = headingStyle(block.level).readerScaled(metrics),
        color = LocalReaderPalette.current.contentPrimary,
        // Expose the block as a heading so screen readers can jump between sections in content order.
        modifier = modifier.semantics { heading() }.testTag("reader.block.${block.blockKey}"),
        onLinkClick = onOpenLink,
    )
}

@Composable
private fun ParagraphBlock(
    block: ArticleBlock.Paragraph,
    metrics: ReaderTextMetrics,
    modifier: Modifier,
    onOpenLink: (String) -> Unit,
) {
    SelectableText(
        content = block.content,
        style = AppTheme.typography.bodyLarge.readerScaled(metrics),
        color = LocalReaderPalette.current.contentPrimary,
        modifier = modifier.testTag("reader.block.${block.blockKey}"),
        onLinkClick = onOpenLink,
    )
}

@Composable
private fun ListBlockView(
    block: ArticleBlock.ListBlock,
    metrics: ReaderTextMetrics,
    modifier: Modifier,
    onOpenLink: (String) -> Unit,
) {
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
                    LinkText(
                        text = annotated(item, palette.link),
                        style = itemStyle,
                        color = palette.contentPrimary,
                        modifier = Modifier.weight(1f),
                        onLinkClick = onOpenLink,
                    )
                }
            }
        }
    }
}

@Composable
private fun QuoteBlock(
    block: ArticleBlock.Quote,
    metrics: ReaderTextMetrics,
    modifier: Modifier,
    onOpenLink: (String) -> Unit,
) {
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
            LinkText(
                text = annotated(block.content, palette.link),
                style = AppTheme.typography.bodyLarge.readerScaled(metrics).copy(fontStyle = FontStyle.Italic),
                color = palette.contentSecondary,
                modifier = Modifier.weight(1f),
                onLinkClick = onOpenLink,
            )
        }
    }
}

@Composable
private fun ImageBlock(
    block: ArticleBlock.Image,
    modifier: Modifier,
    imageRepository: ImageRepository?,
    imageVisible: Boolean,
    ownerBookmarkId: BookmarkId?,
    onRetryImage: (ImageId) -> Unit,
    onOpenImage: (ImageId) -> Unit,
) {
    val image = block.image
    // No repository (pure in-memory UI test) or the block is off-screen: static placeholder, no request.
    // Only a visible block may subscribe, which is exactly what forbids whole-article preload (R12).
    if (imageRepository == null || ownerBookmarkId == null || !imageVisible) {
        ImageStatusPlaceholder(image, block.blockKey, staticLabel(image), modifier)
        return
    }
    val request = remember(image.imageId, image.url, ownerBookmarkId) {
        ReaderImageRequest(imageId = image.imageId, url = image.url, ownerBookmarkId = ownerBookmarkId)
    }
    val state by imageRepository.observeImage(request)
        .collectAsState(initial = ReaderImageState.Loading(image.imageId))
    when (val current = state) {
        is ReaderImageState.Cached -> CachedImage(
            state = current,
            image = image,
            blockKey = block.blockKey,
            modifier = modifier,
            // Only a Cached + visible image (state here) is openable; Hidden/failure never open (R14/R15).
            onClick = { onOpenImage(image.imageId) },
        )
        is ReaderImageState.Loading -> ImageStatusPlaceholder(image, block.blockKey, "正在加载图片…", modifier)
        is ReaderImageState.Hidden -> ImageStatusPlaceholder(image, block.blockKey, "图片已隐藏", modifier)
        is ReaderImageState.Unavailable -> ImageFailurePlaceholder(
            image = image,
            blockKey = block.blockKey,
            label = failureLabel(current.kind),
            onRetry = { onRetryImage(image.imageId) },
            modifier = modifier,
        )
    }
}

@Composable
private fun CachedImage(
    state: ReaderImageState.Cached,
    image: ImageContent,
    blockKey: String,
    modifier: Modifier,
    onClick: (() -> Unit)?,
) {
    val description = image.altText?.takeIf { it.isNotBlank() } ?: "图片"
    ImageFrame(
        image = image,
        blockKey = blockKey,
        modifier = if (onClick != null) {
            modifier.clickable(role = Role.Button, onClick = onClick)
        } else {
            modifier
        },
        description = description,
    ) {
        AsyncImage(
            model = File(state.localPath),
            contentDescription = description,
            modifier = Modifier.fillMaxSize(),
        )
    }
}

@Composable
private fun ImageStatusPlaceholder(
    image: ImageContent,
    blockKey: String,
    label: String,
    modifier: Modifier,
) {
    val description = image.altText?.takeIf { it.isNotBlank() } ?: "图片占位"
    ImageFrame(image = image, blockKey = blockKey, modifier = modifier, description = description) {
        Text(
            text = label,
            style = AppTheme.typography.labelSmall,
            color = LocalReaderPalette.current.contentMuted,
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(AppTheme.spacing.md),
        )
    }
}

@Composable
private fun ImageFailurePlaceholder(
    image: ImageContent,
    blockKey: String,
    label: String,
    onRetry: () -> Unit,
    modifier: Modifier,
) {
    val description = image.altText?.takeIf { it.isNotBlank() } ?: "图片占位"
    ImageFrame(image = image, blockKey = blockKey, modifier = modifier, description = description) {
        Column(
            verticalArrangement = Arrangement.spacedBy(AppTheme.spacing.xs),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(
                text = label,
                style = AppTheme.typography.labelSmall,
                color = LocalReaderPalette.current.contentMuted,
                textAlign = TextAlign.Center,
            )
            // Single-image retry only: never an endless automatic loop (R14).
            AppTextButton(
                text = "重试",
                onClick = onRetry,
                modifier = Modifier.testTag("reader.image.retry.$blockKey"),
            )
        }
    }
}

/** Frames every image state with the same stable aspect ratio so loading never shifts text (R13/R14). */
@Composable
private fun ImageFrame(
    image: ImageContent,
    blockKey: String,
    modifier: Modifier,
    description: String,
    content: @Composable BoxScope.() -> Unit,
) {
    val palette = LocalReaderPalette.current
    Box(
        modifier = modifier
            .fillMaxWidth()
            .aspectRatio(aspectRatioOf(image))
            .clip(AppTheme.shapes.medium)
            .background(palette.surfaceAlt)
            .border(1.dp, palette.border, AppTheme.shapes.medium)
            .semantics {
                this.contentDescription = description
                role = Role.Image
            }
            .testTag("reader.image.$blockKey"),
        contentAlignment = Alignment.Center,
        content = content,
    )
}

private fun staticLabel(image: ImageContent): String =
    image.altText?.takeIf { it.isNotBlank() } ?: "图片占位"

private fun failureLabel(kind: MediaErrorKind): String = when (kind) {
    MediaErrorKind.OFFLINE -> "离线，图片未加载"
    MediaErrorKind.DECODE_FAILED -> "图片无法显示"
    MediaErrorKind.NOT_FOUND -> "图片不存在"
}

@Composable
private fun VideoBlock(
    block: ArticleBlock.Video,
    modifier: Modifier,
    onOpenVideo: (VideoContent) -> Unit,
) {
    val palette = LocalReaderPalette.current
    val video = block.video
    // Only a verified/playable target shows a play action; an unverified source never gets a fake player (R27).
    val target = remember(video) { VideoOpenPolicy.resolve(video) }
    val playable = ExternalTargetPolicy.isActionable(target)
    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(AppTheme.shapes.medium)
            .background(palette.surfaceAlt)
            // A readable video-card description; the play action below only exists for a verified target.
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
                Text(it, style = AppTheme.typography.labelSmall, color = palette.contentSecondary)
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
                Text(it, style = AppTheme.typography.labelSmall, color = palette.contentMuted)
            }
            if (playable) {
                BlockActionButton(
                    label = "播放",
                    description = "播放视频",
                    tag = "reader.video.play.${block.blockKey}",
                    onClick = { onOpenVideo(video) },
                )
            }
        }
    }
}

/** Guaranteed 48dp readable action on a media card; opens the temporary external layer (R25). */
@Composable
private fun BlockActionButton(
    label: String,
    description: String,
    tag: String,
    onClick: () -> Unit,
) {
    val palette = LocalReaderPalette.current
    Box(
        modifier = Modifier
            .sizeIn(minWidth = 48.dp, minHeight = 48.dp)
            .clickable(role = Role.Button, onClick = onClick)
            .semantics {
                contentDescription = description
                role = Role.Button
            }
            .padding(horizontal = AppTheme.spacing.md, vertical = AppTheme.spacing.sm)
            .testTag(tag),
        contentAlignment = Alignment.Center,
    ) {
        Text(text = label, style = AppTheme.typography.labelLarge, color = palette.contentPrimary)
    }
}

@Composable
private fun UnknownBlock(
    block: ArticleBlock.Unknown,
    metrics: ReaderTextMetrics,
    modifier: Modifier,
    onOpenLink: (String) -> Unit,
) {
    val fallback = block.fallbackText?.takeIf { it.isNotBlank() } ?: return
    SelectableText(
        content = TextContent(fallback),
        style = AppTheme.typography.bodyMedium.readerScaled(metrics),
        color = LocalReaderPalette.current.contentSecondary,
        modifier = modifier.testTag("reader.block.${block.blockKey}"),
        onLinkClick = onOpenLink,
    )
}

@Composable
private fun SelectableText(
    content: TextContent,
    style: TextStyle,
    color: Color,
    modifier: Modifier = Modifier,
    onLinkClick: ((String) -> Unit)? = null,
) {
    val linkColor = LocalReaderPalette.current.link
    val text = annotated(content, linkColor)
    SelectionContainer {
        LinkText(text = text, style = style, color = color, modifier = modifier, onLinkClick = onLinkClick)
    }
}

/**
 * A text node that keeps the block's link intervals tappable: a tap resolves the tapped offset through the
 * link annotation and reports the target, which opens the in-app temporary layer (R22). Without a handler
 * the text stays a plain selectable paragraph.
 */
@Composable
private fun LinkText(
    text: AnnotatedString,
    style: TextStyle,
    color: Color,
    modifier: Modifier = Modifier,
    onLinkClick: ((String) -> Unit)? = null,
) {
    var layout by remember { mutableStateOf<TextLayoutResult?>(null) }
    val tapModifier = if (onLinkClick == null) {
        modifier
    } else {
        modifier
            .pointerInput(text) {
                detectTapGestures { position ->
                    val result = layout ?: return@detectTapGestures
                    val offset = result.getOffsetForPosition(position)
                    text.getStringAnnotations(LINK_TAG, offset, offset)
                        .firstOrNull()
                        ?.let { annotation -> onLinkClick(annotation.item) }
                }
            }
    }
    Text(
        text = text,
        style = style,
        color = color,
        modifier = tapModifier,
        onTextLayout = { layout = it },
    )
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
            addStyle(SpanStyle(color = linkColor), link.start, link.endExclusive)
            addStringAnnotation(
                tag = LINK_TAG,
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
private fun videoDescription(video: VideoContent): String {
    val parts = buildList {
        add("视频")
        video.platform?.takeIf { it.isNotBlank() }?.let { add(it) }
        video.title?.takeIf { it.isNotBlank() }?.let { add(it) }
        video.durationText?.takeIf { it.isNotBlank() }?.let { add(it) }
    }
    return parts.joinToString(" ")
}

private const val LINK_TAG = "reader-link"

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