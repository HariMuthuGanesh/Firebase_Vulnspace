package com.vulnspace.app.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Logout
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.vulnspace.app.presentation.viewmodel.ApprovalConflict
import com.vulnspace.app.domain.model.AuditLog
import com.vulnspace.app.domain.model.Community
import com.vulnspace.app.domain.model.HeadApplication
import com.vulnspace.app.ui.components.*
import com.vulnspace.app.ui.theme.*
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive


// ─────────────────────────────────────────────────────────────────────────────
// Admin Dashboard
// ─────────────────────────────────────────────────────────────────────────────

data class AdminStats(
    val pendingApplications: Int = 0,
    val activeCommunities: Int = 0,
    val activeHeads: Int = 0,
    val totalMembers: Int = 0
)

/**
 * A durable summary of a successful head-application approval. Keeping this in
 * UI state means the admin gets a clear next step even after the approved row
 * disappears from the pending queue.
 */
data class ApprovalResult(
    val communityName: String,
    val applicantName: String,
    val emailStatus: String = "UNKNOWN"
)

sealed interface DashboardState {
    data object Loading : DashboardState
    data class Loaded(val stats: AdminStats) : DashboardState
    data object Empty : DashboardState
    data class Error(val message: String) : DashboardState
}

@Composable
fun AdminDashboardScreen(
    state: DashboardState,
    onRefresh: () -> Unit = {},
    onApplicationsClick: () -> Unit,
    onCommunitiesClick: () -> Unit,
    onAuditLogsClick: () -> Unit,
    onSignOut: () -> Unit
) {
    Box(modifier = Modifier.fillMaxSize().background(AppBackground)) {
        Column {
            CyberTopBar(
                title = "Admin Dashboard",
                subtitle = "Platform Administration",
                actions = {
                    IconButton(onClick = onRefresh) {
                        Icon(Icons.Filled.Refresh, contentDescription = "Refresh", tint = TextPrimary)
                    }
                    IconButton(onClick = onSignOut) {
                        Icon(Icons.AutoMirrored.Filled.Logout, contentDescription = "Sign Out", tint = DangerRed)
                    }
                }
            )
            HorizontalDivider(color = BlueBorder)

            when (state) {
                is DashboardState.Loading -> {
                    LoadingState(modifier = Modifier.fillMaxSize())
                }
                is DashboardState.Error -> {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(24.dp),
                        verticalArrangement = Arrangement.Center,
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Card(
                            modifier = Modifier.fillMaxWidth(),
                            colors = CardDefaults.cardColors(containerColor = DangerRed.copy(alpha = 0.08f)),
                            border = androidx.compose.foundation.BorderStroke(1.dp, DangerRed.copy(alpha = 0.5f))
                        ) {
                            Column(
                                modifier = Modifier.padding(16.dp),
                                horizontalAlignment = Alignment.CenterHorizontally
                            ) {
                                Icon(Icons.Filled.ErrorOutline, contentDescription = null, tint = DangerRed, modifier = Modifier.size(36.dp))
                                Spacer(Modifier.height(10.dp))
                                Text(
                                    text = "Unable to load dashboard statistics.",
                                    style = MaterialTheme.typography.titleMedium,
                                    color = DangerRed
                                )
                                Spacer(Modifier.height(4.dp))
                                Text(
                                    text = state.message.ifBlank { "Please check your network and privileges, then try again." },
                                    style = MaterialTheme.typography.bodySmall,
                                    color = TextSecondary,
                                    textAlign = androidx.compose.ui.text.style.TextAlign.Center
                                )
                                Spacer(Modifier.height(16.dp))
                                PrimaryCyberButton(
                                    text = "Retry",
                                    onClick = onRefresh,
                                    leadingIcon = Icons.Filled.Refresh
                                )
                            }
                        }
                    }
                }
                is DashboardState.Empty -> {
                    val emptyStats = AdminStats()
                    DashboardContent(
                        stats = emptyStats,
                        onApplicationsClick = onApplicationsClick,
                        onCommunitiesClick = onCommunitiesClick,
                        onAuditLogsClick = onAuditLogsClick,
                        onSignOut = onSignOut
                    )
                }
                is DashboardState.Loaded -> {
                    DashboardContent(
                        stats = state.stats,
                        onApplicationsClick = onApplicationsClick,
                        onCommunitiesClick = onCommunitiesClick,
                        onAuditLogsClick = onAuditLogsClick,
                        onSignOut = onSignOut
                    )
                }
            }
        }
    }
}

