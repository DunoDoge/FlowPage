package com.dunodoge.flowpage.feature

import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.paging.PagingData
import androidx.paging.compose.collectAsLazyPagingItems
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.dunodoge.flowpage.core.contracts.BookmarkSummary
import com.dunodoge.flowpage.core.contracts.LibraryFilter
import com.dunodoge.flowpage.core.model.BookmarkId
import com.dunodoge.flowpage.core.model.NormalizedUrl
import com.dunodoge.flowpage.core.ui.theme.FeedbackKind
import com.dunodoge.flowpage.core.ui.theme.FlowPageTheme
import com.dunodoge.flowpage.feature.collection.BatchSelectionState
import com.dunodoge.flowpage.feature.collection.CollectionQueryState
import com.dunodoge.flowpage.feature.collection.CollectionScreen
import com.dunodoge.flowpage.feature.collection.LibraryListState
import kotlinx.coroutines.flow.flowOf
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Compose UI tests for the collection batch-selection surface (task 6.6 / L14 / L15 / L29 / L31): long
 * press enters selection mode, multi-select updates the count, the toolbar shows only registered actions,
 * cancelling the delete confirmation keeps the selection, the result banner shows the real counts, the
 * batch entry is hidden entirely when no batch repository is wired, and the L29 back priority exits the
 * batch state before falling through to navigation.
 *
 * The host mirrors the production `CollectionRoute` back wiring: a single [BackHandler] enabled only while
 * a selection is active exits the batch state, so a second back press (no batch state) is unhandled and
 * lets the host activity finish — the same order the route registers with `resolveCollectionBackTarget`.
 */
@RunWith(AndroidJUnit4::class)
class CollectionBatchSelectionTest {

    @get:Rule
    val composeTestRule = createAndroidComposeRule<ComponentActivity>()

    private fun rows(): List<BookmarkSummary> = listOf(
        summary("b1", "第一条收藏"),
        summary("b2", "第二条收藏"),
    )

    private fun summary(id: String, title: String): BookmarkSummary = BookmarkSummary(
        id = BookmarkId(id),
        url = NormalizedUrl.requireValid("https://example.com/$id"),
        title = title,
        folderId = null,
        deletedAt = null,
    )

    private fun render(
        batchAvailable: Boolean = true,
        feedbackMessage: String? = null,
        feedbackKind: FeedbackKind = FeedbackKind.INFO,
    ) {
        composeTestRule.setContent {
            FlowPageTheme {
                var selection by remember { mutableStateOf<BatchSelectionState>(BatchSelectionState.Idle) }
                var deleteConfirm by remember { mutableStateOf(false) }
                val data = remember { rows() }
                val pagingItems = remember { flowOf(PagingData.from(data)) }.collectAsLazyPagingItems()

                // Mirrors the route's L29 priority: while a selection is active, back exits it; otherwise
                // this handler is disabled so back falls through to navigation (the host activity).
                BackHandler(enabled = selection is BatchSelectionState.Active) {
                    selection = BatchSelectionState.Idle
                }

                CollectionScreen(
                    listState = LibraryListState.Content(),
                    items = pagingItems,
                    listScrollState = rememberLazyListState(),
                    query = CollectionQueryState(),
                    counts = null,
                    viewCounts = null,
                    folders = emptyList(),
                    feedbackMessage = feedbackMessage,
                    feedbackKind = feedbackKind,
                    onSearchChange = {},

                    onSortChange = {},
                    onClearSearch = {},
                    onClearFolder = {},
                    onClearTag = {},
                    onClearAllConditions = {},
                    onRetry = {},
                    onOpenIntake = {},
                    onSelect = {},
                    onJumpToTitleGroup = {},
                    onLoadMoreRetry = {},
                    batchAvailable = batchAvailable,
                    selection = selection,
                    deleteConfirmVisible = deleteConfirm,
                    onEnterSelection = { id -> selection = BatchSelectionState.Active(setOf(id)) },
                    onToggleSelection = { id ->
                        val ids = (selection as? BatchSelectionState.Active)?.selectedIds ?: emptySet()
                        selection = BatchSelectionState.Active(if (id in ids) ids - id else ids + id)
                    },
                    onSelectAllVisible = { selection = BatchSelectionState.Active(data.map { it.id }.toSet()) },
                    onExitSelection = { selection = BatchSelectionState.Idle },
                    onBatchActionRequested = { spec -> if (spec.requiresConfirm) deleteConfirm = true },
                    onDismissDeleteConfirm = { deleteConfirm = false },
                    onDismissMovePicker = {},
                    onMoveToFolder = {},
                    onConfirmDelete = { deleteConfirm = false },
                )
            }
        }
        composeTestRule.waitUntil(5_000L) {
            composeTestRule.onAllNodesWithText("第一条收藏").fetchSemanticsNodes().isNotEmpty()
        }
    }

