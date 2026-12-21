package com.dunodoge.flowpage.feature.settings

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.dunodoge.flowpage.core.model.BookmarkId
import com.dunodoge.flowpage.core.model.LocalSettings
import com.dunodoge.flowpage.core.ui.theme.FlowPageTheme
import org.junit.Rule
import org.junit.Test

/** Compose UI coverage for the settings snapshot-status + cache-cleanup surface (task 8.3). */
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
        composeRule.onNodeWithText("示例文章").assertIsDisplayed()
        composeRule.onNodeWithText("快照缺失").assertIsDisplayed()
        composeRule.onNodeWithText("重新获取").assertIsDisplayed()

        composeRule.onNodeWithText("清理缓存").performClick()
        composeRule.onNodeWithText("将删除未被引用的临时/孤儿快照文件。收藏、设置、快照、阅读位置与墓碑都会保留。")
            .assertIsDisplayed()
    }
}