package com.dunodoge.flowpage.feature.sync

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.dunodoge.flowpage.core.contracts.AppResult
import com.dunodoge.flowpage.core.contracts.DiagnosticsRepository
import com.dunodoge.flowpage.core.contracts.ExportOutcome
import com.dunodoge.flowpage.core.contracts.SafTarget
import com.dunodoge.flowpage.core.diagnostics.DiagnosticReportBuilder
import com.dunodoge.flowpage.core.diagnostics.DiagnosticReportExporter
import com.dunodoge.flowpage.core.model.SyncDiagnostic
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/**
 * UDF ViewModel for the offline diagnostics page (task 11.6 / T23/T24). It reads the local diagnostics
 * store (no network), and exports on explicit user action to a SAF target. An empty store cannot be
 * exported; a cancelled/failed export never reports success and keeps the local records for retry.
 */
class DiagnosticsViewModel(
    private val diagnosticsRepository: DiagnosticsRepository,
    private val appVersion: String,
    private val exporter: DiagnosticReportExporter = DiagnosticReportExporter(),
    private val clock: () -> Long = System::currentTimeMillis,
) : ViewModel() {

    val entries: StateFlow<List<SyncDiagnostic>> = diagnosticsRepository.observe()
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    private val exportingState = MutableStateFlow(false)
    val exporting: StateFlow<Boolean> = exportingState.asStateFlow()

    private val messageState = MutableStateFlow<String?>(null)
    val message: StateFlow<String?> = messageState.asStateFlow()

    private val outcomeState = MutableStateFlow<ExportOutcome?>(null)
    val lastOutcome: StateFlow<ExportOutcome?> = outcomeState.asStateFlow()

    /**
     * Exports the current records to [target]. A `null` target means the user cancelled the SAF picker
     * (reported as [ExportOutcome.Cancelled], never success). With no records and no report, nothing is
     * written and the outcome stays null (an empty report is never produced).
     */
    fun export(target: SafTarget?) {
        if (exportingState.value) return
        if (target == null) {
            outcomeState.value = ExportOutcome.Cancelled
            messageState.value = "已取消导出"
            return
        }
        val report = DiagnosticReportBuilder.build(entries.value, appVersion, clock())
        if (report == null) {
            outcomeState.value = null
            messageState.value = "暂无诊断记录可导出"
            return
        }
        viewModelScope.launch {
            exportingState.value = true
            try {
                when (val result = exporter.export(report, target)) {
                    is AppResult.Success -> applyOutcome(result.value)
                    is AppResult.Failure -> {
                        outcomeState.value = ExportOutcome.Failed(result.error)
                        messageState.value = result.error.userMessage
                    }
                }
            } finally {
                exportingState.value = false
            }
        }
    }

    suspend fun clearDiagnostics() {
        diagnosticsRepository.clear()
        messageState.value = null
        outcomeState.value = null
    }

    private fun applyOutcome(outcome: ExportOutcome) {
        outcomeState.value = outcome
        messageState.value = when (outcome) {
            is ExportOutcome.Written -> "已导出诊断报告"
            ExportOutcome.Cancelled -> "已取消导出"
            is ExportOutcome.Failed -> "导出失败，请重试。"
            ExportOutcome.RangeChanged -> null
        }
    }
}