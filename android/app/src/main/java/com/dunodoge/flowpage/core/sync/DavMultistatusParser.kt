package com.dunodoge.flowpage.core.sync

import com.dunodoge.flowpage.core.model.AppErrorCode
import java.net.URI

/** Scheme/host/effective-port tuple used for same-origin href validation. */
data class DavOrigin(val scheme: String, val host: String, val port: Int)

/**
 * One parsed DAV response. [href] is a decoded, same-origin server path, or null when the href was
 * missing/cross-origin (such a response must never be treated as a valid resource). [etag] is null
 * when the getetag was absent or not a quoted opaque tag.
 */
data class DavResponse(val href: String?, val statusCode: Int, val etag: String?)

sealed interface DavParseResult {
    data class Parsed(val responses: List<DavResponse>) : DavParseResult
    data class Malformed(val code: AppErrorCode) : DavParseResult
}

/**
 * Namespace-aware DAV `multistatus` parser (design D11/D12). Each `response` is read independently
 * for its own `status`, `href` and `getetag`: a top-level HTTP 200 is never treated as per-resource
 * success. Malformed XML, a bad status line, a missing/unquoted ETag or a cross-origin href is never
 * defaulted into a consistent resource.
 */
class DavMultistatusParser(
    private val reader: XmlEventReader,
    private val expectedOrigin: DavOrigin,
) {

    fun parse(): DavParseResult {
        val responses = mutableListOf<DavResponse>()
        var builder: ResponseBuilder? = null
        var capture: String? = null
        val text = StringBuilder()
        try {
            while (true) {
                val event = reader.next() ?: break
                when (event) {
                    is XmlEvent.StartTag -> when {
                        event.isDav(RESPONSE) -> builder = ResponseBuilder()
                        event.isDav(HREF) -> capture = HREF
                        event.isDav(GETETAG) -> capture = GETETAG
                        event.isDav(STATUS) -> capture = STATUS
                    }
                    is XmlEvent.Text -> if (capture != null) text.append(event.value)
                    is XmlEvent.EndTag -> when {
                        event.isDav(HREF) -> {
                            builder?.hrefRaw = text.toString().trim()
                            capture = null
                            text.clear()
                        }
                        event.isDav(GETETAG) -> {
                            builder?.etagRaw = text.toString().trim()
                            capture = null
                            text.clear()
                        }
                        event.isDav(STATUS) -> {
                            if (builder?.statusRaw == null) builder?.statusRaw = text.toString().trim()
                            capture = null
                            text.clear()
                        }
                        event.isDav(RESPONSE) -> {
                            builder?.let { responses.add(it.build(expectedOrigin)) }
                            builder = null
                            capture = null
                            text.clear()
                        }
                    }
                }
            }
        } catch (e: Exception) {
            return DavParseResult.Malformed(AppErrorCode.REMOTE_PROTOCOL_ERROR)
        }
        return DavParseResult.Parsed(responses)
    }

    private fun XmlEvent.davNamespace(): String? = when (this) {
        is XmlEvent.StartTag -> namespace
        is XmlEvent.EndTag -> namespace
        else -> null
    }

    private fun XmlEvent.davLocalName(): String? = when (this) {
        is XmlEvent.StartTag -> localName
        is XmlEvent.EndTag -> localName
        else -> null
    }

    private fun XmlEvent.isDav(local: String): Boolean =
        davNamespace() == DAV_NAMESPACE && davLocalName() == local

    private class ResponseBuilder {
        var hrefRaw: String? = null
        var etagRaw: String? = null
        var statusRaw: String? = null

        fun build(origin: DavOrigin): DavResponse {
            val statusCode = parseStatusCode(statusRaw) ?: INVALID_STATUS
            val etag = normalizeEtag(etagRaw)
            val href = DavHref.resolve(hrefRaw, origin)
            return DavResponse(href = href, statusCode = statusCode, etag = etag)
        }
    }

    private companion object {
        const val DAV_NAMESPACE = "DAV:"
        const val RESPONSE = "response"
        const val HREF = "href"
        const val GETETAG = "getetag"
        const val STATUS = "status"
        const val INVALID_STATUS = -1
    }
}

/** Parses the numeric status code from an HTTP status line such as "HTTP/1.1 200 OK". */
internal fun parseStatusCode(raw: String?): Int? {
    val parts = raw?.trim()?.split(' ', '\t') ?: return null
    for (part in parts) {
        val value = part.toIntOrNull() ?: continue
        if (value in 100..599) return value
    }
    return null
}

/** ETag is opaque from WebDAV; only a quoted value is accepted as a valid precondition token. */
internal fun normalizeEtag(raw: String?): String? {
    val value = raw?.trim().orEmpty()
    if (value.length >= 2 && value.startsWith('"') && value.endsWith('"')) return value
    return null
}

/**
 * Decodes and same-origin-validates a DAV href. The href is only a server resource locator, never an
 * entity identity. Absolute URLs must match the trusted origin exactly; absolute paths are decoded as
 * same-origin; anything that cannot be decoded or matches another origin returns null.
 */
object DavHref {

    fun resolve(rawHref: String?, origin: DavOrigin): String? {
        val raw = rawHref?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        if (raw.startsWith("http://", ignoreCase = true) || raw.startsWith("https://", ignoreCase = true)) {
            val uri = try {
                URI(raw)
            } catch (e: Exception) {
                return null
            }
            val scheme = uri.scheme?.lowercase() ?: return null
            val host = uri.host?.lowercase() ?: return null
            val port = if (uri.port != -1) uri.port else defaultPort(scheme)
            if (scheme != origin.scheme.lowercase()) return null
            if (host != origin.host.lowercase()) return null
            if (port != origin.port) return null
            return decodePath(uri.rawPath ?: return null)
        }
        val pathOnly = raw.substringBefore('?').substringBefore('#')
        if (pathOnly.startsWith("/")) return decodePath(pathOnly)
        return decodePath("/$pathOnly")
    }

    private fun defaultPort(scheme: String): Int = if (scheme == "https") 443 else 80

    private fun decodePath(path: String): String? {
        val out = StringBuilder(path.length)
        var i = 0
        while (i < path.length) {
            val c = path[i]
            if (c == '%') {
                if (i + 2 >= path.length) return null
                val value = path.substring(i + 1, i + 3).toIntOrNull(16) ?: return null
                out.append(value.toChar())
                i += 3
            } else {
                out.append(c)
                i++
            }
        }
        return out.toString()
    }
}