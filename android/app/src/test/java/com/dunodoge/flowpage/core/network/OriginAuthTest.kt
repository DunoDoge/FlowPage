package com.dunodoge.flowpage.core.network

import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** [OriginAuthPolicy]: authorization is bound to the exact scheme+host+port of the trusted origin. */
class OriginAuthTest {

    private val trusted = "https://dav.example.com/dav/".toHttpUrl()

    @Test
    fun sameOriginAttachesAuthorization() {
        assertTrue(OriginAuthPolicy.mayAttachAuthorization("https://dav.example.com/dav/x".toHttpUrl(), trusted))
    }

    @Test
    fun differentHostIsNotSameOrigin() {
        assertFalse(OriginAuthPolicy.mayAttachAuthorization("https://evil.example.com/dav/x".toHttpUrl(), trusted))
    }

    @Test
    fun differentSchemeIsNotSameOrigin() {
        assertFalse(OriginAuthPolicy.mayAttachAuthorization("http://dav.example.com/dav/x".toHttpUrl(), trusted))
    }

    @Test
    fun differentPortIsNotSameOrigin() {
        assertFalse(OriginAuthPolicy.mayAttachAuthorization("https://dav.example.com:8443/dav/x".toHttpUrl(), trusted))
    }
}