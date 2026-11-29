package com.ebchat

import androidx.compose.material3.Text
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import com.ebchat.ui.theme.MyApplicationTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Phase F: the old Roborazzi screenshot test rendered a `Greeting` composable
 * that no longer exists in the app, so test compilation was broken (and CI
 * never ran unit tests, so nobody noticed). It now asserts the themed content
 * renders instead. The stale golden `src/test/screenshots/greeting.png` is
 * removed with this change; a screenshot test can come back once a real
 * screen is chosen for it.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34])
class GreetingScreenshotTest {

  @get:Rule val composeTestRule = createComposeRule()

  @Test
  fun greeting_renders() {
    composeTestRule.setContent { MyApplicationTheme { Text("Robolectric") } }

    composeTestRule.onNodeWithText("Robolectric").assertIsDisplayed()
  }
}
