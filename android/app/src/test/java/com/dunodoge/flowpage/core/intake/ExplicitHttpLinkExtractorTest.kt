package com.dunodoge.flowpage.core.intake

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * JVM tests for the minimal explicit HTTP(S) scanner used to prepare drafts (task 4.1). Only explicit
 * `http(s)://` values are recognized; scheme-less text and other schemes are not extracted; trailing
 * punctuation is trimmed and scanning stops at the first non-ASCII character.
 */
class ExplicitHttpLinkExtractorTest {

    private val extractor = ExplicitHttpLinkExtractor()

    private fun extract(raw: String): List<String> = extractor.extract(raw).map { it.raw }

    @Test
    fun recognizesOnlyExplicitHttpHttps() {
        assertEquals(listOf("https://example.com/a"), extract("https://example.com/a"))
        assertEquals(listOf("http://example.com"), extract("http://example.com"))
        assertEquals(emptyList<String>(), extract("example.com"))
        assertEquals(emptyList<String>(), extract("javascript:alert(1)"))
        assertEquals(emptyList<String>(), extract("ftp://files.example.com/x"))
        assertEquals(emptyList<String>(), extract("mailto:a@b.com"))
    }

    @Test
    fun trimsTrailingPunctuation() {
        assertEquals(listOf("https://example.com/a"), extract("see https://example.com/a."))
        assertEquals(listOf("https://example.com/b"), extract("(https://example.com/b)"))
    }

    @Test
    fun orderPreservedAndMultipleFound() {
        assertEquals(
            listOf("https://a.example.com/x", "https://b.example.com/y"),
            extract("https://a.example.com/x then https://b.example.com/y"),
        )
    }

    @Test
    fun stopsAtFirstNonAsciiAfterLink() {
        assertEquals(listOf("https://example.com/abc"), extract("https://example.com/abc中文后续"))
    }

    @Test
    fun bareSchemeProducesNoCandidate() {
        assertTrue(extractor.extract("http://").isEmpty())
        assertTrue(extractor.extract("https://").isEmpty())
    }
}