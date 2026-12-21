package com.dunodoge.flowpage.feature.intake

import com.dunodoge.flowpage.core.contracts.AppError
import com.dunodoge.flowpage.core.contracts.Connectivity
import com.dunodoge.flowpage.core.contracts.IntakeDraft
import com.dunodoge.flowpage.core.contracts.IntakeItem
import com.dunodoge.flowpage.core.contracts.IntakeItemOutcome
import com.dunodoge.flowpage.core.contracts.IntakeValidation
import com.dunodoge.flowpage.core.model.BookmarkId
import com.dunodoge.flowpage.core.model.IntakeItemId
import com.dunodoge.flowpage.core.model.VersionStamp

/**
 * Why the last preview recognized no saveable link. Drives a specific, fixable hint in the editing
 * state so the user can correct the input (spec I02: scheme-less / dangerous-scheme / malformed are
 * named, not merged into one vague message).
 */
enum class IntakeInputIssue {
    EMPTY,
    NO_SAFE_URL,
    UNSAFE_SCHEME,
    MALFORMED,

    /** The clipboard read (paste entry) returned nothing usable; the current input is left unchanged. */
    CLIPBOARD_UNAVAILABLE,
}

/**
 * Typed, closed error carried by the intake states (design D22: a sealed error, never a stack trace or
 * a raw exception string). The UI renders [message] only.
 *
 * - [PreviewFailed]: preparing/previewing the draft failed locally; the raw input stays editable.
 * - [SaveFailed]: a local write failed, so the item is explicitly NOT collected ("未收藏"); the input
 *   and preview are retained and a retry re-runs from the same content under the same operationId.
 */
sealed interface IntakeError {

    data class PreviewFailed(val error: AppError) : IntakeError

    data class SaveFailed(val error: AppError) : IntakeError
}

/** Stable, user-safe text for a [IntakeError]; never surfaces transport/library exception text. */
val IntakeError.message: String
    get() = when (this) {
        is IntakeError.PreviewFailed -> error.userMessage
        is IntakeError.SaveFailed -> "本地保存失败，未收藏；输入与预览已保留，可重试。"
    }

/**
 * Post-commit enrichment status of ONE item that was actually saved (design D06 / I12 / I13). This is
 * the orthogonal dimension that lets the result screen tell the truth without boolean packing: a saved
 * bookmark is never rolled back because its metadata/optional enhancement is pending, unsupported or
 * failed.
 */
enum class IntakeEnrichmentStatus {
    /** Saved but metadata not fetched yet (offline / in progress): truthful "待获取". */
    PENDING,

    /** Metadata captured successfully (title/summary enriched). */
    CAPTURED,

    /** No registered enrichment provider for this source (optional AI unavailable); not an error. */
    UNSUPPORTED,

    /** Capture attempted and failed; the bookmark stays saved and retryable. */
    FAILED,

    /** Capture rejected because the bookmark changed/was deleted after commit (guarded race). */
    STALE,

    /** This item was already in the library; no enrichment was needed. */
    ALREADY_PRESENT,

    /** The item was not saved (invalid or local write failed); nothing to enrich. */
    NOT_SAVED,
}

/**
 * One saved (or intentionally-not-saved) item with its current enrichment status. [bookmarkId]/[version]
 * are the version-guarded identity used to retry capture; [url]/[fallbackTitle] are the readable
 * fallback shown when capture has not succeeded.
 */
data class IntakeSavedItem(
    val itemId: IntakeItemId,
    val bookmarkId: BookmarkId?,
    val version: VersionStamp?,
    val url: String,
    val fallbackTitle: String,
    val status: IntakeEnrichmentStatus,
    val error: AppError? = null,
) {
    /** Only a saved item with a known version can be re-captured. */
    val canRetryCapture: Boolean
        get() = bookmarkId != null && version != null &&
            (status == IntakeEnrichmentStatus.PENDING ||
                status == IntakeEnrichmentStatus.FAILED ||
                status == IntakeEnrichmentStatus.UNSUPPORTED)

    val canOpenOriginal: Boolean get() = url.isNotBlank()
}

/**
 * REAL confirmation progress accumulated only from emitted [com.dunodoge.flowpage.core.contracts.IntakeProgress]
 * events — never synthesized. Every count comes from a truly completed per-item transaction.
 */
