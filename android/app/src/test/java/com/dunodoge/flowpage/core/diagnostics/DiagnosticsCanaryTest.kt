package com.dunodoge.flowpage.core.diagnostics

import com.dunodoge.flowpage.core.contracts.AppResult
import com.dunodoge.flowpage.core.contracts.SafTarget
import com.dunodoge.flowpage.core.model.AppErrorCode
import com.dunodoge.flowpage.core.model.SyncDiagnostic
import com.dunodoge.flowpage.core.model.SyncResultKind
import com.dunodoge.flowpage.core.network.HttpLogger
import com.dunodoge.flowpage.core.network.HttpOutcome
import com.dunodoge.flowpage.core.network.HttpRequest
import com.dunodoge.flowpage.core.network.NoSensitiveLoggingInterceptor
import com.dunodoge.flowpage.core.network.OkHttpTransport
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.TimeUnit

/**
 * Canary safety (design 13.4): secret/URL canaries injected anywhere must never appear in the log sink
 * or the diagnostics file. The closed APIs cannot accept free text, so there is no channel to leak.
 */
class DiagnosticsCanaryTest {

    @get:Rule
    val temp = TemporaryFolder()

    private val canarySecret = "CANARY-SECRET-9f8e7d"
    private val canaryUrl = "https://canary.example.com/private?token=$" + "canarySecret"

    @Test
    fun fixedEventLogNeverEmitsCanaryOrRawText() {
        val captured = mutableListOf<String>()
        val log = FixedEventDiagnosticsLog({ captured.add(it) })

        log.event(DiagnosticEvent.NETWORK_REQUEST)
        log.event(DiagnosticEvent.NETWORK_FAILURE, AppErrorCode.TIMEOUT)

        assertTrue(captured.isNotEmpty())
        for (line in captured) {
            assertFalse(line.contains(canarySecret))
            assertFalse(line.contains(canaryUrl))
            assertFalse(line.contains("http"))
        }
    }

    @Test
    fun releaseLogEmitsNothing() {
        val captured = mutableListOf<String>()
        val log = FixedEventDiagnosticsLog({ captured.add(it) }, enabled = false)
        log.event(DiagnosticEvent.SYNC_ROUND_START)
        assertTrue(captured.isEmpty())
        // Release factory is disabled regardless of sink.
        FixedEventDiagnosticsLog.release().event(DiagnosticEvent.SYNC_ROUND_END)
    }

    @Test
    fun diagnosticsFileContainsNoCanary() = runTest {
        val file = File(temp.root, "diagnostics.jsonl")
        val repository = FileDiagnosticsRepository(file)
        // The record has only four closed fields; there is no field that can hold a URL or secret.
        repository.record(SyncDiagnostic(SyncResultKind.FAILED, 12L, AppErrorCode.NETWORK_INTERRUPTED, 3))

        val onDisk = file.readText()
        assertFalse(onDisk.contains(canarySecret))
        assertFalse(onDisk.contains(canaryUrl))
        assertEquals(4, onDisk.split("\"result\"", "\"durationMillis\"", "\"errorCategory\"", "\"requestCount\"").size - 1)
    }

