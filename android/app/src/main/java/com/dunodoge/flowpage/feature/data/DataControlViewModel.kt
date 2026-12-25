package com.dunodoge.flowpage.feature.data

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import com.dunodoge.flowpage.core.contracts.AppResult
import com.dunodoge.flowpage.core.contracts.DataWipeConfirmation
import com.dunodoge.flowpage.core.contracts.DataWipeOutcome
import com.dunodoge.flowpage.core.contracts.DataWipePreview
import com.dunodoge.flowpage.core.contracts.LocalDataWiper
import com.dunodoge.flowpage.core.contracts.WipeScope
import com.dunodoge.flowpage.core.library.ClearCacheResult
import com.dunodoge.flowpage.core.model.AppErrorCode
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** UI state of the cache-clear block (task 11.7 / §11.3). Independent from the full-wipe block. */
sealed interface CacheUiState {
    data object Idle : CacheUiState
    data object Confirming : CacheUiState
    data object Clearing : CacheUiState
    data class Done(val removedImages: Int, val removedTempFiles: Int) : CacheUiState
    data class Error(val message: String) : CacheUiState
}

/** UI state of the full-wipe block (task 11.7 / §11.4). Only [Done] means "fully cleared". */
sealed interface WipeUiState {
    data object Idle : WipeUiState
    data object Previewing : WipeUiState
    data class Confirming(val preview: DataWipePreview) : WipeUiState
    data object Executing : WipeUiState
    data class Done(val clearedScopes: Set<WipeScope>) : WipeUiState
    data class Incomplete(val remainingScopes: Set<WipeScope>, val errorCode: AppErrorCode?) : WipeUiState
    data class Error(val message: String) : WipeUiState
}

/**
 * UDF ViewModel for the data-control destination (task 11.7 / design D21). It keeps two strictly
 * separate concerns: the allow-listed cache clean (§11.3, rebuildable media/temp only) and the full
 * local-data wipe (§11.4). They share no confirmation and no state, so a cache clean can never be
 * mistaken for a wipe and vice-versa. A block is only exposed when its use case is wired; when a use
 * case is null the corresponding entry is hidden entirely (no placeholder, T30).
 */
class DataControlViewModel(
    @Suppress("UNUSED_PARAMETER") savedStateHandle: SavedStateHandle,
    private val clearCacheOperation: (suspend () -> AppResult<ClearCacheResult>)? = null,
    private val wiper: LocalDataWiper? = null,
) : ViewModel() {

    val cacheAvailable: Boolean get() = clearCacheOperation != null
    val wipeAvailable: Boolean get() = wiper != null

    private val cacheState = MutableStateFlow<CacheUiState>(CacheUiState.Idle)
    val cache: StateFlow<CacheUiState> = cacheState.asStateFlow()

    private val wipeState = MutableStateFlow<WipeUiState>(WipeUiState.Idle)
    val wipe: StateFlow<WipeUiState> = wipeState.asStateFlow()

    // --- cache clean (§11.3): allow-listed, non-destructive, independent confirmation ---
    fun requestClearCache() {
        if (clearCacheOperation != null) cacheState.value = CacheUiState.Confirming
    }

    fun cancelClearCache() {
        cacheState.value = CacheUiState.Idle
    }

    fun resetCache() {
        cacheState.value = CacheUiState.Idle
    }

    suspend fun confirmClearCache() {
        val operation = clearCacheOperation ?: return
        if (cacheState.value !is CacheUiState.Confirming) return
        cacheState.value = CacheUiState.Clearing
        cacheState.value = when (val result = operation()) {
            is AppResult.Success ->
                CacheUiState.Done(result.value.removedImages, result.value.removedTempFiles)
            is AppResult.Failure -> CacheUiState.Error(result.error.userMessage)
        }
    }

    // --- full wipe (§11.4): preview -> explicit token confirm -> execute; residue is never "done" ---
    suspend fun startWipePreview() {
        val activeWiper = wiper ?: return
        wipeState.value = WipeUiState.Previewing
        wipeState.value = when (val result = activeWiper.preview()) {
            is AppResult.Success -> WipeUiState.Confirming(result.value)
            is AppResult.Failure -> WipeUiState.Error(result.error.userMessage)
        }
    }

    fun cancelWipePreview() {
        wipeState.value = WipeUiState.Idle
    }

    fun resetWipe() {
        wipeState.value = WipeUiState.Idle
    }

    suspend fun confirmWipe(token: String) {
        val activeWiper = wiper ?: return
        if (wipeState.value !is WipeUiState.Confirming) return
        if (token != WIPE_CONFIRM_WORD) {
            // Defence in depth: the VM rejects any token that is not the exact confirm word, so a wrong
            // token can never reach the destructive execute even if the UI's enabled gate were bypassed.
            wipeState.value = WipeUiState.Error("请输入确认词「$WIPE_CONFIRM_WORD」以继续")
            return
        }
        wipeState.value = WipeUiState.Executing
        wipeState.value = mapOutcome(activeWiper.execute(DataWipeConfirmation(token)))
    }

    /** Retries an unfinished wipe by resuming the journal; never reports success with residue left. */
    suspend fun retryWipe() {
        val activeWiper = wiper ?: return
        wipeState.value = WipeUiState.Executing
        wipeState.value = mapOutcome(activeWiper.resumeIncomplete())
    }

    private fun mapOutcome(result: AppResult<DataWipeOutcome>): WipeUiState = when (result) {
        is AppResult.Success -> when (val outcome = result.value) {
            is DataWipeOutcome.Completed -> WipeUiState.Done(outcome.clearedScopes)
            is DataWipeOutcome.Incomplete -> WipeUiState.Incomplete(outcome.remainingScopes, outcome.lastError)
        }
        is AppResult.Failure -> WipeUiState.Error(result.error.userMessage)
    }
}