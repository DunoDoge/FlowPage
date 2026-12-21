package com.dunodoge.flowpage.core.model

/**
 * Strongly typed opaque identifiers.
 *
 * Each identifier is a distinct value class wrapping a stable, non-blank opaque string, so IDs from
 * different aggregates can never be accidentally mixed at compile time. The model only enforces the
 * non-blank invariant; the generation strategy (random/opaque) is owned by the producing layer.
 */

@JvmInline
value class BookmarkId(val value: String) {
    init {
        require(value.isNotBlank()) { "BookmarkId must not be blank" }
    }
}

@JvmInline
value class FolderId(val value: String) {
    init {
        require(value.isNotBlank()) { "FolderId must not be blank" }
    }
}

@JvmInline
value class TagId(val value: String) {
    init {
        require(value.isNotBlank()) { "TagId must not be blank" }
    }
}

@JvmInline
value class ConnectionId(val value: String) {
    init {
        require(value.isNotBlank()) { "ConnectionId must not be blank" }
    }
}

@JvmInline
value class OperationId(val value: String) {
    init {
        require(value.isNotBlank()) { "OperationId must not be blank" }
    }
}

@JvmInline
value class WriterId(val value: String) {
    init {
        require(value.isNotBlank()) { "WriterId must not be blank" }
    }
}

@JvmInline
value class ConflictId(val value: String) {
    init {
        require(value.isNotBlank()) { "ConflictId must not be blank" }
    }
}

/**
 * Opaque WebDAV ETag used only as an equality/precondition token (design D14). Never parse it into
 * numbers and never treat it as stable across services.
 */
@JvmInline
value class ETag(val value: String) {
    init {
        require(value.isNotBlank()) { "ETag must not be blank" }
    }
}
// ---------------------------------------------------------------------------------------------
// Collection (intake / management) identifiers — additive, LOCAL-ONLY. These never enter a remote
// payload; they only key the private draft and the per-item idempotency of a batch confirmation.
// ---------------------------------------------------------------------------------------------

/** Identity of one prepared intake draft (design D03 / 4.2). LOCAL-ONLY, never synced or exported. */
@JvmInline
value class DraftId(val value: String) {
    init {
        require(value.isNotBlank()) { "DraftId must not be blank" }
    }
}

/** Stable identity of one item inside an intake draft; part of the per-item operationId (D05). */
@JvmInline
value class IntakeItemId(val value: String) {
    init {
        require(value.isNotBlank()) { "IntakeItemId must not be blank" }
    }
}

/** Identity of one batch confirmation/write; combined with [IntakeItemId] to derive operationIds. */
@JvmInline
value class BatchId(val value: String) {
    init {
        require(value.isNotBlank()) { "BatchId must not be blank" }
    }
}

/**
 * Identity of one recycle-bin deletion group (design D11): every entity removed by a single delete
 * operation shares this id so a group restore can find the whole subtree/member set.
 */
@JvmInline
value class DeletionGroupId(val value: String) {
    init {
        require(value.isNotBlank()) { "DeletionGroupId must not be blank" }
    }
}
// ---------------------------------------------------------------------------------------------
// Reader/media identifiers — additive, LOCAL-ONLY. A snapshot identity is bound to its content hash;
// image/video ids are stable within a single snapshot version (block keys keep reading anchors).
// ---------------------------------------------------------------------------------------------

/** Opaque identity of one parsed snapshot document version (bound to [SnapshotDocument.contentHash]). */
@JvmInline
value class SnapshotId(val value: String) {
    init {
        require(value.isNotBlank()) { "SnapshotId must not be blank" }
    }
}

/** Opaque identity of an image block within one snapshot version. Never part of text semantics. */
@JvmInline
value class ImageId(val value: String) {
    init {
        require(value.isNotBlank()) { "ImageId must not be blank" }
    }
}

/** Opaque identity of a video block within one snapshot version. Never part of text semantics. */
@JvmInline
value class VideoId(val value: String) {
    init {
        require(value.isNotBlank()) { "VideoId must not be blank" }
    }
}
// ---------------------------------------------------------------------------------------------
// Transfer identifiers — additive, LOCAL-ONLY. They key a private preview/manifest back to the
// re-read facts at confirmation time; never synced, exported as metadata or diagnosed.
// ---------------------------------------------------------------------------------------------

/** Identity of one prepared import preview (bound to a private input copy + fingerprint). */
@JvmInline
value class PreviewId(val value: String) {
    init {
        require(value.isNotBlank()) { "PreviewId must not be blank" }
    }
}

/** Identity of one prepared export manifest (bound to a range generation + expected versions). */
@JvmInline
value class ManifestId(val value: String) {
    init {
        require(value.isNotBlank()) { "ManifestId must not be blank" }
    }
}