package com.dunodoge.flowpage.core.network

import okhttp3.Interceptor
import okhttp3.Response

/**
 * Emits only fixed event codes plus the HTTP method / status code. It never records the URL, query
 * string, headers (including Authorization), or the response body (design D11/D18).
 */
class NoSensitiveLoggingInterceptor(private val logger: HttpLogger = HttpLogger.NONE) : Interceptor {

    override fun intercept(chain: Interceptor.Chain): Response {
        logger.onEvent("HTTP_REQUEST ${chain.request().method}")
        val response = chain.proceed(chain.request())
        logger.onEvent("HTTP_RESPONSE ${response.code}")
        return response
    }
}