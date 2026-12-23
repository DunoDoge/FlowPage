package com.dunodoge.flowpage.feature.transfer

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.dunodoge.flowpage.core.contracts.AppResult
import com.dunodoge.flowpage.core.contracts.ImportItemStatus
import com.dunodoge.flowpage.core.contracts.ImportMergePolicy
import com.dunodoge.flowpage.core.contracts.ImportMetadataField
import com.dunodoge.flowpage.core.contracts.ImportPreview
import com.dunodoge.flowpage.core.contracts.ImportRequest
import com.dunodoge.flowpage.core.contracts.TransferUseCases
import com.dunodoge.flowpage.core.model.AppErrorCode
import com.dunodoge.flowpage.core.transfer.ImportSourceHolder
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Reads the delivered file's size/display name. Abstracted so the ViewModel is JVM-testable without
 * Android; the production implementation uses ContentResolver (OpenableColumns).
 */
interface ImportFileMetadataResolver {
    fun sizeBytes(uriString: String): Long
    fun displayName(uriString: String): String?
}

/**
 * UDF ViewModel for the import preview/confirm flow (tasks 9.5/9.6).
 *
 * - [onStart]/[onPickFile] write the URI into [ImportSourceHolder] then call [TransferUseCases.prepareImport]
 *   with the declared size; success enters [ImportUiState.Preview], rejections map to a typed
 *   [ImportUiState.Empty]/[ImportUiState.Error] (all zero-write). Nothing is written before confirm.
 * - Merge options are only offered where [ImportPreview.supportedMerge] allows; unselected fields never
 *   change an existing bookmark.
 * - [onConfirm] streams [TransferUseCases.confirmImport] accumulating real per-status counts; `done`
 *   enters [ImportUiState.Result]. [onRetryFailed] re-confirms the SAME previewId (idempotent).
 * - [onCancel] returns to Idle without writing.
 */