@Composable
fun AdminDashboardScreen(
    stats: AdminStats,
    isLoading: Boolean,
    errorMessage: String? = null,
    onRefresh: () -> Unit = {},
    onApplicationsClick: () -> Unit,
    onCommunitiesClick: () -> Unit,
    onAuditLogsClick: () -> Unit,
    onSignOut: () -> Unit
) {
    val state = when {
        isLoading -> DashboardState.Loading
        errorMessage != null -> DashboardState.Error(errorMessage)
        stats.pendingApplications == 0 && stats.activeCommunities == 0 && stats.activeHeads == 0 && stats.totalMembers == 0 -> DashboardState.Empty
        else -> DashboardState.Loaded(stats)
    }
    AdminDashboardScreen(
        state = state,
        onRefresh = onRefresh,
        onApplicationsClick = onApplicationsClick,
        onCommunitiesClick = onCommunitiesClick,
        onAuditLogsClick = onAuditLogsClick,
        onSignOut = onSignOut
    )
}

@Composable
private fun DashboardContent(
    stats: AdminStats,
    onApplicationsClick: () -> Unit,
    onCommunitiesClick: () -> Unit,
    onAuditLogsClick: () -> Unit,
    onSignOut: () -> Unit
) {
    LazyColumn(
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // Stats grid
        item {
            Text("Platform Overview", style = MaterialTheme.typography.titleMedium, color = TextPrimary)
            Spacer(Modifier.height(10.dp))
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                StatCard(
                    label = "Pending",
                    value = stats.pendingApplications.toString(),
                    icon = Icons.Filled.HourglassEmpty,
                    highlight = stats.pendingApplications > 0,
                    modifier = Modifier.weight(1f)
                )
                StatCard(
                    label = "Communities",
                    value = stats.activeCommunities.toString(),
                    icon = Icons.Filled.Shield,
                    modifier = Modifier.weight(1f)
                )
            }
            Spacer(Modifier.height(10.dp))
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                StatCard(
                    label = "Heads",
                    value = stats.activeHeads.toString(),
                    icon = Icons.Filled.AdminPanelSettings,
                    modifier = Modifier.weight(1f)
                )
                StatCard(
                    label = "Members",
                    value = stats.totalMembers.toString(),
                    icon = Icons.Filled.Group,
                    modifier = Modifier.weight(1f)
                )
            }
        }

        // Quick actions
        item {
            Spacer(Modifier.height(4.dp))
            Text("Actions", style = MaterialTheme.typography.titleMedium)
            Spacer(Modifier.height(10.dp))
        }
        item {
            AdminMenuCard(
                icon = Icons.Filled.Assignment,
                title = "Head Applications",
                badge = if (stats.pendingApplications > 0) stats.pendingApplications.toString() else null,
                onClick = onApplicationsClick
            )
        }
        item {
            AdminMenuCard(
                icon = Icons.Filled.Shield,
                title = "Communities",
                onClick = onCommunitiesClick
            )
        }
        item {
            AdminMenuCard(
                icon = Icons.Filled.History,
                title = "Audit Logs",
                onClick = onAuditLogsClick
            )
        }
        item {
            AdminMenuCard(
                icon = Icons.AutoMirrored.Filled.Logout,
                title = "Sign Out",
                onClick = onSignOut
            )
        }
    }
}

@Composable
private fun StatCard(label: String, value: String, icon: androidx.compose.ui.graphics.vector.ImageVector, highlight: Boolean = false, modifier: Modifier = Modifier) {
    Card(
        modifier = modifier,
        shape = RoundedCornerShape(12.dp),
        colors = CardDefaults.cardColors(containerColor = if (highlight) LightBlue else WhiteSurface),
        border = androidx.compose.foundation.BorderStroke(1.dp, if (highlight) PrimaryBlue else BlueBorder),
        elevation = CardDefaults.cardElevation(1.dp)
    ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Icon(icon, contentDescription = label, tint = if (highlight) PrimaryBlue else TextSecondary, modifier = Modifier.size(20.dp))
            Text(value, style = MaterialTheme.typography.headlineMedium, color = if (highlight) PrimaryBlue else TextPrimary)
            Text(label, style = MaterialTheme.typography.labelSmall, color = TextSecondary)
        }
    }
}

