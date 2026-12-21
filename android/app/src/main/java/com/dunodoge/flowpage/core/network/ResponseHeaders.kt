package com.dunodoge.flowpage.core.network

/**
 * Whitelisted response-header surface exposed through `TransportResult.responseHeaders` (W6 approved
 * Retry-After extension). Only headers needed for reconciliation/precondition/rate-limit handling are
 * exposed; bodies, URLs, auth headers and cookies are never propagated. Logging still records none.
 */
object ResponseHeaders {

    const val RETRY_AFTER: String = "retry-after"
    const val ETAG: String = "etag"

    private val EXPOSED: Set<String> = setOf(
        RETRY_AFTER,
        ETAG,
        "last-modified",
        "content-type",
        "content-length",
    )

    /** Keep only whitelisted headers, lower-cased names, for [com.dunodoge.flowpage.core.contracts.TransportResult]. */
    fun exposed(all: Map<String, String>): Map<String, String> = all.entries
        .filter { it.key.lowercase() in EXPOSED }
        .associate { it.key.lowercase() to it.value }

    /** Parses `Retry-After` (delta-seconds form only) into milliseconds, or null when absent/invalid. */
    fun retryAfterMillis(headers: Map<String, String>): Long? {
        val raw = headers[RETRY_AFTER]?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        val seconds = raw.toLongOrNull() ?: return null
        return if (seconds < 0) null else seconds * 1000L
    }
}