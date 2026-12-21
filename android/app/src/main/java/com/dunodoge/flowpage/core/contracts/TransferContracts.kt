package com.dunodoge.flowpage.core.contracts

import com.dunodoge.flowpage.core.model.AppErrorCode
import com.dunodoge.flowpage.core.model.BookmarkId
import com.dunodoge.flowpage.core.model.ManifestId
import com.dunodoge.flowpage.core.model.NormalizedUrl
import com.dunodoge.flowpage.core.model.PreviewId
import com.dunodoge.flowpage.core.model.SyncDiagnostic
import com.dunodoge.flowpage.core.model.VersionStamp
import kotlinx.coroutines.flow.Flow

/**
 * Import / export / share / wipe contracts — frozen by collection task 3.6 (design 3.4 / D18–D21).
 *
 * Boundaries enforced here:
 * - FILE DTOs are SEPARATE from the remote wire DTOs: none of these types reference `SyncEnvelope` /
 *   `BookmarkPayload` / `FolderPayload` / `TagPayload`. The file format/version is its own concern.
 * - A preview / manifest is not the fact: [ImportPreview] and [ExportManifest] carry a fingerprint /
 *   generation / expected versions so confirmation MUST re-read the fact source and reject/refresh on
 *   change (objects deleted or changed are not written/shared/exported).
 * - The diagnostic report keeps only the 4-field [SyncDiagnostic] records plus necessary version/time.
 * - A data wipe is only COMPLETED when every scope is cleared; otherwise [DataWipeOutcome.Incomplete]
 *   reports the remaining scopes (WipeJournal resume), and sync is disconnected first.
 * - HTML/JSON default-safe: dangling import folder references are reported and SKIPPED (never written
 *   as a bad foreign key or silently relocated to root); export root-fallback counts are disclosed.
 */

/** Closed file formats for import/export (distinct from the remote wire format). */
enum class TransferFileFormat {
    HTML,
    JSON,
}

/** Versioned JSON file-format constants (B-06). HTML is a browser-bookmark structure, not versioned. */
object TransferFileFormatVersion {
    const val CURRENT_JSON_VERSION: Int = 1
}

// ---- Import -----------------------------------------------------------------------------------

/** Import request: only an entry-point hint; the real format is sniffed from content (never MIME). */
data class ImportRequest(
    val sourceFormatHint: TransferFileFormat? = null,
    val sizeBytes: Long,
    val declaredItemCountHint: Int? = null,
)

/** Why an import preview cannot be confirmed (overall structure gate, zero write). */
enum class ImportRejection {
    UNSUPPORTED_FORMAT,
    FUTURE_VERSION,
    TOO_LARGE,
    EMPTY,
    STRUCTURE_INVALID,
}

/** Per-item import outcome (design D19 / T08). Closed set; counts conserve the preview total. */
enum class ImportItemStatus {
    NEW,
    MERGED,
    EXISTING,
    SKIPPED,
    INVALID,
    FAILED,
}

/** One item result; `error` is a stable category, never raw text/URL. */
data class ImportItemResult(
    val itemKey: String,
    val status: ImportItemStatus,
    val error: AppErrorCode? = null,
)

/** Explicit, field-scoped merge policy (design D19). Default changes nothing in existing bookmarks. */
data class ImportMergePolicy(
    val mergeFolderAssignment: Boolean = false,
    val metadataFields: Set<ImportMetadataField> = emptySet(),
    val preserveFileCreatedAt: Boolean = true,
)

/** Existing-metadata fields that a merge may update when explicitly selected. */
enum class ImportMetadataField {
    TITLE,
    NOTE,
}

/** A dangling folder reference surfaced during preview (never silently dropped or relocated, D19). */
enum class ImportFolderReferenceIssueKind {
    /** A bookmarked/folder entity references an external folder absent from the file + remap result. */
    DANGLING_FOLDER_REFERENCE,
}

