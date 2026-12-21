package com.dunodoge.flowpage.core.intake

import com.dunodoge.flowpage.core.contracts.AppResult
import com.dunodoge.flowpage.core.contracts.getOrNull
import com.dunodoge.flowpage.core.testing.Fixtures
import com.dunodoge.flowpage.core.text.LinkNormalizer
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * B-04 golden fixtures (task 4.2): drives the PRODUCTION [ExplicitHttpLinkExtractor] and
 * [LinkNormalizer] over the versioned `intake_urls_v1.json` cases so extraction boundaries and
 * canonical normalization are fixed by data, not by ad-hoc expectations:
 * - explicit http(s) only, scheme/host case, batch-internal duplicates, CJK adjacency, punctuation;
 * - tracking params dropped while content/bilibili locator params stay, query sorted stably with
 *   duplicate keys preserved, fragment dropped, Unicode path percent-encoded, host-only canonical;
 * - blank / non-http scheme / missing host / `javascript:` are rejected (never normalize silently).
 */
class IntakeLinkGoldenFixturesTest {

    private val extractor = ExplicitHttpLinkExtractor()

    @Test
    fun extractorMatchesGoldenExtractionCases() {
        val root = Fixtures.parseJsonObject("json/intake_urls_v1.json")
        for (case in root.getValue("extractionCases").jsonArray.map { it.jsonObject }) {
            val id = case.getValue("id").jsonPrimitive.content
            val input = case.getValue("input").jsonPrimitive.content
            val expected = case.getValue("expectedCandidates").jsonArray.map { it.jsonPrimitive.content }
            assertEquals("extraction: $id", expected, extractor.extract(input).map { it.raw })
        }
    }

    @Test
    fun normalizerMatchesGoldenNormalizationCases() {
        val root = Fixtures.parseJsonObject("json/intake_urls_v1.json")
        for (case in root.getValue("normalizationCases").jsonArray.map { it.jsonObject }) {
            val id = case.getValue("id").jsonPrimitive.content
            val input = case.getValue("input").jsonPrimitive.content
            val expected = case.getValue("expected").jsonPrimitive.content
            val actual = LinkNormalizer.normalize(input).getOrNull()
            assertEquals("normalization: $id", expected, actual?.value)
        }
    }

    @Test
    fun normalizerRejectsUnsafeOrMalformedInput() {
        val root = Fixtures.parseJsonObject("json/intake_urls_v1.json")
        for (case in root.getValue("rejectionCases").jsonArray.map { it.jsonObject }) {
            val id = case.getValue("id").jsonPrimitive.content
            val input = case.getValue("input").jsonPrimitive.content
            assertTrue("rejection: $id", LinkNormalizer.normalize(input) is AppResult.Failure)
        }
    }
}