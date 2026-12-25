package com.dunodoge.flowpage.feature.sync

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.dunodoge.flowpage.core.contracts.AppResult
import com.dunodoge.flowpage.core.contracts.SyncEngine
import com.dunodoge.flowpage.core.contracts.SyncRunResult
import com.dunodoge.flowpage.core.contracts.SyncTrigger
import com.dunodoge.flowpage.core.contracts.SyncUiState
import com.dunodoge.flowpage.core.sync.SyncConnectionStore
import com.dunodoge.flowpage.core.sync.SyncDiagnosticRecorder
import com.dunodoge.flowpage.core.sync.SyncStatus
import com.dunodoge.flowpage.core.sync.SyncStatusStore
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch

/**
 * UDF ViewModel for the sync destination (design D02/D13/D21). It observes the real engine state,
 * exposes a manual [sync] trigger, and persists the last completed attempt to [SyncStatusStore] so the
 * page shows a truthful "last synced" time after a restart. The engine owns single-flight and truthful
 * counts; [running] only mirrors an actual in-flight call, so no progress is ever faked.
 */
class SyncViewModel(
    @Suppress("UNUSED_PARAMETER") savedStateHandle: SavedStateHandle,
    private val engine: SyncEngine,
    private val statusStore: SyncStatusStore? = null,
    private val connectionStore: SyncConnectionStore? = null,
    private val clock: () -> Long = System::currentTimeMillis,
) : ViewModel() {

    val engineState: StateFlow<SyncUiState> = engine.state

    private val resultState = MutableStateFlow<SyncRunResult?>(null)
    val lastResult: StateFlow<SyncRunResult?> = resultState.asStateFlow()

    private val runningState = MutableStateFlow(false)
    val running: StateFlow<Boolean> = runningState.asStateFlow()

    private val messageState = MutableStateFlow<String?>(null)
    val message: StateFlow<String?> = messageState.asStateFlow()

    private val statusState = MutableStateFlow(SyncStatus())
    val syncStatus: StateFlow<SyncStatus> = statusState.asStateFlow()

    private val connectionLabelState = MutableStateFlow<String?>(null)
    val connectionLabel: StateFlow<String?> = connectionLabelState.asStateFlow()

    init {
        statusStore?.let { store ->
            viewModelScope.launch { store.status.collect { statusState.value = it } }
        }
        connectionStore?.let { store ->
            viewModelScope.launch {
                store.observeConnections().collect { connections ->
                    connectionLabelState.value = connections
                        .firstOrNull { it.verifiedAt != null }
                        ?.endpoint
                        ?.takeIf { it.isNotBlank() }
                }
            }
        }
    }

    suspend fun sync() {
        if (runningState.value) return
        runningState.value = true
        try {
            val result = engine.requestSync(SyncTrigger.MANUAL)
            when (result) {
                is AppResult.Success -> {
                    resultState.value = result.value
                    messageState.value = null
                }

                is AppResult.Failure -> {
                    messageState.value = result.error.userMessage
                }
            }
            recordCompletion(result)
        } finally {
            runningState.value = false
        }
    }

    /**
     * Persists the completion of a real attempt. An unconfigured engine answers with an all-zero success
     * without dispatching anything, so that path is skipped rather than being shown as a completed sync.
     */
    private suspend fun recordCompletion(result: AppResult<SyncRunResult>) {
        val store = statusStore ?: return
        if (engine.state.value == SyncUiState.UNCONFIGURED) return
        val kind = SyncDiagnosticRecorder.record(result, durationMillis = 0L).result
        store.recordCompleted(clock(), kind)
    }
}