@Composable
private fun AdminMenuCard(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    title: String,
    badge: String? = null,
    onClick: () -> Unit
) {
    CyberCard(onClick = onClick) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            Box(modifier = Modifier.size(44.dp).background(LightBlue, RoundedCornerShape(10.dp)), contentAlignment = Alignment.Center) {
                Icon(icon, contentDescription = title, tint = PrimaryBlue, modifier = Modifier.size(22.dp))
            }
            Text(title, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
            if (badge != null) {
                Box(modifier = Modifier.background(DangerRed, RoundedCornerShape(10.dp)).padding(horizontal = 8.dp, vertical = 3.dp)) {
                    Text(badge, style = MaterialTheme.typography.labelSmall, color = WhiteSurface)
                }
            }
            Icon(Icons.Filled.ChevronRight, contentDescription = null, tint = TextSecondary)
        }
    }
}

// ─────────────────────────────────────────────────────────────────────────────
// Head Applications Screen
// ─────────────────────────────────────────────────────────────────────────────

@Composable
fun HeadApplicationsScreen(
    applications: List<HeadApplication>,
    isLoading: Boolean,
    reviewingId: String? = null,
    approvalConflict: ApprovalConflict? = null,
    onRetryAction: () -> Unit = {},
    onReplaceApproval: (String) -> Unit = {},
    errorMessage: String? = null,
    actionMessage: String? = null,
    approvalResult: ApprovalResult? = null,
    onRefresh: () -> Unit = {},
    onDismissError: () -> Unit = {},
    onApprove: (String) -> Unit,
    onReject: (String, String) -> Unit,
    onViewApprovedCommunity: () -> Unit = {},
    onDismissApprovalResult: () -> Unit = {},
    onBack: () -> Unit
) {
    var approveTarget by remember { mutableStateOf<HeadApplication?>(null) }
    var rejectTarget by remember { mutableStateOf<HeadApplication?>(null) }
    var replaceTarget by remember { mutableStateOf<ApprovalConflict?>(null) }
    var rejectReason by remember { mutableStateOf("") }
    val busy = reviewingId != null

    Column(Modifier.fillMaxSize().background(AppBackground)) {
        CyberTopBar(
            title = "Head Applications",
            subtitle = "${applications.count { it.status == "PENDING" }} awaiting review",
            navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.Filled.ArrowBack, contentDescription = "Back") } },
            actions = {
                IconButton(onClick = onRefresh, enabled = !busy && !isLoading) {
                    Icon(Icons.Filled.Refresh, contentDescription = "Refresh applications")
                }
            }
        )
        HorizontalDivider(color = BlueBorder)
        if (isLoading) LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
        LazyColumn(
            modifier = Modifier.weight(1f),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            if (errorMessage != null) item {
                Card(
                    colors = CardDefaults.cardColors(containerColor = if (approvalConflict != null) WarningBackground else DangerBackground),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Filled.Info, null, tint = if (approvalConflict != null) WarningAmber else DangerRed)
                            Spacer(Modifier.width(8.dp))
                            Text(if (approvalConflict != null) "Existing approval found" else "Action could not complete", modifier = Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
                            IconButton(onClick = onDismissError) { Icon(Icons.Filled.Close, "Dismiss message") }
                        }
                        Text(errorMessage, style = MaterialTheme.typography.bodyMedium)
                        if (approvalConflict != null) {
                            Text("The earlier community has no members or content. You can replace that unused approval with this application, or keep it and dismiss this message.", style = MaterialTheme.typography.bodySmall)
                            Button(onClick = { replaceTarget = approvalConflict }, enabled = !busy, modifier = Modifier.fillMaxWidth()) {
                                Text("Replace unused approval")
                            }
                        } else {
                            OutlinedButton(onClick = onRetryAction, enabled = !busy) { Text("Try again") }
                        }
                    }
                }
            }
            approvalResult?.let { result -> item {
                ApprovalCompletedCard(result, onViewApprovedCommunity, onDismissApprovalResult)
            } }
            actionMessage?.let { message -> item {
                Text(message, color = SuccessGreen, style = MaterialTheme.typography.bodyMedium)
            } }
            if (applications.isEmpty() && !isLoading) item {
                EmptyState(icon = Icons.Filled.CheckCircle, title = "All caught up", message = "New head applications will appear here.", modifier = Modifier.fillMaxWidth().padding(vertical = 32.dp))
            }
            items(applications, key = { it.id }) { app ->
                ApplicationCard(
                    application = app,
                    isSaving = reviewingId == app.id,
                    enabled = !busy && !isLoading,
                    onApprove = { approveTarget = app },
                    onReject = { rejectTarget = app }
                )
            }
        }
    }
    approveTarget?.let { app ->
        ConfirmationDialog(
            title = "Approve ${app.proposed_community_name}?",
            message = "Create this community for ${app.full_name} and email sign-in instructions to ${app.email}?",
            confirmText = "Approve & email",
            onConfirm = { approveTarget = null; onApprove(app.id) },
            onDismiss = { approveTarget = null }
        )
    }
    replaceTarget?.let { conflict ->
        ConfirmationDialog(
            title = "Replace unused approval?",
            message = "The unused ${conflict.communityName} community will be suspended and its approval replaced. The new community will be created and sign-in instructions emailed. Existing communities with members or content cannot be replaced.",
            confirmText = "Replace & approve",
            onConfirm = { replaceTarget = null; onReplaceApproval(conflict.applicationId) },
            onDismiss = { replaceTarget = null }
        )
    }
    rejectTarget?.let { app ->
        AlertDialog(
            onDismissRequest = { rejectTarget = null; rejectReason = "" },
            title = { Text("Reject application?") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("Provide an optional reason for ${app.full_name}.")
                    OutlinedTextField(value = rejectReason, onValueChange = { rejectReason = it }, label = { Text("Reason (optional)") }, modifier = Modifier.fillMaxWidth(), maxLines = 3)
                }
            },
            confirmButton = {
                Button(onClick = { onReject(app.id, rejectReason); rejectTarget = null; rejectReason = "" }, colors = ButtonDefaults.buttonColors(containerColor = DangerRed, contentColor = WhiteSurface)) { Text("Reject") }
            },
            dismissButton = { TextButton(onClick = { rejectTarget = null; rejectReason = "" }) { Text("Cancel") } },
            containerColor = WhiteSurface
        )
    }
}

