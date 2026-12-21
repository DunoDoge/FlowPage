package com.dunodoge.flowpage.core.intake

import com.dunodoge.flowpage.core.contracts.LinkCandidate
import com.dunodoge.flowpage.core.contracts.LinkExtractor

/**
 * Minimal, correct explicit HTTP(S) link scanner used only to prepare intake drafts (task 4.1).
 *
 * It recognizes values that carry an EXPLICIT `http://` / `https://` scheme and nothing else:
 * scheme-less text (`example.com`) and other schemes (`javascript:`, `ftp://`, `mailto:`) yield no
 * candidate. The allowed charset is intentionally ASCII-only so a link followed immediately by CJK
 * text (no separating space) stops at the first non-ASCII character rather than swallowing prose.
 *
 * This is deliberately the smallest scanner needed to build a draft. The full extractor — B-04 golden
 * fixtures, tracking/content-parameter boundary cases and batch determinism — lands with task 4.2;
 * nothing here should be read as that deliverable being complete. Canonical normalization is NOT done
 * here: callers delegate to `com.dunodoge.flowpage.core.text.LinkNormalizer` (single entry point).
 */
class ExplicitHttpLinkExtractor : LinkExtractor {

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
        // Matches the foundation FakeLinkExtractor boundary so the two never diverge on a bare scheme.
        const val MIN_SCHEME_PREFIX_LENGTH = "https://".length
    }
}