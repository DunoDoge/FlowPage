package com.dunodoge.flowpage.feature.intake

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.dunodoge.flowpage.core.contracts.AppResult
import com.dunodoge.flowpage.core.contracts.IntakeDraft
import com.dunodoge.flowpage.core.contracts.IntakeItem
import com.dunodoge.flowpage.core.contracts.IntakeItemOutcome
import com.dunodoge.flowpage.core.contracts.IntakeProgress
import com.dunodoge.flowpage.core.contracts.IntakeSource
import com.dunodoge.flowpage.core.contracts.IntakeUseCases
import com.dunodoge.flowpage.core.contracts.IntakeValidation
import com.dunodoge.flowpage.core.contracts.PrepareIntakeRequest
import com.dunodoge.flowpage.core.intake.IntakePreviewUseCase
import com.dunodoge.flowpage.core.model.BatchId
import com.dunodoge.flowpage.core.model.DraftId
import com.dunodoge.flowpage.core.model.IntakeItemId
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.UUID

/**
 * UDF ViewModel for the intake screen (tasks 4.6/4.7).
 *
 * The screen is a pure function of one [IntakeUiState]. All writes go through the real
 * [IntakeUseCases] / [IntakePreviewUseCase]:
 * - [onPreview] prepares a private draft (zero collection facts) and, only if at least one saveable link
 *   is recognized, enters [IntakeUiState.Preview]; an empty or unrecognizable input stays in
 *   [IntakeUiState.Editing] with a specific, fixable issue (I02/I11).
 * - [onConfirm] streams the real per-item [IntakeProgress] and accumulates counts only from emitted
 *   events — never a synthetic bar (I06/I17). NEW/EXISTING/INVALID/FAILED always conserve `total`.
 * - [onRetryFailed] replays the retained draft under the SAME `batchId`; the per-item operationId is
 *   `batchId + itemId`, so already-committed items are idempotent (no duplicates) and only failed items
 *   get a second attempt (I06/I14).
 * - [onCancel] / [onBackToEdit] delete only the private draft — zero collection writes.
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
) : ViewModel() {

    private val _uiState = MutableStateFlow<IntakeUiState>(
        IntakeUiState.Editing(rawInput = savedStateHandle.get<String>(KEY_RAW_INPUT).orEmpty()),
    )
    val uiState: StateFlow<IntakeUiState> = _uiState.asStateFlow()

    /** Draft currently previewed/confirmed, retained so a failed item can be retried under the same batch. */
    private var activeDraft: IntakeDraft? = null

    /** Which entry produced the current draft. Every external source funnels through the same prepare. */
    private var previewSource: IntakeSource = IntakeSource.MANUAL

    init {
        // Restore the prepared draft after configuration change / process death so the preview survives.
        savedStateHandle.get<String>(KEY_DRAFT_ID)?.let { storedDraftId ->
            viewModelScope.launch {
                val restored = withContext(workDispatcher) { previewUseCase.preview(DraftId(storedDraftId)) }
                if (restored is AppResult.Success && restored.value.items.isNotEmpty()) {
                    activeDraft = restored.value
                    _uiState.value = IntakeUiState.Preview(restored.value)
                } else {
                    savedStateHandle[KEY_DRAFT_ID] = null
                }
            }
        }
    }

    fun onInputChange(value: String) {
        savedStateHandle[KEY_RAW_INPUT] = value
        _uiState.value = IntakeUiState.Editing(rawInput = value)
    }

    /**
     * Seeds the draft from a system entry (ACTION_SEND / ACTION_VIEW / DRAG). The raw text runs the
     * exact same prepare -> preview path as a manual input, so an external source can never bypass
     * validation, normalization or de-duplication. Nothing is committed until the user confirms.
     */
    fun applyExternalLaunch(source: IntakeSource, rawText: String) {
        val trimmed = rawText.trim()
        if (trimmed.isEmpty()) {
            _uiState.value = IntakeUiState.Editing(rawInput = "", issue = IntakeInputIssue.EMPTY)
            return
        }
        previewSource = source
        savedStateHandle[KEY_RAW_INPUT] = trimmed
        _uiState.value = IntakeUiState.Editing(rawInput = trimmed)
        onPreview()
    }

    /**
     * Reads the clipboard only when the user taps paste (task 4.9). A failed/empty read leaves the
     * current input untouched and reports it; a non-empty read is shown and previewed like any input,
     * so "no link" surfaces the same fixable hint and writes nothing.
     */
    fun onPaste() {
        val reader = clipboardReader ?: return
        val current = savedStateHandle.get<String>(KEY_RAW_INPUT).orEmpty()
        val text = runCatching { reader() }.getOrNull()?.trim()
        if (text.isNullOrEmpty()) {
            _uiState.value = IntakeUiState.Editing(
                rawInput = current,
                issue = IntakeInputIssue.CLIPBOARD_UNAVAILABLE,
            )
            return
        }
        previewSource = IntakeSource.PASTE
        savedStateHandle[KEY_RAW_INPUT] = text
        _uiState.value = IntakeUiState.Editing(rawInput = text)
        onPreview()
    }

    fun onPreview() {
        val raw = savedStateHandle.get<String>(KEY_RAW_INPUT).orEmpty()
        if (raw.isBlank()) {
            _uiState.value = IntakeUiState.Editing(rawInput = raw, issue = IntakeInputIssue.EMPTY)
            return
        }
        val current = _uiState.value
        if (current is IntakeUiState.Editing && current.preparing) return
        _uiState.value = IntakeUiState.Editing(rawInput = raw, preparing = true)
        viewModelScope.launch {
            val prepared = withContext(workDispatcher) {
                intakeUseCases.prepare(PrepareIntakeRequest(source = previewSource, rawInputs = listOf(raw)))
            }
            when (prepared) {
                is AppResult.Failure ->
                    _uiState.value = IntakeUiState.Editing(rawInput = raw, generalError = prepared.error.userMessage)

                is AppResult.Success -> handlePrepared(raw, prepared.value)
            }
        }
    }

    private suspend fun handlePrepared(raw: String, draft: IntakeDraft) {
        if (draft.items.isEmpty() || draft.items.none { it.validation == IntakeValidation.OK }) {
            _uiState.value = IntakeUiState.Editing(rawInput = raw, issue = issueFor(draft.items))
            return
        }
        when (val previewed = withContext(workDispatcher) { previewUseCase.preview(draft.draftId) }) {
            is AppResult.Failure ->
                _uiState.value = IntakeUiState.Editing(rawInput = raw, generalError = previewed.error.userMessage)

            is AppResult.Success -> {
                activeDraft = previewed.value
                savedStateHandle[KEY_DRAFT_ID] = previewed.value.draftId.value
                _uiState.value = IntakeUiState.Preview(previewed.value)
            }
        }
    }

    fun onRemoveItem(itemId: IntakeItemId) {
        val preview = _uiState.value as? IntakeUiState.Preview ?: return
        if (preview.removingItemId != null) return
        _uiState.value = preview.copy(removingItemId = itemId)
        viewModelScope.launch {
            when (val removed = intakeUseCases.removeItem(preview.draft.draftId, itemId)) {
                is AppResult.Success -> {
                    activeDraft = removed.value
                    _uiState.value = IntakeUiState.Preview(removed.value)
                }

                is AppResult.Failure ->
                    _uiState.value = preview.copy(removingItemId = null, generalError = removed.error.userMessage)
            }
        }
    }

    fun onConfirm() {
        val preview = _uiState.value as? IntakeUiState.Preview ?: return
        if (!preview.canConfirm) return
        activeDraft = preview.draft
        runConfirm(preview.draft, persistedBatchId())
    }

    fun onRetryFailed() {
        val result = _uiState.value as? IntakeUiState.Result ?: return
        if (!result.result.hasFailed) return
        val draft = activeDraft ?: return
        runConfirm(draft, persistedBatchId())
    }

    private fun runConfirm(draft: IntakeDraft, batchId: BatchId) {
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
        _uiState.value = IntakeUiState.Confirming(draft, initial)
        viewModelScope.launch {
            var progress = initial
            val failedItemIds = ArrayList<IntakeItemId>()
            intakeUseCases.confirm(draft.draftId, batchId).collect { event: IntakeProgress ->
                progress = progress.withOutcome(event.outcome).copy(processed = event.processed, total = event.total)
                if (event.outcome == IntakeItemOutcome.FAILED) failedItemIds += event.itemId
                if (!event.done) {
                    _uiState.value = IntakeUiState.Confirming(draft, progress)
                }
            }
            _uiState.value = IntakeUiState.Result(
                IntakeResult(
                    total = progress.total,
                    newCount = progress.newCount,
                    existingCount = progress.existingCount,
                    invalidCount = progress.invalidCount,
                    failedCount = progress.failedCount,
                    failedItemIds = failedItemIds,
                ),
            )
        }
    }

    fun onBackToEdit() {
        val preview = _uiState.value as? IntakeUiState.Preview ?: return
        viewModelScope.launch { intakeUseCases.cancel(preview.draft.draftId) }
        savedStateHandle[KEY_DRAFT_ID] = null
        activeDraft = null
        _uiState.value = IntakeUiState.Editing(rawInput = savedStateHandle.get<String>(KEY_RAW_INPUT).orEmpty())
    }

    fun onCancel() {
        currentDraftId()?.let { draftId -> viewModelScope.launch { intakeUseCases.cancel(draftId) } }
        clearTransient()
        _uiState.value = IntakeUiState.Editing()
    }

    fun onComplete() {
        currentDraftId()?.let { draftId -> viewModelScope.launch { intakeUseCases.cancel(draftId) } }
        clearTransient()
        _uiState.value = IntakeUiState.Editing()
    }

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