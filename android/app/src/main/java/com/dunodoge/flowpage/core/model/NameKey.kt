package com.dunodoge.flowpage.core.model

import java.util.Locale

/**
 * Folder/Tag name normalization used to compute the unique `nameKey` (B-05): trim, collapse internal
 * whitespace, then apply a pragmatic Unicode case fold.
 *
 * Determinism is guaranteed by folding with [Locale.ROOT] (never the device default locale, which
 * would make e.g. Turkish `I` map to `ı`). The fold also expands the common full-fold cases that a
 * plain lowercase misses: `ß -> ss`, Latin ligatures, and the Greek final sigma.
 */
object NameKey {

    private val WHITESPACE = Regex("\\s+")

    fun of(raw: String): String = foldCase(raw.trim().replace(WHITESPACE, " "))

    private fun foldCase(value: String): String {
        val lowered = value.lowercase(Locale.ROOT)
        val builder = StringBuilder(lowered.length)
        for (ch in lowered) {
            when (ch) {
                '\u00DF' -> builder.append("ss") // ß
                '\u03C2' -> builder.append('\u03C3') // Greek final sigma -> sigma
                '\uFB00' -> builder.append("ff")
                '\uFB01' -> builder.append("fi")
                '\uFB02' -> builder.append("fl")
                '\uFB03' -> builder.append("ffi")
                '\uFB04' -> builder.append("ffl")
                '\uFB05', '\uFB06' -> builder.append("st")
                else -> builder.append(ch)
            }
        }
        return builder.toString()
    }
}