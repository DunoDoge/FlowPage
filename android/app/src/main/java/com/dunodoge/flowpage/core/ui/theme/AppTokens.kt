package com.dunodoge.flowpage.core.ui.theme

import androidx.compose.foundation.shape.CornerBasedShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.Typography
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.dunodoge.flowpage.core.model.AppErrorCode

/**
 * Semantic design tokens (design D03). Pages and shared components consume these semantic names
 * (surface / contentPrimary / actionPrimary / statusSuccess / ...) instead of raw colour values, so
 * the same meaning renders consistently across the collection, sync and settings destinations and in
 * both light and dark themes. Tokens are provided through [LocalAppColors] etc. by [FlowPageTheme].
 */

@Immutable
data class AppColorTokens(
    val surface: Color,
    val surfaceAlt: Color,
    val contentPrimary: Color,
    val contentSecondary: Color,
    val contentMuted: Color,
    val actionPrimary: Color,
    val onActionPrimary: Color,
    val border: Color,
    val statusSuccess: Color,
    val statusWarning: Color,
    val statusError: Color,
    val statusInfo: Color,
    val onStatus: Color,
    val overlayScrim: Color,
)

@Immutable
data class AppTypographyTokens(
    val titleLarge: TextStyle,
    val titleMedium: TextStyle,
    val bodyLarge: TextStyle,
    val bodyMedium: TextStyle,
    val labelLarge: TextStyle,
    val labelSmall: TextStyle,
)

@Immutable
data class AppSpacingTokens(
    val xxs: Dp = 2.dp,
    val xs: Dp = 4.dp,
    val sm: Dp = 8.dp,
    val md: Dp = 12.dp,
    val lg: Dp = 16.dp,
    val xl: Dp = 24.dp,
    val xxl: Dp = 32.dp,
)

@Immutable
data class AppShapeTokens(
    val small: CornerBasedShape = RoundedCornerShape(6.dp),
    val medium: CornerBasedShape = RoundedCornerShape(12.dp),
    val large: CornerBasedShape = RoundedCornerShape(12.dp),
    val pill: CornerBasedShape = RoundedCornerShape(50),
)

/** Feedback tones shared by banners, status containers and buttons (success/warning/error/info). */
enum class FeedbackKind {
    SUCCESS,
    WARNING,
    ERROR,
    INFO,
}

@Immutable
data class AppFeedbackTokens(
    val successContainer: Color,
    val onSuccessContainer: Color,
    val warningContainer: Color,
    val onWarningContainer: Color,
    val errorContainer: Color,
    val onErrorContainer: Color,
    val infoContainer: Color,
    val onInfoContainer: Color,
)

val LightAppColors = AppColorTokens(
    surface = Color(0xFFF7F6F2),
    surfaceAlt = Color(0xFFEFEDE7),
    contentPrimary = Color(0xFF121211),
    contentSecondary = Color(0xFF5A5852),
    contentMuted = Color(0xFF6B6963),
    actionPrimary = Color(0xFF121211),
    onActionPrimary = Color(0xFFF7F6F2),
    border = Color(0xFFE4E1D8),
    statusSuccess = Color(0xFF2F7D32),
    statusWarning = Color(0xFF9A6700),
    statusError = Color(0xFFA33A2E),
    statusInfo = Color(0xFF1F5F9E),
    onStatus = Color(0xFFFFFFFF),
    overlayScrim = Color(0x66000000),
)

val DarkAppColors = AppColorTokens(
    surface = Color(0xFF16130F),
    surfaceAlt = Color(0xFF211D18),
    contentPrimary = Color(0xFFF3EEE6),
    contentSecondary = Color(0xFFC7BFB4),
    contentMuted = Color(0xFF8F867B),
    actionPrimary = Color(0xFFF3EEE6),
    onActionPrimary = Color(0xFF16130F),
    border = Color(0x33F3EEE6),
    statusSuccess = Color(0xFF8BC98F),
    statusWarning = Color(0xFFE0B15C),
    statusError = Color(0xFFE08A7E),
    statusInfo = Color(0xFF9EC6F0),
    onStatus = Color(0xFF16130F),
    overlayScrim = Color(0x99000000),
)

