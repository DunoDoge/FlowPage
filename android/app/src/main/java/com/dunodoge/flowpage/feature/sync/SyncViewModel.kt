package com.dunodoge.flowpage.feature.sync

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.dunodoge.flowpage.core.contracts.AppResult
import com.dunodoge.flowpage.core.contracts.SyncEngine
import com.dunodoge.flowpage.core.contracts.SyncRunResult
import com.dunodoge.flowpage.core.contracts.SyncTrigger
import com.dunodoge.flowpage.core.sync.SyncConnectionStore
import com.dunodoge.flowpage.core.sync.SyncStatus
import com.dunodoge.flowpage.core.sync.SyncStatusStore
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch

/**
 * UDF ViewModel for the sync destination (design D02/D13/D21). It observes the real engine state,
 * exposes a manual [sync] trigger, and READS the persisted last-sync summary from [SyncStatusStore]
 * (the composition-root round wrapper is the sole writer). Because the time/result/counts come from the
 * store, a restart shows the last attempt instead of a contradictory "尚未同步". [running] mirrors an
 * actual in-flight call, so no progress is ever faked.
 */
class SyncViewModel(
    @Suppress("UNUSED_PARAMETER") savedStateHandle: SavedStateHandle,
    private val engine: SyncEngine,
    private val statusStore: SyncStatusStore? = null,
    private val connectionStore: SyncConnectionStore? = null,
) : ViewModel() {

    val engineState: StateFlow<com.dunodoge.flowpage.core.contracts.SyncUiState> = engine.state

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
            // Only the in-memory result/message are updated here; the persisted last-sync summary is
            // written by the sync round wrapper (single writer) and observed back through [syncStatus].
            when (val result = engine.requestSync(SyncTrigger.MANUAL)) {
                is AppResult.Success -> {
                    resultState.value = result.value
                    messageState.value = null
                }

                is AppResult.Failure -> {
                    // 失败后不保留上一轮内存计数，避免与失败状态同屏矛盾；持久化最近状态由单写者 SyncStatusStore 提供。
                    resultState.value = null
                    messageState.value = result.error.userMessage
                }
            }
        } finally {
            runningState.value = false
        }
    }
}