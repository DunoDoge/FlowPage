package com.dunodoge.flowpage.core.network

import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit

/**
 * Builds the shared OkHttp bases.
 *
 * [create] is the credential-bearing WebDAV base: bounded timeouts, the platform default TLS stack,
 * and NO automatic redirect following (so a credential can never be replayed against a redirected,
 * possibly cross-origin, location) plus the same-origin auth guard.
 *
 * [createForPageFetch] is the distinct, credential-free base used to fetch ordinary public web pages
 * (metadata / article capture). It deliberately follows redirects (public pages routinely 30x through
 * a canonical host) and installs NO [OriginAuthGuardInterceptor] and NO auth header, so it can never
 * carry or replay WebDAV credentials. Reusing the WebDAV client here would both break redirects and
 * risk leaking the sync credential to arbitrary third-party hosts.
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

    /** Credential-free page-fetch base: redirects allowed, bounded timeouts, size cap enforced by the transport. */
    fun createForPageFetch(
        config: HttpTransportConfig,
        logger: HttpLogger = HttpLogger.NONE,
    ): OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(config.connectTimeoutMillis, TimeUnit.MILLISECONDS)
        .readTimeout(config.readTimeoutMillis, TimeUnit.MILLISECONDS)
        .followRedirects(true)
        .followSslRedirects(true)
        .addInterceptor(NoSensitiveLoggingInterceptor(logger))
        .build()
}