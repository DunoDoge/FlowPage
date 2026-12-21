package com.dunodoge.flowpage.core.text

/**
 * A snippet of body text around a keyword hit.
 *
 * [highlightStart]/[highlightEnd] are UTF-16 offsets into [text] (the same unit Compose
 * `AnnotatedString` uses for styling the matched range). The snippet is built on code-point boundaries
 * so a match near the window edge never splits a surrogate pair (emoji, supplementary CJK, etc.).
 */
data class Snippet(
    val text: String,
    val highlightStart: Int,
    val highlightEnd: Int,
)

/**
 * Code-point-safe snippet extraction from an article body (design D09 / matrix L11).
 *
 * The body is the ORIGINAL-case `bodyText` stored on the body index; the keyword is located
 * case-insensitively. The window is a bounded number of code points on each side of the first hit with
 * `…` ellipses when clipped. Failure to locate the keyword (whitespace/case-mapping/content edge cases)
 * returns `null` so the caller keeps the "body hit" marker and falls back to the stored summary — a
 * missing snippet MUST NOT drop the hit (L11).
 */
object SnippetGenerator {

    /** Code points of context kept on each side of the match. */
    const val DEFAULT_RADIUS: Int = 48

    private const val ELLIPSIS = "…"

    fun generate(body: String?, keyword: String?, radius: Int = DEFAULT_RADIUS): Snippet? {
        if (body.isNullOrEmpty() || keyword.isNullOrEmpty() || radius < 0) return null

        val matchStart = body.indexOf(keyword, ignoreCase = true)
        if (matchStart < 0) return null
        val matchEnd = matchStart + keyword.length

        val windowStart = body.moveCodePoints(matchStart, -radius)
        val windowEnd = body.moveCodePoints(matchEnd, radius)
        val core = body.substring(windowStart, windowEnd)

        val prefix = if (windowStart > 0) ELLIPSIS else ""
        val suffix = if (windowEnd < body.length) ELLIPSIS else ""
        val text = prefix + core + suffix

        val highlightStart = prefix.length + (matchStart - windowStart)
        val highlightEnd = highlightStart + (matchEnd - matchStart)
        return Snippet(text = text, highlightStart = highlightStart, highlightEnd = highlightEnd)
    }

    /**
     * Moves [count] code points from UTF-16 [index] (negative = backwards), never landing inside a
     * surrogate pair. Overshooting the string is clamped to its start/end.
     */
    private fun String.moveCodePoints(index: Int, count: Int): Int {
        var remaining = kotlin.math.abs(count)
        var i = index.coerceIn(0, length)
        if (count < 0) {
            while (remaining > 0 && i > 0) {
                i = if (i >= 2 && isLowSurrogate(this[i - 1]) && isHighSurrogate(this[i - 2])) i - 2 else i - 1
                remaining--
            }
        } else {
            while (remaining > 0 && i < length) {
                i = if (i + 1 < length && isHighSurrogate(this[i]) && isLowSurrogate(this[i + 1])) i + 2 else i + 1
                remaining--
            }
        }
        return i
    }

    private fun isHighSurrogate(c: Char): Boolean = Character.isHighSurrogate(c)

    private fun isLowSurrogate(c: Char): Boolean = Character.isLowSurrogate(c)
}