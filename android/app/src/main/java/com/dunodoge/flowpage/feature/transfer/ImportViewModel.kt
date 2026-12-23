package com.dunodoge.flowpage.feature.transfer

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.dunodoge.flowpage.core.contracts.AppResult
import com.dunodoge.flowpage.core.contracts.ImportItemResult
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
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Reads the delivered file's size/display name. Abstracted so the ViewModel is JVM-testable without
 * Android; the production implementation uses ContentResolver (OpenableColumns). It is invoked from the
 * ViewModel on the IO dispatcher (never on the main thread).
 */
interface ImportFileMetadataResolver {
    fun sizeBytes(uriString: String): Long
    fun displayName(uriString: String): String?
}

/**
 * UDF ViewModel for the import preview/confirm flow (tasks 9.5/9.6).
 *
 * - [onStart]/[onPickFile] write the URI into [ImportSourceHolder] then resolve size/display name ON THE
 *   IO DISPATCHER (a ContentResolver query is blocking) and call [TransferUseCases.prepareImport] on the
 *   work dispatcher; the holder is cleared once the private copy exists. Success enters
 *   [ImportUiState.Preview]; rejections map to a typed [ImportUiState.Empty]/[ImportUiState.Error] (all
 *   zero-write). Nothing is written before confirm.
 * - Merge options are only offered where [ImportPreview.supportedMerge] allows; unselected fields never
 *   change an existing bookmark.
 * - [onConfirm]/[onRetryFailed] stream [TransferUseCases.confirmImport] and keep a per-itemKey status map;
 *   Result counts are ALWAYS summarized from that map, so a retry only updates the previously FAILED items
 *   (succeeded items replay their stored status) and counts never inflate: NEW+MERGED+EXISTING+SKIPPED+
 *   INVALID+FAILED == map size == total.
 * - [onCancel] returns to Idle without writing.
 */
class ImportViewModel(
    private val transferUseCases: TransferUseCases,
    private val sourceHolder: ImportSourceHolder,
    private val metadataResolver: ImportFileMetadataResolver,
    private val workDispatcher: CoroutineDispatcher = Dispatchers.Default,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) : ViewModel() {

    private val _uiState = MutableStateFlow<ImportUiState>(ImportUiState.Idle)
    val uiState: StateFlow<ImportUiState> = _uiState.asStateFlow()

    private var activePreview: ImportPreview? = null
    private var lastOptions: ImportMergeOptions = ImportMergeOptions()

    /** Single source of Result counts, keyed by itemKey so retry updates statuses in place (no double count). */
    private val itemStates = LinkedHashMap<String, ImportItemResult>()
    private var processedThisRun = 0
    private var confirmJob: Job? = null

    fun onStart(uriString: String?) {
        if (uriString.isNullOrBlank()) {
            resetConfirmState()
            activePreview = null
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
        resetConfirmState()
        activePreview = null
        sourceHolder.set(uriString)
        _uiState.value = ImportUiState.Loading
        viewModelScope.launch {
            // A ContentResolver query/openAssetFileDescriptor is blocking: resolve metadata off the main thread.
            val metadata = withContext(ioDispatcher) {
                val size = runCatching { metadataResolver.sizeBytes(uriString) }.getOrDefault(0L)
                val name = runCatching { metadataResolver.displayName(uriString) }.getOrNull()
                size to name
            }
            val outcome = try {
                withContext(workDispatcher) {
                    transferUseCases.prepareImport(ImportRequest(sizeBytes = metadata.first))
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } finally {
                // The private copy already exists after prepareImport returns; the delivered URI is one-shot.
                sourceHolder.clear()
            }
            when (outcome) {
                is AppResult.Success -> handlePreview(outcome.value, metadata.second)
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
        processedThisRun = 0
        _uiState.value = ImportUiState.Confirming(preview, snapshotFrom(total))
        confirmJob = viewModelScope.launch {
            try {
                transferUseCases.confirmImport(preview.previewId, options.toPolicy()).collect { progress ->
                    itemStates[progress.item.itemKey] = progress.item
                    processedThisRun = progress.processed
                    if (!progress.done) {
                        _uiState.value = ImportUiState.Confirming(preview, snapshotFrom(total))
                    }
                }
                _uiState.value = ImportUiState.Result(resultFrom(total))
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                _uiState.value = ImportUiState.Error(ImportFailure.UNKNOWN)
            }
        }
    }

    fun onCancel() {
        if (_uiState.value is ImportUiState.Confirming) return
        cancelConfirm()
        resetConfirmState()
        activePreview = null
        sourceHolder.clear()
        _uiState.value = ImportUiState.Idle
    }

    /**
     * Cancels an in-flight confirm job. The sheet blocks dismissing mid-confirm, so this is normally
     * reached via [onCleared] on teardown — either path must stop the background per-item writes.
     */
    fun cancelConfirm() {
        confirmJob?.cancel()
        confirmJob = null
    }

    override fun onCleared() {
        super.onCleared()
        confirmJob?.cancel()
    }

    private fun resetConfirmState() {
        itemStates.clear()
        processedThisRun = 0
    }

    private fun snapshotFrom(total: Int): ImportProgressSnapshot = ImportProgressSnapshot(
        processed = processedThisRun,
        total = total,
        newCount = countOf(ImportItemStatus.NEW),
        mergedCount = countOf(ImportItemStatus.MERGED),
        existingCount = countOf(ImportItemStatus.EXISTING),
        skippedCount = countOf(ImportItemStatus.SKIPPED),
        invalidCount = countOf(ImportItemStatus.INVALID),
        failedCount = countOf(ImportItemStatus.FAILED),
    )

    private fun resultFrom(total: Int): ImportResult {
        val failed = itemStates.values
            .filter { it.status == ImportItemStatus.FAILED }
            .map { ImportFailedItem(it.itemKey, it.error) }
        return ImportResult(
            total = if (total > 0) total else itemStates.size,
            newCount = countOf(ImportItemStatus.NEW),
            mergedCount = countOf(ImportItemStatus.MERGED),
            existingCount = countOf(ImportItemStatus.EXISTING),
            skippedCount = countOf(ImportItemStatus.SKIPPED),
            invalidCount = countOf(ImportItemStatus.INVALID),
            failedCount = countOf(ImportItemStatus.FAILED),
            failedItems = failed,
        )
    }

    private fun countOf(status: ImportItemStatus): Int = itemStates.values.count { it.status == status }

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
