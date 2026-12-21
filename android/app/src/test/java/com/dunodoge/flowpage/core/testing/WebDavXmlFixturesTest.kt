package com.dunodoge.flowpage.core.testing

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Document
import org.w3c.dom.Element

import org.xml.sax.SAXException

/** Parsing and structural validation of the WebDAV Multi-Status XML fixtures. */
class WebDavXmlFixturesTest {

    private val entries = Fixtures.manifest()

    private fun entry(id: String): FixtureEntry = entries.first { it.id == id }

    private fun multistatus(id: String): Document = Fixtures.parseXml(Fixtures.readText(entry(id).file))

    private fun responses(doc: Document): List<Element> {
        val nodes = doc.getElementsByTagNameNS("DAV:", "response")
        return (0 until nodes.length).map { nodes.item(it) as Element }
    }

    private fun getetagText(response: Element): String? {
        val nodes = response.getElementsByTagNameNS("DAV:", "getetag")
        if (nodes.length == 0) return null
        return nodes.item(0).textContent?.trim()
    }

    private fun statusText(element: Element): String =
        element.getElementsByTagNameNS("DAV:", "status").item(0).textContent.trim()

    @Test
    fun normalMultistatusParsesWithQuotedEtag() {
        val doc = multistatus("multistatus_normal")
        assertEquals("multistatus", doc.documentElement.localName)
        val all = responses(doc)
        assertTrue(all.size >= 1)
        val etag = getetagText(all[0])
        assertTrue("etag must be quoted", etag != null && etag.startsWith("\""))
    }

    @Test
    fun namespacePrefixIsHandled() {
        val doc = multistatus("multistatus_namespace_prefix")
        val all = responses(doc)
        assertEquals(1, all.size)
        assertTrue(getetagText(all[0])?.startsWith("\"") == true)
    }

    @Test
    fun mixedStatusReportsEachResponseStatus() {
        val doc = multistatus("multistatus_mixed_status")
        val all = responses(doc)
        assertEquals(3, all.size)
        val statuses = all.map { statusText(it) }
        assertTrue(statuses.any { it.contains("200") })
        assertTrue(statuses.any { it.contains("404") })
        assertTrue(statuses.any { it.contains("403") })
    }

    @Test
    fun missingEtagResponseHasNoEtag() {
        val doc = multistatus("multistatus_missing_etag")
        val all = responses(doc)
        assertEquals(1, all.size)
        assertEquals(null, getetagText(all[0]))
    }

    @Test
    fun invalidEtagIsUnquoted() {
        val doc = multistatus("multistatus_invalid_etag")
        val etag = getetagText(responses(doc)[0])
        assertTrue("invalid ETag must not be quoted", etag != null && !etag.startsWith("\""))
    }

    @Test
    fun corruptedXmlFailsToParse() {
        val text = Fixtures.readText(entry("multistatus_corrupted").file)
        assertThrows(SAXException::class.java) { Fixtures.parseXml(text) }
    }
}