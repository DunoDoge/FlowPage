package com.dunodoge.flowpage.core.diagnostics

import com.dunodoge.flowpage.core.contracts.DiagnosticReport
import com.dunodoge.flowpage.core.model.SyncDiagnostic

/**
 * Builds the user-exportable [DiagnosticReport] envelope (design D21 / T23).
 *
 * The envelope adds only what is necessary to interpret the records: a format version, the app version
 * that produced them and the export time. The records themselves remain the strict four-field
 * [SyncDiagnostic]. An empty record set yields `null` so no empty "successful" report is ever produced
 * (empty diagnostics are not exportable).
 */
object DiagnosticReportBuilder {

    /** Bumped only when the report envelope shape changes. */
    const val FORMAT_VERSION: Int = 1

    fun build(
        records: List<SyncDiagnostic>,
        appVersion: String,
        exportedAt: Long,
    ): DiagnosticReport? {
        if (records.isEmpty()) return null
        return DiagnosticReport(
            formatVersion = FORMAT_VERSION,
            appVersion = appVersion,
            exportedAt = exportedAt,
            records = records,
        )
    }
}