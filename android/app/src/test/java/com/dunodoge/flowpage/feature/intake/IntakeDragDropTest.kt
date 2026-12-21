package com.dunodoge.flowpage.feature.intake

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * JVM tests for the external drag-drop window gate and payload parsing (task 4.9 / matrix I10, level C).
 *
 * The production gate approves no window form factor yet (B-01 not signed), so no drag entry is ever
 * rendered; the supported-window branch is exercised with an injected form set to prove that when a
 * form IS approved the same parser feeds the unified intake and non-link payloads simply drop.
 */
class IntakeDragDropTest {

    @Test
    fun productionGateApprovesNoWindowSoEntryStaysClosed() {
        val production = IntakeDragDropCapability()
        WindowFormFactor.values().forEach { form ->
            assertFalse("form $form must not be supported before B-01", production.isSupported(form))
        }
    }

    @Test
    fun unsupportedWindowIgnoresEvenRealLinks() {
        val production = IntakeDragDropCapability()
        val decision = production.evaluate(
            WindowFormFactor.TABLET_FREEFORM,
            listOf("把 https://example.com/a 拖进来"),
        )
        assertTrue(decision is DropDecision.IgnoreUnsupportedWindow)
    }

    @Test
    fun approvedWindowAcceptsExplicitHttpLinksOnly() {
        val approved = IntakeDragDropCapability(setOf(WindowFormFactor.TABLET_FREEFORM))
        val decision = approved.evaluate(
            WindowFormFactor.TABLET_FREEFORM,
            listOf("看 https://a.example.com/x 和 https://b.example.com/y"),
        )
        assertTrue(decision is DropDecision.AcceptLinks)
        assertEquals(
            listOf("https://a.example.com/x", "https://b.example.com/y"),
            (decision as DropDecision.AcceptLinks).links,
        )
    }

    @Test
    fun approvedWindowIgnoresNonLinkPayloadWithoutWriting() {
        val approved = IntakeDragDropCapability(setOf(WindowFormFactor.DESKTOP_FREEFORM))
        assertTrue(
            approved.evaluate(WindowFormFactor.DESKTOP_FREEFORM, listOf("只是普通文字")) is DropDecision.IgnoreNoLink,
        )
        assertTrue(
            approved.evaluate(WindowFormFactor.DESKTOP_FREEFORM, emptyList()) is DropDecision.IgnoreNoLink,
        )
    }

    @Test
    fun parserExtractsOnlyHttpLinksAndDeDuplicates() {
        assertEquals(
            listOf("https://a.example.com/x"),
            DragDropPayloadParser.extractLinks(
                listOf("https://a.example.com/x https://a.example.com/x", "没有链接"),
            ),
        )
        assertTrue(DragDropPayloadParser.extractLinks(listOf("纯文本", "ftp://files.example.com/x")).isEmpty())
    }
}