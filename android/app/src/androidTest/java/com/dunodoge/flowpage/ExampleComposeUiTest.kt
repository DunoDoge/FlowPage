package com.dunodoge.flowpage

import androidx.compose.material3.Text
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Example instrumented Compose UI test that proves the device test stack is wired:
 * androidx.test (AndroidJUnitRunner) + Compose UI Test. It renders a trivial composable and asserts
 * its semantics, so no production screen is required at this scaffold stage.
 */
@RunWith(AndroidJUnit4::class)
class ExampleComposeUiTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    @Test
    fun rendersTextAndIsDisplayed() {
        composeTestRule.setContent {
            Text(text = "FlowPage test harness")
        }

        composeTestRule.onNodeWithText("FlowPage test harness").assertIsDisplayed()
    }
}