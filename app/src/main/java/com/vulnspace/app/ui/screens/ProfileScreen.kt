package com.vulnspace.app.ui.screens

import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.SecureFlagPolicy
import com.vulnspace.app.presentation.viewmodel.ProfileUiState
import com.vulnspace.app.ui.components.*
import com.vulnspace.app.ui.theme.*

@Composable
fun ProfileScreen(
    username: String, communityName: String, role: String,
    state: ProfileUiState,
    onSecure: (String, String) -> Unit,
    onCreateRecoveryCode: (String) -> Unit,
    onClearRecoveryCode: () -> Unit,
    onSetRecoveryEmail: (String, String) -> Unit,
    onVerifyRecoveryEmail: (String) -> Unit,
    onRestartRecoveryEmail: () -> Unit,
    onLoadRecoveryEmail: () -> Unit,
    onLeave: () -> Unit,
    onManageCommunity: () -> Unit,
    onAlerts: () -> Unit,
    onMyContent: () -> Unit,
    onApplyAsHead: () -> Unit,
    onSignOut: () -> Unit
) {
    var confirmation by remember { mutableStateOf<String?>(null) }
    var loginUsername by remember { mutableStateOf(username) }
    var password by remember { mutableStateOf("") }
    var showEmailRecovery by remember { mutableStateOf(false) }
    var recoveryEmail by remember { mutableStateOf("") }
    var emailPassword by remember { mutableStateOf("") }
    var emailCode by remember { mutableStateOf("") }
    var showRecovery by remember { mutableStateOf(false) }
    var recoveryPassword by remember { mutableStateOf("") }
    DisposableEffect(Unit) { onDispose { onClearRecoveryCode() } }
    val isHead = role in listOf("COMMUNITY_HEAD", "HEAD")
    Column(Modifier.fillMaxSize().background(AppBackground)) {
        CyberTopBar(title = "Profile")
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp), verticalArrangement = Arrangement.spacedBy(20.dp)) {
            CyberCard {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    Box(Modifier.size(64.dp).clip(CircleShape).background(LightBlue), contentAlignment = Alignment.Center) {
                        Text(username.take(2).uppercase(), style = MaterialTheme.typography.headlineSmall, color = PrimaryBlue, fontWeight = FontWeight.Bold)
                    }
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text("@$username", style = MaterialTheme.typography.titleLarge)
                        Text(if (isHead) "Community head" else "Member", color = PrimaryBlue, style = MaterialTheme.typography.labelLarge)
                        Text(communityName, color = TextSecondary, style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }
            if (!state.secured) {
                CyberCard {
                    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Text("Secure your account", style = MaterialTheme.typography.titleMedium)
                        OutlinedCyberTextField(value = loginUsername, onValueChange = { loginUsername = it }, label = "Login username", enabled = !state.busy)
                        OutlinedCyberTextField(value = password, onValueChange = { password = it }, label = "Password", isPassword = true, enabled = !state.busy)
                        Text("Use at least 12 characters to keep access after signing out.", style = MaterialTheme.typography.bodySmall)
                        PrimaryCyberButton(text = "Create password", onClick = { onSecure(loginUsername, password) }, isLoading = state.busy, modifier = Modifier.fillMaxWidth())
                    }
                }
            }
            if (state.secured && !isHead) {
                OutlinedButton(onClick = { onLoadRecoveryEmail(); showEmailRecovery = true }, enabled = !state.busy, modifier = Modifier.fillMaxWidth()) { Text("Recovery email") }
                OutlinedButton(onClick = { showRecovery = true }, enabled = !state.busy, modifier = Modifier.fillMaxWidth()) { Text("Recovery code") }
            }
            if (state.busy) LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            if (state.error != null) Text(state.error, color = MaterialTheme.colorScheme.error)
            CyberCard {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(if (isHead) "Community management" else "Community", style = MaterialTheme.typography.titleMedium)
                    if (isHead) SecondaryCyberButton(text = "Manage community", onClick = onManageCommunity, leadingIcon = Icons.Default.AdminPanelSettings, modifier = Modifier.fillMaxWidth())
                    SecondaryCyberButton(text = "My content", onClick = onMyContent, leadingIcon = Icons.Default.Article, modifier = Modifier.fillMaxWidth())
                    SecondaryCyberButton(text = "Alerts", onClick = onAlerts, leadingIcon = Icons.Default.Notifications, modifier = Modifier.fillMaxWidth())
                    if (!isHead) {
                        TextButton(onClick = onApplyAsHead) { Text("Start a community") }
                        TextButton(onClick = { confirmation = "Leave community" }, enabled = state.secured && !state.busy) { Text("Leave community", color = DangerRed) }
                    }
                }
            }
            OutlinedButton(onClick = { confirmation = "Sign out" }, enabled = state.secured && !state.busy, modifier = Modifier.fillMaxWidth()) {
                Icon(Icons.Default.Logout, null); Spacer(Modifier.width(8.dp)); Text("Sign out")
            }
        }
    }
    if (showEmailRecovery) {
        AlertDialog(properties = DialogProperties(securePolicy = SecureFlagPolicy.SecureOn), onDismissRequest = { showEmailRecovery = false; emailPassword = ""; emailCode = "" },
            title = { Text("Recovery email") },
            text = { Column(modifier = Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                if (state.emailVerified) Text("Recovery email verified.")
                state.recoveryEmail?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
                if (state.emailPending) {
                    OutlinedCyberTextField(value = emailCode, onValueChange = { emailCode = it }, label = "Verification code", enabled = !state.busy)
                    TextButton(onClick = onRestartRecoveryEmail, enabled = !state.busy) { Text("Request another code") }
                } else {
                    OutlinedCyberTextField(value = recoveryEmail, onValueChange = { recoveryEmail = it }, label = "Email", enabled = !state.busy)
                    OutlinedCyberTextField(value = emailPassword, onValueChange = { emailPassword = it }, label = "Current password", isPassword = true, enabled = !state.busy)
                }
                state.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            } },
            confirmButton = {
                TextButton(onClick = {
                    if (state.emailPending) { onVerifyRecoveryEmail(emailCode); emailCode = "" }
                    else { onSetRecoveryEmail(recoveryEmail, emailPassword); emailPassword = "" }
                }, enabled = !state.busy && (if (state.emailPending) emailCode.length == 6 else recoveryEmail.isNotBlank() && emailPassword.isNotBlank())) {
                    Text(if (state.emailPending) "Verify" else "Send code")
                }
            }, dismissButton = { TextButton(onClick = { showEmailRecovery = false; emailPassword = ""; emailCode = "" }) { Text("Close") } })
    }
    if (showRecovery) {
        AlertDialog(properties = DialogProperties(securePolicy = SecureFlagPolicy.SecureOn), onDismissRequest = { showRecovery = false; recoveryPassword = ""; onClearRecoveryCode() },
            title = { Text("Account recovery") },
            text = { Column(modifier = Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                if (state.recoveryCode != null) {
                    Text("Save this code in a password manager. It works once and replaces any previous code.")
                    SelectionContainer { Text(state.recoveryCode) }
                } else {
                    Text("Generate a code to recover your account if you forget your password.")
                    OutlinedCyberTextField(value = recoveryPassword, onValueChange = { recoveryPassword = it }, label = "Current password", isPassword = true, enabled = !state.busy)
                    state.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                }
            } },
            confirmButton = {
                if (state.recoveryCode != null) TextButton(onClick = { showRecovery = false; recoveryPassword = ""; onClearRecoveryCode() }) { Text("Saved") }
                else TextButton(onClick = { onCreateRecoveryCode(recoveryPassword); recoveryPassword = "" }, enabled = recoveryPassword.isNotBlank() && !state.busy) { Text("Generate code") }
            },
            dismissButton = { TextButton(onClick = { showRecovery = false; recoveryPassword = ""; onClearRecoveryCode() }) { Text("Close") } })
    }
    confirmation?.let { action ->
        ConfirmationDialog(title = action, message = if (action == "Leave community") "Leave $communityName and sign out? Your account and content stay. Rejoin with the same account and a valid invite." else "Sign out? Your membership and data stay.", confirmText = action, isDangerous = action == "Leave community",
            onConfirm = { confirmation = null; if (action == "Leave community") onLeave() else onSignOut() }, onDismiss = { confirmation = null })
    }
}
