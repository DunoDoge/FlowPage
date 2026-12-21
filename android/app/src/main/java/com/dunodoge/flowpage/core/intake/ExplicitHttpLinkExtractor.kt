package com.dunodoge.flowpage.core.intake

import com.dunodoge.flowpage.core.contracts.LinkCandidate
import com.dunodoge.flowpage.core.contracts.LinkExtractor

/**
 * Full explicit HTTP(S) link scanner (design D04 / B-04 golden fixtures, task 4.2).
 *
 * Behavior, fixed by the B-04 intake fixtures:
 * - Only values carrying an EXPLICIT `http://` / `https://` scheme are recognized (case-insensitive
 *   scheme). Scheme-less text (`example.com`), other schemes (`javascript:`, `ftp://`, `mailto:`) and
 *   pure prose yield no candidate — callers reject those as unsafe.
 * - The allowed URL charset is intentionally ASCII-only, so a link followed immediately by CJK prose
 *   (no separating whitespace) stops at the first non-ASCII character instead of swallowing text.
 * - Trailing sentence punctuation (`. , ; : ! ? ) ] }`) is trimmed from each candidate.
 * - Candidates are de-duplicated WITHIN one input (batch-internal duplicate links collapse to their
 *   first occurrence, preserving order); distinct links keep input order for determinism.
 * - A single pathological token longer than [maxCandidateLength] is not a realistic bookmark and is
 *   dropped. The bound is a defensive resource guard far above any real URL (well over single-line
 *   display length); it never truncates a link that is kept — a kept link is returned verbatim and
 *   normalization later preserves the full value.
 *
 * Canonical normalization is NOT done here — callers delegate to the single
 * `com.dunodoge.flowpage.core.text.LinkNormalizer` entry point.
 */
class ExplicitHttpLinkExtractor(
    private val maxCandidateLength: Int = MAX_CANDIDATE_LENGTH,
) : LinkExtractor {

    private val pattern = Regex("https?://[A-Za-z0-9\\-._~:/?#\\[\\]@!'()*+,;=%&]+", RegexOption.IGNORE_CASE)

    override fun extract(raw: String): List<LinkCandidate> =
        pattern.findAll(raw)
            .map { trimTrailingPunctuation(it.value) }
            .filter { it.length > MIN_SCHEME_PREFIX_LENGTH && it.length <= maxCandidateLength }
            .distinct()
            .map { LinkCandidate(it) }
            .toList()

    private fun trimTrailingPunctuation(url: String): String =
        url.trimEnd('.', ',', ';', ':', '!', '?', ')', ']', '}')

    companion object {
        /** Matches the foundation FakeLinkExtractor boundary so the two never diverge on a bare scheme. */
        private const val MIN_SCHEME_PREFIX_LENGTH = "https://".length

        /**
         * Resource guard on a single candidate token. Far above any realistic URL (and far above the
         * single-line display length the UI truncates for display only); a longer run of URL-ish bytes
         * is treated as noise rather than a bookmark. The stored value is never truncated.
         */
        const val MAX_CANDIDATE_LENGTH: Int = 8192
    }
}