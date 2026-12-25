package com.dunodoge.flowpage.feature.sync

import androidx.compose.material3.Text
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollTo
import com.dunodoge.flowpage.core.contracts.SyncCounts
import com.dunodoge.flowpage.core.contracts.SyncRunResult
import com.dunodoge.flowpage.core.contracts.SyncUiState
import com.dunodoge.flowpage.core.model.SyncDiagnostic
import com.dunodoge.flowpage.core.model.SyncResultKind
import com.dunodoge.flowpage.core.ui.theme.FlowPageTheme
import org.junit.Rule
import org.junit.Test

/**
 * Compose UI coverage for [SyncScreen] + [DiagnosticsSection] (T21/T22/T23/T24): last-sync/connection/
 * last-result rows, the four-bucket counts (literal expectations), the in-progress disabled state, the
 * error banner, the local-write-error notice, and the diagnostics empty state / export entry. Assertions
 * scroll the target into view first because the screen body is a vertically scrollable column.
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
    fun showsFourBucketCountsWithLiteralExpectation() {
        val result = SyncRunResult(succeeded = 3, pending = 2, conflicts = 1, failed = 4)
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
        // Literal expectation, not derived from the helper under test.
        composeRule.onNodeWithText("成功 3 · 待处理 2 · 冲突 1 · 失败 4").assertIsDisplayed()
    }

    @Test
    fun showsPersistedCountsAndTimeAfterRestartWithNoInMemoryResult() {
        // Restart: no in-memory result, but the persisted summary must still be shown (no contradiction).
        composeRule.setContent {
            FlowPageTheme {
                SyncScreen(
                    engineState = SyncUiState.IDLE,
                    lastResult = null,
                    running = false,
                    message = null,
                    onSync = {},
                    recentCompletedAtEpochMillis = 1_700_000_000_000L,
                    lastResultKind = SyncResultKind.SUCCESS,
                    persistedCounts = SyncCounts(succeeded = 5, pending = 0, conflicts = 0, failed = 0),
                )
            }
        }

        composeRule.onNodeWithTag("sync_counts").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("成功 5 · 待处理 0 · 冲突 0 · 失败 0").assertIsDisplayed()
        composeRule.onNodeWithText("成功").assertIsDisplayed()
    }

    @Test
    fun showsLocalWriteErrorNoticeSeparately() {
        composeRule.setContent {
            FlowPageTheme {
                SyncScreen(
                    engineState = SyncUiState.PARTIAL,
                    lastResult = null,
                    running = false,
                    message = null,
                    onSync = {},
                    hasLocalError = true,
                )
            }
        }

        composeRule.onNodeWithText(LOCAL_WRITE_ERROR_NOTICE).performScrollTo().assertIsDisplayed()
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
        composeRule.onNodeWithText("立即同步").assertIsDisplayed()
    }

    @Test
    fun offlineRateLimitServiceAndLocalErrorShowDistinctStatesAndEnabledRetry() {
        val currentState = mutableStateOf(SyncUiState.OFFLINE)
        val currentLocalError = mutableStateOf(false)
        composeRule.setContent {
            FlowPageTheme {
                SyncScreen(
                    engineState = currentState.value,
                    lastResult = null,
                    running = false,
                    message = null,
                    onSync = {},
                    hasLocalError = currentLocalError.value,
                )
            }
        }

        // 离线、限流、服务异常：各自状态标签可见、互不重复、重试按钮可用，且不显示本地写错误提示。
        val remoteStates = listOf(
            SyncUiState.OFFLINE,
            SyncUiState.RATE_LIMITED,
            SyncUiState.SERVICE_ERROR,
        )
        val labels = remoteStates.map { syncStateLabel(it) }
        org.junit.Assert.assertEquals(3, labels.toSet().size)
        for (state in remoteStates) {
            composeRule.runOnUiThread {
                currentLocalError.value = false
                currentState.value = state
            }
            composeRule.waitForIdle()
            composeRule.onNodeWithText(syncStateLabel(state)).performScrollTo().assertIsDisplayed()
            composeRule.onNodeWithText("立即同步").performScrollTo().assertIsEnabled()
            composeRule.onNodeWithText("本地保存失败，请重试。").assertDoesNotExist()
        }

        // 本地写错误在 PARTIAL 下展示独立提示，「立即同步」仍可手动重试。
        composeRule.runOnUiThread {
            currentState.value = SyncUiState.PARTIAL
            currentLocalError.value = true
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithText(syncStateLabel(SyncUiState.PARTIAL)).performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("本地保存失败，请重试。").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("立即同步").performScrollTo().assertIsEnabled()
    }

    @Test
    fun diagnosticsEmptyStateDisablesExport() {
        composeRule.setContent {
            FlowPageTheme {
                DiagnosticsSection(
                    entries = emptyList(),
                    exporting = false,
                    message = null,
                    onExport = {},
                    onClear = {},
                )
            }
        }

        composeRule.onNodeWithText("暂无诊断记录").assertIsDisplayed()
        composeRule.onNodeWithText("导出诊断").assertIsNotEnabled()
        composeRule.onNodeWithText("清除诊断").assertIsNotEnabled()
    }

    @Test
    fun diagnosticsWithRecordsEnablesExport() {
        val entry = SyncDiagnostic(SyncResultKind.SUCCESS, 5L, null, 2)
        composeRule.setContent {
            FlowPageTheme {
                DiagnosticsSection(
                    entries = listOf(entry),
                    exporting = false,
                    message = null,
                    onExport = {},
                    onClear = {},
                )
            }
        }

        composeRule.onNodeWithText(diagnosticLine(entry)).assertIsDisplayed()
        composeRule.onNodeWithText("导出诊断").assertIsEnabled()
        composeRule.onNodeWithText("清除诊断").assertIsEnabled()
    }
}
