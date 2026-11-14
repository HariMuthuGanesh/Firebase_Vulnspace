package com.vulnspace.app.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.vulnspace.app.presentation.viewmodel.CommunityHeadLoginViewModel
import com.vulnspace.app.ui.components.*
import com.vulnspace.app.ui.theme.*

@Composable
fun CommunityHeadLoginScreen(
    onForceCreatePassword: () -> Unit,
    onSuccess: () -> Unit,
    onBack: () -> Unit,
    vm: CommunityHeadLoginViewModel = viewModel()
) {
    val state by vm.uiState.collectAsStateWithLifecycle()

    Box(modifier = Modifier.fillMaxSize().background(AppBackground)) {
        Column {
            CyberTopBar(
                title = "Community Head Login",
                subtitle = "Sign in to manage your community",
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.Filled.ArrowBack, contentDescription = "Back", tint = PrimaryBlue)
                    }
                }
            )
            HorizontalDivider(color = BlueBorder)

            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .imePadding()
                    .padding(20.dp),
                verticalArrangement = Arrangement.Top
            ) {
                CyberCard {
                    Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
                        Text(
                            text = "Coordinator Console Access",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = PrimaryBlue
                        )

                        // Email input for both methods
                        OutlinedCyberTextField(
                            value = state.email,
                            onValueChange = vm::onEmailChange,
                            label = "Email Address",
                            placeholder = "Enter your approved coordinator email",
                            leadingIcon = Icons.Filled.Email,
                            keyboardType = KeyboardType.Email,
                            enabled = !state.isLoading
                        )

                        // ── Option 1: OTP Login (Primary / First) ──────────────────────────
                        Text(
                            text = "Option 1: One-Time Code (OTP)",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = TextPrimary
                        )
                        Text(
                            text = "Request a single-use verification code sent directly to your email.",
                            style = MaterialTheme.typography.bodySmall,
                            color = TextSecondary
                        )

                        SecondaryCyberButton(
                            text = if (state.resendSeconds > 0) "Resend code in ${state.resendSeconds}s" else "Send OTP to email",
                            onClick = vm::sendEmailCode,
                            modifier = Modifier.fillMaxWidth(),
                            enabled = state.email.isNotBlank() && !state.isLoading && state.resendSeconds == 0,
                            leadingIcon = Icons.Filled.Send
                        )

                        OutlinedCyberTextField(
                            value = state.code,
                            onValueChange = vm::onCodeChange,
                            label = "Enter OTP code",
                            placeholder = "6 to 10 digit code",
                            leadingIcon = Icons.Filled.Pin,
                            keyboardType = KeyboardType.Number,
                            enabled = !state.isLoading
                        )

                        PrimaryCyberButton(
                            text = "Verify OTP & Continue",
                            onClick = { vm.verifyEmailCode(onForceCreatePassword, onSuccess) },
                            modifier = Modifier.fillMaxWidth(),
                            enabled = state.email.isNotBlank() && state.code.length in 6..10 && !state.isLoading,
                            isLoading = state.isLoading,
                            leadingIcon = Icons.Filled.VerifiedUser
                        )

                        state.infoMessage?.let {
                            Text(it, style = MaterialTheme.typography.bodySmall, color = PrimaryBlue)
                        }

                        // ── Divider ─────────────────────────────────────────────────────────
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            HorizontalDivider(modifier = Modifier.weight(1f), color = BlueBorder)
                            Text(
                                text = "  OR  ",
                                style = MaterialTheme.typography.labelSmall,
                                color = TextSecondary,
                                fontWeight = FontWeight.SemiBold
                            )
                            HorizontalDivider(modifier = Modifier.weight(1f), color = BlueBorder)
                        }

                        // ── Option 2: Password Login ─────────────────────────────────────────
                        Text(
                            text = "Option 2: Password Login",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = TextPrimary
                        )

                        OutlinedCyberTextField(
                            value = state.password,
                            onValueChange = vm::onPasswordChange,
                            label = "Password",
                            placeholder = "Enter your account password",
                            leadingIcon = Icons.Filled.Lock,
                            keyboardType = KeyboardType.Password,
                            isPassword = true,
                            enabled = !state.isLoading
                        )

                        val error = state.errorMessage
                        if (error != null) {
                            ErrorState(error)
                        }

                        PrimaryCyberButton(
                            text = "Login with Password",
                            onClick = {
                                vm.signInWithPassword(
                                    onForceCreatePassword = onForceCreatePassword,
                                    onSuccess = onSuccess
                                )
                            },
                            modifier = Modifier.fillMaxWidth(),
                            enabled = state.email.isNotBlank() && state.password.isNotBlank() && !state.isLoading,
                            isLoading = state.isLoading,
                            leadingIcon = Icons.Filled.Login
                        )
                    }
                }
            }
        }
    }
}
