package com.dunodoge.flowpage.core.sync

import com.dunodoge.flowpage.core.contracts.CredentialMaterial
import com.dunodoge.flowpage.core.contracts.RemotePayload
import com.dunodoge.flowpage.core.contracts.RemoteResourceRef
import com.dunodoge.flowpage.core.contracts.TransportResult
import com.dunodoge.flowpage.core.contracts.fake.FakeCredentialStore
import com.dunodoge.flowpage.core.model.ConnectionId
import com.dunodoge.flowpage.core.network.HttpOutcome
import com.dunodoge.flowpage.core.network.HttpRequest
import com.dunodoge.flowpage.core.network.HttpResponse
import com.dunodoge.flowpage.core.network.HttpTransport
import kotlinx.coroutines.runBlocking
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * [OkHttpWebDavClient] per-request diagnostic sink: default-off emits nothing, an installed sink gets a
 * correctly formatted single line per request (method + full URL + status + truncated body), and the
 * formatter collapses whitespace / caps the body at 200 chars. Uses a stub transport — no network.
 */
class WebDavClientDiagnosticTest {

    private val connectionId = ConnectionId("diag-conn")
    private val baseUrl = "https://dav.example.com/dav/".toHttpUrl()

    @Before
    fun setUp() {
        OkHttpWebDavClient.diagnosticSink = null
    }

    @After
    fun tearDown() {
        OkHttpWebDavClient.diagnosticSink = null
    }

    private fun client(transport: HttpTransport): OkHttpWebDavClient {
        val store = FakeCredentialStore()
        runBlocking { store.replace(connectionId, CredentialMaterial.of("pw")) }
        return OkHttpWebDavClient(
            config = WebDavConfig(baseUrl, "acct", connectionId),
            credentialStore = store,
            transport = transport,
            multistatusParser = { DavParseResult.Parsed(emptyList()) },
        )
    }

    private class StubTransport(private val status: Int, private val body: ByteArray) : HttpTransport {
        override suspend fun execute(request: HttpRequest): HttpOutcome =
            HttpOutcome.Response(HttpResponse(status, emptyMap(), body))
    }

    @Test
    fun defaultOffEmitsNothingAndEnabledEmitsOneFormattedLine() = runBlocking {
        val captured = mutableListOf<String>()
        val client = client(StubTransport(201, ByteArray(0)))
        val ref = RemoteResourceRef("bookmarks/x.json")
        val payload = RemotePayload("{}".toByteArray())

        // Default off: null sink -> nothing captured, the call still succeeds.
        OkHttpWebDavClient.diagnosticSink = null
        assertTrue(client.create(ref, payload) is TransportResult.Success)
        assertTrue("no output while disabled", captured.isEmpty())

        // Enabled: exactly one formatted line for the one request.
        OkHttpWebDavClient.diagnosticSink = { captured += it }
        assertTrue(client.create(ref, payload) is TransportResult.Success)
        assertEquals(1, captured.size)
        val expectedUrl = baseUrl.resolve("bookmarks/x.json").toString()
        assertEquals("PUT $expectedUrl -> 201 body=\"\"", captured[0])

        // Disabled again: the next request adds no line.
        OkHttpWebDavClient.diagnosticSink = null
        client.create(ref, payload)
        assertEquals(1, captured.size)
    }

    @Test
    fun formatDiagnosticCollapsesWhitespaceAndTruncatesBodyTo200() {
        val longBody = ("a\nb\tc  " + "x".repeat(300)).toByteArray()
        val line = OkHttpWebDavClient.formatDiagnostic("GET", "https://h/dav/x", "200", longBody)
        assertTrue(line.startsWith("GET https://h/dav/x -> 200 body=\""))
        assertTrue("single line, whitespace collapsed", !line.contains("\n") && !line.contains("\t"))
        assertTrue("truncated with ellipsis", line.contains("…"))
        val bodyPart = line.substringAfter("body=\"").removeSuffix("\"")
        assertTrue("body capped at 200 chars (+ellipsis)", bodyPart.length <= 201)
    }

    @Test
    fun formatDiagnosticEmptyAndFailureCodedLines() {
        assertEquals(
            "DELETE https://h/dav/x -> 204 body=\"\"",
            OkHttpWebDavClient.formatDiagnostic("DELETE", "https://h/dav/x", "204", ByteArray(0)),
        )
        assertEquals(
            "MKCOL https://h/dav/bookmarks/ -> FAIL(PERMISSION_DENIED) body=\"\"",
            OkHttpWebDavClient.formatDiagnostic("MKCOL", "https://h/dav/bookmarks/", "FAIL(PERMISSION_DENIED)", null),
        )
    }
}