val LightAppFeedback = AppFeedbackTokens(
    successContainer = Color(0xFFE6F1E7),
    onSuccessContainer = Color(0xFF1B5E20),
    warningContainer = Color(0xFFFBF0DA),
    onWarningContainer = Color(0xFF5C4500),
    errorContainer = Color(0xFFF9DEDC),
    onErrorContainer = Color(0xFF8C1D18),
    infoContainer = Color(0xFFE4EEF9),
    onInfoContainer = Color(0xFF123E66),
)

val DarkAppFeedback = AppFeedbackTokens(
    successContainer = Color(0xFF1E3320),
    onSuccessContainer = Color(0xFFA9D6AC),
    warningContainer = Color(0xFF352A12),
    onWarningContainer = Color(0xFFEBD19A),
    errorContainer = Color(0xFF42201D),
    onErrorContainer = Color(0xFFF2B8B5),
    infoContainer = Color(0xFF17293B),
    onInfoContainer = Color(0xFFAECBEA),
)

val AppSpacing = AppSpacingTokens()
val AppShapes = AppShapeTokens()

/**
 * Material3 [Shapes] scale consumed by [FlowPageTheme]. Material widgets resolve their corner radii
 * from this scale (text fields read `extraSmall`, chips read `small`, dialogs/cards read
 * `medium`/`large`/`extraLarge`), so mapping them here gives inputs a uniform 6dp and overlays 12dp
 * without touching each call site. It reuses the app shape tokens where the value matches, keeping a
 * single source of truth; `ModalBottomSheet` is the exception (Material does not read this scale for
 * it, so [AppBottomSheet] pins its own top-only 12dp shape).
 */
val AppMaterialShapes = Shapes().copy(
    extraSmall = AppShapes.small,
    small = RoundedCornerShape(8.dp),
    medium = AppShapes.medium,
    large = AppShapes.large,
    extraLarge = RoundedCornerShape(12.dp),
)

/**
 * Builds an [AppTypographyTokens] semantic scale from a Material3 baseline. Sizes/weights are pinned to
 * the product reference scale (titleLarge 34sp bold, body 14sp, label 13/12sp) while the remaining
 * metrics (letter-spacing, font family) are inherited from the baseline so nothing else shifts.
 */
fun appTypographyTokens(base: Typography = Typography()): AppTypographyTokens = AppTypographyTokens(
    titleLarge = base.headlineSmall.copy(fontSize = 34.sp, lineHeight = 40.sp, fontWeight = FontWeight.Bold),
    titleMedium = base.titleMedium,
    bodyLarge = base.bodyLarge.copy(fontSize = 14.sp, lineHeight = 20.sp),
    bodyMedium = base.bodyMedium.copy(fontSize = 14.sp, lineHeight = 20.sp),
    labelLarge = base.labelLarge.copy(fontSize = 13.sp, lineHeight = 18.sp),
    labelSmall = base.labelSmall.copy(fontSize = 12.sp, lineHeight = 16.sp),
)

val LocalAppColors = staticCompositionLocalOf { LightAppColors }
val LocalAppTypography = staticCompositionLocalOf { appTypographyTokens() }
val LocalAppSpacing = staticCompositionLocalOf { AppSpacing }
val LocalAppShapes = staticCompositionLocalOf { AppShapes }
val LocalAppFeedback = staticCompositionLocalOf { LightAppFeedback }

/** Convenience accessors so components read `AppTheme.colors.…` rather than the locals directly. */
object AppTheme {
    val colors: AppColorTokens
        @Composable @ReadOnlyComposable get() = LocalAppColors.current

    val typography: AppTypographyTokens
        @Composable @ReadOnlyComposable get() = LocalAppTypography.current

    val spacing: AppSpacingTokens
        @Composable @ReadOnlyComposable get() = LocalAppSpacing.current

