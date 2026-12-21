package com.dunodoge.flowpage.core.model

/**
 * Versioned remote record envelope (design 3.4 / B-05). This is the versioned wire shape; concrete
 * (de)serialization and fixtures live in the contracts layer. Within the current major version,
 * unknown optional fields are ignored and required fields must not be masked by defaults.
 */
data class SyncEnvelope<T>(
    val schemaVersion: Int,
    val recordType: RecordType,
    val entityId: String,
    val rev: Long,
    val modifiedAt: Long,
    val writerId: WriterId,
    val payload: T,
) {
    val version: VersionStamp get() = VersionStamp(modifiedAt, rev, writerId)

    companion object {
        /** Current supported wire major version (B-05). */
        const val CURRENT_SCHEMA_VERSION: Int = 1
    }
}

/** Record types carried inside a [SyncEnvelope]. Tombstones use an independent record shape. */
enum class RecordType {
    BOOKMARK,
    FOLDER,
    TAG,
}

/**
 * Authorized bookmark sync payload (B-04). Contains ONLY the approved synchronizable fields: url,
 * title, folderId, deletedAt, plus the embedded tag-id list. `rev`/`modifiedAt`/`writerId` travel in
 * the [SyncEnvelope]. Business state (read/starred/archived) is intentionally excluded and belongs to
 * the collection change.
 *
 * MUST NOT contain: LocalSettings, ReadingPosition, SyncDiagnostic, CredentialMaterial, or any local
 * file path.
 */
data class BookmarkPayload(
    val url: String,
    val title: String,
    val folderId: String?,
    val deletedAt: Long?,
    val tagIds: List<String> = emptyList(),
)

/**
 * Authorized folder sync payload (B-04). Root is expressed as `parentId == null`; the DB root sentinel
 * is never exposed on the wire.
 */
data class FolderPayload(
    val name: String,
    val parentId: String?,
    val deletedAt: Long?,
)

/** Authorized tag sync payload (B-04). */
data class TagPayload(
    val name: String,
)