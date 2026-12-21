package com.dunodoge.flowpage.core.contracts

import com.dunodoge.flowpage.core.model.BatchId
import com.dunodoge.flowpage.core.model.BookmarkId
import com.dunodoge.flowpage.core.model.DraftId
import com.dunodoge.flowpage.core.model.IntakeItemId
import com.dunodoge.flowpage.core.model.NormalizedUrl
import com.dunodoge.flowpage.core.model.OperationId
import com.dunodoge.flowpage.core.model.VersionStamp
import kotlinx.coroutines.flow.Flow

/**
 * Intake (收笺) contracts — frozen by collection task 3.3 (design 3.3 / D03–D06).
 *
 * Invariants shared by every implementation (production + fakes):
 * - A draft is NOT a collection fact. Before [IntakeUseCases.confirm] commits, there MUST be zero
 *   committed [com.dunodoge.flowpage.core.model.Bookmark] rows and zero outbox entries. Drafts live
 *   only in [DraftStore] (a bounded private store), never on the wire, export or diagnostics.
 * - All six entry points funnel through one draft pipeline; [IntakeSource] is a closed enum.
 * - A batch confirmation is per-item idempotent: the operationId for one item is derived solely from
 *   (`batchId`, `itemId`) via [IntakeOperationIds], so a retry/replay after a process restart never
 *   writes a second bookmark for the same item.
 * - The per-item outcome set is closed: NEW / EXISTING / INVALID / FAILED, and their counts always
 *   sum to the number of input items (conservation).
 */

/** All entry points that feed the unified intake draft (D03). Closed enum, one value per entry. */
enum class IntakeSource {
    /** Single manual input in the intake panel. */
    MANUAL,

    /** Multiple links pasted or typed at once. */
    BATCH,

    /** Android system ACTION_SEND (text or link). */
    SHARE,

    /** User-triggered clipboard paste (never read in the background). */
    PASTE,

    /** External HTTP link handed to the app (ACTION_VIEW). */
    EXTERNAL,

    /** Drag-and-drop of an external link into the stream area. */
    DRAG,
}

/** Lifecycle of a draft. Drafts never represent a saved bookmark until [IntakeDraftStatus.COMPLETED]. */
enum class IntakeDraftStatus {
    READY,
    CONFIRMING,
    COMPLETED,
    CANCELLED,
}

/** Validation state of a single draft item before confirmation. */
enum class IntakeValidation {
    OK,

    /** The raw input did not contain an explicit http(s) link. */
    NO_SAFE_URL,

    /** A non-http(s) scheme (e.g. `javascript:`) was detected and rejected. */
    UNSAFE_SCHEME,

    /** An explicit http(s) link was found but failed canonical normalization. */
    MALFORMED,
}

/** Closed per-item confirmation outcome (D05). Counts of these always sum to the input item count. */
enum class IntakeItemOutcome {
    /** A new bookmark was committed for this item. */
    NEW,

    /** An equivalent bookmark already existed; nothing new was committed (returns its location). */
    EXISTING,

    /** The item was not a valid, safe link and was never written. */
    INVALID,

    /** Committing this item failed locally; its raw content stays available for retry. */
    FAILED,
}

/**
 * One preview item inside an intake draft. `itemId` is stable for the lifetime of the draft and is
 * the second half of the per-item operationId. `normalizedUrl` is the full stored value while the UI
 * may display a truncated form — display truncation never changes the stored URL.
 */
data class IntakeItem(
    val itemId: IntakeItemId,
    val rawText: String,
    val candidateUrl: String?,
    val normalizedUrl: NormalizedUrl?,
    val selected: Boolean,
    val validation: IntakeValidation,
    val existingBookmarkId: BookmarkId? = null,
    val resultError: com.dunodoge.flowpage.core.model.AppErrorCode? = null,
    /**
     * Preview-only location of an already-existing bookmark (task 4.3), populated by the preview
     * duplicate pass and NOT trusted at confirmation (which re-reads Room). Null when new/unknown;
     * never persisted to disk (a later load simply recomputes it).
     */
    val existingLocation: ExistingBookmarkLocation? = null,
)

/** A prepared draft: source + private raw input reference + ordered items. Not a collection fact. */
data class IntakeDraft(
    val draftId: DraftId,
    val source: IntakeSource,
    /** Private path/URI of the bounded raw input file (large batch text); null for small inputs. */
    val privatePath: String? = null,
    val items: List<IntakeItem>,
    val createdAt: Long,
    val status: IntakeDraftStatus,
)

/** Request to create a draft from one or more raw inputs. */
data class PrepareIntakeRequest(
    val source: IntakeSource,
    val rawInputs: List<String>,
)

/**
 * One progress event emitted by [IntakeUseCases.confirm]. Each element corresponds to a truly
 * completed per-item transaction. [done] is true exactly on the final element; at that point the
 * NEW/EXISTING/INVALID/FAILED counts across the flow sum to [total].
 *
 * [bookmarkId]/[bookmarkVersion] are populated for a genuinely committed item so a post-commit
 * enrichment (metadata capture, design D06) can target the exact row with its version guard. They are
 * null for INVALID/FAILED (nothing was written); [bookmarkVersion] is also null for EXISTING because an
 * already-present bookmark needs no enrichment (it keeps whatever metadata it already has).
 */
