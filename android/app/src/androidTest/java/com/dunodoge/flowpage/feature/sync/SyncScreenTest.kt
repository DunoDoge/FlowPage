package com.dunodoge.flowpage.feature.sync

import androidx.compose.material3.Text
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithText
import com.dunodoge.flowpage.core.contracts.SyncUiState
import com.dunodoge.flowpage.core.ui.theme.FlowPageTheme
import org.junit.Rule
import org.junit.Test

/**
 * Compose UI coverage for [SyncScreen]'s optional `extraContent` slot (task O1): the sync connection
 * setup surface ([SyncSetupRoute]) is injected through this slot by [SyncRoute], so the screen must
 * actually render it or the "add/manage sync connection" form is unreachable.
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
        composeRule.onNodeWithText("同步连接设置区").assertIsDisplayed()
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

        // "正在同步…" appears twice while running: the state label (syncStateLabel) and the
        // LoadingState message share the same copy, so match by first to avoid an ambiguous node.
        composeRule.onAllNodesWithText("正在同步…").onFirst().assertIsDisplayed()
        // extraContent stays reachable while running (injected after the sync button/loading block).
        composeRule.onNodeWithText("同步连接设置区").assertIsDisplayed()
        // The action button is disabled while a run is in flight, proving the running state.
        composeRule.onNodeWithText("立即同步").assertIsNotEnabled()
    }
}