data class IntakeProgressSnapshot(
    val processed: Int,
    val total: Int,
    val newCount: Int,
    val existingCount: Int,
    val invalidCount: Int,
    val failedCount: Int,
) {
    val done: Boolean get() = total > 0 && processed >= total

    fun withOutcome(outcome: IntakeItemOutcome): IntakeProgressSnapshot = when (outcome) {
        IntakeItemOutcome.NEW -> copy(newCount = newCount + 1)
        IntakeItemOutcome.EXISTING -> copy(existingCount = existingCount + 1)
        IntakeItemOutcome.INVALID -> copy(invalidCount = invalidCount + 1)
        IntakeItemOutcome.FAILED -> copy(failedCount = failedCount + 1)
    }
}

/**
 * Final per-category result. Invariant (conservation, spec I06/I17): [newCount] + [existingCount] +
 * [invalidCount] + [failedCount] == [total]. [failedItemIds] stays retryable (raw content preserved in
 * the retained draft). [savedItems] carries the per-item enrichment dimension for I12/I13.
 */
data class IntakeResult(
    val total: Int,
    val newCount: Int,
    val existingCount: Int,
    val invalidCount: Int,
    val failedCount: Int,
    val failedItemIds: List<IntakeItemId>,
    val savedItems: List<IntakeSavedItem> = emptyList(),
) {
    val hasFailed: Boolean get() = failedItemIds.isNotEmpty()

    /** True when at least one saved bookmark still awaits/needs metadata (offline or failed capture). */
    val hasPendingEnrichment: Boolean
        get() = savedItems.any { it.status == IntakeEnrichmentStatus.PENDING }

    /** True when any saved bookmark's enrichment is pending, failed or unsupported (retryable). */
    val hasEnrichmentIssues: Boolean
        get() = savedItems.any {
            it.status == IntakeEnrichmentStatus.PENDING ||
                it.status == IntakeEnrichmentStatus.FAILED ||
                it.status == IntakeEnrichmentStatus.UNSUPPORTED
        }
}

/**
 * Sealed UI state for the intake screen (single + batch share one pipeline, design D05). UDF: the
 * ViewModel owns one [IntakeUiState] and the screen is a pure function of it.
 *
 * Orthogonal dimensions are typed, never boolean-packed (design D22):
 * - the phase is the sealed subtype (Editing/Preview/Confirming/Result);
 * - [Connectivity] is a separate field on every phase so offline never hides local content;
 * - [IntakeError] is a sealed error, and per-item enrichment is the typed [IntakeEnrichmentStatus].
 *
 * - [Editing] is the input state; an empty input or an unrecognized/fixable input keeps the user here
 *   with a specific hint (I02/I11) and the confirm action disabled.
 * - [Preview] is the per-item review (single or batch LazyColumn); items can be removed and the full URL
 *   inspected (I05/I15).
 * - [Confirming] carries real, accumulating progress only (I06/I17 — no fake progress).
 * - [Result] reports NEW/EXISTING/INVALID/FAILED with conservation and retry for failed items (I06/I14),
 *   plus per-item enrichment (I12/I13).
 */
sealed interface IntakeUiState {

    /** Device connectivity, preserved on every phase so offline never hides local content (design D22). */
    val connectivity: Connectivity

    data class Editing(
        val rawInput: String = "",
        val issue: IntakeInputIssue? = null,
        val preparing: Boolean = false,
        val error: IntakeError? = null,
        override val connectivity: Connectivity = Connectivity.ONLINE,
    ) : IntakeUiState {
        val isEmpty: Boolean get() = rawInput.isBlank()
        val canPreview: Boolean get() = rawInput.isNotBlank() && !preparing
    }

    data class Preview(
        val draft: IntakeDraft,
        val removingItemId: IntakeItemId? = null,
        val error: IntakeError? = null,
        override val connectivity: Connectivity = Connectivity.ONLINE,
    ) : IntakeUiState {
        val items: List<IntakeItem> get() = draft.items
        val recognizedCount: Int get() = items.size
        val validCount: Int get() = items.count { it.validation == IntakeValidation.OK }
        val invalidCount: Int get() = items.size - validCount
        val existingCount: Int get() = items.count { it.existingLocation != null }
        val canConfirm: Boolean get() = items.any { it.validation == IntakeValidation.OK }
        val isBatch: Boolean get() = items.size > 1
    }

    data class Confirming(
        val draft: IntakeDraft,
        val progress: IntakeProgressSnapshot,
        override val connectivity: Connectivity = Connectivity.ONLINE,
    ) : IntakeUiState

    data class Result(
        val result: IntakeResult,
        override val connectivity: Connectivity = Connectivity.ONLINE,
    ) : IntakeUiState
}