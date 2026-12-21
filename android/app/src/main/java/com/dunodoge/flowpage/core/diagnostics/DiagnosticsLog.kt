package com.dunodoge.flowpage.core.diagnostics

import com.dunodoge.flowpage.core.model.AppErrorCode

/**
 * Fixed diagnostic event codes (design D19/D20). The log API accepts ONLY these codes plus a closed
 * [AppErrorCode] category — never free text — so URLs, queries, bodies, accounts, auth headers,
 * response bodies or file paths can never be logged.
 */
enum class DiagnosticEvent {
    SYNC_ROUND_START,
    SYNC_ROUND_END,
    SYNC_ROUND_FAILED,
    NETWORK_REQUEST,
    NETWORK_RESPONSE,
    NETWORK_FAILURE,
    CREDENTIAL_UNAVAILABLE,
    SNAPSHOT_FAILED,
    DIAGNOSTICS_CLEARED,
}

/** Closed logging boundary. Implementations must never emit free text or raw exception messages. */
interface DiagnosticsLog {
    fun event(code: DiagnosticEvent, errorCategory: AppErrorCode? = null)
}

/** Release/default log: disabled, emits nothing (debug logging is off in release, design D20). */
object NoopDiagnosticsLog : DiagnosticsLog {
    override fun event(code: DiagnosticEvent, errorCategory: AppErrorCode?) = Unit
}

/**
 * Debug log writing only `CODE` or `CODE category=` to an injected sink. It cannot accept free text
 * so sensitive values cannot leak through this API. Release assembly uses [NoopDiagnosticsLog].
 */
class FixedEventDiagnosticsLog(
    private val sink: (String) -> Unit,
    private val enabled: Boolean = true,
) : DiagnosticsLog {

    override fun event(code: DiagnosticEvent, errorCategory: AppErrorCode?) {
        if (!enabled) return
        sink(if (errorCategory == null) code.name else "${code.name} ${errorCategory.name}")
    }

    companion object {
        /** Release profile: disabled regardless of sink. */
        fun release(): DiagnosticsLog = FixedEventDiagnosticsLog({}, enabled = false)
    }
}