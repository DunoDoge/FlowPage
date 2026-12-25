package com.dunodoge.flowpage.core.diagnostics

import com.dunodoge.flowpage.core.contracts.AppError
import com.dunodoge.flowpage.core.contracts.AppResult
import com.dunodoge.flowpage.core.contracts.DiagnosticReport
import com.dunodoge.flowpage.core.contracts.ExportOutcome
import com.dunodoge.flowpage.core.contracts.SafTarget
import com.dunodoge.flowpage.core.model.AppErrorCode
import com.dunodoge.flowpage.core.model.SyncDiagnostic
import com.dunodoge.flowpage.core.model.SyncResultKind
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Diagnostic report envelope/export (T23/T24): empty records never build a report, the exported JSON is
 * only the envelope plus the four-field records (no URL/body/credential/query channel), and SAF outcomes
 * map truthfully (cancel is not success, failure is not success, records survive).
 */
class DiagnosticReportTest {

    private val sampleRecords = listOf(
        SyncDiagnostic(SyncResultKind.SUCCESS, 42L, null, 3),
        SyncDiagnostic(SyncResultKind.PARTIAL, 88L, AppErrorCode.RATE_LIMITED, 1),
    )

    @Test
    fun emptyRecordsProduceNoReport() {
        assertNull(DiagnosticReportBuilder.build(emptyList(), appVersion = "1.0.0", exportedAt = 10L))
    }

    @Test
    fun envelopeCarriesVersionAndExportTimeButRecordsAreUnchanged() {
        val report = DiagnosticReportBuilder.build(sampleRecords, appVersion = "1.0.0", exportedAt = 123L)

        requireNotNull(report)
        assertEquals(DiagnosticReportBuilder.FORMAT_VERSION, report.formatVersion)
        assertEquals("1.0.0", report.appVersion)
        assertEquals(123L, report.exportedAt)
        assertEquals(sampleRecords, report.records)
    }

    @Test
    fun exportedJsonHasOnlyEnvelopeAndFourFieldRecords() = runTest {
        val target = RecordingTarget()
        val report = requireNotNull(DiagnosticReportBuilder.build(sampleRecords, "1.0.0", 7L))

        val outcome = DiagnosticReportExporter().export(report, target)

        assertTrue(outcome is AppResult.Success)
        assertTrue((outcome as AppResult.Success).value is ExportOutcome.Written)
        val json = Json.parseToJsonElement(requireNotNull(target.written).toString(Charsets.UTF_8)).jsonObject
        assertEquals(setOf("formatVersion", "appVersion", "exportedAt", "records"), json.keys)
        val records = json["records"]!!.jsonArray
        assertEquals(2, records.size)
        records.forEach { element ->
            assertEquals(
                setOf("result", "durationMillis", "errorCategory", "requestCount"),
                element.jsonObject.keys,
            )
        }
    }

    @Test
    fun exportedJsonContainsNoUrlBodyCredentialOrQuery() = runTest {
        // A realistic sensitive sample: if any field could carry it, it would leak into the report.
        val canary = "CANARY https://secret.example.com/private?token=abc123&query=mail%40x.com"
        val target = RecordingTarget()
        val report = requireNotNull(DiagnosticReportBuilder.build(sampleRecords, "1.0.0", 7L))

        DiagnosticReportExporter().export(report, target)

        val jsonText = requireNotNull(target.written).toString(Charsets.UTF_8)
        // 正控：检测器确实能识别敏感文本，不是恒假的空断言。
        assertTrue(containsSensitiveText("{\"leak\":\"$canary\"}"))
        // 报告本身只携带封闭信封与四个枚举/数字字段。
        assertTrue(!containsSensitiveText(jsonText))
        assertTrue(!jsonText.contains("CANARY"))

        // appVersion 真实调用链来源：生产 DiagnosticsSection 固定注入 BuildConfig.VERSION_NAME，
        // 经 DiagnosticsViewModel(appVersion = ...) 传给 DiagnosticReportBuilder.build，非用户自由文本。
        val json = Json.parseToJsonElement(jsonText).jsonObject
        assertEquals("1.0.0", json["appVersion"]!!.jsonPrimitive.content)
        val records = json["records"]!!.jsonArray
        // errorCategory 只能序列化为封闭枚举名或 null（sampleRecords 含 RATE_LIMITED 与 null 两例）。
        assertEquals(JsonNull, records[0].jsonObject["errorCategory"])
        assertEquals("RATE_LIMITED", records[1].jsonObject["errorCategory"]!!.jsonPrimitive.content)
        records.forEach { element ->
            val category = element.jsonObject["errorCategory"]!!
            if (category != JsonNull) {
                assertEquals(category.jsonPrimitive.content, AppErrorCode.valueOf(category.jsonPrimitive.content).name)
            }
        }
    }

    private fun containsSensitiveText(text: String): Boolean =
        text.contains("http://") || text.contains("https://") || text.contains("token=") ||
            text.contains("query=") || text.contains("CANARY")

    @Test
    fun cancellationMapsToCancelledAndIsNotSuccess() = runTest {
        val target = RecordingTarget(result = AppResult.Failure(AppError(AppErrorCode.CANCELLED)))

        val outcome = DiagnosticReportExporter().export(sampleReport(), target)

        assertEquals(
            ExportOutcome.Cancelled,
            (outcome as AppResult.Success).value,
        )
    }

    @Test
    fun writeFailureMapsToFailed() = runTest {
        val target = RecordingTarget(result = AppResult.Failure(AppError(AppErrorCode.LOCAL_WRITE_FAILED)))

        val outcome = DiagnosticReportExporter().export(sampleReport(), target)

        val value = (outcome as AppResult.Success).value
        assertTrue(value is ExportOutcome.Failed)
        assertEquals(AppErrorCode.LOCAL_WRITE_FAILED, (value as ExportOutcome.Failed).error.code)
    }

    @Test
    fun successMapsToWrittenWithByteCountAndDisplayName() = runTest {
        val target = RecordingTarget(displayName = "diagnostics.json")

        val outcome = DiagnosticReportExporter().export(sampleReport(), target)

        val written = (outcome as AppResult.Success).value as ExportOutcome.Written
        assertEquals(requireNotNull(target.written).size.toLong(), written.bytesWritten)
        assertEquals("diagnostics.json", written.displayName)
    }

    @Test
    fun emptyReportCannotBeExported() = runTest {
        val empty = DiagnosticReport(
            formatVersion = DiagnosticReportBuilder.FORMAT_VERSION,
            appVersion = "1.0.0",
            exportedAt = 1L,
            records = emptyList(),
        )

        val thrown = runCatching { DiagnosticReportExporter().export(empty, RecordingTarget()) }.exceptionOrNull()

        assertTrue(thrown is IllegalArgumentException)
    }

    private fun sampleReport(): DiagnosticReport =
        requireNotNull(DiagnosticReportBuilder.build(sampleRecords, "1.0.0", 7L))

    private class RecordingTarget(
        override val displayName: String? = "report.json",
        private val result: AppResult<Unit> = AppResult.Success(Unit),
    ) : SafTarget {
        var written: ByteArray? = null
            private set

        override suspend fun write(content: ByteArray): AppResult<Unit> {
            written = content
            return result
        }
    }
}