package com.dunodoge.flowpage.core.intake

import com.dunodoge.flowpage.core.contracts.ExtractionCapability
import com.dunodoge.flowpage.core.contracts.fake.FakeExtractionProvider
import com.dunodoge.flowpage.core.model.NormalizedUrl
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Task 4.5: only `verified = true` providers are exposed; an unverified provider is dropped so its
 * source has no extract capability (no fake success). Host matching covers exact host and sub-domain.
 */
class ExtractionProviderRegistryTest {

    private fun url(value: String) = NormalizedUrl.requireValid(value)

    @Test
    fun unverifiedProvidersAreNeverExposed() {
        val unverified = FakeExtractionProvider(
            capability = ExtractionCapability("u", supportedHosts = setOf("example.com"), verified = false),
        )
        val registry = ExtractionProviderRegistry(listOf(unverified))

        assertTrue(registry.registeredProviderIds.isEmpty())
        assertNull(registry.findProvider(url("https://example.com/a")))
        assertFalse(registry.supports(url("https://example.com/a")))
    }

    @Test
    fun verifiedProviderMatchesExactHostAndSubdomain() {
        val provider = FakeExtractionProvider(
            capability = ExtractionCapability("p", supportedHosts = setOf("example.com"), verified = true),
        )
        val registry = ExtractionProviderRegistry(listOf(provider))

        assertEquals(listOf("p"), registry.registeredProviderIds)
        assertNotNull(registry.findProvider(url("https://example.com/a")))
        assertNotNull(registry.findProvider(url("https://m.example.com/a")))
        assertNull(registry.findProvider(url("https://notexample.com/a")))
        assertNull(registry.findProvider(url("https://example.org/a")))
    }

    @Test
    fun emptySupportedHostsIsAGeneralVerifiedExtractor() {
        val provider = FakeExtractionProvider(
            capability = ExtractionCapability("any", supportedHosts = emptySet(), verified = true),
        )
        val registry = ExtractionProviderRegistry(listOf(provider))

        assertNotNull(registry.findProvider(url("https://anything.test/x")))
    }

    @Test
    fun firstMatchingVerifiedProviderWinsAndOrderIsPreserved() {
        val first = FakeExtractionProvider(
            capability = ExtractionCapability("first", supportedHosts = setOf("a.example.com"), verified = true),
        )
        val second = FakeExtractionProvider(
            capability = ExtractionCapability("second", supportedHosts = setOf("example.com"), verified = true),
        )
        val registry = ExtractionProviderRegistry(listOf(first, second))

        assertEquals(listOf("first", "second"), registry.registeredProviderIds)
        assertEquals("first", registry.findProvider(url("https://a.example.com/x"))?.capability?.providerId)
        assertEquals("second", registry.findProvider(url("https://b.example.com/x"))?.capability?.providerId)
    }
}