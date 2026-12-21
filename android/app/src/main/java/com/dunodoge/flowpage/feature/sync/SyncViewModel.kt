package com.dunodoge.flowpage.feature.sync

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import com.dunodoge.flowpage.core.contracts.AppResult
import com.dunodoge.flowpage.core.contracts.SyncEngine
import com.dunodoge.flowpage.core.contracts.SyncRunResult
import com.dunodoge.flowpage.core.contracts.SyncTrigger
import com.dunodoge.flowpage.core.contracts.SyncUiState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * UDF ViewModel for the sync destination (design D02/D13). It only observes the engine state and
 * exposes a manual [sync] trigger; the engine owns single-flight and truthful counts, so repeated
 * taps never start a second round. Failures are surfaced non-blocking and never shown as success.
 */
class SyncViewModel(
    @Suppress("UNUSED_PARAMETER") savedStateHandle: SavedStateHandle,
    private val engine: SyncEngine,
) : ViewModel() {

    val engineState: StateFlow<SyncUiState> = engine.state

    private val resultState = MutableStateFlow<SyncRunResult?>(null)
    val lastResult: StateFlow<SyncRunResult?> = resultState.asStateFlow()

    private val runningState = MutableStateFlow(false)
    val running: StateFlow<Boolean> = runningState.asStateFlow()

    private val messageState = MutableStateFlow<String?>(null)
    val message: StateFlow<String?> = messageState.asStateFlow()

    suspend fun sync() {
        if (runningState.value) return
        runningState.value = true
        try {
            when (val result = engine.requestSync(SyncTrigger.MANUAL)) {
                is AppResult.Success -> {
                    resultState.value = result.value
                    messageState.value = null
                }

                is AppResult.Failure -> {
                    messageState.value = result.error.userMessage
                }
            }
        } finally {
            runningState.value = false
        }
    }
}