@Composable
private fun ApprovalCompletedCard(
    result: ApprovalResult,
    onViewCommunity: () -> Unit,
    onDismiss: () -> Unit
) {
    Card(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
        colors = CardDefaults.cardColors(containerColor = SuccessGreen.copy(alpha = 0.12f)),
        border = androidx.compose.foundation.BorderStroke(1.dp, SuccessGreen)
    ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Filled.CheckCircle, contentDescription = null, tint = SuccessGreen)
                Spacer(Modifier.width(8.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text("Community approved", style = MaterialTheme.typography.titleSmall, color = SuccessGreen)
                    Text(result.communityName, style = MaterialTheme.typography.bodyMedium, color = TextPrimary)
                }
                IconButton(onClick = onDismiss) {
                    Icon(Icons.Filled.Close, contentDescription = "Dismiss approval result", tint = TextSecondary)
                }
            }

            Text(
                when (result.emailStatus) {
                    "SENT" -> "Sign-in code submitted to the email provider. Ask the applicant to check their inbox and spam folder and enter it in Community Head Login."
                    "FAILED" -> "Approved, but the sign-in email could not be sent. Check email delivery settings. The applicant can request a new code from Community Head Login."
                    else -> "Approved. Email delivery was not confirmed. The applicant can request a code from Community Head Login."
                },
                style = MaterialTheme.typography.bodyMedium,
                color = TextPrimary
            )

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = onDismiss) { Text("Done") }
                Button(onClick = onViewCommunity) {
                    Icon(Icons.Filled.Group, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("View Community")
                }
            }
        }
    }
}

@Composable
private fun ApplicationCard(application: HeadApplication, isSaving: Boolean = false, enabled: Boolean = true, onApprove: () -> Unit, onReject: () -> Unit) {
    val statusColor = when (application.status) {
        "PENDING" -> WarningAmber
        "APPROVED" -> SuccessGreen
        "REJECTED" -> DangerRed
        else -> TextSecondary
    }
    CyberCard {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(application.full_name, modifier = Modifier.weight(1f).padding(end = 12.dp), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                Text(application.status, style = MaterialTheme.typography.labelSmall, color = statusColor)
            }
            Text(application.organization, style = MaterialTheme.typography.bodyMedium, color = TextSecondary)
            Text(application.email, style = MaterialTheme.typography.bodySmall, color = TextSecondary)
            Text("Community: ${application.proposed_community_name}", style = MaterialTheme.typography.bodyMedium, color = PrimaryBlue)
            Text(application.reason, style = MaterialTheme.typography.bodyMedium, maxLines = 3)
            if (isSaving) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.padding(vertical = 8.dp)) {
                    CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
                    Text("Saving decision?", style = MaterialTheme.typography.bodyMedium)
                }
            }
            if (application.status == "PENDING") {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        onClick = onApprove,
                        enabled = enabled,
                        colors = ButtonDefaults.buttonColors(containerColor = SuccessGreen, contentColor = WhiteSurface),
                        modifier = Modifier.weight(1f)
                    ) { Icon(Icons.Filled.Check, contentDescription = null, modifier = Modifier.size(16.dp)); Spacer(Modifier.width(4.dp)); Text("Approve") }
                    OutlinedButton(
                        onClick = onReject,
                        enabled = enabled,
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = DangerRed),
                        border = androidx.compose.foundation.BorderStroke(1.dp, DangerRed),
                        modifier = Modifier.weight(1f)
                    ) { Icon(Icons.Filled.Close, contentDescription = null, modifier = Modifier.size(16.dp)); Spacer(Modifier.width(4.dp)); Text("Reject") }
                }
            }
        }
    }
}

