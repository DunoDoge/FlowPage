package com.dunodoge.flowpage.feature.reader

import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.isSpecified
import com.dunodoge.flowpage.core.model.ReaderTheme
import com.dunodoge.flowpage.core.model.ReadingSettings

/**
 * In-article reading appearance (task 7.6 / R07), independent of the app's light/dark display theme.
 *
 * [ReaderPalette] is the article's own colour set (page background, body ink, muted ink, media
 * placeholder), so switching the reading theme does not flip the whole app chrome. [ReaderTextMetrics]
 * carries the text scale, applied on top of the semantic typography tokens by [readerScaled].
 */
@Immutable
data class ReaderPalette(
    val background: Color,
    val surfaceAlt: Color,
    val contentPrimary: Color,
    val contentSecondary: Color,
    val contentMuted: Color,
    val border: Color,
    val link: Color,
)

val LightReaderPalette = ReaderPalette(
    background = Color(0xFFF7F6F2),
    surfaceAlt = Color(0xFFEFEDE7),
    contentPrimary = Color(0xFF121211),
    contentSecondary = Color(0xFF5A5852),
    contentMuted = Color(0xFF6B6963),
    border = Color(0xFFE4E1D8),
    link = Color(0xFF1F5F9E),
)

val SepiaReaderPalette = ReaderPalette(
    background = Color(0xFFF4ECD8),
    surfaceAlt = Color(0xFFE9DFC7),
    contentPrimary = Color(0xFF3B2F1E),
    contentSecondary = Color(0xFF6B5B43),
    contentMuted = Color(0xFF857660),
    border = Color(0xFFD8C9A8),
    link = Color(0xFF8A5A12),
)

val DarkReaderPalette = ReaderPalette(
    background = Color(0xFF16130F),
    surfaceAlt = Color(0xFF211D18),
    contentPrimary = Color(0xFFF3EEE6),
    contentSecondary = Color(0xFFC7BFB4),
    contentMuted = Color(0xFF8F867B),
    border = Color(0xFF3A342C),
    link = Color(0xFF9EC6F0),
)

fun paletteFor(theme: ReaderTheme): ReaderPalette = when (theme) {
    ReaderTheme.LIGHT -> LightReaderPalette
    ReaderTheme.SEPIA -> SepiaReaderPalette
    ReaderTheme.DARK -> DarkReaderPalette
}

val LocalReaderPalette = staticCompositionLocalOf { LightReaderPalette }

/** Text scale of the current reading preferences (1.0 = the semantic token size). */
@Immutable
data class ReaderTextMetrics(
    val fontScale: Float = 1f,
    val lineSpacing: Float = 1f,
) {
    companion object {
        fun of(settings: ReadingSettings): ReaderTextMetrics =
            ReaderTextMetrics(fontScale = settings.fontScale, lineSpacing = settings.lineSpacing)
    }
}

/**
 * Applies the reading metrics to a semantic token style: the font size is multiplied by the font scale
 * and the line height by both scales so the chosen line spacing is preserved regardless of text size.
 */
fun TextStyle.readerScaled(metrics: ReaderTextMetrics): TextStyle {
    val scaledSize = if (fontSize.isSpecified) fontSize * metrics.fontScale else fontSize
    val scaledLineHeight = if (lineHeight.isSpecified) {
        lineHeight * (metrics.fontScale * metrics.lineSpacing)
    } else {
        lineHeight
    }
    return copy(fontSize = scaledSize, lineHeight = scaledLineHeight)
}