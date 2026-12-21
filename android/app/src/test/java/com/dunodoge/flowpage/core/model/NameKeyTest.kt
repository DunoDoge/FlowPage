package com.dunodoge.flowpage.core.model

import org.junit.Assert.assertEquals
import org.junit.Test

/** NameKey normalization contract (B-05): trim + collapse + deterministic Unicode case fold. */
class NameKeyTest {

    @Test
    fun trimsAndCollapsesInternalWhitespace() {
        assertEquals("工作 报告", NameKey.of("  工作   报告  "))
    }

    @Test
    fun foldsAsciiAndGermanSharpS() {
        assertEquals("reading", NameKey.of(" Reading "))
        assertEquals("ärger", NameKey.of("Ärger"))
        assertEquals("strasse", NameKey.of("Straße"))
    }

    @Test
    fun expandsLatinLigatures() {
        assertEquals("file", NameKey.of("ﬁle"))
        assertEquals("ff", NameKey.of("ﬀ"))
    }

    @Test
    fun usesRootLocaleNotDeviceLocale() {
        // Under a Turkish default locale, lowercase() would map 'I' to dotless 'ı'.
        assertEquals("i", NameKey.of("I"))
    }

    @Test
    fun blankStaysEmpty() {
        assertEquals("", NameKey.of("   "))
    }
}