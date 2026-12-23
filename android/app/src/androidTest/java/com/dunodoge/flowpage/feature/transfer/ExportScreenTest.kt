package com.dunodoge.flowpage.feature.transfer

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.Density
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.dunodoge.flowpage.core.contracts.ExportManifest
import com.dunodoge.flowpage.core.contracts.TransferFileFormat
import com.dunodoge.flowpage.core.model.AppErrorCode
import com.dunodoge.flowpage.core.model.ManifestId
import com.dunodoge.flowpage.core.ui.theme.FlowPageTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Compose UI tests for the stateless [ExportScreen] (task 10.5): preview counts, empty-disable, results, 200%. */
@RunWith(AndroidJUnit4::class)
class ExportScreenTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    private fun manifest(count: Int) = ExportManifest(
        manifestId = ManifestId("m"), format = TransferFileFormat.HTML, fileVersion = 0, includeTrash = false,
        bookmarkCount = count, folderCount = 1, tagCount = 0, rootFallbackCount = 0, expectedVersions = emptyMap(),
        rangeGeneration = 1, defaultFileName = "flowpage-bookmarks-20260101.html",
    )

    private fun render(state: ExportUiState, fontScale: Float = 1f) {
        composeTestRule.setContent {
            CompositionLocalProvider(LocalDensity provides Density(1f, fontScale)) {
                FlowPageTheme {
                    ExportScreen(
                        state = state,
                        selection = ExportSelection(),
                        onFormatChange = {},
                        onIncludeTrashChange = {},
                        onGenerate = {},
                        onRefresh = {},
                        onRetry = {},
                        onDismiss = {},
                    )
                }
            }
        }
    }

    @Test
    fun previewShowsCountsAndGenerate() {
        render(ExportUiState.Preview(manifest(3)))
        composeTestRule.onNodeWithTag("export.counts").assertIsDisplayed()
        composeTestRule.onNodeWithTag("export.generate").assertIsDisplayed()
    }

    @Test
    fun emptyScopeDisablesGenerate() {
        render(ExportUiState.Preview(manifest(0)))
        composeTestRule.onNodeWithTag("export.empty").assertIsDisplayed()
        composeTestRule.onNodeWithTag("export.generate").assertIsNotEnabled()
    }

    @Test
    fun writtenShowsResultAndDone() {
        render(ExportUiState.Written("f.html", 10))
        composeTestRule.onNodeWithTag("export.written").assertIsDisplayed()
        composeTestRule.onNodeWithTag("export.done").assertIsDisplayed()
    }

    @Test
    fun failedShowsErrorAndRetry() {
        render(ExportUiState.Failed(AppErrorCode.PERMISSION_DENIED))
        composeTestRule.onNodeWithTag("export.error").assertIsDisplayed()
        composeTestRule.onNodeWithTag("export.retry").assertIsDisplayed()
    }

    @Test
    fun generateVisibleAtTwoHundredPercentFont() {
        render(ExportUiState.Preview(manifest(3)), fontScale = 2f)
        composeTestRule.onNodeWithTag("export.generate").assertIsDisplayed()
    }
}