    private fun renderActiveShareBar(filter: LibraryFilter) {
        composeTestRule.setContent {
            FlowPageTheme {
                val data = remember { rows() }
                val pagingItems = remember { flowOf(PagingData.from(data)) }.collectAsLazyPagingItems()
                CollectionScreen(
                    listState = LibraryListState.Content(),
                    items = pagingItems,
                    listScrollState = rememberLazyListState(),
                    query = CollectionQueryState(filter = filter),
                    counts = null,
                    viewCounts = null,
                    folders = emptyList(),
                    feedbackMessage = null,
                    feedbackKind = FeedbackKind.INFO,
                    onSearchChange = {},
                    onSortChange = {},
                    onClearSearch = {},
                    onClearFolder = {},
                    onClearTag = {},
                    onClearAllConditions = {},
                    onRetry = {},
                    onOpenIntake = {},
                    onSelect = {},
                    onJumpToTitleGroup = {},
                    onLoadMoreRetry = {},
                    batchAvailable = true,
                    selection = BatchSelectionState.Active(setOf(BookmarkId("b1"))),
                    onShareSelected = {},
                )
            }
        }
    }

    @Test
    fun trashFilterHidesBatchShareAction() {
        renderActiveShareBar(LibraryFilter.TRASH)
        composeTestRule.onNodeWithTag("collection.selectionBar").assertIsDisplayed()
        composeTestRule.onNodeWithTag("collection.batch.share").assertDoesNotExist()
    }

    @Test
    fun allFilterShowsBatchShareAction() {
        renderActiveShareBar(LibraryFilter.ALL)
        composeTestRule.onNodeWithTag("collection.batch.share").assertIsDisplayed()
    }

    @Test
    fun longPressEntersSelectionAndShowsCount() {
        render()
        composeTestRule.onNodeWithTag("collection.row.b1").performTouchInput { longClick() }
        composeTestRule.onNodeWithTag("collection.selectionBar").assertIsDisplayed()
        composeTestRule.onNodeWithText("已选 1").assertIsDisplayed()
    }

    @Test
    fun multiSelectUpdatesCount() {
        render()
        composeTestRule.onNodeWithTag("collection.row.b1").performTouchInput { longClick() }
        composeTestRule.onNodeWithTag("collection.row.b2").performClick()
        composeTestRule.onNodeWithText("已选 2").assertIsDisplayed()
    }

    @Test
    fun toolbarShowsRegisteredActions() {
        render()
        composeTestRule.onNodeWithTag("collection.row.b1").performTouchInput { longClick() }
        composeTestRule.onNodeWithTag("collection.batch.MOVE").assertIsDisplayed()
        // On a narrow viewport the action row wraps; scroll to the last action before asserting.
        composeTestRule.onNodeWithTag("collection.batch.DELETE").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun cancellingDeleteConfirmationKeepsSelection() {
        render()
        composeTestRule.onNodeWithTag("collection.row.b1").performTouchInput { longClick() }
        composeTestRule.onNodeWithTag("collection.batch.DELETE").performScrollTo().performClick()
        composeTestRule.onNodeWithTag("collection.batchCancel").assertIsDisplayed()
        composeTestRule.onNodeWithTag("collection.batchCancel").performClick()
        composeTestRule.onNodeWithTag("collection.selectionBar").assertIsDisplayed()
    }

    @Test
    fun resultBannerShowsRealCounts() {
        render(feedbackMessage = "成功 2 · 跳过 1", feedbackKind = FeedbackKind.INFO)
        composeTestRule.onNodeWithText("成功 2 · 跳过 1").assertIsDisplayed()
    }

    @Test
    fun batchEntryHiddenWhenNoBatchRepository() {
        render(batchAvailable = false)
        composeTestRule.onNodeWithTag("collection.row.b1").performTouchInput { longClick() }
        composeTestRule.onNodeWithTag("collection.selectionBar").assertDoesNotExist()
    }

    @Test
    fun firstBackExitsSelectionThenBackFallsThroughToNavigation() {
        render()
        composeTestRule.onNodeWithTag("collection.row.b1").performTouchInput { longClick() }
        composeTestRule.onNodeWithTag("collection.selectionBar").assertIsDisplayed()

        // First system back: exits the batch state and keeps the list (row still shown).
        composeTestRule.runOnUiThread { composeTestRule.activity.onBackPressedDispatcher.onBackPressed() }
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("collection.selectionBar").assertDoesNotExist()
        composeTestRule.onNodeWithTag("collection.row.b1").assertIsDisplayed()

        // Second back with no batch state: unhandled here, so it falls through and finishes the host activity
        // (in production this is where navigation/detail history takes over).
        composeTestRule.runOnUiThread { composeTestRule.activity.onBackPressedDispatcher.onBackPressed() }
        composeTestRule.waitForIdle()
        assertTrue(composeTestRule.activity.isFinishing)
    }
}