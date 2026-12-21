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

/** Reading preference; image loading defaults to on, as approved for the reading experience. */
data class ReadingSettings(
    val loadImages: Boolean = true,
)

/**
 * Per-connection sync authorization. Metadata sync authorization is per connection; snapshot sync is
 * off by default (must be explicitly enabled). Local-only, never synced (B-04).
 */
data class ConnectionSyncSettings(
    val metadataSyncAuthorized: Boolean = false,
    val snapshotSyncEnabled: Boolean = false,
)