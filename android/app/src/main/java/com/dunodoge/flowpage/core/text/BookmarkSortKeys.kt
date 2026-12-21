package com.dunodoge.flowpage.core.text

import com.ibm.icu.text.Transliterator
import java.util.Locale

/** The three persisted ordering keys derived from a bookmark's title and URL (schema v3 / task 5.2). */
data class SortKeys(
    val titleInitial: String,
    val titleSortKey: String,
    val domainSortKey: String,
)

/**
 * Deterministic, locale-independent ordering keys (design D07 / task 5.2; golden rule in
 * docs/collection-schema.md §4).
 *
 * - Fold every text through ICU4J `Any-Latn` (Han/kana/etc -> Latin, with tone marks) then
 *   `Latin-ASCII` (drops diacritics, i.e. unaccented pinyin) and a `Locale.ROOT` lower-case. The pinned
 *   ICU4J version is used instead of the platform converter so the order is identical across Android
 *   versions (design D07 risk note).
 * - [SortKeys.titleSortKey] uses the title; a blank title falls back to the host, then to the whole URL.
 * - [SortKeys.titleInitial] is the upper-cased first letter for `a`–`z`, otherwise `#` (digits, symbols
 *   and other scripts), so the list groups A–Z with a trailing `#` bucket.
 * - [SortKeys.domainSortKey] folds the host the same way; an absent host falls back to the whole URL.
 *
 * Pure and side-effect free: keys are computed once at write time and backfilled for existing rows, so
 * sorting never re-transliterates on the scroll path.
 */
object BookmarkSortKeys {

    private const val HASH_INITIAL = "#"

    private val HAN_TO_LATIN: Transliterator by lazy(LazyThreadSafetyMode.PUBLICATION) {
        Transliterator.getInstance("Any-Latn")
    }

    private val LATIN_TO_ASCII: Transliterator by lazy(LazyThreadSafetyMode.PUBLICATION) {
        Transliterator.getInstance("Latin-ASCII")
    }

    fun of(title: String, url: String): SortKeys {
        val host = hostOf(url)
        val titleKey = fold(title.trim().ifEmpty { host.ifEmpty { url } })
        val domainKey = fold(host.ifEmpty { url })
        return SortKeys(
            titleInitial = initialOf(titleKey),
            titleSortKey = titleKey,
            domainSortKey = domainKey,
        )
    }

    /** Any-Latn (romanise) -> Latin-ASCII (drop diacritics / tone marks) -> ROOT lower-case. */
    private fun fold(text: String): String =
        LATIN_TO_ASCII.transliterate(HAN_TO_LATIN.transliterate(text)).lowercase(Locale.ROOT)

    private fun initialOf(titleKey: String): String {
        val first = titleKey.firstOrNull() ?: return HASH_INITIAL
        return if (first in 'a'..'z') first.uppercaseChar().toString() else HASH_INITIAL
    }

    private fun hostOf(url: String): String =
        url.substringAfter("://", missingDelimiterValue = url)
            .substringBefore('/')
            .substringBefore('?')
            .substringBefore('#')
            .substringBefore(':')
            .lowercase(Locale.ROOT)
}