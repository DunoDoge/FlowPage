package com.dunodoge.flowpage.core.text

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * JVM coverage for [SqlLike] (task 5.3 / L10). The escaped `LIKE` is how the production body search
 * must treat a keyword: `%`, `_` and the escape character itself are literal, so a keyword containing
 * them can never silently become a wildcard and over-match unrelated rows.
 */
class SqlLikeTest {

    @Test
    fun ordinaryTextIsUnchanged() {
        assertEquals("hello world", SqlLike.escape("hello world"))
        assertEquals("中文 关键词", SqlLike.escape("中文 关键词"))
        assertEquals("", SqlLike.escape(""))
    }

    @Test
    fun percentIsEscaped() {
        assertEquals("\\%", SqlLike.escape("%"))
        assertEquals("100\\% done", SqlLike.escape("100% done"))
        assertEquals("%\\%%", SqlLike.containsPattern("%"))
    }

    @Test
    fun underscoreIsEscaped() {
        assertEquals("\\_", SqlLike.escape("_"))
        assertEquals("snake\\_case", SqlLike.escape("snake_case"))
        assertEquals("%snake\\_case%", SqlLike.containsPattern("snake_case"))
    }

    @Test
    fun backslashIsEscapedFirstSoItDoesNotEscapeTheFollowingChar() {
        assertEquals("\\\\", SqlLike.escape("\\"))
        // A literal backslash before a wildcard must become an escaped backslash plus an escaped wildcard.
        assertEquals("\\\\\\%", SqlLike.escape("\\%"))
    }

    @Test
    fun containsPatternWrapsAndEscapes() {
        assertEquals("%foo%", SqlLike.containsPattern("foo"))
        assertEquals("%\\%%", SqlLike.containsPattern("%"))
        assertEquals("%\\_%", SqlLike.containsPattern("_"))
        assertEquals("%\\_100\\%%", SqlLike.containsPattern("_100%"))
        assertEquals("%%", SqlLike.containsPattern(""))
    }
}