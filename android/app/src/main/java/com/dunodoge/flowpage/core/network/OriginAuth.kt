package com.dunodoge.flowpage.core.network

import okhttp3.HttpUrl
import okhttp3.Interceptor
import okhttp3.Request
import okhttp3.Response

/** Pure same-origin rule: scheme, host and effective port must match exactly. */
object OriginAuthPolicy {

    fun sameOrigin(candidate: HttpUrl, trustedOrigin: HttpUrl): Boolean =
        candidate.scheme.equals(trustedOrigin.scheme, ignoreCase = true) &&
            candidate.host.equals(trustedOrigin.host, ignoreCase = true) &&
            candidate.port == trustedOrigin.port

    /**
     * Authorization may attach only when the request targets the exact trusted origin. The
     * production origin is HTTPS, so any plaintext request (different scheme) or any redirect to a
     * different origin fails this check and is stripped by [OriginAuthGuardInterceptor].
     */
    fun mayAttachAuthorization(requestUrl: HttpUrl, trustedOrigin: HttpUrl): Boolean =
        sameOrigin(requestUrl, trustedOrigin)
}

/**
 * Defence-in-depth against redirect leakage: strips any Authorization header from requests that do
 * not target the trusted origin, so a redirect or mis-built request can never leak the credential
 * cross-origin. Client redirect-following is disabled separately in [OkHttpClientFactory].
 */
class OriginAuthGuardInterceptor(private val trustedOrigin: HttpUrl) : Interceptor {

    override fun intercept(chain: Interceptor.Chain): Response {
        val request: Request = chain.request()
        val hasAuthorization = request.header(AUTHORIZATION) != null
        if (hasAuthorization && !OriginAuthPolicy.mayAttachAuthorization(request.url, trustedOrigin)) {
            return chain.proceed(request.newBuilder().removeHeader(AUTHORIZATION).build())
        }
        return chain.proceed(request)
    }

    private companion object {
        const val AUTHORIZATION = "Authorization"
    }
}