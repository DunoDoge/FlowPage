package com.dunodoge.flowpage.core.sync

import android.util.Xml
import org.xmlpull.v1.XmlPullParser
import java.io.InputStream

/**
 * Minimal, namespace-aware XML pull event. [namespace] is the resolved namespace URI (for example
 * "DAV:"), [localName] is the unprefixed element name.
 */
sealed interface XmlEvent {
    data class StartTag(val namespace: String?, val localName: String) : XmlEvent
    data class Text(val value: String) : XmlEvent
    data class EndTag(val namespace: String?, val localName: String) : XmlEvent
}

/** Sequential XML event source; returns null at the end of the document. */
interface XmlEventReader {
    fun next(): XmlEvent?
}

/**
 * Android [XmlPullParser] adapter with namespace processing enabled (design D11). Only START_TAG /
 * END_TAG / non-whitespace TEXT / END_DOCUMENT are surfaced; other token types are skipped.
 *
 * The reader is deliberately thin so the parser core can be exercised on the JVM with an alternative
 * namespace-aware reader while production always uses the Android pull parser.
 */
class PullParserEventReader(input: InputStream) : XmlEventReader {

    private val parser: XmlPullParser = Xml.newPullParser().apply {
        setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, true)
        setInput(input, null)
    }

    override fun next(): XmlEvent? {
        while (true) {
            when (parser.next()) {
                XmlPullParser.START_TAG -> return XmlEvent.StartTag(parser.namespaceOrNull(), parser.name)
                XmlPullParser.END_TAG -> return XmlEvent.EndTag(parser.namespaceOrNull(), parser.name)
                XmlPullParser.TEXT -> {
                    val text = parser.text
                    if (text != null && text.isNotBlank()) return XmlEvent.Text(text)
                }
                XmlPullParser.END_DOCUMENT -> return null
                else -> Unit
            }
        }
    }

    private fun XmlPullParser.namespaceOrNull(): String? = namespace?.takeIf { it.isNotEmpty() }
}