package com.dunodoge.flowpage.core.intake

import com.dunodoge.flowpage.core.contracts.AppError
import com.dunodoge.flowpage.core.contracts.AppResult
import com.dunodoge.flowpage.core.contracts.DraftStore
import com.dunodoge.flowpage.core.contracts.IntakeDraft
import com.dunodoge.flowpage.core.contracts.IntakeDraftStatus
import com.dunodoge.flowpage.core.contracts.IntakeItem
import com.dunodoge.flowpage.core.contracts.IntakeValidation
import com.dunodoge.flowpage.core.contracts.LinkExtractor
import com.dunodoge.flowpage.core.contracts.OperationKind
import com.dunodoge.flowpage.core.contracts.PrepareIntakeRequest
import com.dunodoge.flowpage.core.files.FileDraftStore
import com.dunodoge.flowpage.core.model.AppErrorCode
import com.dunodoge.flowpage.core.model.DraftId
import com.dunodoge.flowpage.core.model.IntakeItemId
import com.dunodoge.flowpage.core.text.LinkNormalizer
import java.util.Locale
import java.util.UUID

/**
 * Prepares a private, recoverable [IntakeDraft] from any of the six intake entry points (design D03 /
 * task 4.1). This is the "draft + prepare" half of the intake pipeline only: it turns raw inputs into
 * an ordered preview and persists the draft, but it CANNOT and DOES NOT commit collection facts —
 * there is deliberately no `LibraryRepository` dependency here, so preparing a draft can never write
 * a Bookmark or an outbox entry. Committing (`confirm`) is task 4.4; wiring the six system entry points
 * to call this use case is tasks 4.8/4.9.
 *
 * Per raw input, items are produced in input order and classified with the closed [IntakeValidation]:
 * - explicit http(s) link(s) that normalize successfully -> [IntakeValidation.OK];
 * - explicit http(s) link(s) that fail normalization -> [IntakeValidation.MALFORMED];
 * - text with no explicit http(s) link but a recognizable non-http(s) scheme -> [IntakeValidation.UNSAFE_SCHEME];
 * - everything else (pure text / scheme-less domain) -> [IntakeValidation.NO_SAFE_URL].
 *
 * `itemId` is assigned deterministically as `item-<ordinal>` over the ordered item list, so it is
 * stable for the lifetime of the draft (removing an item keeps every remaining id unchanged) and
 * directly usable as the second half of `IntakeOperationIds.forItem(batchId, itemId)`.
 */
class PrepareIntakeUseCase(
    private val draftStore: DraftStore,
    private val extractor: LinkExtractor,
    private val idGenerator: () -> String = { UUID.randomUUID().toString() },
    private val clock: () -> Long = { System.currentTimeMillis() },
) {

    suspend fun prepare(request: PrepareIntakeRequest): AppResult<IntakeDraft> {
        val draftId = DraftId(idGenerator())
        val draft = IntakeDraft(
            draftId = draftId,
            source = request.source,
            privatePath = FileDraftStore.relativePathFor(draftId),
            items = buildItems(request.rawInputs),
            createdAt = clock(),
            status = IntakeDraftStatus.READY,
        )
        return when (val stored = draftStore.save(draft)) {
            is AppResult.Success -> AppResult.Success(draft)
            is AppResult.Failure -> stored
        }
    }

    suspend fun removeItem(draftId: DraftId, itemId: IntakeItemId): AppResult<IntakeDraft> {
        val existing = when (val loaded = draftStore.load(draftId)) {
            is AppResult.Success -> loaded.value ?: return failed()
            is AppResult.Failure -> return loaded
        }
        val updated = existing.copy(items = existing.items.filterNot { it.itemId == itemId })
        return when (val stored = draftStore.save(updated)) {
            is AppResult.Success -> AppResult.Success(updated)
            is AppResult.Failure -> stored
        }
    }

    /** Cancelling a draft deletes only the draft; no collection fact is ever touched. */
    suspend fun cancel(draftId: DraftId): AppResult<Unit> = draftStore.delete(draftId)

    private fun buildItems(rawInputs: List<String>): List<IntakeItem> {
        val items = ArrayList<IntakeItem>()
        var ordinal = 0
        rawInputs.forEach { raw ->
            val candidates = extractor.extract(raw)
            if (candidates.isEmpty()) {
                items += IntakeItem(
                    itemId = IntakeItemId(itemIdFor(ordinal++)),
                    rawText = raw,
                    candidateUrl = null,
                    normalizedUrl = null,
                    selected = true,
                    validation = if (hasNonHttpScheme(raw)) {
                        IntakeValidation.UNSAFE_SCHEME
                    } else {
                        IntakeValidation.NO_SAFE_URL
                    },
                )
            } else {
                candidates.forEach { candidate ->
                    val normalized = (LinkNormalizer.normalize(candidate.raw) as? AppResult.Success)?.value
                    items += IntakeItem(
                        itemId = IntakeItemId(itemIdFor(ordinal++)),
                        rawText = candidate.raw,
                        candidateUrl = candidate.raw,
                        normalizedUrl = normalized,
                        selected = true,
                        validation = if (normalized != null) {
                            IntakeValidation.OK
                        } else {
                            IntakeValidation.MALFORMED
                        },
                    )
                }
            }
        }
        return items
    }

    /**
     * True when the (link-free) text still carries a non-http(s) scheme, distinguishing a rejected
     * `javascript:`/`ftp://`-style input ([IntakeValidation.UNSAFE_SCHEME]) from plain prose or a
     * scheme-less domain ([IntakeValidation.NO_SAFE_URL]).
     */
    private fun hasNonHttpScheme(raw: String): Boolean {
        AUTHORITY_SCHEME.findAll(raw).forEach { match ->
            val scheme = match.groupValues[1].lowercase(Locale.ROOT)
            if (scheme != "http" && scheme != "https") return true
        }
        return BARE_SCHEME.containsMatchIn(raw)
    }

    private fun itemIdFor(ordinal: Int): String = "item-$ordinal"

    private fun <T> failed(): AppResult<T> =
        AppResult.Failure(AppError(AppErrorCode.LOCAL_WRITE_FAILED, OperationKind.UNKNOWN))

    private companion object {
        /** `scheme://` with an authority — any scheme other than http(s) is rejected as unsafe. */
        val AUTHORITY_SCHEME = Regex("(?i)\\b([a-z][a-z0-9+.\\-]*)://")

        /** Dangerous/known schemes commonly written without `//` (e.g. `javascript:alert(1)`). */
        val BARE_SCHEME = Regex(
            "(?i)\\b(javascript|data|vbscript|file|content|about|blob|ftp|mailto|tel|sms|intent):",
        )
    }
}