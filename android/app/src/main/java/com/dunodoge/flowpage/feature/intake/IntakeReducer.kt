package com.dunodoge.flowpage.feature.intake

import com.dunodoge.flowpage.core.contracts.Connectivity
import com.dunodoge.flowpage.core.contracts.IntakeDraft
import com.dunodoge.flowpage.core.contracts.IntakeItemOutcome
import com.dunodoge.flowpage.core.contracts.IntakeProgress
import com.dunodoge.flowpage.core.intake.FallbackTitles
import com.dunodoge.flowpage.core.model.IntakeItemId

/**
 * Closed set of intents the intake screen can dispatch. Every phase transition is expressed as an
 * event so the reducer — not scattered ViewModel writes — owns the legal state space (design D22).
 */
sealed interface IntakeEvent {

    data class InputChanged(val rawInput: String) : IntakeEvent

    data class ClipboardUnavailable(val rawInput: String) : IntakeEvent

    data class PrepareStarted(val rawInput: String) : IntakeEvent

    data class PrepareRejected(val rawInput: String, val issue: IntakeInputIssue) : IntakeEvent

    data class PrepareFailed(val rawInput: String, val error: IntakeError) : IntakeEvent

    data class PreviewReady(val draft: IntakeDraft) : IntakeEvent

    data class RemovalStarted(val itemId: IntakeItemId) : IntakeEvent

    data class Removed(val draft: IntakeDraft) : IntakeEvent

    data class RemovalFailed(val error: IntakeError) : IntakeEvent

    data class ConfirmStarted(val draft: IntakeDraft, val progress: IntakeProgressSnapshot) : IntakeEvent

    data class ConfirmProgressed(val draft: IntakeDraft, val progress: IntakeProgressSnapshot) : IntakeEvent

    data class ConfirmCompleted(val result: IntakeResult) : IntakeEvent

    data class EnrichmentUpdated(val savedItem: IntakeSavedItem) : IntakeEvent

    data class ConnectivityChanged(val connectivity: Connectivity) : IntakeEvent

    data class BackToEdit(val rawInput: String) : IntakeEvent

    data object Reset : IntakeEvent
}

/**
 * Pure reducer for [IntakeUiState] (design D22 "orthogonal state, never boolean-packed"). The ViewModel
 * only dispatches [IntakeEvent]s; the legal state space — including connectivity preserved across every
 * phase and enrichment merged into the result by item — is decided here and is unit-testable without a
 * dispatcher or repository.
 */
object IntakeStateReducer {

    fun reduce(state: IntakeUiState, event: IntakeEvent): IntakeUiState = when (event) {
        is IntakeEvent.InputChanged ->
            IntakeUiState.Editing(rawInput = event.rawInput, connectivity = state.connectivity)

        is IntakeEvent.ClipboardUnavailable -> IntakeUiState.Editing(
            rawInput = event.rawInput,
            issue = IntakeInputIssue.CLIPBOARD_UNAVAILABLE,
            connectivity = state.connectivity,
        )

        is IntakeEvent.PrepareStarted ->
            IntakeUiState.Editing(rawInput = event.rawInput, preparing = true, connectivity = state.connectivity)

        is IntakeEvent.PrepareRejected ->
            IntakeUiState.Editing(rawInput = event.rawInput, issue = event.issue, connectivity = state.connectivity)

        is IntakeEvent.PrepareFailed ->
            IntakeUiState.Editing(rawInput = event.rawInput, error = event.error, connectivity = state.connectivity)

        is IntakeEvent.PreviewReady ->
            IntakeUiState.Preview(draft = event.draft, connectivity = state.connectivity)

        is IntakeEvent.RemovalStarted ->
            (state as? IntakeUiState.Preview)?.copy(removingItemId = event.itemId) ?: state

        is IntakeEvent.Removed ->
            IntakeUiState.Preview(draft = event.draft, connectivity = state.connectivity)

        is IntakeEvent.RemovalFailed ->
            (state as? IntakeUiState.Preview)?.copy(removingItemId = null, error = event.error) ?: state

        is IntakeEvent.ConfirmStarted ->
            IntakeUiState.Confirming(draft = event.draft, progress = event.progress, connectivity = state.connectivity)

        is IntakeEvent.ConfirmProgressed ->
            IntakeUiState.Confirming(draft = event.draft, progress = event.progress, connectivity = state.connectivity)

        is IntakeEvent.ConfirmCompleted ->
            IntakeUiState.Result(result = event.result, connectivity = state.connectivity)

        is IntakeEvent.EnrichmentUpdated ->
            (state as? IntakeUiState.Result)?.let { it.copy(result = it.result.withEnrichment(event.savedItem)) } ?: state

        is IntakeEvent.ConnectivityChanged -> state.withConnectivity(event.connectivity)

        is IntakeEvent.BackToEdit ->
            IntakeUiState.Editing(rawInput = event.rawInput, connectivity = state.connectivity)

        IntakeEvent.Reset -> IntakeUiState.Editing()
    }