data class ImportFolderReferenceIssue(
    val itemKey: String,
    val externalFolderId: String,
    val kind: ImportFolderReferenceIssueKind = ImportFolderReferenceIssueKind.DANGLING_FOLDER_REFERENCE,
)

/**
 * Import preview. [sourceFingerprint] binds the preview to its private input copy so confirmation can
 * detect a changed file and re-read facts. Counts are conserved: total == new+merged+existing+skipped+
 * invalid+failed. [ignoredSemanticMarkerCount] discloses toolbar/unfiled markers that were ignored
 * (default-safe branch, D18).
 */
data class ImportPreview(
    val previewId: PreviewId,
    val sourceFingerprint: String,
    val format: TransferFileFormat,
    val fileVersion: Int,
    val totalCount: Int,
    val validCount: Int,
    val newCount: Int,
    val mergedCount: Int,
    val existingCount: Int,
    val skippedCount: Int,
    val invalidCount: Int,
    val failedCount: Int,
    val folderCount: Int,
    val tagCount: Int,
    val ignoredSemanticMarkerCount: Int,
    val folderReferenceIssues: List<ImportFolderReferenceIssue>,
    val supportedMerge: ImportMergePolicy,
)

/** Per-item import progress; [done] is true exactly on the final element. */
data class ImportProgress(
    val previewId: PreviewId,
    val item: ImportItemResult,
    val processed: Int,
    val total: Int,
    val done: Boolean,
)

// ---- Export -----------------------------------------------------------------------------------

/** Export request. Only the explicitly scoped format/range is written. */
data class ExportRequest(
    val format: TransferFileFormat,
    val includeTrash: Boolean = false,
    val rangeGeneration: Long = 0,
)

/**
 * Export manifest. [expectedVersions] and [rangeGeneration] are the confirmation-time recheck anchors;
 * a changed count/version/generation forces a fresh preview. [rootFallbackCount] discloses dangling
 * bookmarks that will be placed at root (still exported, never dropped).
 */
data class ExportManifest(
    val manifestId: ManifestId,
    val format: TransferFileFormat,
    val fileVersion: Int,
    val includeTrash: Boolean,
    val bookmarkCount: Int,
    val folderCount: Int,
    val tagCount: Int,
    val rootFallbackCount: Int,
    val expectedVersions: Map<BookmarkId, VersionStamp>,
    val rangeGeneration: Long,
    val defaultFileName: String,
)

/** Outcome of a target write. Success only after the target reports a complete write. */
sealed interface ExportOutcome {

    data class Written(val bytesWritten: Long, val displayName: String?) : ExportOutcome

    data object Cancelled : ExportOutcome

    data class Failed(val error: AppError) : ExportOutcome

    /** Facts/scope changed since the manifest; a fresh preview is required (nothing written). */
    data object RangeChanged : ExportOutcome
}

/**
 * Opaque SAF write target (design D18/D20). Only a user-granted destination is ever handled; callers
 * never pass absolute paths and never request full storage permission. [write] must fully flush the
 * content before returning success.
 */
interface SafTarget {

    val displayName: String?

    suspend fun write(content: ByteArray): AppResult<Unit>
}

// ---- Share ------------------------------------------------------------------------------------

/** Share preview (design D20). Single carries title/url; batch aggregates non-trash links only. */
sealed interface SharePreview {

    data class Single(
        val bookmarkId: BookmarkId,
        val title: String,
        val summary: String?,
        val url: NormalizedUrl,
    ) : SharePreview

    data class Batch(val links: List<NormalizedUrl>) : SharePreview {
        val aggregatedText: String get() = ShareText.compose(links)
    }
}

/** Share request: a set of bookmark ids; folder/trash-only selections must expose no action. */
data class ShareRequest(val bookmarkIds: Set<BookmarkId>)

/** Real share status (D20): never reports "success" for an unconfirmed system panel. */
data class ShareOutcome(
    val started: Boolean,
    val cancelled: Boolean = false,
    val error: AppError? = null,
)

