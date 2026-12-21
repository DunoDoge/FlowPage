package com.dunodoge.flowpage.core.text

import com.dunodoge.flowpage.core.contracts.AppError
import com.dunodoge.flowpage.core.contracts.AppResult
import com.dunodoge.flowpage.core.model.AppErrorCode
import com.dunodoge.flowpage.core.model.NormalizedUrl

import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.util.Locale

/**
 * The single URL normalization entry point (design 3.2 / D04). Given a raw link it produces a
 * [NormalizedUrl] by the fixed, ordered rules:
 * - reject blank input, non-HTTP(S) schemes and values that cannot become an absolute HTTP(S) URL;
 * - add `https://` when the scheme is missing (programmatic callers only — the intake extractor
 *   never yields a scheme-less candidate, see [com.dunodoge.flowpage.core.contracts.LinkExtractor]);
 * - lowercase the scheme and host (path casing is preserved);
 * - drop the fragment;
 * - drop the fixed tracking parameters (`utm_*`, `fbclid`, `gclid`) — the set is fixed and MUST NOT
 *   be expanded here; every other parameter (content locators such as B站 `p`/`t`, 小红书
 *   `xsec_token`, ...) is preserved untouched;
 * - sort query parameters by key while keeping duplicate keys stable (`q=1&q=2` stays in order).
 *
 * Parsing/canonicalisation delegates to OkHttp [HttpUrl] so escaped characters, ports and
 * internationalized hosts (IDN → punycode, non-ASCII path percent-encoded) are handled uniformly.
 * There is exactly one normalization entry point; `nameKey` normalization lives in `NameKey.of`.
 *
 * The stored value is always the COMPLETE canonical URL; caller-side display truncation never
 * changes it.
 */
object LinkNormalizer {

    private val SCHEME_PATTERN = Regex("^([a-zA-Z][a-zA-Z0-9+.\\-]*)://")

    /** Dangerous/known non-HTTP schemes (written with or without `//`); never normalized into a link. */
    private val DANGEROUS_SCHEME = Regex(
        "^(javascript|data|vbscript|file|content|about|blob|ftp|mailto|tel|sms|intent):",
        RegexOption.IGNORE_CASE,
    )

    fun normalize(raw: String): AppResult<NormalizedUrl> {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return failure()
        if (DANGEROUS_SCHEME.containsMatchIn(trimmed)) return failure()

        val schemeMatch = SCHEME_PATTERN.find(trimmed)
        val withScheme = if (schemeMatch != null) {
            val scheme = schemeMatch.groupValues[1].lowercase(Locale.ROOT)
            if (scheme != "http" && scheme != "https") return failure()
            val remainder = trimmed.substring(schemeMatch.range.last + 1)
            if (remainder.isEmpty()) return failure()
            "$scheme://$remainder"
        } else {
            "https://" + trimmed.removePrefix("//")
        }

        // An absolute HTTP(S) URL must carry a non-empty authority (host) right after `://`; a value
        // such as `https:///broken` has no host and is rejected (OkHttp alone is lenient here).
        val authority = withScheme.substring(withScheme.indexOf("://") + "://".length)
            .substringBefore('/').substringBefore('?').substringBefore('#')
        if (authority.isEmpty()) return failure()

        val httpUrl = runCatching { withScheme.toHttpUrlOrNull() }.getOrNull() ?: return failure()
        if (httpUrl.host.isBlank()) return failure()

        return try {
            val builder = httpUrl.newBuilder().fragment(null)
            builder.encodedQuery(sortedFilteredQuery(httpUrl.encodedQuery).ifEmpty { null })
            val canonical = builder.build().toString()
            AppResult.Success(NormalizedUrl.requireValid(canonical))
        } catch (cause: IllegalArgumentException) {
            failure()
        }
    }

    private fun sortedFilteredQuery(rawQuery: String?): String {
        if (rawQuery.isNullOrEmpty()) return ""
        return rawQuery.split('&')
            .filter { it.isNotEmpty() }
            .filterNot { isTrackingParam(it.substringBefore('=')) }
            .sortedBy { it.substringBefore('=') }
            .joinToString("&")
    }

    private fun isTrackingParam(key: String): Boolean =
        key == "fbclid" || key == "gclid" || key.startsWith("utm_")

    private fun failure(): AppResult.Failure =
        AppResult.Failure(AppError(AppErrorCode.LOCAL_WRITE_FAILED))
}