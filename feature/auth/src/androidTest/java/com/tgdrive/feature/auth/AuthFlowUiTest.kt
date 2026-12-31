package com.tgdrive.feature.auth

import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.tgdrive.designsystem.components.ErrorBanner
import com.tgdrive.designsystem.components.MidnightGradientButton
import com.tgdrive.designsystem.editorial.EditorialHeader
import com.tgdrive.designsystem.theme.TelegramDriveTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Instrumentation UI tests for the real design-system components driving AuthFlow
 * (header, primary CTA button state, and dismissible live-region error banner).
 */
@RunWith(AndroidJUnit4::class)
class AuthFlowUiTest {

    @get:Rule val compose = createComposeRule()

    @Test
    fun editorialHeader_displaysAuthTitle() {
        compose.setContent {
            TelegramDriveTheme {
                EditorialHeader(title = "Welcome")
            }
        }
        compose.onNodeWithText("Welcome").assertIsDisplayed()
    }

    @Test
    fun primaryActionButton_respectsEnabledAndInvokesClick() {
        var clicks = 0
        var enabled by mutableStateOf(false)

        compose.setContent {
            TelegramDriveTheme {
                MidnightGradientButton(
                    text = "Continue",
                    onClick = { clicks++ },
                    enabled = enabled,
                )
            }
        }

        compose.onNodeWithText("Continue").assertIsNotEnabled()
        compose.runOnIdle { enabled = true }
        compose.onNodeWithText("Continue").assertIsEnabled().performClick()
        assertEquals(1, clicks)
    }

    @Test
    fun errorBanner_exposesPoliteLiveRegionAndDismisses() {
        var dismissed = false
        var errorText by mutableStateOf<String?>("Invalid phone number")

        compose.setContent {
            TelegramDriveTheme {
                Column {
                    ErrorBanner(
                        error = errorText,
                        onDismiss = {
                            dismissed = true
                            errorText = null
                        },
                        dismissContentDescription = "Dismiss error",
                    )
                }
            }
        }

        compose.onNode(
            SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite),
        ).assertIsDisplayed()
        compose.onNodeWithText("Invalid phone number").assertIsDisplayed()
        compose.onNodeWithContentDescription("Dismiss error").performClick()
        compose.waitForIdle()
        assertTrue(dismissed)
        compose.onNodeWithText("Invalid phone number").assertDoesNotExist()
    }
}
