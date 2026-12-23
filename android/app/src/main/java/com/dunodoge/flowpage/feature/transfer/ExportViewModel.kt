package com.dunodoge.flowpage.feature.transfer

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.dunodoge.flowpage.core.contracts.AppResult
import com.dunodoge.flowpage.core.contracts.ExportManifest
import com.dunodoge.flowpage.core.contracts.ExportOutcome
import com.dunodoge.flowpage.core.contracts.ExportRequest
import com.dunodoge.flowpage.core.contracts.SafTarget
import com.dunodoge.flowpage.core.contracts.TransferUseCases
import com.dunodoge.flowpage.core.model.AppErrorCode
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * UDF ViewModel for the settings-context export sheet (task 10.5). It only orchestrates the core
 * [TransferUseCases]: prepare a manifest for the chosen format/range, then write it to the user-granted
 * SAF target and map the real [ExportOutcome]. A [ExportOutcome.RangeChanged] transparently re-prepares
 * a fresh manifest and asks for confirmation again (zero write). All heavy work runs off the main thread.
 */
class ExportViewModel(
    private val transferUseCases: TransferUseCases,
    private val createTarget: (uriString: String) -> SafTarget,
    private val workDispatcher: CoroutineDispatcher = Dispatchers.Default,
) : ViewModel() {

    private val _selection = MutableStateFlow(ExportSelection())
    val selection: StateFlow<ExportSelection> = _selection.asStateFlow()

    private val _uiState = MutableStateFlow<ExportUiState>(ExportUiState.Idle)
    val uiState: StateFlow<ExportUiState> = _uiState.asStateFlow()

    private var rangeGeneration = 0L
    private var job: Job? = null

    init {
        prepare()
    }

    fun setFormat(format: com.dunodoge.flowpage.core.contracts.TransferFileFormat) {
        if (_selection.value.format == format) return
        _selection.value = _selection.value.copy(format = format)
        prepare()
    }

    fun setIncludeTrash(includeTrash: Boolean) {
        if (_selection.value.includeTrash == includeTrash) return
        _selection.value = _selection.value.copy(includeTrash = includeTrash)
        prepare()
    }

    fun refresh() = prepare()

    fun retry() = prepare()

    private fun prepare() {
        job?.cancel()
        _uiState.value = ExportUiState.Preparing
        rangeGeneration += 1
        val generation = rangeGeneration
        val selection = _selection.value
        job = viewModelScope.launch {
            val result = withContext(workDispatcher) {
                transferUseCases.prepareExport(
                    ExportRequest(selection.format, selection.includeTrash, generation),
                )
            }
            _uiState.value = when (result) {
                is AppResult.Success -> ExportUiState.Preview(result.value)
                is AppResult.Failure -> ExportUiState.Failed(result.error.code)
            }
        }
    }

    /** Called with the SAF create-document result (null = user cancelled the picker). */
    fun onTargetChosen(uriString: String?) {
        val current = _uiState.value as? ExportUiState.Preview ?: return
        if (uriString.isNullOrBlank()) {
            _uiState.value = current.copy(notice = ExportNotice.CANCELLED)
            return
        }
        val target = runCatching { createTarget(uriString) }.getOrNull()
        if (target == null) {
            _uiState.value = ExportUiState.Failed(AppErrorCode.LOCAL_WRITE_FAILED)
            return
        }
        _uiState.value = ExportUiState.Saving
        job?.cancel()
        job = viewModelScope.launch {
            val result = withContext(workDispatcher) { transferUseCases.writeExport(current.manifest, target) }
            when (result) {
                is AppResult.Success -> applyOutcome(current, result.value)
                is AppResult.Failure -> _uiState.value = ExportUiState.Failed(result.error.code)
            }
        }
    }

    private fun applyOutcome(preview: ExportUiState.Preview, outcome: ExportOutcome) {
        when (outcome) {
            is ExportOutcome.Written -> _uiState.value = ExportUiState.Written(outcome.displayName, outcome.bytesWritten)
            ExportOutcome.Cancelled -> _uiState.value = preview.copy(notice = ExportNotice.CANCELLED)
            ExportOutcome.RangeChanged -> prepareForRangeChanged()
            is ExportOutcome.Failed -> _uiState.value = ExportUiState.Failed(outcome.error.code)
        }
    }

    private fun prepareForRangeChanged() {
        // NOTE: do not cancel `job` here — this runs inside the current write job; just replace it.
        _uiState.value = ExportUiState.Preparing
        rangeGeneration += 1
        val generation = rangeGeneration
        val selection = _selection.value
        job = viewModelScope.launch {
            val result = withContext(workDispatcher) {
                transferUseCases.prepareExport(
                    ExportRequest(selection.format, selection.includeTrash, generation),
                )
            }
            _uiState.value = when (result) {
                is AppResult.Success -> ExportUiState.Preview(result.value, ExportNotice.RANGE_CHANGED)
                is AppResult.Failure -> ExportUiState.Failed(result.error.code)
            }
        }
    }

    /** Only a non-empty preview exposes the generate action (empty scope disabled). */
    fun currentManifest(): ExportManifest? {
        val preview = _uiState.value as? ExportUiState.Preview ?: return null
        return preview.manifest.takeIf { it.bookmarkCount > 0 }
    }

    fun dismiss() {
        job?.cancel()
        _uiState.value = ExportUiState.Idle
    }

    override fun onCleared() {
        super.onCleared()
        job?.cancel()
    }
}