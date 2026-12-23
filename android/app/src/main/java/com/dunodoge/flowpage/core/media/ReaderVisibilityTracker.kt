package com.dunodoge.flowpage.core.media

/**
 * Real-viewport visibility gate for reader images (design D16 / R12).
 *
 * A block is "visible" only when its laid-out bounds actually intersect the viewport. The reader feeds
 * this from `LazyListState.layoutInfo` and only visible blocks are allowed to create an image request, so
 * Compose's off-screen prefetch composition can never trigger a network load. Pure and Compose-free so the
 * gating rule is unit-testable on the JVM.
 */
object ReaderVisibilityTracker {

    /** Bounds of one laid-out block, in the list's coordinate space. */
    data class VisibleBlock(val key: String, val offset: Int, val size: Int)

    /**
     * Keys of blocks intersecting `[viewportStart, viewportEnd)`. Zero-height blocks never count.
     * Partially visible blocks (any overlap) count, which matches what the user can actually see.
     */
    fun visibleKeys(
        viewportStart: Int,
        viewportEnd: Int,
        blocks: List<VisibleBlock>,
    ): Set<String> = blocks.asSequence()
        .filter { block ->
            block.key.isNotEmpty() &&
                block.size > 0 &&
                block.offset < viewportEnd &&
                block.offset + block.size > viewportStart
        }
        .map { it.key }
        .toSet()
}