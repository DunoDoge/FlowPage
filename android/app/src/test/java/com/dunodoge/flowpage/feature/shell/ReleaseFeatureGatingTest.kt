package com.dunodoge.flowpage.feature.shell

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Pure unit tests for the four-group release gate (§12.6, matrix I18/L31/R27/T30): token parsing,
 * unknown-token dropping, and the visible-set filter used to hide un-released groups' entries.
 */
class ReleaseFeatureGatingTest {

    @Test
    fun allGroupsAreFour() {
        assertEquals(4, FeatureGroup.ALL.size)
        assertEquals(
            setOf(FeatureGroup.INTAKE, FeatureGroup.LIBRARY, FeatureGroup.READER, FeatureGroup.TRANSFER),
            FeatureGroup.ALL,
        )
    }

    @Test
    fun parseKnownTokensTrimmedAndCaseInsensitive() {
        assertEquals(setOf(FeatureGroup.INTAKE, FeatureGroup.READER), FeatureGroup.parse("INTAKE, READER"))
        assertEquals(setOf(FeatureGroup.TRANSFER), FeatureGroup.parse("transfer"))
    }

    @Test
    fun parseBlankOrDefaultsToAll() {
        assertEquals(FeatureGroup.ALL, FeatureGroup.parse(""))
        assertEquals(FeatureGroup.ALL, FeatureGroup.parse(null))
    }

    @Test
    fun parseDropsUnknownTokens() {
        assertEquals(setOf(FeatureGroup.LIBRARY), FeatureGroup.parse("LIBRARY,UNKNOWN,BOGUS"))
    }

    @Test
    fun visibleSetFiltersUnreleasedGroups() {
        val all = FeatureGroup.ALL
        val released = setOf(FeatureGroup.INTAKE, FeatureGroup.READER)
        val visible = ReleaseFeatureGates.visible(all, released)
        assertEquals(released, visible)
        assertFalse(FeatureGroup.TRANSFER in visible)
        assertFalse(FeatureGroup.LIBRARY in visible)
        assertEquals(all, ReleaseFeatureGates.visible(all, FeatureGroup.ALL))
        assertTrue(ReleaseFeatureGates.visible(all, emptySet()).isEmpty())
    }
}