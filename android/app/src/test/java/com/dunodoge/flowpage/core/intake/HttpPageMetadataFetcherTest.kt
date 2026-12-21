package com.dunodoge.flowpage.core.intake

import com.dunodoge.flowpage.core.contracts.AppResult
import com.dunodoge.flowpage.core.model.AppErrorCode
import com.dunodoge.flowpage.core.model.NormalizedUrl
import com.dunodoge.flowpage.core.network.HttpOutcome
import com.dunodoge.flowpage.core.network.HttpRequest
import com.dunodoge.flowpage.core.network.HttpResponse
import com.dunodoge.flowpage.core.network.HttpTransport
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Task 4.5: the real metadata fetcher parses real HTML (og/title/description) and maps HTTP/transport failures. */

private class FakeTransport(private val outcome: HttpOutcome) : HttpTransport {
    var lastRequest: HttpRequest? = null
        private set

    override suspend fun execute(request: HttpRequest): HttpOutcome {
        lastRequest = request
        return outcome
    }
}

private fun response(status: Int, html: String, contentType: String = "text/html; charset=utf-8") =
    HttpOutcome.Response(HttpResponse(status, mapOf("content-type" to contentType), html.toByteArray()))

class HttpPageMetadataFetcherTest {

    private val url = NormalizedUrl.requireValid("https://example.com/page")

    @Test
    fun parsesOgTitleAndDescriptionWithPrecedence() = runTest {
        val html = """
            <html><head>
              <title>Plain Title</title>
              <meta property="og:title" content="OG Title">
              <meta name="description" content="Meta description">
              <meta property="og:description" content="OG description">
            </head><body></body></html>
        """.trimIndent()
        val fetcher = HttpPageMetadataFetcher(FakeTransport(response(200, html)))

        val result = fetcher.fetch(url)

        assertTrue(result is AppResult.Success)
        val metadata = (result as AppResult.Success).value
        assertEquals("OG Title", metadata.title)
        assertEquals("OG description", metadata.description)
    }

    @Test
    fun fallsBackToHtmlTitleAndMetaDescription() = runTest {
        val html = """
            <html><head>
              <title>Plain Title</title>
              <meta name="description" content="Meta description">
            </head><body></body></html>
        """.trimIndent()
        val fetcher = HttpPageMetadataFetcher(FakeTransport(response(200, html)))

        val metadata = (fetcher.fetch(url) as AppResult.Success).value

        assertEquals("Plain Title", metadata.title)
        assertEquals("Meta description", metadata.description)
    }

    @Test
    fun missingMetadataYieldsNullsNotFabricatedValues() = runTest {
        val fetcher = HttpPageMetadataFetcher(FakeTransport(response(200, "<html><head></head><body></body></html>")))

        val metadata = (fetcher.fetch(url) as AppResult.Success).value

        assertEquals(null, metadata.title)
        assertEquals(null, metadata.description)
    }

    @Test
    fun transportFailureCodeIsPropagated() = runTest {
        val fetcher = HttpPageMetadataFetcher(FakeTransport(HttpOutcome.Failure(AppErrorCode.OFFLINE)))

        val result = fetcher.fetch(url)

        assertTrue(result is AppResult.Failure)
        assertEquals(AppErrorCode.OFFLINE, (result as AppResult.Failure).error.code)
    }

    @Test
    fun serverErrorStatusMapsToServiceUnavailable() = runTest {
        val fetcher = HttpPageMetadataFetcher(FakeTransport(response(503, "nope")))

        val result = fetcher.fetch(url)

        assertEquals(AppErrorCode.SERVICE_UNAVAILABLE, (result as AppResult.Failure).error.code)
    }

    @Test
    fun forbiddenStatusMapsToPermissionDenied() = runTest {
        val fetcher = HttpPageMetadataFetcher(FakeTransport(response(403, "nope")))

        val result = fetcher.fetch(url)

        assertEquals(AppErrorCode.PERMISSION_DENIED, (result as AppResult.Failure).error.code)
    }

    @Test
    fun requestCarriesBrowserUserAgent() = runTest {
        val transport = FakeTransport(response(200, "<html><head><title>x</title></head></html>"))
        HttpPageMetadataFetcher(transport).fetch(url)

        assertTrue(transport.lastRequest?.headers?.get("User-Agent")?.isNotBlank() == true)
    }
}