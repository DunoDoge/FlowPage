package com.dunodoge.flowpage.feature

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.Density
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.dunodoge.flowpage.core.contracts.BookmarkSummary
import com.dunodoge.flowpage.core.contracts.UiState
import com.dunodoge.flowpage.core.model.BookmarkId
import com.dunodoge.flowpage.core.model.NormalizedUrl
import com.dunodoge.flowpage.core.model.SortOrder
import com.dunodoge.flowpage.core.ui.theme.FeedbackKind
import com.dunodoge.flowpage.core.ui.theme.FlowPageTheme
import com.dunodoge.flowpage.feature.collection.CollectionScreen
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Compose UI tests for the stateless collection screen (task 5.3/5.6). Each representative state is
 * rendered directly so the presentation is asserted without the repository, and the layout is checked
 * under a 200% font scale to guard against truncating key actions.
 */
@RunWith(AndroidJUnit4::class)
class CollectionScreenStateTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    private fun sample(): BookmarkSummary = BookmarkSummary(
        id = BookmarkId("b1"),
        url = NormalizedUrl.requireValid("https://example.com/a"),
        title = "示例收藏",
        folderId = null,
        deletedAt = null,
    )

    private fun render(state: UiState<List<BookmarkSummary>>, fontScale: Float = 1f) {
        composeTestRule.setContent {
            CompositionLocalProvider(LocalDensity provides Density(density = 1f, fontScale = fontScale)) {
                FlowPageTheme {
                    CollectionScreen(
                        state = state,
                        search = "",
                        trashActive = false,
                        sortOrder = SortOrder.LATEST,
                        draftUrl = "https://example.com/new",
                        draftTitle = "",
                        saving = false,
                        feedbackMessage = null,
                        feedbackKind = FeedbackKind.INFO,
                        onSearchChange = {},
                        onTrashFilterChange = {},
                        onSortChange = {},
                        onDraftUrlChange = {},
                        onDraftTitleChange = {},
                        onClearFilter = {},
                        onRetry = {},
                        onSave = {},
                    )
                }
            }
        }
    }

    @Test
    fun emptyLibraryShowsIntakeGuidance() {
        render(UiState.Empty)
        composeTestRule.onNodeWithTag("collection.empty").assertIsDisplayed()
    }

    @Test
    fun filteredEmptyShowsClearFilterAction() {
        render(UiState.FilteredEmpty)
        composeTestRule.onNodeWithText("清除筛选").assertIsDisplayed()
    }

    @Test
    fun recoverableErrorShowsRetry() {
        render(
            UiState.Error(
                com.dunodoge.flowpage.core.contracts.AppError(
                    com.dunodoge.flowpage.core.model.AppErrorCode.LOCAL_WRITE_FAILED,
                ),
            ),
        )
        composeTestRule.onNodeWithText("重试").assertIsDisplayed()
    }

    @Test
    fun contentShowsBookmarkRow() {
        render(UiState.Content(listOf(sample())))
        composeTestRule.onNodeWithTag("collection.list").assertIsDisplayed()
        composeTestRule.onNodeWithText("示例收藏").assertIsDisplayed()
    }

    @Test
    fun primaryActionRemainsVisibleAtTwoHundredPercentFont() {
        render(UiState.Empty, fontScale = 2f)
        composeTestRule.onNodeWithText("收下").assertIsDisplayed()
    }
}