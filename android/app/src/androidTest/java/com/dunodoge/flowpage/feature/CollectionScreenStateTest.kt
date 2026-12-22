package com.dunodoge.flowpage.feature

import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.Density
import androidx.paging.PagingData
import androidx.paging.compose.collectAsLazyPagingItems
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.dunodoge.flowpage.core.contracts.BookmarkSummary
import com.dunodoge.flowpage.core.model.BookmarkId
import com.dunodoge.flowpage.core.model.NormalizedUrl
import com.dunodoge.flowpage.core.model.SortOrder
import com.dunodoge.flowpage.core.ui.theme.FeedbackKind
import com.dunodoge.flowpage.core.ui.theme.FlowPageTheme
import com.dunodoge.flowpage.feature.collection.CollectionQueryState
import com.dunodoge.flowpage.feature.collection.CollectionScreen
import com.dunodoge.flowpage.feature.collection.LibraryListState
import kotlinx.coroutines.flow.flowOf
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Compose UI tests for the stateless collection screen (tasks 5.5 / 5.6). Each representative state is
 * rendered directly so the presentation is asserted without the repository, and the layout is checked
 * under a 200% font scale to guard against truncating key actions. Paged content is driven by a static
 * [PagingData] so the real `LazyPagingItems` path is exercised.
 */
@RunWith(AndroidJUnit4::class)
class CollectionScreenStateTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    private fun sample(
        bodyHit: Boolean = false,
        snippet: String? = null,
        summary: String? = null,
    ): BookmarkSummary = BookmarkSummary(
        id = BookmarkId("b1"),
        url = NormalizedUrl.requireValid("https://example.com/a"),
        title = "示例收藏",
        folderId = null,
        deletedAt = null,
        summary = summary,
        bodyHit = bodyHit,
        bodySnippet = snippet,
    )

    private fun render(
        listState: LibraryListState,
        rows: List<BookmarkSummary> = emptyList(),
        query: CollectionQueryState = CollectionQueryState(),
        fontScale: Float = 1f,
    ) {
        composeTestRule.setContent {
            CompositionLocalProvider(LocalDensity provides Density(density = 1f, fontScale = fontScale)) {
                FlowPageTheme {
                    val pagingItems = remember(rows) { flowOf(PagingData.from(rows)) }.collectAsLazyPagingItems()
                    CollectionScreen(
                        listState = listState,
                        items = pagingItems,
                        listScrollState = rememberLazyListState(),
                        query = query,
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
                    )
                }
            }
        }
    }

    @Test
    fun emptyLibraryShowsIntakeGuidance() {
        render(LibraryListState.EmptyLibrary)
        composeTestRule.onNodeWithTag("collection.empty").assertIsDisplayed()
    }

    @Test
    fun filteredEmptyShowsClearFilterAction() {
        render(LibraryListState.FilteredEmpty)
        composeTestRule.onNodeWithText("清除筛选").assertIsDisplayed()
    }

    @Test
    fun noResultsShowsClearSearchAction() {
        render(LibraryListState.NoResults, query = CollectionQueryState(search = "无匹配"))
        composeTestRule.onNodeWithText("没有匹配的结果").assertIsDisplayed()
    }

    @Test
    fun readErrorShowsRetry() {
        render(LibraryListState.ReadError("列表读取失败，请重试。"))
        composeTestRule.onNodeWithText("重试").assertIsDisplayed()
    }

    @Test
    fun contentShowsBookmarkRow() {
        render(LibraryListState.Content(), rows = listOf(sample()))
        composeTestRule.waitUntil(5_000L) {
            composeTestRule.onAllNodesWithText("示例收藏").fetchSemanticsNodes().isNotEmpty()
        }
        composeTestRule.onNodeWithTag("collection.list").assertIsDisplayed()
        composeTestRule.onNodeWithText("示例收藏").assertIsDisplayed()
    }

    @Test
    fun bodyHitShowsBadgeAndSnippet() {
        render(
            LibraryListState.Content(),
            rows = listOf(sample(bodyHit = true, snippet = "正文片段内容", summary = "原摘要")),
        )
        composeTestRule.waitUntil(5_000L) {
            composeTestRule.onAllNodesWithTag("collection.bodyHit", useUnmergedTree = true)
                .fetchSemanticsNodes().isNotEmpty()
        }
        composeTestRule.onNodeWithText("正文片段内容", useUnmergedTree = true).assertIsDisplayed()
    }

    @Test
    fun primaryActionRemainsVisibleAtTwoHundredPercentFont() {
        render(LibraryListState.EmptyLibrary, fontScale = 2f)
        composeTestRule.onNodeWithText("收笺").assertIsDisplayed()
    }

    @Test
    fun headerShowsBrandLibraryEntryAndComposeButton() {
        render(LibraryListState.EmptyLibrary)
        composeTestRule.onNodeWithTag("collection.title").assertIsDisplayed()
        composeTestRule.onNodeWithText("流笺").assertIsDisplayed()
        composeTestRule.onNodeWithTag("collection.libraryEntry").assertIsDisplayed()
        composeTestRule.onNodeWithTag("collection.openIntake").assertIsDisplayed()
    }

    @Test
    fun smartViewChipsAreRemovedFromHomeBody() {
        render(LibraryListState.EmptyLibrary)
        composeTestRule.onAllNodesWithTag("collection.smartView.ALL").assertCountEquals(0)
        composeTestRule.onAllNodesWithTag("collection.smartView.TRASH").assertCountEquals(0)
    }

    @Test
    fun titleSortShowsGroupIndexStrip() {
        render(LibraryListState.Content(), rows = listOf(sample()), query = CollectionQueryState(sort = SortOrder.TITLE))
        composeTestRule.onNodeWithTag("collection.titleIndex").assertIsDisplayed()
    }
}