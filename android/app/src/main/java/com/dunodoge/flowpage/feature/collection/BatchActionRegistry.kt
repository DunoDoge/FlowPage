package com.dunodoge.flowpage.feature.collection

import com.dunodoge.flowpage.core.contracts.BatchAction

/** One batch action exposed in the multi-select toolbar (task 6.6 / L31). */
data class BatchActionSpec(
    val action: BatchAction,
    val label: String,
    val requiresFolder: Boolean = false,
    val requiresConfirm: Boolean = false,
)

/**
 * Closed registry of batch actions exposed to the UI (task 6.6 / L31, matrix L14).
 *
 * Only the eight [BatchAction] values verified by task 6.1 (MOVE + read/star/archive toggles + DELETE)
 * are listed. An unverified organizer action MUST NOT be added here, so the toolbar can never render a
 * placeholder entry for an unimplemented capability (L31: 未实现整理能力不得提供占位入口).
 */
object BatchActionRegistry {

    val actions: List<BatchActionSpec> = listOf(
        BatchActionSpec(BatchAction.MOVE, "移动到…", requiresFolder = true),
        BatchActionSpec(BatchAction.MARK_READ, "标为已读"),
        BatchActionSpec(BatchAction.MARK_UNREAD, "标为未读"),
        BatchActionSpec(BatchAction.STAR, "星标"),
        BatchActionSpec(BatchAction.UNSTAR, "取消星标"),
        BatchActionSpec(BatchAction.ARCHIVE, "归档"),
        BatchActionSpec(BatchAction.UNARCHIVE, "取消归档"),
        BatchActionSpec(BatchAction.DELETE, "删除", requiresConfirm = true),
    )
}
/** Ordered back targets for the collection screen (task 6.6 / L29). */
enum class CollectionBackTarget { DISMISS_DELETE_CONFIRM, DISMISS_MOVE_PICKER, EXIT_SELECTION, NONE }

/**
 * Pure resolution of the L29 back priority: an open confirmation/picker is dismissed first, then the
 * batch selection exits, and only when none of those is active is the back event left unhandled so it
 * falls through to detail/page-history navigation. Kept pure so the ordering is unit-tested.
 */
fun resolveCollectionBackTarget(
    deleteConfirmVisible: Boolean,
    movePickerVisible: Boolean,
    selectionActive: Boolean,
): CollectionBackTarget = when {
    deleteConfirmVisible -> CollectionBackTarget.DISMISS_DELETE_CONFIRM
    movePickerVisible -> CollectionBackTarget.DISMISS_MOVE_PICKER
    selectionActive -> CollectionBackTarget.EXIT_SELECTION
    else -> CollectionBackTarget.NONE
}