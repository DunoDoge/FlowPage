package com.dunodoge.flowpage.core.text

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * JVM coverage for [SnippetGenerator] (task 5.3 / L11). Proves the snippet is code-point safe (never
 * splits a surrogate pair / emoji), highlights the real matched range, adds ellipses when clipped, and
 * returns null on content where the keyword cannot be located so the caller keeps the hit and falls back
 * to the summary instead of dropping the row.
 */
class SnippetTest {

    @Test
    fun nullOrBlankInputsYieldNoSnippet() {
        assertNull(SnippetGenerator.generate(null, "x"))
        assertNull(SnippetGenerator.generate("", "x"))
        assertNull(SnippetGenerator.generate("body", null))
        assertNull(SnippetGenerator.generate("body", ""))
    }

    @Test
    fun absentKeywordYieldsNoSnippet() {
        assertNull(SnippetGenerator.generate("the quick brown fox", "zebra"))
    }

    @Test
    fun highlightsTheMatchedRange() {
        val snippet = SnippetGenerator.generate("the quick brown fox jumps", "brown")!!
        assertEquals("brown", snippet.text.substring(snippet.highlightStart, snippet.highlightEnd))
        assertTrue(snippet.text.contains("quick"))
        assertTrue(snippet.text.contains("fox"))
    }

    @Test
    fun matchIsCaseInsensitiveAndHighlightsOriginalCasing() {
        val snippet = SnippetGenerator.generate("The Quick BROWN Fox", "brown")!!
        assertEquals("BROWN", snippet.text.substring(snippet.highlightStart, snippet.highlightEnd))
    }

    @Test
    fun clipsWithEllipsesWhenTheBodyIsLongerThanTheWindow() {
        val body = "a".repeat(200) + " keyword " + "b".repeat(200)
        val snippet = SnippetGenerator.generate(body, "keyword", radius = 10)!!
        assertTrue(snippet.text.startsWith("…"))
        assertTrue(snippet.text.endsWith("…"))
        assertEquals("keyword", snippet.text.substring(snippet.highlightStart, snippet.highlightEnd))
    }

    @Test
    fun windowNeverSplitsSurrogatePairs() {
        // Four leading emoji (each a surrogate pair) then the keyword then four trailing emoji.
        val body = "😀😀😀😀keyword😀😀😀😀"
        val snippet = SnippetGenerator.generate(body, "keyword", radius = 2)!!
        assertNoUnpairedSurrogate(snippet.text)
        assertEquals("keyword", snippet.text.substring(snippet.highlightStart, snippet.highlightEnd))
        // The leading window must land on a whole-emoji boundary, so it starts with an ellipsis but the
        // retained characters are intact emoji (not half a pair).
        assertTrue(snippet.text.startsWith("…"))
        assertTrue(snippet.text.endsWith("…"))
    }

    @Test
    fun emojiKeywordKeepsWholeCodePoints() {
        val body = "start 😀 hello 😀 end"
        val snippet = SnippetGenerator.generate(body, "😀", radius = 3)!!
        assertNoUnpairedSurrogate(snippet.text)
        assertEquals("😀", snippet.text.substring(snippet.highlightStart, snippet.highlightEnd))
    }

    private fun assertNoUnpairedSurrogate(text: String) {
        var i = 0
        while (i < text.length) {
            val c = text[i]
            if (Character.isHighSurrogate(c)) {
                assertTrue("high surrogate at $i must have a low surrogate", i + 1 < text.length)
                assertTrue("high surrogate at $i must be followed by a low surrogate", Character.isLowSurrogate(text[i + 1]))
                i += 2
            } else {
                assertFalse("unexpected lone low surrogate at $i", Character.isLowSurrogate(c))
                i += 1
            }
        }
    }
}