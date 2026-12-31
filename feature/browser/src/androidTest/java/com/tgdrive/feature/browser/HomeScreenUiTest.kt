package com.tgdrive.feature.browser

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.isHeading
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.tgdrive.designsystem.components.MidnightStatusPill
import com.tgdrive.designsystem.components.OfflineBanner
import com.tgdrive.designsystem.editorial.CalloutCard
import com.tgdrive.designsystem.editorial.EditorialEmptyState
import com.tgdrive.designsystem.editorial.EditorialHeader
import com.tgdrive.designsystem.editorial.HeroNumber
import com.tgdrive.designsystem.editorial.SectionLabel
import com.tgdrive.designsystem.theme.TelegramDriveTheme
import com.tgdrive.designsystem.theme.TgColors
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Instrumentation UI tests for the real browser/design-system composables,
 * covering display content, actions, and accessibility semantics.
 */
@RunWith(AndroidJUnit4::class)
class HomeScreenUiTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun editorialHeader_displaysTitle() {
        compose.setContent {
            TelegramDriveTheme {
                EditorialHeader(title = "Storage Analytics")
            }
        }
        compose.onNodeWithText("Storage Analytics").assertIsDisplayed()
    }

    @Test
    fun heroNumber_displaysValueAndLabel() {
        compose.setContent {
            TelegramDriveTheme {
                HeroNumber(value = "1.5 GB", label = "Total stored")
            }
        }
        compose.onNodeWithText("1.5 GB").assertIsDisplayed()
        compose.onNodeWithText("Total stored").assertIsDisplayed()
    }

    @Test
    fun sectionLabel_exposesHeadingSemantics() {
        compose.setContent {
            TelegramDriveTheme {
                SectionLabel(text = "By folder")
            }
        }
        compose.onNodeWithText("By folder").assertIsDisplayed()
        compose.onNode(isHeading()).assertIsDisplayed()
    }

    @Test
    fun calloutCard_displaysAllFields() {
        compose.setContent {
            TelegramDriveTheme {
                CalloutCard(
                    label = "Duplicates",
                    value = "250 MB",
                    subtitle = "5 groups · 12 copies",
                )
            }
        }
        compose.onNodeWithText("Duplicates").assertIsDisplayed()
        compose.onNodeWithText("250 MB").assertIsDisplayed()
        compose.onNodeWithText("5 groups · 12 copies").assertIsDisplayed()
    }

    @Test
    fun offlineBanner_displaysQueuedOpsWithPoliteLiveRegion() {
        compose.setContent {
            TelegramDriveTheme {
                OfflineBanner(visible = true, queuedOps = 3)
            }
        }
        compose.onNode(
            SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite),
        ).assertIsDisplayed()
        compose.onNodeWithText("3", substring = true).assertIsDisplayed()
    }

    @Test
    fun statusPill_displaysLabelText() {
        compose.setContent {
            TelegramDriveTheme {
                MidnightStatusPill(text = "Synced", tint = TgColors.Tertiary)
            }
        }
        compose.onNodeWithText("Synced").assertIsDisplayed()
    }

    @Test
    fun emptyState_invokesActionCallback() {
        var retried = false
        compose.setContent {
            TelegramDriveTheme {
                EditorialEmptyState(
                    icon = Icons.Filled.CloudOff,
                    title = "No files yet",
                    description = "Upload files to get started.",
                    actionLabel = "Upload now",
                    onAction = { retried = true },
                )
            }
        }
        compose.onNodeWithText("No files yet").assertIsDisplayed()
        compose.onNodeWithText("Upload now").assertIsDisplayed().performClick()
        assertTrue(retried)
    }
}
