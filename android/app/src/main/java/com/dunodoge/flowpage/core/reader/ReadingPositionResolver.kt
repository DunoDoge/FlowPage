package com.dunodoge.flowpage.core.reader

import com.dunodoge.flowpage.core.model.ArticleText
import com.dunodoge.flowpage.core.model.ReadingPosition
import com.dunodoge.flowpage.core.model.SnapshotDocument

/**
 * Outcome of resolving a stored [ReadingPosition] against a (possibly different) [SnapshotDocument]
 * (design D15 / R08 / R09). [adjusted] is the single signal a caller needs to show the "位置已调整"
 * hint: it is false only for a same-snapshot exact hit or for a fresh article with no stored position.
 */
sealed interface ResolvedPosition {

    val adjusted: Boolean

    /** Same snapshot identity and the anchor block still exists: restore the exact text offset. */
    data class Exact(val blockKey: String, val textOffset: Int) : ResolvedPosition {
        override val adjusted: Boolean get() = false
    }

    /** Anchor could not be restored exactly; landed on a block chosen by ordinal. Caller must hint. */
    data class Fallback(
        val blockKey: String,
        val textOffset: Int,
        val reason: AdjustmentReason,
    ) : ResolvedPosition {
        override val adjusted: Boolean get() = true
    }

    /** No usable position, or the document has no text blocks: start of the article. */
    data class Start(override val adjusted: Boolean) : ResolvedPosition
}

/** Why a position had to be adjusted. Closed set so the UI can map every case deterministically. */
enum class AdjustmentReason {
    CONTENT_CHANGED,
}

/**
 * Pure blockKey → ordinal → start fallback chain (design D15 / R09). No Android or IO dependency, so
 * plain JVM tests drive every branch directly.
 *
 * Rules:
 * - no position → [ResolvedPosition.Start] (not adjusted);
 * - only text blocks participate ([ArticleText.of] != null); media blocks never become anchors;
 * - the anchor blockKey hits a text block AND the snapshot identity matches (`snapshotHash ==
 *   document.contentHash`) → [ResolvedPosition.Exact], offset clamped to that block's text length;
 * - the anchor blockKey STILL hits a text block but the snapshot changed → restore the SAME block with
 *   the offset clamped, as [ResolvedPosition.Fallback] (D15 "same key first, clamp offset");
 * - missing blockKey (or absent, or the anchor was a media block) → pick the text block by
 *   [ReadingPosition.blockOrdinal] (clamped, out-of-range → last text block) →
 *   [ResolvedPosition.Fallback] with [AdjustmentReason.CONTENT_CHANGED];
 * - no text blocks at all → [ResolvedPosition.Start] (adjusted iff there was a stored position);
 * - every text offset is clamped to `[0, block text length]`.
 */
object ReadingPositionResolver {

    fun resolve(position: ReadingPosition?, document: SnapshotDocument): ResolvedPosition {
        if (position == null) return ResolvedPosition.Start(adjusted = false)

        val textBlocks = document.blocks.filter { ArticleText.of(it) != null }
        if (textBlocks.isEmpty()) return ResolvedPosition.Start(adjusted = true)

        // D15: prefer the same blockKey FIRST regardless of snapshot identity — a snapshot update keeps
        // the anchor block when the key survives, only clamping the offset. Same snapshot → exact hit;
        // a different snapshot that still has the key → the SAME block, but the caller is told to hint.
        val keyed = position.blockKey?.let { key -> textBlocks.firstOrNull { it.blockKey == key } }
        if (keyed != null) {
            val length = (ArticleText.of(keyed) ?: "").length
            val clamped = position.textOffset.coerceIn(0, length)
            val sameSnapshot = position.snapshotHash != null && position.snapshotHash == document.contentHash
            return if (sameSnapshot) {
                ResolvedPosition.Exact(keyed.blockKey, clamped)
            } else {
                ResolvedPosition.Fallback(keyed.blockKey, clamped, AdjustmentReason.CONTENT_CHANGED)
            }
        }

        // blockKey missing (or absent, or the anchor was a media block): fall back by ordinal.
        val ordinal = position.blockOrdinal.coerceIn(0, textBlocks.size - 1)
        val fallbackBlock = textBlocks[ordinal]
        val fallbackLength = (ArticleText.of(fallbackBlock) ?: "").length
        return ResolvedPosition.Fallback(
            blockKey = fallbackBlock.blockKey,
            textOffset = position.textOffset.coerceIn(0, fallbackLength),
            reason = AdjustmentReason.CONTENT_CHANGED,
        )
    }
}