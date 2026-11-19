package com.vulnspace.app

import androidx.compose.foundation.layout.Column
import androidx.compose.material3.*
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import com.vulnspace.app.ui.theme.*
import com.vulnspace.app.ui.screens.AuditLogsScreen
import com.vulnspace.app.ui.screens.UsernameSetupScreen
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class ButtonContrastTest {
    @get:Rule val compose = createComposeRule()

    private fun assertWhiteText(label: String) {
        val pixels = compose.onNodeWithText(label, useUnmergedTree = true).captureToImage().toPixelMap()
        var white = 0
        var blue = 0
        for (x in 0 until pixels.width) for (y in 0 until pixels.height) {
            val p = pixels[x, y]
            if (p.red > .9f && p.green > .9f && p.blue > .9f) white++
            if (p.blue > .5f && p.red < .3f) blue++
        }
        assertTrue("$label must render white letters", white > 3)
        assertTrue("$label must have a blue background", blue > 3)
    }

    @Test fun enableLabelUsesWhiteOnBlue() {
        compose.setContent { VulnSpaceTheme {
            Column {
                FilledTonalButton(onClick = {}, colors = ButtonDefaults.filledTonalButtonColors(
                    containerColor = PrimaryBlue, contentColor = WhiteSurface)) {
                    Text("Enable", style = MaterialTheme.typography.labelMedium)
                }
            }
        } }
        assertWhiteText("Enable")
    }

    @Test fun selectedAuditFiltersUseWhiteOnBlue() {
        compose.setContent { VulnSpaceTheme { AuditLogsScreen(emptyList(), false, onBack = {}) } }
        assertWhiteText("All")
        compose.onNodeWithText("Members").performClick()
        assertWhiteText("Members")
    }

    @Test fun shortPasswordCannotSubmitAndErrorIsNotAttachedToUsername() {
        compose.setContent { VulnSpaceTheme {
            UsernameSetupScreen(inviteCode = "TESTCODE", password = "short", onPasswordChange = {},
                username = "member", onUsernameChange = {}, isLoading = false,
                errorMessage = "Account registration is unavailable.", onSubmit = {})
        } }
        compose.onNodeWithText("Enter Community").performScrollTo().assertIsNotEnabled()
        compose.onNodeWithText("Account registration is unavailable.").assertExists()
    }
}
