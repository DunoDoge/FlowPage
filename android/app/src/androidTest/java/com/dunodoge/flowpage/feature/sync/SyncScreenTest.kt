package com.dunodoge.flowpage.feature.sync

import androidx.compose.material3.Text
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollTo
import com.dunodoge.flowpage.core.contracts.SyncRunResult
import com.dunodoge.flowpage.core.contracts.SyncUiState
import com.dunodoge.flowpage.core.model.SyncResultKind
import com.dunodoge.flowpage.core.ui.theme.FlowPageTheme
import org.junit.Rule
import org.junit.Test

/**
 * Compose UI coverage for [SyncScreen] (T21/T22): the optional extraContent slot (sync connection setup),
 * the truthful last-sync/connection/last-result rows, the four-bucket counts, the in-progress disabled
 * state, and the error banner. Assertions scroll the target into view first because the screen body is a
 * vertically scrollable column.
 */
class SyncScreenTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun rendersExtraContentSlotWhenProvided() {
        composeRule.setContent {
            FlowPageTheme {
                SyncScreen(
                    engineState = SyncUiState.IDLE,
                    lastResult = null,
                    running = false,
                    message = null,
                    onSync = {},
                    extraContent = { Text("同步连接设置区") },
                )
            }
        }

        composeRule.onNodeWithText("立即同步").assertIsDisplayed()
        composeRule.onNodeWithText("同步连接设置区").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun rendersExtraContentAlongsideRunningState() {
        composeRule.setContent {
            FlowPageTheme {
                SyncScreen(
                    engineState = SyncUiState.SYNCING,
                    lastResult = null,
                    running = true,
                    message = null,
                    onSync = {},
                    extraContent = { Text("同步连接设置区") },
                )
            }
        }

        // "正在同步…" appears twice while running: the state label and the LoadingState message.
        composeRule.onAllNodesWithText("正在同步…").onFirst().assertIsDisplayed()
        composeRule.onNodeWithText("同步连接设置区").performScrollTo().assertIsDisplayed()
        // The action button is disabled while a run is in flight (running or engine SYNCING).
        composeRule.onNodeWithText("立即同步").assertIsNotEnabled()
    }

    @Test
    fun showsConnectionAndRecentSyncTimeAndLastResult() {
        val epoch = 1_700_000_000_000L
        val formatted = recentSyncLabel(epoch).removePrefix("最近同步：")
        composeRule.setContent {
            FlowPageTheme {
                SyncScreen(
                    engineState = SyncUiState.IDLE,
                    lastResult = null,
                    running = false,
                    message = null,
                    onSync = {},
                    connectionLabel = "https://dav.example.com/dav",
                    recentCompletedAtEpochMillis = epoch,
                    lastResultKind = SyncResultKind.SUCCESS,
                )
            }
        }

        composeRule.onNodeWithTag("sync_connection").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("https://dav.example.com/dav").assertIsDisplayed()
        composeRule.onNodeWithTag("sync_recent").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText(formatted).assertIsDisplayed()
        composeRule.onNodeWithTag("sync_last_result").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("成功").assertIsDisplayed()
    }

    @Test
    fun showsFourBucketCountsTruthfully() {
        val result = SyncRunResult(succeeded = 3, pending = 2, conflicts = 1, failed = 4)
        val summary = syncCountsSummary(result)
        composeRule.setContent {
            FlowPageTheme {
                SyncScreen(
                    engineState = SyncUiState.PARTIAL,
                    lastResult = result,
                    running = false,
                    message = null,
                    onSync = {},
                )
            }
        }

        composeRule.onNodeWithTag("sync_counts").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText(summary).assertIsDisplayed()
    }

    @Test
    fun errorStateShowsStateLabelAndBanner() {
        val message = "认证失败，请检查服务地址与账号。"
        composeRule.setContent {
            FlowPageTheme {
                SyncScreen(
                    engineState = SyncUiState.AUTH_FAILED,
                    lastResult = null,
                    running = false,
                    message = message,
                    onSync = {},
                )
            }
        }

        composeRule.onNodeWithText(syncStateLabel(SyncUiState.AUTH_FAILED)).performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText(message).performScrollTo().assertIsDisplayed()
        // An error state keeps the manual retry enabled (recovery action), unlike the in-progress state.
        composeRule.onNodeWithText("立即同步").assertIsDisplayed()
    }
}
