package com.dunodoge.flowpage.core.sync

import com.dunodoge.flowpage.core.testing.Fixtures
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Document
import org.w3c.dom.Element
import org.w3c.dom.Node
import org.xml.sax.SAXException

/**
 * [DavMultistatusParser] against the shared golden XML fixtures. The JVM test classpath exposes the
 * Android API surface (which has `javax.xml.parsers` but no StAX), so fixtures are parsed with a
 * namespace-aware DOM builder and replayed through the [XmlEventReader] abstraction. Production keeps
 * the Android [PullParserEventReader]; this test exercises the identical parser core.
 */
class DavMultistatusParserTest {

    private val origin = DavOrigin("https", "dav.example.com", 443)

    private fun parseFixture(resource: String): DavParseResult =
        parseWithDom(Fixtures.readText(resource), origin)

    @Test
    fun normalMultistatusHasTwoResourcesWithQuotedEtag() {
        val parsed = parseFixture("xml/multistatus_normal.xml") as DavParseResult.Parsed

        assertEquals(2, parsed.responses.size)
        assertEquals(200, parsed.responses[0].statusCode)
        assertEquals("\"etag-0001\"", parsed.responses[0].etag)
        assertEquals("/dav/flowpage/bookmarks/bm-0001.json", parsed.responses[0].href)
        assertEquals("\"etag-folder-01\"", parsed.responses[1].etag)
    }

    @Test
    fun namespacePrefixIsHandled() {
        val parsed = parseFixture("xml/multistatus_namespace_prefix.xml") as DavParseResult.Parsed

        assertEquals(1, parsed.responses.size)
        assertEquals("\"etag-prefixed\"", parsed.responses[0].etag)
    }

    @Test
    fun mixedStatusKeepsEachResponseStatus() {
        val parsed = parseFixture("xml/multistatus_mixed_status.xml") as DavParseResult.Parsed

        assertEquals(listOf(200, 404, 403), parsed.responses.map { it.statusCode })
    }

    @Test
    fun missingEtagIsNullNotSuccess() {
        val parsed = parseFixture("xml/multistatus_missing_etag.xml") as DavParseResult.Parsed

        assertEquals(1, parsed.responses.size)
        assertEquals(200, parsed.responses[0].statusCode)
        assertNull(parsed.responses[0].etag)
    }

    @Test
    fun unquotedEtagIsRejected() {
        val parsed = parseFixture("xml/multistatus_invalid_etag.xml") as DavParseResult.Parsed

        assertNull(parsed.responses[0].etag)
    }

    @Test
    fun corruptedXmlIsMalformed() {
        val text = Fixtures.readText("xml/multistatus_corrupted.xml.txt")
        val reader = try {
            DomEventReader(Fixtures.parseXml(text))
        } catch (e: SAXException) {
            ThrowingEventReader()
        }

        assertTrue(DavMultistatusParser(reader, origin).parse() is DavParseResult.Malformed)
    }

    @Test
    fun crossOriginAbsoluteHrefIsRejectedButStatusKept() {
        val xml = "<?xml version=\"1.0\"?>" +
            "<D:multistatus xmlns:D=\"DAV:\"><D:response>" +
            "<D:href>https://evil.example.com/x.json</D:href>" +
            "<D:propstat><D:prop><D:getetag>\"e\"</D:getetag></D:prop>" +
            "<D:status>HTTP/1.1 200 OK</D:status></D:propstat></D:response></D:multistatus>"

        val parsed = parseWithDom(xml, origin) as DavParseResult.Parsed

        assertEquals(200, parsed.responses[0].statusCode)
        assertNull(parsed.responses[0].href)
    }
}

/** Parses fixture text with a namespace-aware DOM builder, then replays it as [XmlEvent]s. */
internal fun parseWithDom(text: String, origin: DavOrigin): DavParseResult =
    DavMultistatusParser(DomEventReader(Fixtures.parseXml(text)), origin).parse()

/** Replays a namespace-aware DOM document as a flat [XmlEvent] stream (depth-first). */
internal class DomEventReader(document: Document) : XmlEventReader {

    private val events: List<XmlEvent> = ArrayList<XmlEvent>().also { collectNode(document.documentElement, it) }
    private var index = 0

    override fun next(): XmlEvent? = if (index < events.size) events[index++] else null
}

/** Reader that always fails, modelling a parser error from a malformed document. */
internal class ThrowingEventReader : XmlEventReader {
    override fun next(): XmlEvent? = throw IllegalStateException("malformed XML")
}

private fun collectNode(node: Node, out: MutableList<XmlEvent>) {
    when (node.nodeType) {
        Node.ELEMENT_NODE -> {
            val element = node as Element
            val namespace = element.namespaceURI?.takeIf { it.isNotEmpty() }
            val localName = element.localName ?: element.tagName
            out.add(XmlEvent.StartTag(namespace, localName))
            var child = element.firstChild
            while (child != null) {
                collectNode(child, out)
                child = child.nextSibling
            }
            out.add(XmlEvent.EndTag(namespace, localName))
        }
        Node.TEXT_NODE, Node.CDATA_SECTION_NODE -> {
            val text = node.nodeValue
            if (text != null && text.isNotBlank()) out.add(XmlEvent.Text(text))
        }
        else -> Unit
    }
}