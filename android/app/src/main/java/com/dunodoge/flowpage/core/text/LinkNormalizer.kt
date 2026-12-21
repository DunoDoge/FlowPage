package com.dunodoge.flowpage.core.text

import com.dunodoge.flowpage.core.contracts.AppError
import com.dunodoge.flowpage.core.contracts.AppResult
import com.dunodoge.flowpage.core.model.AppErrorCode
import com.dunodoge.flowpage.core.model.NormalizedUrl
import java.net.URI
import java.net.URISyntaxException
import java.util.Locale

/**
 * The single URL normalization entry point (design 3.2 / B-05). Given a raw link it produces a
 * [NormalizedUrl] by the fixed rules:
 * - add `https://` when the scheme is missing;
 * - lowercase the scheme and host (path casing is preserved);
 * - drop the fragment;
 * - drop the fixed tracking parameters (`utm_*`, `fbclid`, `gclid`) — the set is fixed and MUST NOT
 *   be expanded here;
 * - sort query parameters by key.
 *
 * Any input that cannot become an absolute HTTP(S) URL returns [AppResult.Failure]; there is no
 * silent fallback. `nameKey` normalization is intentionally NOT here — it lives solely in
 * `NameKey.of`.
 */
object LinkNormalizer {

    private val SCHEME_PATTERN = Regex("^([a-zA-Z][a-zA-Z0-9+.\\-]*)://")

    fun normalize(raw: String): AppResult<NormalizedUrl> {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return failure()

        val schemeMatch = SCHEME_PATTERN.find(trimmed)
        val scheme: String
        val remainder: String
        if (schemeMatch != null) {
            scheme = schemeMatch.groupValues[1].lowercase(Locale.ROOT)
            if (scheme != "http" && scheme != "https") return failure()
            remainder = trimmed.substring(schemeMatch.range.last + 1)
        } else {
            scheme = "https"
            remainder = trimmed.removePrefix("//")
        }
        if (remainder.isEmpty()) return failure()

        val uri = try {
            URI("$scheme://$remainder")
        } catch (cause: URISyntaxException) {
            return failure()
        }

        val host = uri.host?.lowercase(Locale.ROOT) ?: return failure()
        if (host.isBlank()) return failure()

        val builder = StringBuilder()
        builder.append(scheme).append("://").append(host)
        if (uri.port != -1) builder.append(':').append(uri.port)
        uri.rawPath?.let { path -> if (path.isNotEmpty()) builder.append(path) }
        val query = buildQuery(uri.rawQuery)
        if (query.isNotEmpty()) builder.append('?').append(query)

        return try {
            AppResult.Success(NormalizedUrl.requireValid(builder.toString()))
        } catch (cause: IllegalArgumentException) {
            failure()
        }
    }

    private fun buildQuery(rawQuery: String?): String {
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