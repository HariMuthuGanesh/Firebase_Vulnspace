package com.vulnspace.app

import androidx.compose.runtime.*
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import com.vulnspace.app.data.ai.ExtractionSource
import com.vulnspace.app.domain.model.ContentDraft
import com.vulnspace.app.presentation.viewmodel.SubmitStep
import com.vulnspace.app.presentation.viewmodel.SubmitUrlUiState
import com.vulnspace.app.ui.screens.SubmitUrlScreen
import com.vulnspace.app.ui.theme.VulnSpaceTheme
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

class SubmissionScreenTest {
    @get:Rule val compose = createComposeRule()

    @Test fun previewKeepsLogisticsEditableAndPublishesOnlyOnConfirmation() {
        var published: ContentDraft? = null
        compose.setContent {
            var state by remember { mutableStateOf(SubmitUrlUiState(
                step = SubmitStep.READY, url = "https://example.com/event", inferenceSource = ExtractionSource.CLOUD,
                metadata = ContentDraft(title = "Community CTF", category = "CTF", location = "Kovilpatti", mode = "ONLINE")
            )) }
            VulnSpaceTheme {
                SubmitUrlScreen(state, {}, {}, {}, { published = state.metadata }, {},
                    { state = state.copy(metadata = it) }, onBack = {})
            }
        }
        compose.onNodeWithText("Analyzed in cloud").assertExists().assertHasNoClickAction()
        compose.onNodeWithText("Kovilpatti").performScrollTo().performTextReplacement("Chennai")
        compose.onNodeWithText("ONLINE").performScrollTo().performClick()
        compose.onNodeWithText("In person").performClick()
        compose.runOnIdle { assertNull(published) }
        compose.onNodeWithText("Publish to community").performScrollTo().performClick()
        compose.runOnIdle {
            assertEquals("Chennai", published?.location)
            assertEquals("OFFLINE", published?.mode)
        }
    }

    @Test fun idleAndManualFormsDoNotClaimAiAnalysis() {
        compose.setContent {
            VulnSpaceTheme {
                SubmitUrlScreen(SubmitUrlUiState(), {}, {}, {}, {}, {}, {}, onBack = {})
            }
        }
        compose.onNodeWithText("Analyzed on device").assertDoesNotExist()
        compose.onNodeWithText("Analyzed in cloud").assertDoesNotExist()
        compose.onNodeWithText("Analyze Link").assertIsNotEnabled()
        compose.onNodeWithText("Add manually").assertIsEnabled()
    }
}