    @Test
    fun realCanaryInputsAcrossTransportStorageAndExportNeverLeak() = runTest {
        val server = MockWebServer()
        server.start()
        try {
            // 服务端对带 canary token 的请求返回包含 canary 标记与敏感 URL/query 的正文。
            val canaryBody = "CANARY-BODY https://secret.example.com/private?token=$canarySecret&query=mail%40x.com"
            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse {
                    return if (request.requestUrl?.queryParameter("token") == canarySecret) {
                        MockResponse().setResponseCode(200).setBody(canaryBody)
                    } else {
                        MockResponse().setResponseCode(404)
                    }
                }
            }

            // 正控：服务端响应体本身确实含有全部 canary 标记，证明后续负断言不是对空内容断言。
            assertTrue(canaryBody.contains(canarySecret))
            assertTrue(canaryBody.contains("CANARY"))
            assertTrue(canaryBody.contains("secret.example.com"))
            assertTrue(canaryBody.contains("token="))
            assertTrue(canaryBody.contains("query="))

            val httpLogs = CopyOnWriteArrayList<String>()
            val httpLogger = HttpLogger { event -> httpLogs.add(event) }
            val client = OkHttpClient.Builder()
                .connectTimeout(2, TimeUnit.SECONDS)
                .readTimeout(2, TimeUnit.SECONDS)
                .addInterceptor(NoSensitiveLoggingInterceptor(httpLogger))
                .build()
            val transport = OkHttpTransport(client)

            val outcome = transport.execute(
                HttpRequest(
                    method = "GET",
                    url = "http://127.0.0.1:${server.port}/dav/item.json?token=$canarySecret&query=canaryQuery",
                ),
            )

            // 正控 1：服务端真实收到了带 canary query 的 HTTP 请求。
            val received = server.takeRequest(2, TimeUnit.SECONDS)
            assertTrue(received != null)
            assertEquals(canarySecret, received!!.requestUrl!!.queryParameter("token"))
            assertEquals("canaryQuery", received.requestUrl!!.queryParameter("query"))

            // 正控 2：canary 真的流过了 OkHttpTransport 的响应解析结果（非 mock 返回值）。
            assertTrue(outcome is HttpOutcome.Response)
            val responseBody = String((outcome as HttpOutcome.Response).response.body, Charsets.UTF_8)
            assertEquals(canaryBody, responseBody)
            assertTrue(responseBody.contains(canarySecret))

            // 真实事件码日志 -> 真实诊断记录 -> 真实 NDJSON 落盘 -> 真实报告导出。
            val logLines = CopyOnWriteArrayList<String>()
            val diagnosticsLog = FixedEventDiagnosticsLog({ logLines.add(it) })
            diagnosticsLog.event(DiagnosticEvent.NETWORK_REQUEST)
            diagnosticsLog.event(DiagnosticEvent.NETWORK_FAILURE, AppErrorCode.NETWORK_INTERRUPTED)
            diagnosticsLog.event(DiagnosticEvent.SYNC_ROUND_END)

            val repo = FileDiagnosticsRepository(File(temp.root, "canary-diag.jsonl"))
            repo.record(SyncDiagnostic(SyncResultKind.SUCCESS, durationMillis = 12L, errorCategory = null, requestCount = 1))
            val report = DiagnosticReportBuilder.build(repo.observe().first(), "1.0.0", 7L)
            assertTrue(report != null)
            val target = RecordingTarget()
            val exportResult = DiagnosticReportExporter().export(report!!, target)
            assertTrue(exportResult is AppResult.Success)

            // 非空正控：确认四个出口都真实产出了内容，而不是在空串上做负断言。
            val httpLogText = httpLogs.joinToString("\n")
            val logText = logLines.joinToString("\n")
            val diskFile = File(temp.root, "canary-diag.jsonl")
            val diskText = diskFile.readText()
            val exportedJson = requireNotNull(target.written).toString(Charsets.UTF_8)
            assertTrue(httpLogText.contains("HTTP_REQUEST GET"))
            assertTrue(httpLogText.contains("HTTP_RESPONSE 200"))
            assertTrue(logText.contains("NETWORK_FAILURE"))
            assertTrue(diskText.contains("\"result\""))
            assertTrue(exportedJson.contains("\"records\""))

            // 四个出口逐一断言无任何 canary、URL、query 泄漏。
            for (sink in listOf(httpLogText, logText, diskText, exportedJson)) {
                assertFalse(sink.contains(canarySecret))
                assertFalse(sink.contains("CANARY"))
                assertFalse(sink.contains("secret.example.com"))
                assertFalse(sink.contains("token="))
                assertFalse(sink.contains("query="))
            }

            val rootJson = Json.parseToJsonElement(exportedJson).jsonObject
            assertEquals(setOf("formatVersion", "appVersion", "exportedAt", "records"), rootJson.keys)
            val records = rootJson["records"]!!.jsonArray
            assertEquals(1, records.size)
            records.forEach { element ->
                assertEquals(
                    setOf("result", "durationMillis", "errorCategory", "requestCount"),
                    element.jsonObject.keys,
                )
            }
        } finally {
            server.shutdown()
        }
    }

    private class RecordingTarget : SafTarget {
        override val displayName: String? = "canary-report.json"
        var written: ByteArray? = null
            private set

        override suspend fun write(content: ByteArray): AppResult<Unit> {
            written = content
            return AppResult.Success(Unit)
        }
    }
}