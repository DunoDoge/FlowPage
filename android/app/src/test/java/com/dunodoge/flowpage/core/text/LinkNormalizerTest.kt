package com.dunodoge.flowpage.core.text

import com.dunodoge.flowpage.core.contracts.AppResult
import com.dunodoge.flowpage.core.contracts.getOrNull
import com.dunodoge.flowpage.core.model.NameKey
import com.dunodoge.flowpage.core.testing.Fixtures
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Fixes [LinkNormalizer] and `NameKey.of` against the versioned golden fixtures (B-05 / task 6.4). */
class LinkNormalizerTest {

    @Test
    fun normalizesEveryGoldenUrlCase() {
        val root = Fixtures.parseJsonObject("json/urls_v1.json")
        for (case in root.getValue("cases").jsonArray.map { it.jsonObject }) {
            val input = case.getValue("input").jsonPrimitive.content
            val expected = case.getValue("expected").jsonObject.getValue("value").jsonPrimitive.content
            val result = LinkNormalizer.normalize(input)
            assertTrue("expected success for '$input'", result is AppResult.Success)
            assertEquals("normalized value for '$input'", expected, result.getOrNull()?.value)
        }
    }

    @Test
    fun nameKeyMatchesGoldenCases() {
        val root = Fixtures.parseJsonObject("json/namekeys_v1.json")
        for (case in root.getValue("cases").jsonArray.map { it.jsonObject }) {
            val raw = case.getValue("raw").jsonPrimitive.content
            val expected = case.getValue("expectedNameKey").jsonPrimitive.content
            assertEquals("nameKey for '$raw'", expected, NameKey.of(raw))
        }
    }

    @Test
    fun addsHttpsWhenSchemeMissing() {
        val result = LinkNormalizer.normalize("example.com/x")
        assertEquals("https://example.com/x", result.getOrNull()?.value)
    }

    @Test
    fun rejectsBlankInput() {
        assertTrue(LinkNormalizer.normalize("   ") is AppResult.Failure)
    }

    @Test
    fun rejectsNonHttpScheme() {
        assertTrue(LinkNormalizer.normalize("ftp://example.com/x") is AppResult.Failure)
    }
}