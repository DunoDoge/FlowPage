package com.dunodoge.flowpage.feature.settings

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import com.dunodoge.flowpage.core.model.BookmarkId
import com.dunodoge.flowpage.core.model.ConnectionId
import com.dunodoge.flowpage.core.model.LocalSettings
import com.dunodoge.flowpage.core.model.ReaderTheme
import com.dunodoge.flowpage.core.model.ReadingSettings
import com.dunodoge.flowpage.core.ui.theme.FlowPageTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/** Compose UI coverage for the settings snapshot-status / cache-cleanup and reading/sync surfaces. */
class SettingsScreenTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun showsSnapshotIssueAndClearCacheConfirmation() {
        composeRule.setContent {
            FlowPageTheme {
                SettingsScreen(
                    settings = LocalSettings(),
                    message = null,
                    snapshotIssues = listOf(SnapshotIssue(BookmarkId("b1"), "示例文章", "缺失")),
                    onDarkThemeChange = {},
                    onSortChange = {},
                    onLoadImagesChange = {},
                    onRecheckSnapshot = {},
                    onClearCache = {},
                )
            }
        }

        composeRule.onNodeWithText("设置").assertIsDisplayed()
        composeRule.onNodeWithText("示例文章").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("快照缺失").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("重新获取").performScrollTo().assertIsDisplayed()

        composeRule.onNodeWithText("清理缓存").performScrollTo().performClick()
        composeRule.onNodeWithText(
            "将删除可重建的图片缓存与临时导出文件。收藏、正文快照、阅读位置与设置都会保留，" +
                "未保留的图片需联网重新获取。",
        ).assertIsDisplayed()
    }

    @Test
    fun readingControlsAndPerConnectionSwitchesInvokeCallbacksIndependently() {
        var fontIncreases = 0
        var theme: ReaderTheme? = null
        var metadataEnabled: Boolean? = null
        var snapshotEnabled: Boolean? = null
        val connection = ConnectionId("c1")

        composeRule.setContent {
            FlowPageTheme {
                SettingsScreen(
                    settings = LocalSettings(
                        reading = ReadingSettings(
                            fontScale = 1.0f,
                            lineSpacing = 1.4f,
                            theme = ReaderTheme.LIGHT,
                        ),
                    ),
                    message = null,
                    snapshotIssues = emptyList(),
                    onDarkThemeChange = {},
                    onSortChange = {},
                    onLoadImagesChange = {},
                    onRecheckSnapshot = {},
                    onClearCache = {},
                    connectionConfigs = listOf(
                        ConnectionSyncConfig(connection, "示例连接", false, false),
                    ),
                    onIncreaseFontScale = { fontIncreases++ },
                    onReaderThemeChange = { theme = it },
                    onMetadataSyncAuthorizedChange = { _, enabled -> metadataEnabled = enabled },
                    onSnapshotSyncEnabledChange = { _, enabled -> snapshotEnabled = enabled },
                )
            }
        }

        // Font and line spacing both use the reader panel's percent wording; the stepper container keeps a
        // stable test tag on a >=48dp determinate container.
        composeRule.onNodeWithTag("settings_font_scale").assertIsDisplayed()
        composeRule.onNodeWithText("100%").assertIsDisplayed()
        composeRule.onNodeWithText("140%").assertIsDisplayed()
        composeRule.onNodeWithContentDescription("字体大小 增大").assertIsDisplayed()

        composeRule.onNodeWithTag("settings_font_scale_increase").performScrollTo().performClick()
        assertEquals(1, fontIncreases)

        composeRule.onNodeWithTag("settings_reader_theme_SEPIA").performScrollTo().performClick()
        assertEquals(ReaderTheme.SEPIA, theme)

        // Two independent switches per connection: toggling one never echoes the other.
        composeRule.onNodeWithTag("settings_conn_c1_metadata").performScrollTo().performClick()
        assertTrue(metadataEnabled == true)
        assertEquals(null, snapshotEnabled)

        composeRule.onNodeWithTag("settings_conn_c1_snapshot").performScrollTo().performClick()
        assertTrue(snapshotEnabled == true)
    }
}