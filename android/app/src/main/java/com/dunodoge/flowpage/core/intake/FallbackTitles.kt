package com.dunodoge.flowpage.core.intake

/**
 * Single source of truth for the readable fallback title shown before (and until) post-commit capture
 * enriches it (design D06 / task 4.5). A bookmark is saved immediately with this fallback so an offline
 * save is never blocked on the network; a successful capture overwrites it only while it is still the
 * fallback (empty, the domain, or the full URL), never a title the user or a previous capture produced.
 */
object FallbackTitles {

    /** Domain-or-full-URL readable fallback used at commit time (task 4.4). */
    fun of(url: String): String =
        url.substringAfter("://").substringBefore('/').ifBlank { url }

    /** True when [title] is still a fallback value for [url], so a capture may safely replace it. */
    fun isFallback(title: String, url: String): Boolean =
        title.isBlank() || title == of(url) || title == url
}