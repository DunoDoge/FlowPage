package com.dunodoge.flowpage.core.text

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Deterministic golden fixtures for the ICU4J ordering keys (design D07 / task 5.2, L08):
 * unaccented pinyin, case-insensitive Latin, blank-title fallback, and digit/symbol -> `#`.
 * The expected values below are the pinned ICU4J 79.1 output (Any-Latn -> Latin-ASCII -> ROOT lower).
 */
class BookmarkSortKeysTest {

    @Test
    fun chineseUsesUnaccentedPinyinAndUpperInitial() {
        val keys = BookmarkSortKeys.of("中文标题", "https://example.com/x")
        assertEquals("Z", keys.titleInitial)
        // Any-Latn -> Latin-ASCII drops tone marks; Han is romanised, space-separated per syllable.
        assertEquals("zhong wen biao ti", keys.titleSortKey)
        assertTrue(keys.titleSortKey.all { it in 'a'..'z' || it == ' ' })
    }

    @Test
    fun latinIsCaseInsensitive() {
        assertEquals(
            BookmarkSortKeys.of("Apple", "https://a.com").titleSortKey,
            BookmarkSortKeys.of("apple", "https://a.com").titleSortKey,
        )
        assertEquals("A", BookmarkSortKeys.of("apple", "https://a.com").titleInitial)
        assertEquals("Z", BookmarkSortKeys.of("Zebra", "https://a.com").titleInitial)
    }

    @Test
    fun diacriticsAreFoldedToAscii() {
        assertEquals("cafe", BookmarkSortKeys.of("café", "https://a.com").titleSortKey)
    }

    @Test
    fun blankTitleFallsBackToHost() {
        val hostFirst = BookmarkSortKeys.of("   ", "https://example.com/a")
        assertEquals("example.com", hostFirst.titleSortKey)
        assertEquals("E", hostFirst.titleInitial)
    }

    @Test
    fun digitsAndSymbolsGoToHashGroup() {
        assertEquals("#", BookmarkSortKeys.of("123 abc", "https://a.com").titleInitial)
        assertEquals("#", BookmarkSortKeys.of("★ star", "https://a.com").titleInitial)
    }

    @Test
    fun domainKeyFoldsHostAndIgnoresPathQuery() {
        assertEquals(
            "www.example.com",
            BookmarkSortKeys.of("t", "https://WWW.Example.COM/path?q=1#frag").domainSortKey,
        )
    }
}