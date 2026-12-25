package com.dunodoge.flowpage.feature.data

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.Density
import com.dunodoge.flowpage.core.contracts.DataWipePreview
import com.dunodoge.flowpage.core.contracts.WipeScope
import com.dunodoge.flowpage.core.ui.theme.FlowPageTheme
import com.dunodoge.flowpage.feature.sync.DiagnosticsSection
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

/**
 * Compose UI coverage for [DataControlScreen] + the diagnostics empty state (T25/T26/T27/T30): the two
 * distinct blocks, cache confirm dialog, wipe preview scope counts + irrecoverable/remote copy, the
 * residual "incomplete + retry" state, 200% font, back-button semantics, and the diagnostics empty state
 * disabling export. The screen body is a vertical scroll, so targets are scrolled into view first;
 * AlertDialog nodes are NOT inside the scroll container.
 */
class DataControlScreenTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun showsBothBlocksWhenAvailable() {
        composeRule.setContent { Harness() }

        composeRule.onNodeWithText("数据控制").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("清理缓存（可重建）").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("wipe_preview_button").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun hidesWipeBranchWhenWiperUnavailable() {
        composeRule.setContent { Harness(wipeAvailable = false) }

        composeRule.onNodeWithText("清理缓存（可重建）").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("清空全部本机数据").assertDoesNotExist()
    }

    @Test
    fun hidesCacheBranchWhenCacheUnavailable() {
        composeRule.setContent { Harness(cacheAvailable = false) }

        composeRule.onNodeWithText("清空全部本机数据").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("清理缓存（可重建）").assertDoesNotExist()
    }

    @Test
    fun wipePreviewRemoteCopyFollowsPreviewFlag() {
        val preview = DataWipePreview(
            scopeCounts = WipeScope.values().associateWith { 0 },
            irrecoverable = true,
            remoteDeleted = true,
        )
        composeRule.setContent { Harness(wipeState = WipeUiState.Confirming(preview)) }

        // Data-driven from preview.remoteDeleted: if the wiper claims remote deletion, say so truthfully.
        composeRule.onNodeWithText("远端数据可能同时被删除。", substring = true).performScrollTo().assertIsDisplayed()
    }

    @Test
    fun cacheConfirmShowsDialogAndInvokesCallback() {
        var confirmed = 0
        composeRule.setContent {
            Harness(cacheState = CacheUiState.Confirming, onConfirmClearCache = { confirmed += 1 })
        }

        composeRule.onNodeWithText("仅清理可重建的图片缓存与临时文件。", substring = true).assertIsDisplayed()
        composeRule.onNodeWithText("清理").performClick()

        assertEquals(1, confirmed)
    }

    @Test
    fun wipePreviewShowsScopeCountsAndWarnings() {
        val preview = DataWipePreview(
            scopeCounts = WipeScope.values().associateWith { 1 },
            irrecoverable = true,
            remoteDeleted = false,
        )
        composeRule.setContent { Harness(wipeState = WipeUiState.Confirming(preview)) }

        composeRule.onNodeWithTag("wipe_scope_list").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("同步连接").assertIsDisplayed()
        composeRule.onNodeWithText("收藏与关系数据").assertIsDisplayed()
        composeRule.onNodeWithText("不可恢复；远端数据默认不删除。请输入「清空」以确认。").performScrollTo().assertIsDisplayed()
        // Confirm is disabled until the exact confirm word is typed.
        composeRule.onNodeWithTag("wipe_confirm_button").assertIsNotEnabled()
    }

    @Test
    fun wipeIncompleteShowsRemainingScopesAndRetry() {
        var retried = 0
        composeRule.setContent {
            Harness(
                wipeState = WipeUiState.Incomplete(
                    remainingScopes = setOf(WipeScope.SNAPSHOTS, WipeScope.MEDIA),
                    errorCode = null,
                ),
                onRetryWipe = { retried += 1 },
            )
        }

        composeRule.onNodeWithText("清理未完成：仍有本地数据残留。").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("wipe_remaining_SNAPSHOTS").assertIsDisplayed()
        composeRule.onNodeWithTag("wipe_remaining_MEDIA").assertIsDisplayed()
        composeRule.onNodeWithTag("wipe_retry_button").performScrollTo().performClick()

        assertEquals(1, retried)
    }

    @Test
    fun rendersAtTwoHundredPercentFont() {
        composeRule.setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(density.density, fontScale = 2f),
            ) {
                Harness()
            }
        }

        composeRule.onNodeWithTag("data_control_title").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("清空全部本机数据").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun backButtonHasAccessibleDescription() {
        composeRule.setContent { Harness() }

        composeRule.onNodeWithContentDescription("返回设置").assertIsDisplayed()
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
    }

    @Composable
    private fun Harness(
        cacheAvailable: Boolean = true,
        wipeAvailable: Boolean = true,
        cacheState: CacheUiState = CacheUiState.Idle,
        wipeState: WipeUiState = WipeUiState.Idle,
        onConfirmClearCache: () -> Unit = {},
        onRetryWipe: () -> Unit = {},
    ) {
        FlowPageTheme {
            DataControlScreen(
                cacheAvailable = cacheAvailable,
                wipeAvailable = wipeAvailable,
                cacheState = cacheState,
                wipeState = wipeState,
                onBack = {},
                onRequestClearCache = {},
                onCancelClearCache = {},
                onConfirmClearCache = onConfirmClearCache,
                onResetCache = {},
                onStartWipePreview = {},
                onCancelWipePreview = {},
                onConfirmWipe = {},
                onRetryWipe = onRetryWipe,
                onResetWipe = {},
            )
        }
    }
}