// ─────────────────────────────────────────────────────────────────────────────
// Communities Screen
// ─────────────────────────────────────────────────────────────────────────────

@Composable
fun CommunitiesScreen(
    communities: List<Community>,
    isLoading: Boolean,
    onRefresh: () -> Unit = {},
    onSuspend: (String) -> Unit,
    onReactivate: (String) -> Unit,
    onBack: () -> Unit
) {
    var actionTarget by remember { mutableStateOf<Pair<Community, Boolean>?>(null) }

    Box(modifier = Modifier.fillMaxSize().background(AppBackground)) {
        Column {
            CyberTopBar(
                title = "Communities",
                subtitle = "${communities.size} total communities",
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.Filled.ArrowBack, contentDescription = "Back") } },
                actions = {
                    IconButton(onClick = onRefresh, enabled = !isLoading) {
                        Icon(Icons.Filled.Refresh, contentDescription = "Refresh communities", tint = TextPrimary)
                    }
                }
            )
            HorizontalDivider(color = BlueBorder)

            if (isLoading) {
                LoadingState(modifier = Modifier.fillMaxSize())
                return@Column
            }
            if (communities.isEmpty()) {
                EmptyState(
                    icon = Icons.Filled.Security,
                    title = "No communities",
                    message = "No communities have been created yet.",
                    modifier = Modifier.fillMaxSize()
                )
                return@Column
            }

            LazyColumn(
                contentPadding = PaddingValues(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                items(communities, key = { it.id }) { community ->
                    CyberCard {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    community.name,
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    modifier = Modifier.weight(1f)
                                )
                                StatusChip(if (community.status == "ACTIVE") ContentStatus.PUBLISHED else ContentStatus.ARCHIVED)
                            }

                            if (!community.description.isNullOrBlank()) {
                                Text(
                                    community.description,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = TextSecondary,
                                    maxLines = 2
                                )
                            }

                            Surface(
                                shape = RoundedCornerShape(8.dp),
                                color = LightBlue,
                                border = BorderStroke(1.dp, BlueBorder)
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Icon(
                                        Icons.Filled.PeopleAlt,
                                        contentDescription = null,
                                        tint = PrimaryBlue,
                                        modifier = Modifier.size(16.dp)
                                    )
                                    Text(
                                        text = if (community.memberCount == 1) "1 active member" else "${community.memberCount} active members",
                                        style = MaterialTheme.typography.labelMedium,
                                        color = PrimaryBlue,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                }
                            }

                            Spacer(modifier = Modifier.height(2.dp))

                            if (community.status == "ACTIVE") {
                                SecondaryCyberButton(
                                    text = "Suspend",
                                    onClick = { actionTarget = community to true },
                                    leadingIcon = Icons.Filled.PauseCircle
                                )
                            } else {
                                PrimaryCyberButton(
                                    text = "Reactivate",
                                    onClick = { actionTarget = community to false },
                                    leadingIcon = Icons.Filled.PlayCircle
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    actionTarget?.let { (community, isSuspend) ->
        ConfirmationDialog(
            title = if (isSuspend) "Suspend Community" else "Reactivate Community",
            message = if (isSuspend) "Members of ${community.name} will lose access immediately." else "Members of ${community.name} will regain access.",
            confirmText = if (isSuspend) "Suspend" else "Reactivate",
            isDangerous = isSuspend,
            onConfirm = {
                if (isSuspend) onSuspend(community.id) else onReactivate(community.id)
                actionTarget = null
            },
            onDismiss = { actionTarget = null }
        )
    }
}

// ─────────────────────────────────────────────────────────────────────────────
// Audit Logs Screen
// ─────────────────────────────────────────────────────────────────────────────

private data class AuditActionVisual(
    val title: String,
    val icon: androidx.compose.ui.graphics.vector.ImageVector,
    val iconTint: androidx.compose.ui.graphics.Color,
    val containerTint: androidx.compose.ui.graphics.Color
)

private fun resolveAuditVisual(action: String): AuditActionVisual {
    return when (action.uppercase()) {
        "MEMBER_REMOVED" -> AuditActionVisual(
            title = "Member Removed",
            icon = Icons.Outlined.PersonRemove,
            iconTint = DangerRed,
            containerTint = DangerRed.copy(alpha = 0.12f)
        )
        "MEMBER_JOINED" -> AuditActionVisual(
            title = "Member Joined",
            icon = Icons.Filled.PersonAdd,
            iconTint = SuccessGreen,
            containerTint = SuccessGreen.copy(alpha = 0.12f)
        )
        "COMMUNITY_HEAD_APPLICATION_APPROVED", "HEAD_APPLICATION_APPROVED" -> AuditActionVisual(
            title = "Head Application Approved",
            icon = Icons.Filled.CheckCircle,
            iconTint = SuccessGreen,
            containerTint = SuccessGreen.copy(alpha = 0.12f)
        )
        "COMMUNITY_HEAD_APPLICATION_REJECTED", "HEAD_APPLICATION_REJECTED" -> AuditActionVisual(
            title = "Head Application Rejected",
            icon = Icons.Filled.Cancel,
            iconTint = DangerRed,
            containerTint = DangerRed.copy(alpha = 0.12f)
        )
        "HEAD_APPLICATION_SUBMITTED" -> AuditActionVisual(
            title = "Application Submitted",
            icon = Icons.Filled.Description,
            iconTint = PrimaryBlue,
            containerTint = LightBlue
        )
        "UNCLAIMED_HEAD_APPROVAL_REPLACED" -> AuditActionVisual(
            title = "Unused Approval Replaced",
            icon = Icons.Filled.SwapHoriz,
            iconTint = WarningAmber,
            containerTint = WarningAmber.copy(alpha = 0.12f)
        )
        "COMMUNITY_CREATED" -> AuditActionVisual(
            title = "Community Created",
            icon = Icons.Filled.Security,
            iconTint = PrimaryBlue,
            containerTint = LightBlue
        )
        "COMMUNITY_SUSPENDED" -> AuditActionVisual(
            title = "Community Suspended",
            icon = Icons.Filled.PauseCircle,
            iconTint = WarningAmber,
            containerTint = WarningAmber.copy(alpha = 0.12f)
        )
        "COMMUNITY_REACTIVATED" -> AuditActionVisual(
            title = "Community Reactivated",
            icon = Icons.Filled.PlayCircle,
            iconTint = SuccessGreen,
            containerTint = SuccessGreen.copy(alpha = 0.12f)
        )
        "CONTENT_REMOVED" -> AuditActionVisual(
            title = "Content Removed",
            icon = Icons.Filled.Delete,
            iconTint = DangerRed,
            containerTint = DangerRed.copy(alpha = 0.12f)
        )
        "INVITE_CODE_GENERATED" -> AuditActionVisual(
            title = "Invite Code Created",
            icon = Icons.Filled.Key,
            iconTint = PrimaryBlue,
            containerTint = LightBlue
        )
        "INVITE_CODE_REVOKED" -> AuditActionVisual(
            title = "Invite Code Revoked",
            icon = Icons.Filled.KeyOff,
            iconTint = DangerRed,
            containerTint = DangerRed.copy(alpha = 0.12f)
        )
        else -> AuditActionVisual(
            title = action.replace("_", " ").lowercase().split(" ")
                .joinToString(" ") { it.replaceFirstChar { c -> c.uppercase() } },
            icon = Icons.Filled.History,
            iconTint = TextSecondary,
            containerTint = TextSecondary.copy(alpha = 0.12f)
        )
    }
}

@Composable
fun AuditLogsScreen(
    logs: List<AuditLog>,
    isLoading: Boolean,
    onRefresh: () -> Unit = {},
    onBack: () -> Unit
) {
    var selectedCategory by remember { mutableStateOf("All") }
    val categories = listOf("All", "Members", "Applications", "Communities")

    val filteredLogs = remember(logs, selectedCategory) {
        when (selectedCategory) {
            "Members" -> logs.filter { it.action.contains("MEMBER", ignoreCase = true) }
            "Applications" -> logs.filter {
                it.action.contains("APPLICATION", ignoreCase = true) ||
                        it.action.contains("APPROVAL", ignoreCase = true)
            }
            "Communities" -> logs.filter {
                it.action.contains("COMMUNITY", ignoreCase = true) &&
                        !it.action.contains("APPLICATION", ignoreCase = true)
            }
            else -> logs
        }
    }

    Box(modifier = Modifier.fillMaxSize().background(AppBackground)) {
        Column {
            CyberTopBar(
                title = "Audit Logs",
                subtitle = "${logs.size} recorded events",
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.Filled.ArrowBack, contentDescription = "Back") } },
                actions = {
                    IconButton(onClick = onRefresh, enabled = !isLoading) {
                        Icon(Icons.Filled.Refresh, contentDescription = "Refresh audit logs", tint = TextPrimary)
                    }
                }
            )
            HorizontalDivider(color = BlueBorder)

            // Category Filter Chips
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                categories.forEach { category ->
                    val isSelected = selectedCategory == category
                    FilterChip(
                        selected = isSelected,
                        onClick = { selectedCategory = category },
                        label = { Text(category, style = MaterialTheme.typography.labelMedium) },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = PrimaryBlue,
                            selectedLabelColor = WhiteSurface,
                            containerColor = WhiteSurface,
                            labelColor = TextSecondary
                        ),
                        border = FilterChipDefaults.filterChipBorder(
                            enabled = true,
                            selected = isSelected,
                            borderColor = BlueBorder,
                            selectedBorderColor = PrimaryBlue
                        )
                    )
                }
            }

            if (isLoading) {
                LoadingState(modifier = Modifier.fillMaxSize())
                return@Column
            }

            if (filteredLogs.isEmpty()) {
                EmptyState(
                    icon = Icons.Filled.AccessTime,
                    title = if (logs.isEmpty()) "No audit events" else "No matching events",
                    message = if (logs.isEmpty()) "Administrative and moderation actions will appear here." else "No audit events found for category '$selectedCategory'.",
                    modifier = Modifier.fillMaxSize()
                )
                return@Column
            }

            LazyColumn(
                contentPadding = PaddingValues(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                items(filteredLogs, key = { it.id }) { log ->
                    AuditLogCard(log = log)
                }
            }
        }
    }
}

