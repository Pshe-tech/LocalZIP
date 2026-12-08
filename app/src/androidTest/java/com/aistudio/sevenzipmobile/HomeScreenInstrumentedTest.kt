package com.aistudio.sevenzipmobile

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class HomeScreenInstrumentedTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<MainActivity>()

    @Test
    fun homeScreen_opensWithPrimaryControls() {
        composeRule.onNodeWithTag("open_archive_button").assertIsDisplayed()
        composeRule.onNodeWithTag("create_archive_fab").assertIsDisplayed()
        composeRule.onNodeWithTag("home_empty_state").assertIsDisplayed()
    }
}