/** Pure batch-share text: all full links joined by a single space on one line (T17). */
object ShareText {

    fun compose(links: List<NormalizedUrl>): String = links.joinToString(" ") { it.value }

    /** Single-share title: an empty/blank title falls back to the full link (T16). */
    fun singleTitle(title: String, url: NormalizedUrl): String = title.ifBlank { url.value }
}

// ---- Diagnostics ------------------------------------------------------------------------------

/**
 * Local diagnostic report (design D21 / T23). Records are the 4-field [SyncDiagnostic] only; the
 * envelope adds only necessary format/app version and export time. No URL, body, credential or query.
 */
data class DiagnosticReport(
    val formatVersion: Int,
    val appVersion: String,
    val exportedAt: Long,
    val records: List<SyncDiagnostic>,
)

// ---- Local data wipe --------------------------------------------------------------------------

/** Closed set of wipe scopes (design D21). Sync is disconnected before any destructive step. */
enum class WipeScope {
    SYNC_CONNECTIONS,
    CREDENTIALS,
    ROOM_USER_DATA,
    SNAPSHOTS,
    MEDIA,
    READING_POSITIONS,
    OUTBOX,
    DIAGNOSTICS,
    PREFERENCES,
}

/** Preview of a full local wipe: affected counts, irrecoverable, remote stays by default. */
data class DataWipePreview(
    val scopeCounts: Map<WipeScope, Int>,
    val irrecoverable: Boolean = true,
    val remoteDeleted: Boolean = false,
)

/** Explicit user confirmation token for a wipe. */
data class DataWipeConfirmation(
    val token: String,
)

/**
 * Wipe outcome. Only [Completed] when every scope is cleared; [Incomplete] lists the remaining scopes
 * (persisted in WipeJournal so a restart resumes) and keeps sync disconnected.
 */
sealed interface DataWipeOutcome {

    data class Completed(val clearedScopes: Set<WipeScope>) : DataWipeOutcome

    data class Incomplete(
        val remainingScopes: Set<WipeScope>,
        val lastError: AppErrorCode? = null,
    ) : DataWipeOutcome
}

/** Full local-data wipe use case (design D21). Distinct from the allow-listed cache cleaner. */
interface LocalDataWiper {

    suspend fun preview(): AppResult<DataWipePreview>

    suspend fun execute(confirmation: DataWipeConfirmation): AppResult<DataWipeOutcome>

    /** Resumes an unfinished wipe found in WipeJournal after restart; keeps sync disconnected. */
    suspend fun resumeIncomplete(): AppResult<DataWipeOutcome>
}

/** Import/export/share use cases (design 3.4). Confirmations re-read facts; never trust stale previews. */
interface TransferUseCases {

    suspend fun prepareImport(request: ImportRequest): AppResult<ImportPreview>

    fun confirmImport(previewId: PreviewId, policy: ImportMergePolicy): Flow<ImportProgress>

    suspend fun prepareExport(request: ExportRequest): AppResult<ExportManifest>

    suspend fun writeExport(manifest: ExportManifest, target: SafTarget): AppResult<ExportOutcome>

    suspend fun prepareShare(request: ShareRequest): AppResult<SharePreview>
}

// ---- Pure invariants (contract-level, no parsing) ---------------------------------------------

/** Import preview counts must conserve the total input count (T08). */
object ImportPreviewInvariants {

    fun conserves(preview: ImportPreview): Boolean =
        preview.totalCount ==
            preview.newCount + preview.mergedCount + preview.existingCount +
            preview.skippedCount + preview.invalidCount + preview.failedCount
}

/** Export manifest sanity: root-fallback count never exceeds the bookmark total (T10). */
object ExportManifestInvariants {

    fun conserves(manifest: ExportManifest): Boolean =
        manifest.rootFallbackCount <= manifest.bookmarkCount &&
            manifest.expectedVersions.size <= manifest.bookmarkCount
}