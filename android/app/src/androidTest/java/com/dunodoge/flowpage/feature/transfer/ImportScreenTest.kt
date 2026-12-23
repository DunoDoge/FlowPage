package com.dunodoge.flowpage.feature.transfer

import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.Density
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.dunodoge.flowpage.core.contracts.ImportFolderReferenceIssue
import com.dunodoge.flowpage.core.contracts.ImportMergePolicy
import com.dunodoge.flowpage.core.contracts.ImportMetadataField
import com.dunodoge.flowpage.core.contracts.ImportPreview
import com.dunodoge.flowpage.core.contracts.TransferFileFormat
import com.dunodoge.flowpage.core.model.AppErrorCode
import com.dunodoge.flowpage.core.model.PreviewId
import com.dunodoge.flowpage.core.ui.theme.FlowPageTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Compose UI tests for the stateless [ImportScreen] (tasks 9.5/9.6 / matrix T04/T05/T06/T08/T30). Each
 * representative state is rendered directly so presentation is asserted without repositories: preview
 * counts + merge options, empty/error states with an executable return, result counts + failure
 * localisation + retry, and the 200% font core-action guard.
 */
@OptIn(ExperimentalMaterial3Api::class)
@RunWith(AndroidJUnit4::class)
class ImportScreenTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    private fun preview(): ImportPreview = ImportPreview(
        previewId = PreviewId("p1"),
        sourceFingerprint = "fp",
        format = TransferFileFormat.HTML,
        fileVersion = 0,
        totalCount = 5,
        validCount = 5,
        newCount = 3,
        mergedCount = 0,
        existingCount = 2,
        skippedCount = 0,
        invalidCount = 0,
        failedCount = 0,
        folderCount = 2,
        tagCount = 0,
        ignoredSemanticMarkerCount = 1,
        folderReferenceIssues = emptyList(),
        supportedMerge = ImportMergePolicy(
            mergeFolderAssignment = true,
            metadataFields = setOf(ImportMetadataField.TITLE, ImportMetadataField.NOTE),
            preserveFileCreatedAt = true,
        ),
    )

    private fun render(state: ImportUiState, fontScale: Float = 1f) {
        composeTestRule.setContent {
            CompositionLocalProvider(LocalDensity provides Density(density = 1f, fontScale = fontScale)) {
                FlowPageTheme {
                    ImportScreen(
                        state = state,
                        onConfirm = {},
                        onToggleMergeFolder = {},
                        onToggleMetadata = { _, _ -> },
                        onTogglePreserveCreatedAt = {},
                        onRetryFailed = {},
                        onPickFile = {},
                        onCancel = {},
                    )
                }
            }
        }
    }

    @Test
    fun previewShowsCountsAndMergeOptions() {
        render(ImportUiState.Preview(preview(), ImportMergeOptions(), "bookmarks.html"))
        composeTestRule.onNodeWithTag("import.preview").assertIsDisplayed()
        composeTestRule.onNodeWithTag("import.counts", useUnmergedTree = true).assertIsDisplayed()
        composeTestRule.onNodeWithTag("import.confirm").assertIsDisplayed()
        composeTestRule.onNodeWithTag("import.mergeFolder").assertExists()
        composeTestRule.onNodeWithTag("import.mergeTitle").assertExists()
        composeTestRule.onNodeWithTag("import.preserveCreated").assertExists()
    }

    @Test
    fun emptyStateShowsReturnAndReselect() {
        render(ImportUiState.Empty(ImportFailure.EMPTY))
        composeTestRule.onNodeWithTag("import.empty").assertIsDisplayed()
        composeTestRule.onNodeWithTag("import.cancel").assertIsDisplayed()
    }

    @Test
    fun errorStateShowsExecutableReturnWithoutConfirm() {
        render(ImportUiState.Error(ImportFailure.TOO_LARGE))
        composeTestRule.onNodeWithTag("import.error").assertIsDisplayed()
        composeTestRule.onNodeWithTag("import.repick").assertIsDisplayed()
        composeTestRule.onNodeWithTag("import.confirm").assertDoesNotExist()
    }

    @Test
    fun resultShowsCountsFailureLocalisationAndRetry() {
        val result = ImportResult(
            total = 4,
            newCount = 1,
            mergedCount = 1,
            existingCount = 1,
            skippedCount = 0,
            invalidCount = 0,
            failedCount = 1,
            failedItems = listOf(ImportFailedItem("k3", AppErrorCode.LOCAL_WRITE_FAILED)),
        )
        render(ImportUiState.Result(result))
        composeTestRule.onNodeWithTag("import.result.counts", useUnmergedTree = true).assertIsDisplayed()
        composeTestRule.onNodeWithTag("import.result.failed.k3").assertExists()
        composeTestRule.onNodeWithTag("import.retryFailed").assertIsDisplayed()
        composeTestRule.onNodeWithTag("import.done").assertIsDisplayed()
    }

    @Test
    fun confirmActionRemainsVisibleAtTwoHundredPercentFont() {
        render(ImportUiState.Preview(preview(), ImportMergeOptions(), "bookmarks.html"), fontScale = 2f)
        composeTestRule.onNodeWithTag("import.confirm").assertIsDisplayed()
    }

    @Test
    fun previewShowsDanglingFolderReferenceDetails() {
        val preview = preview().copy(
            folderReferenceIssues = listOf(
                ImportFolderReferenceIssue(itemKey = "k2", externalFolderId = "missing-folder"),
            ),
        )
        render(ImportUiState.Preview(preview, ImportMergeOptions(), "bookmarks.html"))
        composeTestRule.onNodeWithTag("import.danglingRefs").assertExists()
        composeTestRule.onNodeWithTag("import.danglingRef.k2").assertExists()
    }

    @Test
    fun rendersInsideBottomSheetContext() {
        composeTestRule.setContent {
            FlowPageTheme {
                ModalBottomSheet(onDismissRequest = {}) {
                    ImportScreen(
                        state = ImportUiState.Preview(preview(), ImportMergeOptions(), "bookmarks.html"),
                        onConfirm = {},
                        onToggleMergeFolder = {},
                        onToggleMetadata = { _, _ -> },
                        onTogglePreserveCreatedAt = {},
                        onRetryFailed = {},
                        onPickFile = {},
                        onCancel = {},
                    )
                }
            }
        }
        composeTestRule.onNodeWithTag("import.preview").assertIsDisplayed()
        composeTestRule.onNodeWithTag("import.confirm").assertIsDisplayed()
    }
}
