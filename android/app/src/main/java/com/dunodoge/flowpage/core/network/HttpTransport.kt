package com.dunodoge.flowpage.core.network

import com.dunodoge.flowpage.core.model.AppErrorCode

/**
 * Immutable HTTP request understood by [HttpTransport]. Authorization, when allowed by
 * [OriginAuthPolicy], travels as a header on this object only; it is never logged or persisted.
 */
data class HttpRequest(
    val method: String,
    val url: String,
    val headers: Map<String, String> = emptyMap(),
    val body: ByteArray? = null,
    val contentType: String? = null,
)

/** Closed HTTP response: a bounded [body] and a flattened, lower-cased header view. */
data class HttpResponse(
    val status: Int,
    val headers: Map<String, String>,
    val body: ByteArray,
)

/** Closed transport outcome. Failures are stable [AppErrorCode]s; no exception/URL/body leaks out. */
sealed interface HttpOutcome {
    data class Response(val response: HttpResponse) : HttpOutcome
    data class Failure(val code: AppErrorCode) : HttpOutcome
}

/** Connection/read timeout and response size policy for the shared HTTP base (design D11). */
data class HttpTransportConfig(
    val connectTimeoutMillis: Long = 15_000L,
    val readTimeoutMillis: Long = 30_000L,
    val maxResponseBytes: Long = 16L * 1024L * 1024L,
)

/** Uniform HTTP execution boundary. All callers see closed [HttpOutcome] results, never responses. */
interface HttpTransport {
    suspend fun execute(request: HttpRequest): HttpOutcome
}