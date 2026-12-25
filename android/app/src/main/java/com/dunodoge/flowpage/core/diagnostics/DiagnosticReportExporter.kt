package com.dunodoge.flowpage.core.diagnostics

import com.dunodoge.flowpage.core.contracts.AppResult
import com.dunodoge.flowpage.core.contracts.DiagnosticReport
import com.dunodoge.flowpage.core.contracts.ExportOutcome
import com.dunodoge.flowpage.core.contracts.SafTarget
import com.dunodoge.flowpage.core.model.AppErrorCode
import com.dunodoge.flowpage.core.model.SyncDiagnostic
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * Serializes a [DiagnosticReport] to JSON and writes it to a user-granted SAF target (design D21 / T23).
 *
 * The serialized shape is the envelope (`formatVersion`/`appVersion`/`exportedAt`) plus a `records`
 * array whose elements carry exactly the four [SyncDiagnostic] fields. Nothing else is emitted: there
 * is no field capable of holding a URL, body, credential, query or file path.
 *
 * Outcomes mirror the SAF write truthfully: a complete write is [ExportOutcome.Written]; a user/provider
 * cancellation ([AppErrorCode.CANCELLED]) is [ExportOutcome.Cancelled] (never a success); any other write
 * failure is [ExportOutcome.Failed]. Local records remain intact on every failure path.
 */
class DiagnosticReportExporter(
    private val json: Json = Json { prettyPrint = false },
) {

    /**
     * Writes [report] to [target]. An empty report is not exportable — callers must gate on
     * [DiagnosticReportBuilder.build] returning `null` for empty records, so this is a programming error.
     */
    suspend fun export(report: DiagnosticReport, target: SafTarget): AppResult<ExportOutcome> {
        require(report.records.isNotEmpty()) { "empty diagnostic report cannot be exported" }
        val bytes = json.encodeToString(ReportDto.serializer(), report.toDto()).toByteArray(Charsets.UTF_8)
        return when (val written = target.write(bytes)) {
            is AppResult.Success -> AppResult.Success(
                ExportOutcome.Written(bytesWritten = bytes.size.toLong(), displayName = target.displayName),
            )

            is AppResult.Failure -> AppResult.Success(mapFailure(written.error.code))
        }
    }

    private fun mapFailure(code: AppErrorCode): ExportOutcome = when (code) {
        AppErrorCode.CANCELLED -> ExportOutcome.Cancelled
        else -> ExportOutcome.Failed(com.dunodoge.flowpage.core.contracts.AppError(code))
    }

    private fun DiagnosticReport.toDto(): ReportDto = ReportDto(
        formatVersion = formatVersion,
        appVersion = appVersion,
        exportedAt = exportedAt,
        records = records.map { it.toDto() },
    )

    private fun SyncDiagnostic.toDto(): RecordDto = RecordDto(
        result = result.name,
        durationMillis = durationMillis,
        errorCategory = errorCategory?.name,
        requestCount = requestCount,
    )

    @Serializable
    private data class RecordDto(
        val result: String,
        val durationMillis: Long,
        val errorCategory: String?,
        val requestCount: Int,
    )

    @Serializable
    private data class ReportDto(
        val formatVersion: Int,
        val appVersion: String,
        val exportedAt: Long,
        val records: List<RecordDto>,
    )
}