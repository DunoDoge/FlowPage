package com.dunodoge.flowpage.feature.intake

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.unit.Density
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.dunodoge.flowpage.core.contracts.ExistingBookmarkLocation
import com.dunodoge.flowpage.core.contracts.IntakeDraft
import com.dunodoge.flowpage.core.contracts.IntakeDraftStatus
import com.dunodoge.flowpage.core.contracts.IntakeItem
import com.dunodoge.flowpage.core.contracts.IntakeSource
import com.dunodoge.flowpage.core.contracts.IntakeValidation
import com.dunodoge.flowpage.core.model.DraftId
import com.dunodoge.flowpage.core.model.IntakeItemId
import com.dunodoge.flowpage.core.model.NormalizedUrl
import com.dunodoge.flowpage.core.ui.theme.FlowPageTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Compose UI tests for the stateless [IntakeScreen] (tasks 4.6/4.7). Each representative state is
 * rendered directly so presentation is asserted without the repository. Covers the empty/fixable
 * input states (I02/I11), single + 1000-row batch preview and full-URL inspection (I05/I15), real
 * progress and conserved category counts (I06/I17), and the 200% font core-action guard.
 */
@RunWith(AndroidJUnit4::class)
class IntakeScreenTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    private fun item(
        id: String,
        url: String,
        validation: IntakeValidation = IntakeValidation.OK,
        existing: ExistingBookmarkLocation? = null,
    ): IntakeItem = IntakeItem(
        itemId = IntakeItemId(id),
        rawText = url,
        candidateUrl = url,
        normalizedUrl = if (validation == IntakeValidation.OK) NormalizedUrl.requireValid(url) else null,
        selected = true,
        validation = validation,
        existingBookmarkId = existing?.bookmarkId,
        existingLocation = existing,
    )

    private fun draft(items: List<IntakeItem>): IntakeDraft = IntakeDraft(
        draftId = DraftId("draft-1"),
        source = IntakeSource.MANUAL,
        privatePath = null,
        items = items,
        createdAt = 0L,
        status = IntakeDraftStatus.READY,
    )

    private fun render(state: IntakeUiState, fontScale: Float = 1f, onPaste: (() -> Unit)? = null) {
        composeTestRule.setContent {
            CompositionLocalProvider(LocalDensity provides Density(density = 1f, fontScale = fontScale)) {
                FlowPageTheme {
                    IntakeScreen(
                        state = state,
                        onInputChange = {},
                        onPreview = {},
                        onRemoveItem = {},
                        onConfirm = {},
                        onRetryFailed = {},
                        onBackToEdit = {},
                        onCancel = {},
                        onComplete = {},
                        onPaste = onPaste,
                    )
                }
            }
        }
    }

    @Test
    fun pasteActionIsShownWhenClipboardEntryProvided() {
        render(IntakeUiState.Editing(rawInput = ""), onPaste = {})
        composeTestRule.onNodeWithTag("intake.paste").assertIsDisplayed()
    }

    @Test
    fun pasteActionHiddenWhenNoClipboardEntry() {
        render(IntakeUiState.Editing(rawInput = ""))
        composeTestRule.onNodeWithTag("intake.paste").assertDoesNotExist()
    }

    @Test
    fun emptyInputShowsGuidanceAndDisablesPreview() {
        render(IntakeUiState.Editing(rawInput = ""))
        composeTestRule.onNodeWithTag("intake.empty").assertIsDisplayed()
        composeTestRule.onNodeWithTag("intake.preview").assertIsNotEnabled()
    }

    @Test
    fun fixableInputIssueIsShown() {
        render(IntakeUiState.Editing(rawInput = "example.com", issue = IntakeInputIssue.NO_SAFE_URL))
        composeTestRule.onNodeWithTag("intake.inputIssue").assertIsDisplayed()
    }

    @Test
    fun singlePreviewShowsCountsAndFullUrlIsVerifiable() {
        val longUrl = "https://example.com/a/very/long/path?q=1&lang=zh-CN&ref=flowpage#frag"
        render(IntakeUiState.Preview(draft(listOf(item("item-0", longUrl)))))

        composeTestRule.onNodeWithTag("intake.summary").assertIsDisplayed()
        composeTestRule.onNodeWithTag("intake.confirm").assertIsDisplayed()
        // The full value is present in semantics (display truncation never changes the stored URL).
        composeTestRule.onNodeWithTag("intake.item.url.item-0").assertTextEquals(longUrl)
        composeTestRule.onNodeWithTag("intake.item.fullUrl.item-0").performClick()
        composeTestRule.onNodeWithTag("intake.item.url.item-0").assertTextEquals(longUrl)
    }

    @Test
    fun batchPreviewShowsExistingLocation() {
        val existing = ExistingBookmarkLocation(
            bookmarkId = com.dunodoge.flowpage.core.model.BookmarkId("b1"),
            folderPath = emptyList(),
            inTrash = false,
        )
        render(
            IntakeUiState.Preview(
                draft(listOf(item("item-0", "https://example.com/a", existing = existing))),
            ),
        )
        composeTestRule.onNodeWithText("已在库中 · 根目录").assertIsDisplayed()
    }

    @Test
    fun batchPreviewWithThousandRowsIsScrollable() {
        val items = (0 until 1000).map { index -> item("item-$index", "https://example.com/p/$index") }
        render(IntakeUiState.Preview(draft(items)))

        composeTestRule.onNodeWithTag("intake.preview.list").performScrollToIndex(999)
        composeTestRule.onNodeWithTag("intake.item.url.item-999").assertIsDisplayed()
    }

    @Test
    fun confirmingShowsRealProgress() {
        val progress = IntakeProgressSnapshot(
            processed = 1,
            total = 2,
            newCount = 1,
            existingCount = 0,
            invalidCount = 0,
            failedCount = 0,
        )
        render(
            IntakeUiState.Confirming(
                draft(listOf(item("item-0", "https://example.com/a"), item("item-1", "https://example.com/b"))),
                progress,
            ),
        )
        composeTestRule.onNodeWithTag("intake.progress.text").assertTextEquals("已处理 1/2")
        composeTestRule.onNodeWithTag("intake.progress.counts").assertIsDisplayed()
    }

    @Test
    fun resultShowsConservedCountsAndRetry() {
        val result = IntakeResult(
            total = 4,
            newCount = 1,
            existingCount = 1,
            invalidCount = 1,
            failedCount = 1,
            failedItemIds = listOf(IntakeItemId("item-3")),
        )
        render(IntakeUiState.Result(result))
        composeTestRule.onNodeWithTag("intake.result.counts", useUnmergedTree = true).assertIsDisplayed()
        composeTestRule.onNodeWithText("（共 4）", substring = true).assertIsDisplayed()
        composeTestRule.onNodeWithTag("intake.retryFailed").assertIsDisplayed()
        composeTestRule.onNodeWithTag("intake.done").assertIsDisplayed()
    }

    @Test
    fun resultWithoutFailuresHidesRetry() {
        val result = IntakeResult(
            total = 2,
            newCount = 2,
            existingCount = 0,
            invalidCount = 0,
            failedCount = 0,
            failedItemIds = emptyList(),
        )
        render(IntakeUiState.Result(result))
        composeTestRule.onNodeWithTag("intake.retryFailed").assertDoesNotExist()
        composeTestRule.onNodeWithTag("intake.done").assertIsDisplayed()
    }

    @Test
    fun primaryActionRemainsVisibleAtTwoHundredPercentFont() {
        render(
            IntakeUiState.Preview(draft(listOf(item("item-0", "https://example.com/a")))),
            fontScale = 2f,
        )
        composeTestRule.onNodeWithTag("intake.confirm").assertIsDisplayed()
    }
}