package com.dunodoge.flowpage.core.network

import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit

/**
 * Builds the single shared OkHttp base: bounded connect/read timeouts, the platform default TLS
 * stack, and no automatic redirect following. Redirects are intentionally not followed so a
 * credential can never be replayed against a redirected (possibly cross-origin) location.
 */
object OkHttpClientFactory {

    fun create(
        config: HttpTransportConfig,
        trustedOrigin: HttpUrl,
        logger: HttpLogger = HttpLogger.NONE,
    ): OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(config.connectTimeoutMillis, TimeUnit.MILLISECONDS)
        .readTimeout(config.readTimeoutMillis, TimeUnit.MILLISECONDS)
        .followRedirects(false)
        .followSslRedirects(false)
        .addInterceptor(NoSensitiveLoggingInterceptor(logger))
        .addInterceptor(OriginAuthGuardInterceptor(trustedOrigin))
        .build()
}