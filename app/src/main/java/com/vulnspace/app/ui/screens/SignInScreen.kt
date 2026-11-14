package com.vulnspace.app.ui.screens

import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Email
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Login
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.vulnspace.app.presentation.viewmodel.SignInState
import com.vulnspace.app.ui.components.ErrorState
import com.vulnspace.app.ui.components.OutlinedCyberTextField
import com.vulnspace.app.ui.components.PrimaryCyberButton
import com.vulnspace.app.ui.theme.AppBackground
import com.vulnspace.app.ui.theme.BlueBorder
import com.vulnspace.app.ui.components.CyberTopBar

@Composable
fun SignInScreen(
    state: SignInState,
    onEmailChange: (String) -> Unit,
    onPasswordChange: (String) -> Unit,
    onSubmit: () -> Unit,
    onToggleRecovery: () -> Unit,
    onToggleRecoveryMethod: () -> Unit,
    onRequestRecoveryEmail: () -> Unit,
    onRecoveryCodeChange: (String) -> Unit,
    onBack: () -> Unit
) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(AppBackground)
    ) {
        Column(
            modifier = Modifier.fillMaxSize()
        ) {
            CyberTopBar(
                title = if (state.recovering) "Recover account" else "Member login",
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                }
            )
            HorizontalDivider(color = BlueBorder)

            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState()).padding(24.dp),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally
            ) {

                if (state.recovering) {
                    if (!state.useBackupCode && !state.recoveryVerified) {
                        OutlinedCyberTextField(value = state.email, onValueChange = onEmailChange,
                            label = "Username", enabled = !state.isLoading)
                        TextButton(onClick = onRequestRecoveryEmail, enabled = state.email.isNotBlank() && !state.isLoading) { Text("Email recovery code") }
                        state.recoveryMessage?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
                    }
                    if (!state.recoveryVerified) OutlinedCyberTextField(
                        value = state.recoveryCode, onValueChange = onRecoveryCodeChange,
                        label = if (state.useBackupCode) "Saved recovery code" else "Code from email", isPassword = true, enabled = !state.isLoading
                    )
                } else {
                    OutlinedCyberTextField(value = state.email, onValueChange = onEmailChange,
                        label = "Username", keyboardType = KeyboardType.Text, enabled = !state.isLoading)
                }

                Spacer(Modifier.height(16.dp))

                OutlinedCyberTextField(
                    value = state.password,
                    onValueChange = onPasswordChange,
                    label = if (state.recovering) "New password" else "Password",
                    leadingIcon = Icons.Filled.Lock,
                    keyboardType = KeyboardType.Password,
                    isPassword = true,
                    enabled = !state.isLoading
                )

                Spacer(Modifier.height(24.dp))

                if (state.errorMessage != null) {
                    ErrorState(state.errorMessage)
                    Spacer(Modifier.height(16.dp))
                }

                PrimaryCyberButton(
                    text = if (state.recovering) "Reset password" else "Sign In",
                    onClick = onSubmit,
                    modifier = Modifier.fillMaxWidth(),
                    isLoading = state.isLoading,
                    enabled = (if (state.recovering) state.recoveryVerified || state.recoveryCode.isNotBlank() else state.email.isNotBlank()) && state.password.isNotBlank() && !state.isLoading,
                    leadingIcon = Icons.Filled.Login
                )
                if (state.recovering && !state.recoveryVerified) TextButton(onClick = onToggleRecoveryMethod, enabled = !state.isLoading) {
                    Text(if (state.useBackupCode) "Use recovery email" else "Use saved recovery code")
                }
                TextButton(onClick = onToggleRecovery, enabled = !state.isLoading && !state.recoveryVerified) {
                    Text(if (state.recovering) "Back to sign in" else "Forgot password?")
                }
            }
        }
    }
}
