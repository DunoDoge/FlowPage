package com.dunodoge.flowpage.feature.collection

import com.dunodoge.flowpage.core.contracts.BatchAction
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Guards the batch action registry (task 6.6 / L31): only the eight verified [BatchAction] values from
 * task 6.1 may appear, so the toolbar can never render an unverified organizer action, and the L29 back
 * priority resolves in the required order.
 */
class BatchActionRegistryTest {

    @Test
    fun registryExposesExactlyTheVerifiedBatchActions() {
        assertEquals(
            BatchAction.values().toSet(),
            BatchActionRegistry.actions.map { it.action }.toSet(),
        )
        assertEquals(8, BatchActionRegistry.actions.size)
    }

    @Test
    fun onlyMoveRequiresFolderAndOnlyDeleteRequiresConfirm() {
        assertEquals(
            setOf(BatchAction.MOVE),
            BatchActionRegistry.actions.filter { it.requiresFolder }.map { it.action }.toSet(),
        )
        assertEquals(
            setOf(BatchAction.DELETE),
            BatchActionRegistry.actions.filter { it.requiresConfirm }.map { it.action }.toSet(),
        )
    }

    @Test
    fun backPriorityDismissesOverlaysBeforeExitingSelectionThenFallsThrough() {
        // Open confirmation beats everything.
        assertEquals(
            CollectionBackTarget.DISMISS_DELETE_CONFIRM,
            resolveCollectionBackTarget(deleteConfirmVisible = true, movePickerVisible = true, selectionActive = true),
        )
        // Picker next.
        assertEquals(
            CollectionBackTarget.DISMISS_MOVE_PICKER,
            resolveCollectionBackTarget(deleteConfirmVisible = false, movePickerVisible = true, selectionActive = true),
        )
        // Then exit batch selection.
        assertEquals(
            CollectionBackTarget.EXIT_SELECTION,
            resolveCollectionBackTarget(deleteConfirmVisible = false, movePickerVisible = false, selectionActive = true),
        )
        // Nothing active -> unhandled (navigation takes over).
        assertEquals(
            CollectionBackTarget.NONE,
            resolveCollectionBackTarget(deleteConfirmVisible = false, movePickerVisible = false, selectionActive = false),
        )
    }
}