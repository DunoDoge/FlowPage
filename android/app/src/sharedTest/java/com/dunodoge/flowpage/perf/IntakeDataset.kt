package com.dunodoge.flowpage.perf

import com.dunodoge.flowpage.core.contracts.IntakeItem
import com.dunodoge.flowpage.core.contracts.IntakeItemOutcome
import com.dunodoge.flowpage.core.contracts.IntakeValidation
import com.dunodoge.flowpage.core.model.BookmarkId
import com.dunodoge.flowpage.core.model.IntakeItemId
import com.dunodoge.flowpage.core.model.NormalizedUrl
import java.util.Locale

/**
 * Deterministic 1000-item intake (收笺) preview dataset (tasks §12.1 / matrix I17).
 *
 * Pure Kotlin with no Android dependencies, so the same fixture drives the JVM preview/reducer tests
 * and the instrumented intake preview/confirm tests. Every link is an `example.com` placeholder; the
 * mix intentionally covers batch preview and de-duplication:
 *  - 700 NEW items with unique normalized URLs;
 *  - 200 EXISTING items: 150 collide with an existing library bookmark, 50 duplicate an earlier item
 *    in the same batch;
 *  - 100 INVALID items: 50 with no explicit http(s) link, 50 with an unsafe scheme.
 *
 * The per-item outcome counts conserve the total: NEW + EXISTING + INVALID == 1000 (FAILED is a
 * runtime-only outcome, so the seeded base set carries none). Regeneration is byte-for-byte identical:
 * every value derives from the row index plus a fixed base time.
 */
object IntakeDataset {

    const val DATASET_ID = "intake-batch-1000"
    const val VERSION = 1

    const val TOTAL = 1000
    const val NEW_ITEMS = 700
    const val EXISTING_ITEMS = 200
    const val INVALID_ITEMS = 100
    const val EXISTING_LIBRARY = 150
    const val IN_BATCH_DUPLICATE = 50
    const val NO_SAFE_URL = 50
    const val UNSAFE_SCHEME = 50

    const val BASE_CREATED_AT = 1_700_000_000_000L

    private const val NEW_END = NEW_ITEMS
    private const val EXISTING_LIBRARY_END = NEW_END + EXISTING_LIBRARY
    private const val IN_BATCH_END = EXISTING_LIBRARY_END + IN_BATCH_DUPLICATE
    private const val NO_SAFE_URL_END = IN_BATCH_END + NO_SAFE_URL

    /** One seed item: input text, the expected pre-confirmation validation and confirmation outcome. */
    data class ItemSpec(
        val itemId: String,
        val rawText: String,
        val candidateUrl: String?,
        val normalizedUrl: String?,
        val validation: IntakeValidation,
        val expectedOutcome: IntakeItemOutcome,
        val existingBookmarkId: String? = null,
    )

    fun items(): List<ItemSpec> = (0 until TOTAL).map { i ->
        when {
            i < NEW_END -> newItem(i)
            i < EXISTING_LIBRARY_END -> existingLibraryItem(i)
            i < IN_BATCH_END -> inBatchDuplicateItem(i)
            i < NO_SAFE_URL_END -> noSafeUrlItem(i)
            else -> unsafeSchemeItem(i)
        }
    }

    /** Materializes the seed specs into the frozen [IntakeItem] contract consumed by the pipeline. */
    fun intakeItems(): List<IntakeItem> = items().map { spec ->
        IntakeItem(
            itemId = IntakeItemId(spec.itemId),
            rawText = spec.rawText,
            candidateUrl = spec.candidateUrl,
            normalizedUrl = spec.normalizedUrl?.let { NormalizedUrl.requireValid(it) },
            selected = true,
            validation = spec.validation,
            existingBookmarkId = spec.existingBookmarkId?.let { BookmarkId(it) },
        )
    }

    private fun newItem(i: Int): ItemSpec {
        val idx = index(i)
        val url = "https://example.com/intake/$idx"
        return ItemSpec(
            itemId = "IN-$idx",
            rawText = "看到一篇笔记 $idx https://example.com/intake/$idx 稍后读",
            candidateUrl = url,
            normalizedUrl = url,
            validation = IntakeValidation.OK,
            expectedOutcome = IntakeItemOutcome.NEW,
        )
    }

    private fun existingLibraryItem(i: Int): ItemSpec {
        val bmIdx = index(i - NEW_END)
        val url = "https://example.com/bm/$bmIdx"
        return ItemSpec(
            itemId = "IN-${index(i)}",
            rawText = "重复链接 $url",
            candidateUrl = url,
            normalizedUrl = url,
            validation = IntakeValidation.OK,
            expectedOutcome = IntakeItemOutcome.EXISTING,
            existingBookmarkId = "B-$bmIdx",
        )
    }

    private fun inBatchDuplicateItem(i: Int): ItemSpec {
        val url = "https://example.com/intake/${index(i - EXISTING_LIBRARY_END)}"
        return ItemSpec(
            itemId = "IN-${index(i)}",
            rawText = "批量内重复 $url",
            candidateUrl = url,
            normalizedUrl = url,
            validation = IntakeValidation.OK,
            expectedOutcome = IntakeItemOutcome.EXISTING,
        )
    }

    private fun noSafeUrlItem(i: Int): ItemSpec = ItemSpec(
        itemId = "IN-${index(i)}",
        rawText = "没有任何链接的纯文本条目 ${index(i)}",
        candidateUrl = null,
        normalizedUrl = null,
        validation = IntakeValidation.NO_SAFE_URL,
        expectedOutcome = IntakeItemOutcome.INVALID,
    )

    private fun unsafeSchemeItem(i: Int): ItemSpec {
        val raw = "javascript:alert('${index(i)}')"
        return ItemSpec(
            itemId = "IN-${index(i)}",
            rawText = raw,
            candidateUrl = raw,
            normalizedUrl = null,
            validation = IntakeValidation.UNSAFE_SCHEME,
            expectedOutcome = IntakeItemOutcome.INVALID,
        )
    }

    private fun index(i: Int): String = String.format(Locale.ROOT, "%04d", i)
}