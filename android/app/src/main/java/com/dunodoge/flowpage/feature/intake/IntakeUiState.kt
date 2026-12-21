package com.dunodoge.flowpage.feature.intake

import com.dunodoge.flowpage.core.contracts.IntakeDraft
import com.dunodoge.flowpage.core.contracts.IntakeItem
import com.dunodoge.flowpage.core.contracts.IntakeItemOutcome
import com.dunodoge.flowpage.core.contracts.IntakeValidation
import com.dunodoge.flowpage.core.model.IntakeItemId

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
 * the retained draft).
 */
data class IntakeResult(
    val total: Int,
    val newCount: Int,
    val existingCount: Int,
    val invalidCount: Int,
    val failedCount: Int,
    val failedItemIds: List<IntakeItemId>,
) {
    val hasFailed: Boolean get() = failedItemIds.isNotEmpty()
}

/**
 * Sealed UI state for the intake screen (single + batch share one pipeline, design D05). UDF: the
 * ViewModel owns one [IntakeUiState] and the screen is a pure function of it.
 *
 * - [Editing] is the input state; an empty input or an unrecognized/fixable input keeps the user here
 *   with a specific hint (I02/I11) and the confirm action disabled.
 * - [Preview] is the per-item review (single or batch LazyColumn); items can be removed and the full URL
 *   inspected (I05/I15).
 * - [Confirming] carries real, accumulating progress only (I06/I17 — no fake progress).
 * - [Result] reports NEW/EXISTING/INVALID/FAILED with conservation and retry for failed items (I06/I14).
 */
sealed interface IntakeUiState {

    data class Editing(
        val rawInput: String = "",
        val issue: IntakeInputIssue? = null,
        val preparing: Boolean = false,
        val generalError: String? = null,
    ) : IntakeUiState {
        val isEmpty: Boolean get() = rawInput.isBlank()
        val canPreview: Boolean get() = rawInput.isNotBlank() && !preparing
    }

    data class Preview(
        val draft: IntakeDraft,
        val removingItemId: IntakeItemId? = null,
        val generalError: String? = null,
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
    ) : IntakeUiState

    data class Result(val result: IntakeResult) : IntakeUiState
}