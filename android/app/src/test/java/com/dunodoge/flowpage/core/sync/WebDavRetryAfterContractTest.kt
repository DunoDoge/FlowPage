package com.dunodoge.flowpage.core.sync

import com.dunodoge.flowpage.core.contracts.AppResult
import com.dunodoge.flowpage.core.contracts.CredentialMaterial
import com.dunodoge.flowpage.core.contracts.TransportResult
import com.dunodoge.flowpage.core.contracts.fake.FakeCredentialStore
import com.dunodoge.flowpage.core.model.AppErrorCode
import com.dunodoge.flowpage.core.model.ConnectionId
import com.dunodoge.flowpage.core.network.HttpTransportConfig
import com.dunodoge.flowpage.core.network.OkHttpTransport
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** Contract test: WebDavClient carries whitelisted response headers (Retry-After) on failures. */
class WebDavRetryAfterContractTest {

    private lateinit var server: MockWebServer
    private lateinit var credentials: FakeCredentialStore
    private lateinit var client: OkHttpWebDavClient
    private val connectionId = ConnectionId("conn-1")

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
        credentials = FakeCredentialStore()
        runBlocking { credentials.replace(connectionId, CredentialMaterial.of("s3cret")) }
        val baseUrl = server.url("/dav/flowpage/")
        client = OkHttpWebDavClient(
            config = WebDavConfig(baseUrl, "alice", connectionId),
            credentialStore = credentials,
            transport = OkHttpTransport.create(
                HttpTransportConfig(2_000L, 2_000L, 1_000_000L),
                server.url("/"),
            ),
            multistatusParser = { bytes ->
                parseWithDom(bytes.toString(Charsets.UTF_8), DavOrigin(baseUrl.scheme, baseUrl.host, baseUrl.port))
            },
        )
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    @Test
    fun rateLimitedFailureCarriesRetryAfterHeader() = runTest {
        server.enqueue(MockResponse().setResponseCode(429).setHeader("Retry-After", "1"))

        val result = client.verifyConnection()

        assertTrue(result is TransportResult.Failure)
        assertEquals(AppErrorCode.RATE_LIMITED, (result as TransportResult.Failure).error.code)
        assertEquals("1", result.responseHeaders["retry-after"])
    }
}