@Composable
private fun AuditLogCard(log: AuditLog) {
    val visual = resolveAuditVisual(log.action)
    val metaObj = log.metadata as? JsonObject

    CyberCard {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            // Header Row: Visual Icon, Title, and Timestamp
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    modifier = Modifier.weight(1f),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(38.dp)
                            .background(visual.containerTint, RoundedCornerShape(10.dp)),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = visual.icon,
                            contentDescription = visual.title,
                            tint = visual.iconTint,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                    Column {
                        Text(
                            text = visual.title,
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = TextPrimary
                        )
                        val formattedDate = log.createdAt.take(16).replace("T", " ")
                        if (formattedDate.isNotBlank()) {
                            Text(
                                text = formattedDate,
                                style = MaterialTheme.typography.labelSmall,
                                color = TextSecondary
                            )
                        }
                    }
                }
            }

            // Community Badge if present
            if (!log.communityName.isNullOrBlank()) {
                Surface(
                    shape = RoundedCornerShape(6.dp),
                    color = LightBlue,
                    border = BorderStroke(1.dp, BlueBorder)
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Icon(Icons.Filled.Security, contentDescription = null, tint = PrimaryBlue, modifier = Modifier.size(13.dp))
                        Text(
                            text = log.communityName,
                            style = MaterialTheme.typography.labelSmall,
                            color = PrimaryBlue,
                            fontWeight = FontWeight.Medium
                        )
                    }
                }
            }

            // Actor Row
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Icon(
                    Icons.Filled.AccountCircle,
                    contentDescription = null,
                    tint = TextSecondary,
                    modifier = Modifier.size(16.dp)
                )
                val actorLabel = when {
                    !log.actorUsername.isNullOrBlank() -> "@${log.actorUsername}"
                    log.actorUserId.isNotBlank() -> "User #${log.actorUserId.take(8)}"
                    else -> "System"
                }
                Text(
                    text = "Actor: $actorLabel",
                    style = MaterialTheme.typography.bodySmall,
                    color = TextSecondary
                )
            }

            // Structured Details / Metadata Section
            when (log.action.uppercase()) {
                "MEMBER_REMOVED" -> {
                    val removedUsername = metaObj?.get("removed_username")?.jsonPrimitive?.contentOrNull
                    val removedUserId = metaObj?.get("removed_user_id")?.jsonPrimitive?.contentOrNull
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(8.dp),
                        color = DangerRed.copy(alpha = 0.08f),
                        border = BorderStroke(1.dp, DangerRed.copy(alpha = 0.25f))
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(Icons.Filled.PersonOff, contentDescription = null, tint = DangerRed, modifier = Modifier.size(16.dp))
                            Text(
                                text = "Removed Member: @${removedUsername ?: removedUserId?.take(8) ?: "Unknown"}",
                                style = MaterialTheme.typography.bodySmall,
                                color = DangerRed,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    }
                }
                "COMMUNITY_HEAD_APPLICATION_REJECTED", "HEAD_APPLICATION_REJECTED" -> {
                    val reason = metaObj?.get("rejection_reason")?.jsonPrimitive?.contentOrNull
                        ?: metaObj?.get("reason")?.jsonPrimitive?.contentOrNull
                    if (!reason.isNullOrBlank()) {
                        Surface(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(8.dp),
                            color = DangerRed.copy(alpha = 0.06f),
                            border = BorderStroke(1.dp, DangerRed.copy(alpha = 0.2f))
                        ) {
                            Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text("Rejection reason:", style = MaterialTheme.typography.labelSmall, color = DangerRed, fontWeight = FontWeight.SemiBold)
                                Text(reason, style = MaterialTheme.typography.bodySmall, color = TextPrimary)
                            }
                        }
                    }
                }
                "UNCLAIMED_HEAD_APPROVAL_REPLACED" -> {
                    val replacementId = metaObj?.get("replacement_application_id")?.jsonPrimitive?.contentOrNull
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(8.dp),
                        color = WarningAmber.copy(alpha = 0.08f),
                        border = BorderStroke(1.dp, WarningAmber.copy(alpha = 0.3f))
                    ) {
                        Text(
                            text = "Unclaimed grant replaced by new application (${replacementId?.take(8) ?: ""})",
                            modifier = Modifier.padding(10.dp),
                            style = MaterialTheme.typography.bodySmall,
                            color = WarningAmber,
                            fontWeight = FontWeight.Medium
                        )
                    }
                }
                else -> {
                    if (metaObj != null && metaObj.isNotEmpty()) {
                        val meaningfulEntries = metaObj.entries.filterNot { (k, _) ->
                            k in listOf("actor_id", "community_id", "user_id", "id")
                        }
                        if (meaningfulEntries.isNotEmpty()) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .background(LightBlue.copy(alpha = 0.5f), RoundedCornerShape(6.dp))
                                    .padding(8.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                meaningfulEntries.forEach { (key, value) ->
                                    val cleanKey = key.replace("_", " ").split(" ")
                                        .joinToString(" ") { it.replaceFirstChar { c -> c.uppercase() } }
                                    val cleanValue = value.jsonPrimitive.contentOrNull ?: value.toString()
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween
                                    ) {
                                        Text("$cleanKey:", style = MaterialTheme.typography.labelSmall, color = TextSecondary)
                                        Text(cleanValue, style = MaterialTheme.typography.labelSmall, color = TextPrimary, fontWeight = FontWeight.Medium)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

// ─────────────────────────────────────────────────────────────────────────────
// Suspended User Screen
// ─────────────────────────────────────────────────────────────────────────────

@Composable
fun SuspendedUserScreen(reason: String?, onSignOut: () -> Unit) {
    Box(modifier = Modifier.fillMaxSize().background(AppBackground), contentAlignment = Alignment.Center) {
        Column(
            modifier = Modifier.padding(32.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            Icon(Icons.Filled.Block, contentDescription = null, tint = DangerRed, modifier = Modifier.size(64.dp))
            Text("Access Restricted", style = MaterialTheme.typography.headlineMedium, color = TextPrimary)
            Text(
                reason ?: "Your access to this community has been restricted. Contact your community head for more information.",
                style = MaterialTheme.typography.bodyMedium,
                color = TextSecondary
            )
            Spacer(Modifier.height(8.dp))
            SecondaryCyberButton(text = "Sign Out", onClick = onSignOut, leadingIcon = Icons.Filled.Logout)
        }
    }
}
