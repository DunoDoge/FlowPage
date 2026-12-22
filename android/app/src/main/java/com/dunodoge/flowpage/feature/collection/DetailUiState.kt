package com.dunodoge.flowpage.feature.collection

import com.dunodoge.flowpage.core.model.Bookmark

/**
 * Detail destination state (task 6.5 / design D12 / L26). It distinguishes the safe "no usable object"
 * case from a transient load and a real live object:
 * - [Unavailable]: nothing selected, or the selected bookmark is soft-deleted / purged / gone (a synced
 *   tombstone removes the row, so it also observes as absent). Ordinary detail/reader entry is closed.
 * - [Loading]: a selection is being resolved (generation tagged so stale loads can be ignored).
 * - [Available]: a normal bookmark with its current business state; ordinary star/read/archive changes
 *   update this object in place and never vacate it (L23/L26). [selectionGeneration] guards stale results.
 *   [tagNames] carries the bookmark's CURRENT tag names so the editor can prefill them — saving a
 *   title/note change alone must never resend an empty tag set and wipe existing tags (L19/L21).
 */
sealed interface DetailState {

    data object Unavailable : DetailState

    data class Loading(val generation: Long) : DetailState

    data class Available(
        val bookmark: Bookmark,
        val selectionGeneration: Long,
        val tagNames: List<String> = emptyList(),
    ) : DetailState
}