data class IntakeProgress(
    val draftId: DraftId,
    val batchId: BatchId,
    val itemId: IntakeItemId,
    val operationId: OperationId,
    val outcome: IntakeItemOutcome,
    val processed: Int,
    val total: Int,
    val done: Boolean,
    val bookmarkId: BookmarkId? = null,
    val bookmarkVersion: VersionStamp? = null,
)

/**
 * Deterministic derivation of a per-item operationId. The mapping is a pure function of
 * (`batchId`, `itemId`) so that the same item always retries under the same idempotency key, while
 * different items never collide.
 */
object IntakeOperationIds {

    fun forItem(batchId: BatchId, itemId: IntakeItemId): OperationId =
        OperationId("intake:${batchId.value}:${itemId.value}")
}

/**
 * The write-side intake use cases (design 3.3). [confirm] streams per-item progress; the draft and
 * already-completed operationIds survive process death so a retry only handles unfinished items.
 */
interface IntakeUseCases {

    suspend fun prepare(request: PrepareIntakeRequest): AppResult<IntakeDraft>

    suspend fun removeItem(draftId: DraftId, itemId: IntakeItemId): AppResult<IntakeDraft>

    fun confirm(draftId: DraftId, batchId: BatchId): Flow<IntakeProgress>

    suspend fun cancel(draftId: DraftId): AppResult<Unit>
}

/**
 * Bounded private draft store (D03 / 4.2). Drafts are local-only: never synced, exported or placed
 * in diagnostics. Cancelling a draft deletes it; the store never touches Bookmark or outbox.
 */
interface DraftStore {

    suspend fun save(draft: IntakeDraft): AppResult<Unit>

    suspend fun load(draftId: DraftId): AppResult<IntakeDraft?>

    suspend fun delete(draftId: DraftId): AppResult<Unit>
}

/** A raw link candidate found in free text, before normalization. */
data class LinkCandidate(
    val raw: String,
)

/**
 * Explicit HTTP(S) link scanner (design D04 / B-04). It MUST only recognize values with an explicit
 * `http://` / `https://` scheme; scheme-less text and other schemes are not extracted. Canonical
 * normalization is NOT reimplemented here — it delegates to the single foundation
 * `com.dunodoge.flowpage.core.text.LinkNormalizer` entry point.
 */
interface LinkExtractor {

    fun extract(raw: String): List<LinkCandidate>
}

/** Which enrichment a commit-after capture targets (design 3.3 Metadata/Article capture). */
enum class CaptureKind {
    METADATA,
    ARTICLE,
}

/**
 * Why a version-guarded capture was rejected (a normal race outcome, not a local error): the user
 * edited the bookmark or it was deleted between commit and the late capture result (D06).
 */
enum class CaptureRejection {
    VERSION_MISMATCH,
    BOOKMARK_GONE,
}

/**
 * Outcome of one capture attempt (design 3.3 / D06). It never changes an already-saved Bookmark's
 * existence: success enriches metadata/body; pending means offline/paused; unsupported means no
 * registered extraction provider; failed carries a retryable error; rejected means a guarded race.
 */
sealed interface CaptureOutcome {

    data class Captured(val kind: CaptureKind, val updatedVersion: VersionStamp) : CaptureOutcome

    data object Pending : CaptureOutcome

    data class Unsupported(val reason: com.dunodoge.flowpage.core.model.AppErrorCode) : CaptureOutcome

    data class Failed(val error: AppError) : CaptureOutcome

    data class Rejected(val reason: CaptureRejection) : CaptureOutcome
}

/**
 * Version-guarded capture of post-commit enrichment. [expectedVersion] is the Bookmark version read
 * at commit time; a late result MUST NOT overwrite a bookmark whose current version no longer equals
 * it (user edited it or it was deleted). The Bookmark is always kept regardless of outcome.
 */
interface CaptureUseCase {

    suspend fun capture(
        bookmarkId: BookmarkId,
        expectedVersion: VersionStamp,
        kind: CaptureKind,
    ): AppResult<CaptureOutcome>
}

/** Capability descriptor of an [ExtractionProvider]. Only verified providers are registered (B-05). */
data class ExtractionCapability(
    val providerId: String,
    val supportedHosts: Set<String> = emptySet(),
    val verified: Boolean = false,
)

/** Extraction request for a single article page. */
data class ExtractionRequest(
    val url: NormalizedUrl,
)

/** Minimal extracted article returned by a provider (full SnapshotDocument is frozen by task 3.5). */
data class ExtractedArticle(
    val sourceUrl: NormalizedUrl,
    val title: String?,
    val plainText: String,
    val contentHash: String? = null,
)

/**
 * A site-specific article extraction provider (design 3.3 / D06). Only providers whose capability is
 * verified for the content matrix are registered; an unregistered source exposes no extract action.
 */
interface ExtractionProvider {

    val capability: ExtractionCapability

    suspend fun extract(request: ExtractionRequest): AppResult<ExtractedArticle>
}