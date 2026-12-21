package com.dunodoge.flowpage.core.text

/**
 * Single source of truth for SQL `LIKE` escaping (design D09 / task 5.3).
 *
 * Substring search is expressed as `... LIKE '%' || <escaped> || '%' ESCAPE '\'`. If a user keyword
 * contained `%`, `_` or the escape character itself without escaping, SQLite would treat them as
 * wildcards / an escape and match unrelated rows. [escape] prefixes every metacharacter so the search
 * stays a literal, case-insensitive (for the already-folded index text) substring match.
 */
object SqlLike {

    /** The escape character declared in the `ESCAPE '\'` clause; also the character [escape] emits. */
    const val ESCAPE_CHAR: Char = '\\'

    /** Escapes `\`, `%` and `_` so a `LIKE` comparison treats them literally. */
    fun escape(keyword: String): String = buildString(keyword.length) {
        for (ch in keyword) {
            when (ch) {
                ESCAPE_CHAR, '%', '_' -> {
                    append(ESCAPE_CHAR)
                    append(ch)
                }

                else -> append(ch)
            }
        }
    }

    /** Builds the `%<escaped>%` pattern for a contains-substring `LIKE ... ESCAPE '\'` comparison. */
    fun containsPattern(keyword: String): String = "%${escape(keyword)}%"
}