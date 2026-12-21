package com.dunodoge.flowpage.core.library

import com.dunodoge.flowpage.core.text.SnippetGenerator

/**
 * Pure derivation of a body-search hit and its optional snippet for one bookmark (design D09 /
 * matrix L11).
 *
 * [hit] is decided upstream by the body index match (a metadata-OR-body SQL query). Snippet generation
 * is independent and may fail (whitespace/case-mapping/extraction edge cases); in that case the hit is
 * STILL reported with a `null` snippet so the row keeps its "body hit" marker and the UI shows the
 * original summary instead — the hit is never dropped just because a snippet could not be produced.
 */
internal object LibrarySearch {

    data class BodyMatch(val hit: Boolean, val snippet: String?)

    fun bodyMatch(isBodyHit: Boolean, bodyText: String?, keyword: String?): BodyMatch {
        val snippet = if (isBodyHit && bodyText != null && !keyword.isNullOrEmpty()) {
            SnippetGenerator.generate(bodyText, keyword)?.text
        } else {
            null
        }
        return BodyMatch(hit = isBodyHit, snippet = snippet)
    }
}