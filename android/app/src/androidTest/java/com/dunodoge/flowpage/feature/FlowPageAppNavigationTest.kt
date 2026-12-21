package com.dunodoge.flowpage.feature

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.dunodoge.flowpage.app.MainActivity
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Device navigation tests (task 5.2): the three top-level destinations switch and system back follows
 * the navigation history instead of being swallowed at a root page.
 */
@RunWith(AndroidJUnit4::class)
class FlowPageAppNavigationTest {

    @get:Rule
    val composeTestRule = createAndroidComposeRule<MainActivity>()

    @Test
    fun switchesBetweenTopLevelDestinations() {
        composeTestRule.onNodeWithText("笺流").assertIsDisplayed()

        composeTestRule.onAllNodesWithText("同步").onFirst().performClick()
        composeTestRule.onNodeWithText("立即同步").assertIsDisplayed()

        composeTestRule.onAllNodesWithText("设置").onFirst().performClick()
        composeTestRule.onNodeWithText("深色主题").assertIsDisplayed()
    }

    @Test
    fun systemBackFromDestinationReturnsToStart() {
        composeTestRule.onAllNodesWithText("同步").onFirst().performClick()
        composeTestRule.onNodeWithText("立即同步").assertIsDisplayed()

        composeTestRule.runOnUiThread {
            composeTestRule.activity.onBackPressedDispatcher.onBackPressed()
        }

        composeTestRule.onNodeWithText("笺流").assertIsDisplayed()
    }
}