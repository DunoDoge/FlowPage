package com.dunodoge.flowpage.core.intake

import com.dunodoge.flowpage.core.contracts.ExtractionProvider
import com.dunodoge.flowpage.core.model.NormalizedUrl
import java.util.Locale

/**
 * Registry of article extraction providers (design D06 / task 4.5). ONLY providers whose
 * [com.dunodoge.flowpage.core.contracts.ExtractionCapability.verified] is true are exposed; an
 * unverified provider is dropped at construction so it can never be selected, i.e. an unverified source
 * has no extract capability rather than a fake success. An empty registry means every ARTICLE capture is
 * [com.dunodoge.flowpage.core.contracts.CaptureOutcome.Unsupported] — the real production default until
 * B-05 verifies a provider for a content matrix row.
 */
class ExtractionProviderRegistry(providers: List<ExtractionProvider>) {

    private val verifiedProviders: List<ExtractionProvider> =
        providers.filter { it.capability.verified }

    /** Ids of the providers actually exposed (useful for capability/diagnostic checks). */
    val registeredProviderIds: List<String> = verifiedProviders.map { it.capability.providerId }

    /**
     * First verified provider that can handle [url]. A provider with an empty `supportedHosts` set is a
     * general-purpose verified extractor; otherwise its hosts match the URL host exactly or as a domain
     * suffix (`example.com` covers `m.example.com`). Returns null when nothing verified handles the host.
     */
    fun findProvider(url: NormalizedUrl): ExtractionProvider? {
        val host = hostOf(url.value)
        return verifiedProviders.firstOrNull { provider ->
            val hosts = provider.capability.supportedHosts
            hosts.isEmpty() || hosts.any { supported ->
                val key = supported.lowercase(Locale.ROOT)
                host == key || host.endsWith(".$key")
            }
        }
    }

    fun supports(url: NormalizedUrl): Boolean = findProvider(url) != null

    private fun hostOf(url: String): String {
        val authority = url.substringAfter("://")
            .substringBefore('/')
            .substringBefore('?')
            .substringBefore('#')
        return authority.substringBefore(':').lowercase(Locale.ROOT)
    }
}