class ImportViewModel(
    private val transferUseCases: TransferUseCases,
    private val sourceHolder: ImportSourceHolder,
    private val metadataResolver: ImportFileMetadataResolver,
    private val workDispatcher: CoroutineDispatcher = Dispatchers.Default,
) : ViewModel() {

    private val _uiState = MutableStateFlow<ImportUiState>(ImportUiState.Idle)
    val uiState: StateFlow<ImportUiState> = _uiState.asStateFlow()

    private var activePreview: ImportPreview? = null
    private var lastOptions: ImportMergeOptions = ImportMergeOptions()

    fun onStart(uriString: String?) {
        if (uriString.isNullOrBlank()) {
            _uiState.value = ImportUiState.Idle
            return
        }
        prepare(uriString)
    }

    fun onPickFile(uriString: String?) {
        if (uriString.isNullOrBlank()) return
        prepare(uriString)
    }

    private fun prepare(uriString: String) {
        sourceHolder.set(uriString)
        val size = runCatching { metadataResolver.sizeBytes(uriString) }.getOrDefault(0L)
        val displayName = runCatching { metadataResolver.displayName(uriString) }.getOrNull()
        _uiState.value = ImportUiState.Loading
        viewModelScope.launch {
            val outcome = withContext(workDispatcher) {
                transferUseCases.prepareImport(ImportRequest(sizeBytes = size))
            }
            when (outcome) {
                is AppResult.Success -> handlePreview(outcome.value, displayName)
                is AppResult.Failure -> _uiState.value = failureState(outcome.error.code)
            }
        }
    }

    private fun handlePreview(preview: ImportPreview, displayName: String?) {
        if (preview.totalCount <= 0) {
            _uiState.value = ImportUiState.Empty(ImportFailure.EMPTY)
            return
        }
        activePreview = preview
        val options = ImportMergeOptions(
            mergeFolderAssignment = false,
            title = false,
            note = false,
            preserveFileCreatedAt = preview.supportedMerge.preserveFileCreatedAt,
        )
        _uiState.value = ImportUiState.Preview(preview, options, displayName)
    }

    private fun failureState(code: AppErrorCode): ImportUiState = when (code) {
        AppErrorCode.IMPORT_EMPTY -> ImportUiState.Empty(ImportFailure.EMPTY)
        AppErrorCode.IMPORT_TOO_LARGE -> ImportUiState.Error(ImportFailure.TOO_LARGE)
        AppErrorCode.IMPORT_UNSUPPORTED -> ImportUiState.Error(ImportFailure.UNSUPPORTED)
        AppErrorCode.IMPORT_STRUCTURE_INVALID -> ImportUiState.Error(ImportFailure.STRUCTURE_INVALID)
        AppErrorCode.UNSUPPORTED_SCHEMA -> ImportUiState.Error(ImportFailure.FUTURE_VERSION)
        AppErrorCode.PERMISSION_DENIED -> ImportUiState.Error(ImportFailure.PERMISSION_DENIED)
        else -> ImportUiState.Error(ImportFailure.UNKNOWN)
    }

    fun setMergeFolderAssignment(enabled: Boolean) = updateOptions { state ->
        if (state.preview.supportedMerge.mergeFolderAssignment) {
            state.options.copy(mergeFolderAssignment = enabled)
        } else {
            state.options
        }
    }

    fun setMetadataField(field: ImportMetadataField, enabled: Boolean) = updateOptions { state ->
        if (field !in state.preview.supportedMerge.metadataFields) {
            state.options
        } else {
            when (field) {
                ImportMetadataField.TITLE -> state.options.copy(title = enabled)
                ImportMetadataField.NOTE -> state.options.copy(note = enabled)
            }
        }
    }

    fun setPreserveCreatedAt(enabled: Boolean) = updateOptions { state ->
        state.options.copy(preserveFileCreatedAt = enabled)
    }

    private fun updateOptions(transform: (ImportUiState.Preview) -> ImportMergeOptions) {
        val state = _uiState.value as? ImportUiState.Preview ?: return
        _uiState.value = state.copy(options = transform(state))
    }

    fun onConfirm() {
        val state = _uiState.value as? ImportUiState.Preview ?: return
        startConfirm(state.preview, state.options)
    }

    fun onRetryFailed() {
        val state = _uiState.value as? ImportUiState.Result ?: return
        if (!state.result.hasFailed) return
        val preview = activePreview ?: return
        startConfirm(preview, lastOptions)
    }

    private fun startConfirm(preview: ImportPreview, options: ImportMergeOptions) {
        lastOptions = options
        val total = preview.totalCount
        _uiState.value = ImportUiState.Confirming(preview, ImportProgressSnapshot(total = total))
        viewModelScope.launch {
            var snapshot = ImportProgressSnapshot(total = total)
            val failed = ArrayList<ImportFailedItem>()
            try {
                transferUseCases.confirmImport(preview.previewId, options.toPolicy()).collect { progress ->
                    snapshot = snapshot.withStatus(progress.item.status).copy(processed = progress.processed)
                    if (progress.item.status == ImportItemStatus.FAILED) {
                        failed += ImportFailedItem(progress.item.itemKey, progress.item.error)
                    }
                    if (!progress.done) {
                        _uiState.value = ImportUiState.Confirming(preview, snapshot)
                    }
                }
                _uiState.value = ImportUiState.Result(
                    ImportResult(
                        total = if (total > 0) total else snapshot.processed,
                        newCount = snapshot.newCount,
                        mergedCount = snapshot.mergedCount,
                        existingCount = snapshot.existingCount,
                        skippedCount = snapshot.skippedCount,
                        invalidCount = snapshot.invalidCount,
                        failedCount = snapshot.failedCount,
                        failedItems = failed,
                    ),
                )
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                _uiState.value = ImportUiState.Error(ImportFailure.UNKNOWN)
            }
        }
    }

    fun onCancel() {
        if (_uiState.value is ImportUiState.Confirming) return
        _uiState.value = ImportUiState.Idle
        activePreview = null
    }

    private fun ImportMergeOptions.toPolicy(): ImportMergePolicy {
        val fields = buildSet {
            if (title) add(ImportMetadataField.TITLE)
            if (note) add(ImportMetadataField.NOTE)
        }
        return ImportMergePolicy(
            mergeFolderAssignment = mergeFolderAssignment,
            metadataFields = fields,
            preserveFileCreatedAt = preserveFileCreatedAt,
        )
    }
}