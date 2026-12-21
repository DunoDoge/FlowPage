package com.dunodoge.flowpage.feature.intake

import com.dunodoge.flowpage.core.contracts.IntakeSource
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * JVM tests for system intake intent parsing (tasks 4.8 / matrix I07, I09).
 *
 * Derives the accept/reject classes from the grammar of each entry rather than from sample outputs:
 * - ACTION_SEND text: absent (blank/null) rejected, present accepted, batch text kept verbatim;
 * - ACTION_VIEW link: scheme must be http(s), host must be non-blank; other schemes, scheme-less and
 *   opaque authority-less values are all rejected.
 */
class IntakeSystemEntryTest {

    @Test
    fun onlySendAndViewMapToTheirSources() {
        assertEquals(IntakeSource.SHARE, IntakeLaunchParser.sourceForAction("android.intent.action.SEND"))
        assertEquals(IntakeSource.EXTERNAL, IntakeLaunchParser.sourceForAction("android.intent.action.VIEW"))
        assertNull(IntakeLaunchParser.sourceForAction("android.intent.action.MAIN"))
        assertNull(IntakeLaunchParser.sourceForAction("android.intent.action.SEND_MULTIPLE"))
        assertNull(IntakeLaunchParser.sourceForAction(null))
    }

    @Test
    fun httpUrlNeedsSchemeAndNonBlankHost() {
        assertTrue(IntakeLaunchParser.isDeliverableHttpUrl("https://example.com/a?b=1#c"))
        assertTrue(IntakeLaunchParser.isDeliverableHttpUrl("http://example.com"))
        assertTrue(IntakeLaunchParser.isDeliverableHttpUrl("HTTPS://Example.COM/x"))
        // Rejected classes derived from the grammar:
        assertFalse(IntakeLaunchParser.isDeliverableHttpUrl("ftp://example.com")) // wrong scheme
        assertFalse(IntakeLaunchParser.isDeliverableHttpUrl("javascript:alert(1)")) // no authority
        assertFalse(IntakeLaunchParser.isDeliverableHttpUrl("example.com/a")) // scheme-less
        assertFalse(IntakeLaunchParser.isDeliverableHttpUrl("https://")) // empty authority
        assertFalse(IntakeLaunchParser.isDeliverableHttpUrl("https:///just/path")) // empty authority
        assertFalse(IntakeLaunchParser.isDeliverableHttpUrl("https://?q=1")) // empty authority
        assertFalse(IntakeLaunchParser.isDeliverableHttpUrl("content://media/external/1")) // other scheme
        assertFalse(IntakeLaunchParser.isDeliverableHttpUrl("")) // empty
        assertFalse(IntakeLaunchParser.isDeliverableHttpUrl("   ")) // blank
    }

    @Test
    fun sharedTextBuildsShareLaunchAndBlankIsRejected() {
        val launch = IntakeLaunchParser.fromSharedText("看这两个 https://a.example.com/1 和 https://b.example.com/2", 7L)
        assertEquals(IntakeSource.SHARE, launch?.source)
        // Whole shared text is preserved verbatim so the batch is parsed by the single pipeline.
        assertEquals("看这两个 https://a.example.com/1 和 https://b.example.com/2", launch?.rawText)
        assertEquals(7L, launch?.token)

        assertNull(IntakeLaunchParser.fromSharedText("   ", 1L))
        assertNull(IntakeLaunchParser.fromSharedText(null, 1L))
    }

    @Test
    fun externalUrlBuildsExternalLaunchOnlyForDeliverableHttp() {
        val launch = IntakeLaunchParser.fromExternalUrl("https://example.com/x?y=1", 3L)
        assertEquals(IntakeSource.EXTERNAL, launch?.source)
        assertEquals("https://example.com/x?y=1", launch?.rawText)
        assertEquals(3L, launch?.token)

        assertNull(IntakeLaunchParser.fromExternalUrl("tel:12345", 3L))
        assertNull(IntakeLaunchParser.fromExternalUrl("example.com", 3L))
        assertNull(IntakeLaunchParser.fromExternalUrl(null, 3L))
    }
}