    val shapes: AppShapeTokens
        @Composable @ReadOnlyComposable get() = LocalAppShapes.current

    val feedback: AppFeedbackTokens
        @Composable @ReadOnlyComposable get() = LocalAppFeedback.current
}

/** Maps a closed error category to its consistent feedback tone. Pure so it is unit-testable. */
fun feedbackKindFor(code: AppErrorCode): FeedbackKind = when (code) {
    AppErrorCode.CONDITION_CONFLICT,
    AppErrorCode.CANCELLED,
    AppErrorCode.IMPORT_EMPTY,
    -> FeedbackKind.INFO

    AppErrorCode.OFFLINE,
    AppErrorCode.NETWORK_INTERRUPTED,
    AppErrorCode.TIMEOUT,
    AppErrorCode.RATE_LIMITED,
    AppErrorCode.SERVICE_UNAVAILABLE,
    AppErrorCode.REMOTE_PROTOCOL_ERROR,
    AppErrorCode.UNSUPPORTED_SCHEMA,
    AppErrorCode.SNAPSHOT_MISSING,
    AppErrorCode.SNAPSHOT_CORRUPT,
    AppErrorCode.IMPORT_UNSUPPORTED,
    AppErrorCode.IMPORT_TOO_LARGE,
    AppErrorCode.IMPORT_ITEM_INVALID,
    -> FeedbackKind.WARNING

    AppErrorCode.AUTHENTICATION_FAILED,
    AppErrorCode.PERMISSION_DENIED,
    AppErrorCode.CREDENTIAL_UNAVAILABLE,
    AppErrorCode.FOLDER_NAME_CONFLICT,
    AppErrorCode.FOLDER_CYCLE,
    AppErrorCode.TAG_NAME_CONFLICT,
    AppErrorCode.LOCAL_WRITE_FAILED,
    AppErrorCode.OPERATION_ID_CONFLICT,
    AppErrorCode.EXTERNAL_APP_MISSING,
    AppErrorCode.IMPORT_STRUCTURE_INVALID,
    -> FeedbackKind.ERROR
}

/** Resolves the container/content colour for a feedback tone from the current token set. */
fun AppFeedbackTokens.containerFor(kind: FeedbackKind): Color = when (kind) {
    FeedbackKind.SUCCESS -> successContainer
    FeedbackKind.WARNING -> warningContainer
    FeedbackKind.ERROR -> errorContainer
    FeedbackKind.INFO -> infoContainer
}

fun AppFeedbackTokens.contentFor(kind: FeedbackKind): Color = when (kind) {
    FeedbackKind.SUCCESS -> onSuccessContainer
    FeedbackKind.WARNING -> onWarningContainer
    FeedbackKind.ERROR -> onErrorContainer
    FeedbackKind.INFO -> onInfoContainer
}

internal fun appColorScheme(colors: AppColorTokens, dark: Boolean): ColorScheme {
    val base = if (dark) darkColorScheme() else lightColorScheme()
    return base.copy(
        primary = colors.actionPrimary,
        onPrimary = colors.onActionPrimary,
        background = colors.surface,
        onBackground = colors.contentPrimary,
        surface = colors.surface,
        onSurface = colors.contentPrimary,
        surfaceVariant = colors.surfaceAlt,
        onSurfaceVariant = colors.contentSecondary,
        // Neutralise the remaining M3 "container" roles so chips, switches and other controls never
        // fall back to the default lavender. Secondary roles mirror the ink/surface-alt family.
        secondary = colors.contentSecondary,
        onSecondary = colors.surface,
        secondaryContainer = colors.surfaceAlt,
        onSecondaryContainer = colors.contentPrimary,
        surfaceContainer = colors.surfaceAlt,
        surfaceContainerHigh = colors.surfaceAlt,
        surfaceContainerHighest = colors.surfaceAlt,
        outline = colors.border,
        error = colors.statusError,
        onError = colors.onStatus,
    )
}