package com.dunodoge.flowpage.feature.intake

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.dunodoge.flowpage.core.contracts.AppResult
import com.dunodoge.flowpage.core.contracts.CaptureKind
import com.dunodoge.flowpage.core.contracts.CaptureOutcome
import com.dunodoge.flowpage.core.contracts.CaptureUseCase
import com.dunodoge.flowpage.core.contracts.Connectivity
import com.dunodoge.flowpage.core.contracts.IntakeDraft
import com.dunodoge.flowpage.core.contracts.IntakeItem
import com.dunodoge.flowpage.core.contracts.IntakeSource
import com.dunodoge.flowpage.core.contracts.IntakeUseCases
import com.dunodoge.flowpage.core.contracts.IntakeValidation
import com.dunodoge.flowpage.core.contracts.PrepareIntakeRequest
import com.dunodoge.flowpage.core.intake.IntakePreviewUseCase
import com.dunodoge.flowpage.core.model.BatchId
import com.dunodoge.flowpage.core.model.DraftId
import com.dunodoge.flowpage.core.model.IntakeItemId
import com.dunodoge.flowpage.feature.common.ConnectivitySource
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.UUID

/**
 * UDF ViewModel for the intake screen (tasks 4.6/4.7, converged in 4.10).
 *
 * Every state transition is expressed as an [IntakeEvent] and computed by the pure [IntakeStateReducer];
 * the ViewModel only performs I/O and persistence. The screen is a pure function of one [IntakeUiState].
 *
 * - [onPreview] prepares a private draft (zero collection facts); only a saveable input enters Preview.
 * - [onConfirm] streams real per-item progress (never a synthetic bar, I06/I17) and, after the item is
 *   safely committed, runs a POST-COMMIT metadata capture that NEVER rolls the bookmark back (I12/I13):
 *   offline leaves it honestly PENDING (待获取/待同步), a providerless source is UNSUPPORTED, a failure is
 *   FAILED with a readable fallback title and a retry entry.
 * - A local write failure is reported as "未收藏" with the input + preview retained; retry replays the
 *   SAME `batchId` so the per-item operationId is stable and at most one bookmark is ever written (I14).
 * - Existing targets are re-evaluated against the current facts at commit time, so a target deleted
 *   after the preview becomes a NEW bookmark instead of navigating to a deleted object (I16).
 * - Draft + batchId live in [SavedStateHandle], so a process restart resumes the same context (no
 *   duplicate write).
 */
