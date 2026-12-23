package com.dunodoge.flowpage.feature.transfer

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.Density
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.dunodoge.flowpage.core.contracts.AppError
import com.dunodoge.flowpage.core.contracts.ShareOutcome
import com.dunodoge.flowpage.core.contracts.SharePreview
import com.dunodoge.flowpage.core.model.AppErrorCode
import com.dunodoge.flowpage.core.model.BookmarkId
import com.dunodoge.flowpage.core.model.NormalizedUrl
import com.dunodoge.flowpage.core.ui.theme.FlowPageTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Compose UI tests for the stateless [ShareSheet] (task 10.6): single/batch preview, truthful result, empty. */
@RunWith(AndroidJUnit4::class)
class ShareSheetTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    private fun url(v: String) = NormalizedUrl.requireValid(v)
    private val id = BookmarkId("b1")

    private fun render(state: ShareUiState, fontScale: Float = 1f) {
        composeTestRule.setContent {
            CompositionLocalProvider(LocalDensity provides Density(1f, fontScale)) {
                FlowPageTheme {
                    ShareSheet(state = state, onConfirm = {}, onDismiss = {})
                }
            }
        }
    }

    @Test
    fun singlePreviewShowsShare() {
        render(ShareUiState.Preview(SharePreview.Single(id, "Title", "sum", url("https://example.com/x"))))
        composeTestRule.onNodeWithTag("share.single").assertIsDisplayed()
        composeTestRule.onNodeWithTag("share.confirm").assertIsDisplayed()
    }

    @Test
    fun batchPreviewShowsAggregatedText() {
        render(ShareUiState.Preview(SharePreview.Batch(listOf(url("https://example.com/a"), url("https://example.com/b")))))
        composeTestRule.onNodeWithTag("share.batch").assertIsDisplayed()
    }

    @Test
    fun startedResultNeverClaimsSuccess() {
        render(ShareUiState.Result(ShareOutcome(started = true)))
        composeTestRule.onNodeWithTag("share.started").assertIsDisplayed()
        composeTestRule.onNodeWithTag("share.done").assertIsDisplayed()
    }

    @Test
    fun errorResultShowsError() {
        render(ShareUiState.Result(ShareOutcome(started = false, error = AppError(AppErrorCode.EXTERNAL_APP_MISSING))))
        composeTestRule.onNodeWithTag("share.error").assertIsDisplayed()
    }

    @Test
    fun emptySelectionHasNoShareAction() {
        render(ShareUiState.Empty)
        composeTestRule.onNodeWithTag("share.empty").assertIsDisplayed()
        composeTestRule.onNodeWithTag("share.confirm").assertDoesNotExist()
    }
}