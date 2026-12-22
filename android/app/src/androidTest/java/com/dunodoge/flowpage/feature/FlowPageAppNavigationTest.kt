package com.dunodoge.flowpage.feature

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule

import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.dunodoge.flowpage.app.MainActivity
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Device navigation tests (product IA): the four top-level destinations (笺流 / 标签 / 同步 / 设置) switch
 * through the floating tab bar, and system back follows the navigation history instead of being
 * swallowed at a root page.
 */
@RunWith(AndroidJUnit4::class)
class FlowPageAppNavigationTest {

    @get:Rule
    val composeTestRule = createAndroidComposeRule<MainActivity>()

    @Test
    fun startsOnStreamAndShowsFourTabs() {
        composeTestRule.onNodeWithText("笺流").assertIsDisplayed()
        composeTestRule.onNodeWithTag("nav.collection").assertIsDisplayed()
        composeTestRule.onNodeWithTag("nav.tags").assertIsDisplayed()
        composeTestRule.onNodeWithTag("nav.sync").assertIsDisplayed()
        composeTestRule.onNodeWithTag("nav.settings").assertIsDisplayed()
    }

    @Test
    fun switchesBetweenTopLevelDestinations() {
        composeTestRule.onNodeWithTag("nav.sync").performClick()
        composeTestRule.onNodeWithText("立即同步").assertIsDisplayed()

        composeTestRule.onNodeWithTag("nav.tags").performClick()
        composeTestRule.onNodeWithTag("tags.title").assertIsDisplayed()

        composeTestRule.onNodeWithTag("nav.settings").performClick()
        composeTestRule.onNodeWithText("深色主题").assertIsDisplayed()
    }

    @Test
    fun systemBackFromDestinationReturnsToStream() {
        composeTestRule.onNodeWithTag("nav.sync").performClick()
        composeTestRule.onNodeWithText("立即同步").assertIsDisplayed()

        composeTestRule.runOnUiThread {
            composeTestRule.activity.onBackPressedDispatcher.onBackPressed()
        }

        composeTestRule.onNodeWithText("笺流").assertIsDisplayed()
    }
}