class IntakeViewModel(
    private val savedStateHandle: SavedStateHandle,
    private val intakeUseCases: IntakeUseCases,
    private val previewUseCase: IntakePreviewUseCase,
    private val workDispatcher: CoroutineDispatcher = Dispatchers.Default,
    private val idGenerator: () -> String = { UUID.randomUUID().toString() },
    /**
     * One-shot clipboard reader for the paste entry (task 4.9). Null disables the paste action entirely
     * (no entry shown). It is only invoked from [onPaste], never read in the background.
     */
    private val clipboardReader: (() -> String?)? = null,
    /**
     * Post-commit metadata capture (task 4.5), wired in 4.10 for I12/I13. Null leaves a saved bookmark's
     * enrichment honestly PENDING (no capture attempted) instead of faking completion.
     */
    private val captureUseCase: CaptureUseCase? = null,
    /** Device connectivity (task 5.3). Offline never blocks a local save; it only leaves capture pending. */
    private val connectivitySource: ConnectivitySource? = null,
) : ViewModel() {

    private val initialConnectivity: Connectivity =
        connectivitySource?.connectivity?.value ?: Connectivity.ONLINE

    private val _uiState = MutableStateFlow<IntakeUiState>(
        IntakeUiState.Editing(
            rawInput = savedStateHandle.get<String>(KEY_RAW_INPUT).orEmpty(),
            connectivity = initialConnectivity,
        ),
    )
    val uiState: StateFlow<IntakeUiState> = _uiState.asStateFlow()

    /** Draft currently previewed/confirmed, retained so a failed item can be retried under the same batch. */
    private var activeDraft: IntakeDraft? = null

    /** The in-flight/finished confirmation run (counts + per-item enrichment), for retry + enrichment. */
    private var activeConfirm: IntakeConfirmState? = null

    /** Which entry produced the current draft. Every external source funnels through the same prepare. */
    private var previewSource: IntakeSource = IntakeSource.MANUAL

    init {
        // Restore the prepared draft after configuration change / process death so the preview survives.
        savedStateHandle.get<String>(KEY_DRAFT_ID)?.let { storedDraftId ->
            viewModelScope.launch {
                val restored = withContext(workDispatcher) { previewUseCase.preview(DraftId(storedDraftId)) }
                if (restored is AppResult.Success && restored.value.items.isNotEmpty()) {
                    activeDraft = restored.value
                    dispatch(IntakeEvent.PreviewReady(restored.value))
                } else {
                    savedStateHandle[KEY_DRAFT_ID] = null
                }
            }
        }
        connectivitySource?.let { source ->
            viewModelScope.launch {
                source.connectivity.collect { dispatch(IntakeEvent.ConnectivityChanged(it)) }
            }
        }
    }

    fun onInputChange(value: String) {
        savedStateHandle[KEY_RAW_INPUT] = value
        dispatch(IntakeEvent.InputChanged(value))
    }

    /**
     * Seeds the draft from a system entry (ACTION_SEND / ACTION_VIEW / DRAG). The raw text runs the
     * exact same prepare -> preview path as a manual input, so an external source can never bypass
     * validation, normalization or de-duplication. Nothing is committed until the user confirms.
     */
    fun applyExternalLaunch(source: IntakeSource, rawText: String) {
        val trimmed = rawText.trim()
        if (trimmed.isEmpty()) {
            dispatch(IntakeEvent.PrepareRejected("", IntakeInputIssue.EMPTY))
            return
        }
        previewSource = source
        savedStateHandle[KEY_RAW_INPUT] = trimmed
        dispatch(IntakeEvent.InputChanged(trimmed))
        onPreview()
    }

    /**
     * Reads the clipboard only when the user taps paste (task 4.9). A failed/empty read leaves the
     * current input untouched and reports it; a non-empty read is shown and previewed like any input.
     */
    fun onPaste() {
        val reader = clipboardReader ?: return
        val current = savedStateHandle.get<String>(KEY_RAW_INPUT).orEmpty()
        val text = runCatching { reader() }.getOrNull()?.trim()
        if (text.isNullOrEmpty()) {
            dispatch(IntakeEvent.ClipboardUnavailable(current))
            return
        }
        previewSource = IntakeSource.PASTE
        savedStateHandle[KEY_RAW_INPUT] = text
        dispatch(IntakeEvent.InputChanged(text))
        onPreview()
    }

    fun onPreview() {
        val raw = savedStateHandle.get<String>(KEY_RAW_INPUT).orEmpty()
        if (raw.isBlank()) {
            dispatch(IntakeEvent.PrepareRejected(raw, IntakeInputIssue.EMPTY))
            return
        }
        val current = _uiState.value
        if (current is IntakeUiState.Editing && current.preparing) return
        dispatch(IntakeEvent.PrepareStarted(raw))
        viewModelScope.launch {
            val prepared = withContext(workDispatcher) {
                intakeUseCases.prepare(PrepareIntakeRequest(source = previewSource, rawInputs = listOf(raw)))
            }
            when (prepared) {
                is AppResult.Failure ->
                    dispatch(IntakeEvent.PrepareFailed(raw, IntakeError.PreviewFailed(prepared.error)))

                is AppResult.Success -> handlePrepared(raw, prepared.value)
            }
        }
    }

    private suspend fun handlePrepared(raw: String, draft: IntakeDraft) {
        if (draft.items.isEmpty() || draft.items.none { it.validation == IntakeValidation.OK }) {
            dispatch(IntakeEvent.PrepareRejected(raw, issueFor(draft.items)))
            return
        }
        when (val previewed = withContext(workDispatcher) { previewUseCase.preview(draft.draftId) }) {
            is AppResult.Failure ->
                dispatch(IntakeEvent.PrepareFailed(raw, IntakeError.PreviewFailed(previewed.error)))

            is AppResult.Success -> {
                activeDraft = previewed.value
                savedStateHandle[KEY_DRAFT_ID] = previewed.value.draftId.value
                dispatch(IntakeEvent.PreviewReady(previewed.value))
            }
        }
    }

    fun onRemoveItem(itemId: IntakeItemId) {
        val preview = _uiState.value as? IntakeUiState.Preview ?: return
        if (preview.removingItemId != null) return
        dispatch(IntakeEvent.RemovalStarted(itemId))
        viewModelScope.launch {
            when (val removed = intakeUseCases.removeItem(preview.draft.draftId, itemId)) {
                is AppResult.Success -> {
                    activeDraft = removed.value
                    dispatch(IntakeEvent.Removed(removed.value))
                }

                is AppResult.Failure ->
                    dispatch(IntakeEvent.RemovalFailed(IntakeError.PreviewFailed(removed.error)))
            }
        }
    }

    fun onConfirm() {
        val preview = _uiState.value as? IntakeUiState.Preview ?: return
        if (!preview.canConfirm || preview.removingItemId != null) return
        activeDraft = preview.draft
        startConfirm(preview.draft)
    }

    fun onRetryFailed() {
        val result = _uiState.value as? IntakeUiState.Result ?: return
        if (!result.result.hasFailed) return
        val draft = activeDraft ?: return
        startConfirm(draft)
    }

    /**
     * Re-captures metadata for one saved-but-not-enriched item (the "稍后重试抓取" entry, I13). Offline is
     * a no-op that keeps the item honestly PENDING rather than faking success.
     */
    fun onRetryCapture(itemId: IntakeItemId) {
        val result = _uiState.value as? IntakeUiState.Result ?: return
        val item = result.result.savedItems.firstOrNull { it.itemId == itemId } ?: return
        if (!item.canRetryCapture) return
        val capture = captureUseCase ?: return
        if (currentConnectivity() == Connectivity.OFFLINE) {
            // Keep the truthful pending state; a retry while offline must not fabricate progress.
            dispatch(IntakeEvent.EnrichmentUpdated(item.copy(status = IntakeEnrichmentStatus.PENDING, error = null)))
            return
        }
        viewModelScope.launch {
            val inFlight = item.copy(status = IntakeEnrichmentStatus.PENDING, error = null)
            dispatch(IntakeEvent.EnrichmentUpdated(inFlight))
            val updated = captureOne(inFlight, capture)
            activeConfirm = activeConfirm?.withEnrichment(updated)
            dispatch(IntakeEvent.EnrichmentUpdated(updated))
        }
    }

    private fun startConfirm(draft: IntakeDraft) {
        val selected = draft.items.count { it.selected }
        if (selected <= 0) return
        val initial = IntakeProgressSnapshot(
            processed = 0,
            total = selected,
            newCount = 0,
            existingCount = 0,
            invalidCount = 0,
            failedCount = 0,
        )
        // Show the real 0/N progress synchronously; capture/enrichment happens AFTER commit.
        dispatch(IntakeEvent.ConfirmStarted(draft, initial))
        viewModelScope.launch {
            var confirm = IntakeConfirmState(draft = draft, progress = initial)
            intakeUseCases.confirm(draft.draftId, persistedBatchId()).collect { event ->
                confirm = confirm.withProgress(event)
                if (!event.done) dispatch(IntakeEvent.ConfirmProgressed(draft, confirm.progress))
            }
            activeConfirm = confirm
            activeDraft = draft
            dispatch(IntakeEvent.ConfirmCompleted(confirm.toResult()))
            enrichSavedItems(confirm)
        }
    }

    /**
     * Post-commit enrichment (I12/I13). The bookmark is already saved, so every outcome only updates the
     * enrichment dimension and never rolls the bookmark back. Offline keeps NEW items PENDING (待获取).
     */
    private fun enrichSavedItems(confirm: IntakeConfirmState) {
        val capture = captureUseCase ?: return
        val pendingNew = confirm.savedItems.filter {
            it.status == IntakeEnrichmentStatus.PENDING && it.bookmarkId != null && it.version != null
        }
        if (pendingNew.isEmpty()) return
        viewModelScope.launch {
            for (item in pendingNew) {
                val updated = if (currentConnectivity() == Connectivity.OFFLINE) {
                    item
                } else {
                    captureOne(item, capture)
                }
                activeConfirm = activeConfirm?.withEnrichment(updated)
                dispatch(IntakeEvent.EnrichmentUpdated(updated))
            }
        }
    }

    private suspend fun captureOne(item: IntakeSavedItem, capture: CaptureUseCase): IntakeSavedItem {
        val bookmarkId = item.bookmarkId ?: return item
        val version = item.version ?: return item
        return when (val result = withContext(workDispatcher) {
            capture.capture(bookmarkId, version, CaptureKind.METADATA)
        }) {
            is AppResult.Failure -> item.copy(status = IntakeEnrichmentStatus.FAILED, error = result.error)
            is AppResult.Success -> when (val outcome = result.value) {
                is CaptureOutcome.Captured -> item.copy(status = IntakeEnrichmentStatus.CAPTURED, error = null)
                CaptureOutcome.Pending -> item.copy(status = IntakeEnrichmentStatus.PENDING, error = null)
                is CaptureOutcome.Unsupported -> item.copy(status = IntakeEnrichmentStatus.UNSUPPORTED)
                is CaptureOutcome.Failed -> item.copy(status = IntakeEnrichmentStatus.FAILED, error = outcome.error)
                is CaptureOutcome.Rejected -> item.copy(status = IntakeEnrichmentStatus.STALE)
            }
        }
    }

    fun onBackToEdit() {
        val preview = _uiState.value as? IntakeUiState.Preview ?: return
        viewModelScope.launch { intakeUseCases.cancel(preview.draft.draftId) }
        savedStateHandle[KEY_DRAFT_ID] = null
        activeDraft = null
        activeConfirm = null
        dispatch(IntakeEvent.BackToEdit(savedStateHandle.get<String>(KEY_RAW_INPUT).orEmpty()))
        // Keep the raw input for editing but reset the persisted draft id.
        savedStateHandle[KEY_RAW_INPUT] = savedStateHandle.get<String>(KEY_RAW_INPUT).orEmpty()
    }

    fun onCancel() {
        cancelCurrentDraft()
        reset()
    }

    fun onComplete() {
        cancelCurrentDraft()
        reset()
    }

    private fun cancelCurrentDraft() {
        currentDraftId()?.let { draftId -> viewModelScope.launch { intakeUseCases.cancel(draftId) } }
    }

    private fun reset() {
        clearTransient()
        dispatch(IntakeEvent.Reset)
    }

    private fun currentConnectivity(): Connectivity =
        connectivitySource?.connectivity?.value ?: Connectivity.ONLINE

    private fun currentDraftId(): DraftId? {
        val fromState = when (val state = _uiState.value) {
            is IntakeUiState.Preview -> state.draft.draftId
            is IntakeUiState.Confirming -> state.draft.draftId
            else -> null
        }
        return fromState ?: savedStateHandle.get<String>(KEY_DRAFT_ID)?.let(::DraftId)
    }

    /** One batchId per confirmation lifecycle: retries reuse it so item operationIds stay stable. */
    private fun persistedBatchId(): BatchId {
        savedStateHandle.get<String>(KEY_BATCH_ID)?.let { return BatchId(it) }
        val created = idGenerator()
        savedStateHandle[KEY_BATCH_ID] = created
        return BatchId(created)
    }

    private fun clearTransient() {
        savedStateHandle[KEY_RAW_INPUT] = ""
        savedStateHandle[KEY_DRAFT_ID] = null
        savedStateHandle[KEY_BATCH_ID] = null
        activeDraft = null
        activeConfirm = null
    }

    private fun dispatch(event: IntakeEvent) {
        _uiState.value = IntakeStateReducer.reduce(_uiState.value, event)
    }

    private fun issueFor(items: List<IntakeItem>): IntakeInputIssue = when {
        items.isEmpty() -> IntakeInputIssue.NO_SAFE_URL
        items.any { it.validation == IntakeValidation.MALFORMED } -> IntakeInputIssue.MALFORMED
        items.any { it.validation == IntakeValidation.UNSAFE_SCHEME } -> IntakeInputIssue.UNSAFE_SCHEME
        else -> IntakeInputIssue.NO_SAFE_URL
    }

    private companion object {
        const val KEY_RAW_INPUT = "intake_raw_input"
        const val KEY_DRAFT_ID = "intake_draft_id"
        const val KEY_BATCH_ID = "intake_batch_id"
    }
}