    private fun IntakeUiState.withConnectivity(connectivity: Connectivity): IntakeUiState = when (this) {
        is IntakeUiState.Editing -> copy(connectivity = connectivity)
        is IntakeUiState.Preview -> copy(connectivity = connectivity)
        is IntakeUiState.Confirming -> copy(connectivity = connectivity)
        is IntakeUiState.Result -> copy(connectivity = connectivity)
    }

    private fun IntakeResult.withEnrichment(item: IntakeSavedItem): IntakeResult =
        copy(savedItems = savedItems.map { if (it.itemId == item.itemId) item else it })
}

/**
 * Immutable accumulator for one confirmation run (design D05). It folds real [IntakeProgress] events into
 * conserved counts plus the per-item enrichment dimension, so the ViewModel never hand-assembles counts
 * or mixes booleans. Pure and independent of dispatch, so it is directly unit-testable.
 *
 * Enrichment seeds: a NEW item starts [IntakeEnrichmentStatus.PENDING] (metadata not fetched yet) and a
 * post-commit capture flips it to CAPTURED/FAILED/UNSUPPORTED/STALE; an EXISTING item starts
 * [IntakeEnrichmentStatus.ALREADY_PRESENT] (no capture needed).
 */
data class IntakeConfirmState(
    val draft: IntakeDraft,
    val progress: IntakeProgressSnapshot,
    val failedItemIds: List<IntakeItemId> = emptyList(),
    val savedItems: List<IntakeSavedItem> = emptyList(),
) {

    fun withProgress(event: IntakeProgress): IntakeConfirmState {
        val nextProgress = progress.withOutcome(event.outcome).copy(processed = event.processed, total = event.total)
        val nextFailed = if (event.outcome == IntakeItemOutcome.FAILED) failedItemIds + event.itemId else failedItemIds
        val nextSaved = when (event.outcome) {
            IntakeItemOutcome.NEW -> upsert(seed(event, IntakeEnrichmentStatus.PENDING))
            IntakeItemOutcome.EXISTING -> upsert(seed(event, IntakeEnrichmentStatus.ALREADY_PRESENT))
            IntakeItemOutcome.INVALID, IntakeItemOutcome.FAILED -> savedItems
        }
        return copy(progress = nextProgress, failedItemIds = nextFailed, savedItems = nextSaved)
    }

    fun withEnrichment(item: IntakeSavedItem): IntakeConfirmState =
        copy(savedItems = savedItems.map { if (it.itemId == item.itemId) item else it })

    fun toResult(): IntakeResult = IntakeResult(
        total = progress.total,
        newCount = progress.newCount,
        existingCount = progress.existingCount,
        invalidCount = progress.invalidCount,
        failedCount = progress.failedCount,
        failedItemIds = failedItemIds,
        savedItems = savedItems,
    )

    private fun seed(event: IntakeProgress, status: IntakeEnrichmentStatus): IntakeSavedItem {
        val item = draft.items.firstOrNull { it.itemId == event.itemId }
        val url = item?.normalizedUrl?.value ?: item?.candidateUrl ?: item?.rawText ?: ""
        return IntakeSavedItem(
            itemId = event.itemId,
            bookmarkId = event.bookmarkId,
            version = event.bookmarkVersion,
            url = url,
            fallbackTitle = FallbackTitles.of(url),
            status = status,
        )
    }

    private fun upsert(item: IntakeSavedItem): List<IntakeSavedItem> =
        savedItems.filterNot { it.itemId == item.itemId } + item
}