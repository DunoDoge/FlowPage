package com.dunodoge.flowpage.core.model

/**
 * Core collection-domain models (design 3.2). Only the fields approved under B-04/B-05/B-06 are
 * modelled here; fields still pending confirmation are omitted rather than guessed.
 *
 * Sync boundary: a [Bookmark]'s synchronizable metadata is limited to url/title/folderId/deletedAt
 * plus the version stamp (see [BookmarkPayload]). Business state such as read/starred/archived is a
 * collection concern and is intentionally absent from this foundation model.
 */
/**
 * Read/unread business state of a bookmark. LOCAL-ONLY (B-04): it is the single local fact source
 * for the unread smart view and never enters a remote payload. This is the domain counterpart of the
 * database enum; the two are separate so `core/model` stays independent of `core/database`.
 */
enum class ReadState {
    UNREAD,
    READ,
}

data class Bookmark(
    val id: BookmarkId,
    val url: NormalizedUrl,
    val title: String,
    val folderId: FolderId?,
    val rev: Long,
    val modifiedAt: Long,
    val writerId: WriterId,
    val deletedAt: Long?,
    val purgeAfter: Long?,
    // --- Collection business increment (additive, LOCAL-ONLY / B-03 / B-04) --------------------
    // These mirror the schema-v2 `bookmarks` business columns. They are never part of BookmarkPayload
    // and are written through dedicated query updates, not the foundation full-row update. Defaults
    // keep every existing constructor source-compatible; production entity mapping of these columns
    // is delivered by the later collection write tasks (out of scope for the 3.3–3.4 contract freeze).
    val summary: String? = null,
    val note: String? = null,
    val readState: ReadState = ReadState.UNREAD,
    val starred: Boolean = false,
    val archived: Boolean = false,
    val titleInitial: String = "",
    val titleSortKey: String = "",
    val deletionGroupId: String? = null,
    val deletedDirectly: Boolean = false,
    // --- Sort keys / creation time (schema v3, LOCAL-ONLY, task 5.2) ------------------------------
    // `createdAt` is the stable first-collected time for LATEST/EARLIEST ordering; `domainSortKey` is the
    // ICU4J-folded host key for DOMAIN ordering. Defaults keep every existing constructor source-compatible.
    val createdAt: Long = 0,
    val domainSortKey: String = "",
) {
    /** Whole-record version stamp used for LWW arbitration. */
    val version: VersionStamp get() = VersionStamp(modifiedAt, rev, writerId)

    val isDeleted: Boolean get() = deletedAt != null
}

/**
 * Folder node. The database stores a non-null `parentKey` root sentinel, but that mapping lives only
 * in the entity mapper; at the model layer a root folder is simply `parentId == null` (design 3.2).
 * A soft-deleted folder keeps its row and its unique-name slot until purged (B-06).
 */
data class Folder(
    val id: FolderId,
    val parentId: FolderId?,
    val name: String,
    val nameKey: String,
    val rev: Long,
    val modifiedAt: Long,
    val writerId: WriterId,
    val deletedAt: Long?,
    val purgeAfter: Long?,
    // Recycle-bin group metadata (D11, local-only): which delete operation removed this folder and
    // whether it was the delete root vs. a cascade descendant. Defaults keep constructors compatible.
    val deletionGroupId: String? = null,
    val deletedDirectly: Boolean = false,
) {
    val version: VersionStamp get() = VersionStamp(modifiedAt, rev, writerId)

    val isRoot: Boolean get() = parentId == null

    val isDeleted: Boolean get() = deletedAt != null
}

/**
 * Tag. `nameKey` (trim + whitespace collapse + Unicode case fold, B-05) is globally unique so equal
 * names reuse the same tag. Tags follow the same version-stamp scheme as other entities.
 */
data class Tag(
    val id: TagId,
    val name: String,
    val nameKey: String,
    val rev: Long,
    val modifiedAt: Long,
    val writerId: WriterId,
) {
    val version: VersionStamp get() = VersionStamp(modifiedAt, rev, writerId)
}

/**
 * Many-to-many bookmark<->tag relation. Composite identity `(bookmarkId, tagId)`. Relations survive a
 * soft delete of the bookmark and are only cascaded away on a permanent purge. On the wire this is
 * embedded as a tag-id list inside the bookmark payload (B-04), not a standalone record.
 */
data class BookmarkTag(
    val bookmarkId: BookmarkId,
    val tagId: TagId,
)

/** Snapshot availability state. Missing/corrupt snapshots degrade gracefully and never drop the bookmark. */
enum class SnapshotStatus {
    AVAILABLE,
    MISSING,
    CORRUPT,
}

/**
 * Article snapshot *metadata* only; the snapshot body lives in a private file (design D09). At most
 * one current snapshot per bookmark; file reference is reconciled against content hash at startup.
 */
data class ArticleSnapshotMeta(
    val bookmarkId: BookmarkId,
    val relativePath: String,
    val formatVersion: Int,
    val contentHash: String,
    val byteCount: Long,
    val localUpdatedAt: Long,
    val status: SnapshotStatus,
    val lastError: AppErrorCode?,
)

/** Kinds of reading locator. Concrete locator structure is defined by the later reading contract. */
enum class LocatorType {
    UNSPECIFIED,
}

/**
 * Per-bookmark reading position. LOCAL-ONLY: never enters any remote DTO, outbox or snapshot payload
 * (B-04 / spec `android-local-library`). Stored per device and excluded from sync by construction.
 *
 * The snapshot anchor fields ([snapshotHash], [blockKey], [blockOrdinal], [textOffset]) are additive
 * (design D15): same snapshot restores by blockKey + codepoint offset, a changed snapshot falls back by
 * ordinal to the nearest text block, then to the article start. The legacy [locatorType]/[locatorValue]
 * fields are retained for source compatibility.
 */
data class ReadingPosition(
    val bookmarkId: BookmarkId,
    val locatorType: LocatorType,
    val locatorValue: String,
    val updatedAt: Long,
    val snapshotHash: String? = null,
    val blockKey: String? = null,
    val blockOrdinal: Int = 0,
    val textOffset: Int = 0,
)