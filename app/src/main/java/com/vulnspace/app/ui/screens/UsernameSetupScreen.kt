package com.vulnspace.app.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.vulnspace.app.ui.components.*
import com.vulnspace.app.ui.theme.*

@Composable
fun UsernameSetupScreen(
    inviteCode: String,
    password: String,
    onPasswordChange: (String) -> Unit,
    needsCredentials: Boolean = true,
    username: String,
    onUsernameChange: (String) -> Unit,
    isLoading: Boolean,
    errorMessage: String?,
    onSubmit: () -> Unit,
    onBack: (() -> Unit)? = null
) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(AppBackground)
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            if (onBack != null) {
                CyberTopBar(
                    title = if (needsCredentials) "Account Setup" else "Join Community",
                    navigationIcon = {
                        IconButton(onClick = onBack) {
                            Icon(Icons.Filled.ArrowBack, contentDescription = "Back", tint = PrimaryBlue)
                        }
                    }
                )
                HorizontalDivider(color = BlueBorder)
            }

            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 24.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Spacer(Modifier.height(32.dp))

                Icon(
                    Icons.Filled.PersonAdd,
                    contentDescription = null,
                    tint = PrimaryBlue,
                    modifier = Modifier.size(56.dp)
                )

                Spacer(Modifier.height(24.dp))

                Text(
                    if (needsCredentials) "Create your account" else "Join community",
                    style = MaterialTheme.typography.headlineMedium,
                    color = TextPrimary,
                    textAlign = TextAlign.Center
                )

                Spacer(Modifier.height(8.dp))

                Text(
                    "This is how you appear in your community. You can use a pseudonym.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = TextSecondary,
                    textAlign = TextAlign.Center
                )

                Spacer(Modifier.height(36.dp))

                OutlinedCyberTextField(
                    value = username,
                    onValueChange = onUsernameChange,
                    label = "Username",
                    placeholder = "e.g. h4x0r_42",
                    leadingIcon = Icons.Filled.AlternateEmail,
                    enabled = !isLoading
                )

                Spacer(Modifier.height(8.dp))

                Text(
                    "3 to 24 characters. Letters, numbers, underscores, and hyphens only.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = TextSecondary
                )

                if (needsCredentials) {
                    Spacer(Modifier.height(16.dp))
                    OutlinedCyberTextField(
                        value = password,
                        onValueChange = onPasswordChange,
                        label = "Password",
                        isPassword = true,
                        keyboardType = androidx.compose.ui.text.input.KeyboardType.Password,
                        enabled = !isLoading
                    )
                    Text("At least 12 characters", style = MaterialTheme.typography.bodySmall, color = TextSecondary)
                }
                Spacer(Modifier.height(32.dp))

                if (!errorMessage.isNullOrBlank()) {
                    Text(errorMessage, color = DangerRed, style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.fillMaxWidth())
                    Spacer(Modifier.height(12.dp))
                }
                PrimaryCyberButton(
                    text = "Enter Community",
                    onClick = onSubmit,
                    modifier = Modifier.fillMaxWidth(),
                    enabled = !isLoading && com.vulnspace.app.data.repository.MemberAccountRepository.validUsername(username) &&
                        (!needsCredentials || password.length in 12..128),
                    isLoading = isLoading,
                    leadingIcon = Icons.Filled.Check
                )
                Spacer(Modifier.height(24.dp))
            }
        }
    }
}
