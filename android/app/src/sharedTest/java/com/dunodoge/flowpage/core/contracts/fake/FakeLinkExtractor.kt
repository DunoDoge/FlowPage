package com.dunodoge.flowpage.core.contracts.fake

import com.dunodoge.flowpage.core.contracts.LinkCandidate
import com.dunodoge.flowpage.core.contracts.LinkExtractor

/**
 * Production-semantics [LinkExtractor] fake mirroring [com.dunodoge.flowpage.core.intake
 * .ExplicitHttpLinkExtractor] exactly: only EXPLICIT `http(s)://` values (case-insensitive scheme)
 * are recognized; scheme-less text and non-HTTP schemes yield no candidate; the charset is ASCII-only
 * so a link followed immediately by CJK text stops at the first non-ASCII character; trailing
 * punctuation is trimmed; batch-internal duplicates collapse to the first occurrence; and a single
 * token longer than [MAX_CANDIDATE_LENGTH] is dropped. Canonical normalization is delegated to the
 * foundation normalizer, so the two never diverge on B-04 fixtures.
 */
class FakeLinkExtractor : LinkExtractor {

    private val pattern = Regex("https?://[A-Za-z0-9\\-._~:/?#\\[\\]@!'()*+,;=%&]+", RegexOption.IGNORE_CASE)

    override fun extract(raw: String): List<LinkCandidate> =
        pattern.findAll(raw)
            .map { trimTrailingPunctuation(it.value) }
            .filter { it.length > MIN_SCHEME_PREFIX_LENGTH && it.length <= MAX_CANDIDATE_LENGTH }
            .distinct()
            .map { LinkCandidate(it) }
            .toList()

    private fun trimTrailingPunctuation(url: String): String =
        url.trimEnd('.', ',', ';', ':', '!', '?', ')', ']', '}')

    private companion object {
        const val MIN_SCHEME_PREFIX_LENGTH = "https://".length
        const val MAX_CANDIDATE_LENGTH = 8192
    }
}