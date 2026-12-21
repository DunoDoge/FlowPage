package com.dunodoge.flowpage.core.database

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * Collection (收藏阅读) business increment entities (schema v2, design 3.2 / D09 / D11 / D15 / D21).
 *
 * Every type here is LOCAL-ONLY: it feeds the on-device library, search and reader but never enters a
 * remote sync payload, outbox or export. The remote bookmark payload stays the frozen B-04 whitelist
 * (url/title/folderId/deletedAt/tagIds); see docs/collection-schema.md.
 */

/**
 * Read state of a bookmark. Local-only (B-04): business state is intentionally excluded from the
 * synced record, so a remote apply must never overwrite it. Persisted as the enum name.
 */
enum class ReadState {
    UNREAD,
    READ,
}

/**
 * Lifecycle of a derived full-text body index row. [STALE] marks a row whose stored [snapshotHash] no
 * longer matches the current snapshot; [FAILED] records an indexing attempt whose body could not be
 * produced (the bookmark and snapshot are never dropped for this).
 */
enum class BodyIndexState {
    READY,
    STALE,
    FAILED,
}

/** Phase of a full local-data wipe persisted in [WipeJournalEntity]; restart resumes from here. */
enum class WipePhase {
    STARTED,
    IN_PROGRESS,
    COMPLETED,
    FAILED,
}

/**
 * Text-only full-text index of a bookmark's snapshot body (design D09). Media/URL/alt/cover/title
 * fields MUST NOT be written here — only the concatenated text blocks. [searchText] is the
 * `Locale.ROOT` lower-case projection used for case-insensitive substring search; [bodyText] keeps the
 * original casing for snippet extraction. [snapshotHash] guards against an old body overwriting a newer
 * snapshot. One row per bookmark; cascaded away when the bookmark is permanently purged.
 */
@Entity(
    tableName = "bookmark_body_index",
    foreignKeys = [
        ForeignKey(
            entity = BookmarkEntity::class,
            parentColumns = ["id"],
            childColumns = ["bookmarkId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
)
data class BookmarkBodyIndexEntity(
    @PrimaryKey val bookmarkId: String,
    val bodyText: String,
    val searchText: String,
    val snapshotHash: String?,
    val indexState: BodyIndexState,
)

/**
 * Local journal for a full-data wipe (design D21 / task 11.4). Persisted BEFORE any destructive step so
 * a killed process can resume safely: sync is disconnected first, and the wipe is only [COMPLETED] once
 * every scope is cleared. This table is never synced, exported or diagnosed.
 */
@Entity(
    tableName = "wipe_journal",
    indices = [Index(value = ["phase"])],
)
data class WipeJournalEntity(
    @PrimaryKey val wipeId: String,
    val phase: WipePhase,
    /** Comma-separated remaining scopes; empty only when [phase] is COMPLETED. */
    val remainingScopes: String,
    val lastError: String?,
    val startedAt: Long,
    val completedAt: Long?,
)