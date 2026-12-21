package com.dunodoge.flowpage.core.contracts.fake

import com.dunodoge.flowpage.core.contracts.LinkCandidate
import com.dunodoge.flowpage.core.contracts.LinkExtractor

/**
 * Production-semantics [LinkExtractor] fake: scans free text for values with an EXPLICIT `http(s)://`
 * scheme only. Scheme-less text and non-HTTP schemes (e.g. `javascript:`) yield no candidate. The
 * allowed URL charset is intentionally ASCII-only so a link followed immediately by CJK text stops at
 * the first non-ASCII character. Canonical normalization is delegated to the foundation normalizer.
 */
class FakeLinkExtractor : LinkExtractor {

    private val pattern = Regex("https?://[A-Za-z0-9\\-._~:/?#\\[\\]@!'()*+,;=%&]+")

    override fun extract(raw: String): List<LinkCandidate> =
        pattern.findAll(raw)
            .map { trimTrailingPunctuation(it.value) }
            .filter { it.length > MIN_SCHEME_PREFIX_LENGTH }
            .map { LinkCandidate(it) }
            .toList()

    private fun trimTrailingPunctuation(url: String): String =
        url.trimEnd('.', ',', ';', ':', '!', '?', ')', ']', '}')

    private companion object {
        const val MIN_SCHEME_PREFIX_LENGTH = "https://".length
    }
}