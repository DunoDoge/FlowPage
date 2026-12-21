package com.dunodoge.flowpage.core.intake

import com.dunodoge.flowpage.core.contracts.AppError
import com.dunodoge.flowpage.core.contracts.AppResult
import com.dunodoge.flowpage.core.contracts.OperationKind
import com.dunodoge.flowpage.core.model.AppErrorCode
import com.dunodoge.flowpage.core.model.NormalizedUrl
import com.dunodoge.flowpage.core.network.HttpOutcome
import com.dunodoge.flowpage.core.network.HttpRequest
import com.dunodoge.flowpage.core.network.HttpResponse
import com.dunodoge.flowpage.core.network.HttpTransport
import org.jsoup.Jsoup
import java.nio.charset.Charset

/**
 * Real [PageMetadataFetcher] over the shared [HttpTransport] (design D06 / task 4.5). It issues one GET,
 * requires a 2xx HTML response, and extracts the title (og:title → `<title>`) and description
 * (og:description → meta[name=description]) with Jsoup. Transport failures map to their stable
 * [AppErrorCode]; HTTP error statuses map to retryable/permission codes. Raw exception/body text never
 * escapes — only a typed [AppResult].
 */
class HttpPageMetadataFetcher(
    private val transport: HttpTransport,
) : PageMetadataFetcher {

    override suspend fun fetch(url: NormalizedUrl): AppResult<PageMetadata> {
        val request = HttpRequest(
            method = "GET",
            url = url.value,
            headers = mapOf(
                "Accept" to "text/html,application/xhtml+xml;q=0.9,*/*;q=0.8",
                "User-Agent" to BROWSER_UA,
            ),
        )
        return when (val outcome = transport.execute(request)) {
            is HttpOutcome.Failure -> AppResult.Failure(AppError(outcome.code, OperationKind.UNKNOWN))
            is HttpOutcome.Response -> parseResponse(outcome.response)
        }
    }

    private fun parseResponse(response: HttpResponse): AppResult<PageMetadata> {
        if (response.status !in 200..299) {
            return AppResult.Failure(AppError(errorForStatus(response.status), OperationKind.UNKNOWN))
        }
        return try {
            val html = response.body.toString(charsetOf(response.headers["content-type"]))
            val document = Jsoup.parse(html, "")
            val title = firstNonBlank(
                document.selectFirst("meta[property=og:title]")?.attr("content"),
                document.title(),
            )
            val description = firstNonBlank(
                document.selectFirst("meta[property=og:description]")?.attr("content"),
                document.selectFirst("meta[name=description]")?.attr("content"),
            )
            AppResult.Success(PageMetadata(title = title, description = description))
        } catch (cause: Exception) {
            AppResult.Failure(AppError(AppErrorCode.REMOTE_PROTOCOL_ERROR, OperationKind.UNKNOWN))
        }
    }

    private fun firstNonBlank(vararg candidates: String?): String? =
        candidates.firstOrNull { !it.isNullOrBlank() }?.trim()

    private fun errorForStatus(status: Int): AppErrorCode = when {
        status == 429 -> AppErrorCode.RATE_LIMITED
        status == 401 || status == 403 -> AppErrorCode.PERMISSION_DENIED
        status in 500..599 -> AppErrorCode.SERVICE_UNAVAILABLE
        else -> AppErrorCode.REMOTE_PROTOCOL_ERROR
    }

    private fun charsetOf(contentType: String?): Charset {
        val match = CHARSET_PATTERN.find(contentType.orEmpty())
        val name = match?.groupValues?.getOrNull(1)
        if (name.isNullOrBlank()) return Charsets.UTF_8
        return runCatching { Charset.forName(name) }.getOrDefault(Charsets.UTF_8)
    }

    private companion object {
        private val CHARSET_PATTERN = Regex("charset=\"?([^;\"\\s]+)", RegexOption.IGNORE_CASE)

        // A real mobile browser UA: many pages gate their metadata behind a non-bot UA.
        private const val BROWSER_UA =
            "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 " +
                "(KHTML, like Gecko) Chrome/124.0.0.0 Mobile Safari/537.36"
    }
}