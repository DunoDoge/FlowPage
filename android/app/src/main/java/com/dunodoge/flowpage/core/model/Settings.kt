package com.dunodoge.flowpage.core.model

/**
 * Local device settings (design 3.2 / B-02).
 *
 * LOCAL-ONLY: DataStore is the single source of device preferences; Room is the single source of
 * entities, relations and sync state; the two are never mirrored (no double-write). None of these
 * values may be synced, exported or placed on the wire.
 */
data class LocalSettings(
    val display: DisplaySettings = DisplaySettings(),
    val sort: SortSettings = SortSettings(),
    val reading: ReadingSettings = ReadingSettings(),
    val connections: Map<ConnectionId, ConnectionSyncSettings> = emptyMap(),
)

/** Display preference. `darkTheme == null` follows the system setting. */
data class DisplaySettings(
    val darkTheme: Boolean? = null,
)

/** Stream sort preference. */
data class SortSettings(
    val order: SortOrder = SortOrder.LATEST,
)

enum class SortOrder {
    LATEST,
    EARLIEST,
    TITLE,
    DOMAIN,
}

/** Reading theme: an in-article palette independent of the app's light/dark display theme. */
enum class ReaderTheme {
    LIGHT,
    SEPIA,
    DARK,
}

/**
 * Reading preference (design 4.2 / R07). Every field is a display-only, local-only preference: it is
 * persisted on this device, applies immediately, survives restarts, and NEVER changes the snapshot body,
 * the URL, or any synced record. [loadImages] still defaults to on, as approved for the reading
 * experience. Values are clamped to the supported ranges by [clamped] so a corrupt stored value cannot
 * break layout.
 */
data class ReadingSettings(
    val fontScale: Float = DEFAULT_FONT_SCALE,
    val lineSpacing: Float = DEFAULT_LINE_SPACING,
    val theme: ReaderTheme = ReaderTheme.LIGHT,
    val loadImages: Boolean = true,
) {

    /** Same preferences with numeric ranges clamped to the supported scale. */
    fun clamped(): ReadingSettings = copy(
        fontScale = fontScale.coerceIn(MIN_FONT_SCALE, MAX_FONT_SCALE),
        lineSpacing = lineSpacing.coerceIn(MIN_LINE_SPACING, MAX_LINE_SPACING),
    )

    companion object {
        const val DEFAULT_FONT_SCALE: Float = 1.0f
        const val MIN_FONT_SCALE: Float = 0.8f
        const val MAX_FONT_SCALE: Float = 2.0f
        const val FONT_SCALE_STEP: Float = 0.1f

        const val DEFAULT_LINE_SPACING: Float = 1.0f
        const val MIN_LINE_SPACING: Float = 1.0f
        const val MAX_LINE_SPACING: Float = 2.0f
        const val LINE_SPACING_STEP: Float = 0.1f
    }
}

/**
 * Per-connection sync authorization. Metadata sync authorization is per connection; snapshot sync is
 * off by default (must be explicitly enabled). Local-only, never synced (B-04).
 */
data class ConnectionSyncSettings(
    val metadataSyncAuthorized: Boolean = false,
    val snapshotSyncEnabled: Boolean = false,
)