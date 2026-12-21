package com.dunodoge.flowpage.core.network

import com.dunodoge.flowpage.core.model.AppErrorCode
import kotlinx.coroutines.test.runTest
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.SocketPolicy
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** [OkHttpTransport] behaviour: bounded streaming, response-size cap, timeouts and non-sensitive logs. */
class OkHttpTransportTest {

    private lateinit var server: MockWebServer

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    private fun transport(maxBytes: Long = 1024L, readTimeoutMillis: Long = 2000L): OkHttpTransport =
        OkHttpTransport.create(
            config = HttpTransportConfig(
                connectTimeoutMillis = 2000L,
                readTimeoutMillis = readTimeoutMillis,
                maxResponseBytes = maxBytes,
            ),
            trustedOrigin = server.url("/"),
        )

    @Test
    fun getReturnsBoundedBodyAndLowerCasedHeaders() = runTest {
        server.enqueue(
            MockResponse().setResponseCode(200).setHeader("ETag", "\"e1\"").setBody("hello"),
        )
        val outcome = transport().execute(HttpRequest("GET", server.url("/x").toString()))

        val response = (outcome as HttpOutcome.Response).response
        assertEquals(200, response.status)
        assertEquals("hello", String(response.body))
        assertEquals("\"e1\"", response.headers["etag"])
    }

    @Test
    fun oversizedResponseIsProtocolError() = runTest {
        server.enqueue(MockResponse().setResponseCode(200).setBody("x".repeat(4096)))

        val outcome = transport(maxBytes = 1024L).execute(HttpRequest("GET", server.url("/big").toString()))

        assertTrue(outcome is HttpOutcome.Failure)
        assertEquals(AppErrorCode.REMOTE_PROTOCOL_ERROR, (outcome as HttpOutcome.Failure).code)
    }

    @Test
    fun readTimeoutMapsToTimeout() = runTest {
        server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE))

        val outcome = transport(readTimeoutMillis = 300L)
            .execute(HttpRequest("GET", server.url("/slow").toString()))

        assertTrue(outcome is HttpOutcome.Failure)
        assertEquals(AppErrorCode.TIMEOUT, (outcome as HttpOutcome.Failure).code)
    }

    @Test
    fun loggingNeverContainsUrlHeadersOrBody() = runTest {
        val events = mutableListOf<String>()
        val logger = HttpLogger { events.add(it) }
        val instrumented = OkHttpTransport.create(
            config = HttpTransportConfig(2000L, 2000L, 1_000_000L),
            trustedOrigin = server.url("/"),
            logger = logger,
        )
        server.enqueue(MockResponse().setResponseCode(200).setBody("TOP_SECRET_BODY"))

        instrumented.execute(
            HttpRequest(
                method = "GET",
                url = server.url("/secret-path").toString(),
                headers = mapOf("Authorization" to "Basic c2VjcmV0"),
            ),
        )

        assertTrue(events.isNotEmpty())
        for (event in events) {
            assertFalse(event.contains("TOP_SECRET_BODY"))
            assertFalse(event.contains("secret-path"))
            assertFalse(event.contains("Authorization", ignoreCase = true))
            assertFalse(event.contains("c2VjcmV0"))
        }
    }
}