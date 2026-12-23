package com.dunodoge.flowpage.core.media

import com.dunodoge.flowpage.core.model.NormalizedUrl

/**
 * Verified-embed allowlist for video open policy (task 8.2 / B-05 / R19).
 *
 * Only platforms whose embedded player has been verified (currently Bilibili) may be modelled as an
 * [com.dunodoge.flowpage.core.contracts.ExternalContentTarget.Embedded] target, and only for the platform's
 * own hosts. Everything else is a plain [com.dunodoge.flowpage.core.contracts.ExternalContentTarget.PlayPage]
 * — the reader must never show a fake embedded player for an unverified source (R27).
 */
object ExternalTargetWhitelist {

    /** Lower-cased platform tokens (as they appear in snapshots) → canonical platform id. */
    private val PLATFORM_ALIASES: Map<String, String> = mapOf(
        "bilibili" to "bilibili",
        "bilibili.com" to "bilibili",
        "b站" to "bilibili",
        "哔哩哔哩" to "bilibili",
    )

    /** Canonical embedded platform → the hosts that belong to it. */
    private val EMBEDDED_HOSTS: Map<String, Set<String>> = mapOf(
        "bilibili" to setOf("bilibili.com"),
    )

    /** Canonical embedded platform id for [platform], or null when the platform is not verified. */
    fun canonicalEmbeddablePlatform(platform: String?): String? =
        platform?.trim()?.lowercase()?.let { PLATFORM_ALIASES[it] }

    /** True when [platform] is verified for embedding AND [url] is on one of that platform's hosts. */
    fun isEmbeddable(platform: String?, url: NormalizedUrl): Boolean {
        val canonical = canonicalEmbeddablePlatform(platform) ?: return false
        val host = hostOf(url)
        return EMBEDDED_HOSTS[canonical].orEmpty().any { domain ->
            host == domain || host.endsWith(".$domain")
        }
    }

    /** Host of a [NormalizedUrl] in lower case (the value is already trimmed and absolute). */
    fun hostOf(url: NormalizedUrl): String = url.value
        .substringAfter("://", url.value)
        .substringBefore('/')
        .substringBefore('?')
        .substringBefore('#')
        .lowercase()
}