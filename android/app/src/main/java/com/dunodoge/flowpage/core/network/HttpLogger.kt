package com.dunodoge.flowpage.core.network

/**
 * Fixed-event HTTP logger. Implementations may only emit stable event codes: never URLs, query
 * strings, request/response headers, authentication material or response bodies (design D11/D18).
 */
fun interface HttpLogger {
    fun onEvent(event: String)

    companion object {
        /** Default sink that discards every event (no logging in production by default). */
        val NONE: HttpLogger = HttpLogger { }
    }
}