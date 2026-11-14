package com.vulnspace.app.ui.screens

import android.content.Intent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.vulnspace.app.domain.model.InviteLink
import com.vulnspace.app.domain.model.Member
import com.vulnspace.app.ui.components.*
import com.vulnspace.app.ui.theme.*

// ─────────────────────────────────────────────────────────────────────────────
// Head Console Hub (tabbed entry screen)
// ─────────────────────────────────────────────────────────────────────────────

@Composable
fun HeadConsoleScreen(
    communityName: String,
    onInviteCodesClick: () -> Unit,
    onMembersClick: () -> Unit,
    onContentClick: () -> Unit,
    onBack: () -> Unit
) {
    Box(modifier = Modifier.fillMaxSize().background(AppBackground)) {
        Column {
            CyberTopBar(title = "Head Console", subtitle = communityName,
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.Filled.ArrowBack, contentDescription = "Back") } })
            HorizontalDivider(color = BlueBorder)

            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                ConsoleMenuCard(
                    icon = Icons.Filled.Key,
                    title = "Invite Codes",
                    description = "Generate, revoke, and share invite codes for your community.",
                    onClick = onInviteCodesClick
                )
                ConsoleMenuCard(
                    icon = Icons.Filled.Group,
                    title = "Members",
                    description = "View, search, and manage active community members.",
                    onClick = onMembersClick
                )
                ConsoleMenuCard(
                    icon = Icons.Filled.ManageSearch,
                    title = "Content",
                    description = "Review, archive, or remove content submitted by members.",
                    onClick = onContentClick
                )
            }
        }
    }
}

@Composable
private fun ConsoleMenuCard(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    title: String,
    description: String,
    onClick: () -> Unit
) {
    CyberCard(onClick = onClick) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            Box(
                modifier = Modifier
                    .size(48.dp)
                    .background(LightBlue, RoundedCornerShape(12.dp)),
                contentAlignment = Alignment.Center
            ) {
                Icon(icon, contentDescription = title, tint = PrimaryBlue, modifier = Modifier.size(24.dp))
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.titleMedium)
                Text(description, style = MaterialTheme.typography.bodyMedium)
            }
            Icon(Icons.Filled.ChevronRight, contentDescription = null, tint = TextSecondary)
        }
    }
}

// ─────────────────────────────────────────────────────────────────────────────
// Invite Code Management
// ─────────────────────────────────────────────────────────────────────────────

@Composable
fun InviteCodeManagementScreen(
    codes: List<InviteLink>,
    isLoading: Boolean,
    errorMessage: String? = null,
    onGenerateCode: () -> Unit,
    onRevokeCode: (String) -> Unit,
    onRefresh: () -> Unit = {},
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val clipboardManager = androidx.compose.ui.platform.LocalClipboardManager.current
    var codeToRevoke by remember { mutableStateOf<InviteLink?>(null) }

    Box(modifier = Modifier.fillMaxSize().background(AppBackground)) {
        Column {
            CyberTopBar(
                title = "Invite Codes",
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.Filled.ArrowBack, contentDescription = "Back") } },
                actions = {
                    IconButton(onClick = onRefresh) {
                        Icon(Icons.Filled.Refresh, contentDescription = "Refresh codes")
                    }
                    IconButton(onClick = onGenerateCode) {
                        Icon(Icons.Filled.Add, contentDescription = "Generate code")
                    }
                }
            )
            HorizontalDivider(color = BlueBorder)

            if (errorMessage != null) {
                Surface(color = DangerRed.copy(alpha = 0.12f)) {
                    Text(
                        text = errorMessage,
                        color = DangerRed,
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp)
                    )
                }
            }

            LazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (isLoading) { item { LoadingState() }; return@LazyColumn }
                if (codes.isEmpty()) {
                    item {
                        EmptyState(
                            icon = Icons.Filled.VpnKey,
                            title = "No invite codes",
                            message = "Tap + to generate a code you can share with prospective members.",
                            action = "Generate Code" to onGenerateCode
                        )
                    }
                    return@LazyColumn
                }
                items(codes, key = { it.id }) { code ->
                    InviteCodeCard(
                        code = code,
                        onCopy = {
                            clipboardManager.setText(androidx.compose.ui.text.AnnotatedString(code.tokenHash))
                            android.widget.Toast.makeText(context, "Invite code copied to clipboard", android.widget.Toast.LENGTH_SHORT).show()
                        },
                        onShare = {
                            val shareIntent = Intent().apply {
                                action = Intent.ACTION_SEND
                                putExtra(Intent.EXTRA_TEXT, "Join my VulnSpace community with code: ${code.tokenHash}")
                                type = "text/plain"
                            }
                            context.startActivity(Intent.createChooser(shareIntent, "Share Invite Code"))
                        },
                        onRevoke = { codeToRevoke = code }
                    )
                }
            }
        }
    }

    codeToRevoke?.let { code ->
        ConfirmationDialog(
            title = "Revoke Code",
            message = "The code ${code.tokenHash} will be deactivated. Members cannot use it to join after revocation.",
            confirmText = "Revoke",
            isDangerous = true,
            onConfirm = { onRevokeCode(code.id); codeToRevoke = null },
            onDismiss = { codeToRevoke = null }
        )
    }
}

@Composable
private fun InviteCodeCard(
    code: InviteLink,
    onCopy: () -> Unit,
    onShare: () -> Unit,
    onRevoke: () -> Unit
) {
    val isActive = code.isActive
    CyberCard {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = code.tokenHash,
                    style = MaterialTheme.typography.titleLarge.copy(
                        fontFamily = FontFamily.Monospace,
                        fontWeight = FontWeight.Bold
                    ),
                    color = if (isActive) PrimaryBlue else TextDisabled
                )

                val (statusLabel, statusBg, statusColor) = when {
                    code.revokedAt != null -> Triple("REVOKED", DangerBackground, DangerRed)
                    code.maxUses != null && code.usedCount >= code.maxUses -> Triple("EXHAUSTED", WarningBackground, WarningAmber)
                    isActive -> Triple("ACTIVE", SuccessBackground, SuccessGreen)
                    else -> Triple("ARCHIVED", MutedGrayBg, MutedGray)
                }
                Box(
                    modifier = Modifier
                        .background(statusBg, RoundedCornerShape(4.dp))
                        .padding(horizontal = 8.dp, vertical = 3.dp)
                ) {
                    Text(
                        text = statusLabel,
                        style = MaterialTheme.typography.labelSmall,
                        color = statusColor,
                        fontWeight = FontWeight.Bold
                    )
                }
            }

            val memberCountText = when {
                code.maxUses != null -> "${code.usedCount} of ${code.maxUses} members joined"
                code.usedCount == 1 -> "1 member joined"
                else -> "${code.usedCount} members joined"
            }
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Icon(
                    Icons.Filled.PeopleAlt,
                    contentDescription = null,
                    tint = TextSecondary,
                    modifier = Modifier.size(16.dp)
                )
                Text(
                    text = memberCountText,
                    style = MaterialTheme.typography.bodyMedium,
                    color = TextSecondary
                )
                if (code.expiresAt != null) {
                    Spacer(Modifier.width(8.dp))
                    Icon(
                        Icons.Filled.Schedule,
                        contentDescription = null,
                        tint = TextSecondary,
                        modifier = Modifier.size(14.dp)
                    )
                    Text(
                        text = "Expires ${code.expiresAt}",
                        style = MaterialTheme.typography.bodySmall,
                        color = TextSecondary
                    )
                }
            }

            if (isActive) {
                Spacer(Modifier.height(4.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedButton(
                        onClick = onCopy,
                        modifier = Modifier.weight(1f).height(40.dp),
                        shape = RoundedCornerShape(8.dp),
                        contentPadding = PaddingValues(horizontal = 4.dp),
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = PrimaryBlue),
                        border = androidx.compose.foundation.BorderStroke(1.dp, BlueBorder)
                    ) {
                        Icon(Icons.Filled.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Copy", maxLines = 1, style = MaterialTheme.typography.labelMedium)
                    }

                    OutlinedButton(
                        onClick = onShare,
                        modifier = Modifier.weight(1f).height(40.dp),
                        shape = RoundedCornerShape(8.dp),
                        contentPadding = PaddingValues(horizontal = 4.dp),
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = PrimaryBlue),
                        border = androidx.compose.foundation.BorderStroke(1.dp, BlueBorder)
                    ) {
                        Icon(Icons.Filled.Share, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Share", maxLines = 1, style = MaterialTheme.typography.labelMedium)
                    }

                    OutlinedButton(
                        onClick = onRevoke,
                        modifier = Modifier.weight(1f).height(40.dp),
                        shape = RoundedCornerShape(8.dp),
                        contentPadding = PaddingValues(horizontal = 4.dp),
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = DangerRed),
                        border = androidx.compose.foundation.BorderStroke(1.dp, DangerRed)
                    ) {
                        Icon(Icons.Filled.Block, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Revoke", maxLines = 1, style = MaterialTheme.typography.labelMedium)
                    }
                }
            }
        }
    }
}

// ─────────────────────────────────────────────────────────────────────────────
// Member Management
// ─────────────────────────────────────────────────────────────────────────────

@Composable
fun MemberManagementScreen(
    members: List<Member>,
    isLoading: Boolean,
    searchQuery: String,
    errorMessage: String? = null,
    onSearch: (String) -> Unit,
    onRemoveMember: (String) -> Unit,
    onRefresh: () -> Unit = {},
    totalCount: Int = members.size,
    onBack: () -> Unit
) {
    var memberToRemove by remember { mutableStateOf<Member?>(null) }

    Box(modifier = Modifier.fillMaxSize().background(AppBackground)) {
        Column {
            CyberTopBar(
                title = "Members",
                subtitle = if (isLoading) "Loading members"
                    else if (errorMessage != null && members.isEmpty()) "Could not load members"
                    else if (searchQuery.isNotBlank()) "${members.size} of $totalCount active"
                    else "$totalCount active",
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.Filled.ArrowBack, contentDescription = "Back") } },
                actions = {
                    IconButton(onClick = onRefresh, enabled = !isLoading) {
                        Icon(Icons.Filled.Refresh, contentDescription = "Refresh members")
                    }
                }
            )
            HorizontalDivider(color = BlueBorder)

            if (errorMessage != null) {
                Surface(color = DangerRed.copy(alpha = 0.12f)) {
                    Text(
                        text = errorMessage,
                        color = DangerRed,
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp)
                    )
                }
            }

            LazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                item {
                    OutlinedTextField(
                        value = searchQuery,
                        onValueChange = onSearch,
                        modifier = Modifier.fillMaxWidth(),
                        placeholder = { Text("Search members", color = TextDisabled) },
                        trailingIcon = if (searchQuery.isNotEmpty()) {
                            { IconButton(onClick = { onSearch("") }) { Icon(Icons.Filled.Clear, contentDescription = "Clear search") } }
                        } else null,
                        leadingIcon = { Icon(Icons.Filled.Search, contentDescription = "Search", tint = TextSecondary) },
                        singleLine = true,
                        colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = PrimaryBlue, unfocusedBorderColor = BlueBorder, focusedContainerColor = WhiteSurface, unfocusedContainerColor = WhiteSurface),
                        shape = RoundedCornerShape(10.dp)
                    )
                    Spacer(Modifier.height(8.dp))
                }
                if (isLoading) { item { LoadingState() }; return@LazyColumn }
                if (members.isEmpty()) {
                    if (errorMessage == null) {
                        item { EmptyState(icon = Icons.Filled.People, title = "No members found",
                            message = if (searchQuery.isNotBlank()) "No members match your search."
                                else "Members will appear here when they join a community.") }
                    }
                    return@LazyColumn
                }
                items(members, key = { it.id }) { member ->
                    CyberCard {
                        Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            Box(modifier = Modifier.size(40.dp).background(LightBlue, RoundedCornerShape(10.dp)), contentAlignment = Alignment.Center) {
                                Text(member.username.take(2).uppercase(), style = MaterialTheme.typography.titleMedium, color = PrimaryBlue, fontWeight = FontWeight.Bold)
                            }
                            Column(modifier = Modifier.weight(1f)) {
                                Text("@${member.username}", style = MaterialTheme.typography.titleMedium)
                                Text(
                                    if (member.role == "COMMUNITY_HEAD" || member.role == "HEAD") "Head · Joined ${member.joinedAt.take(10)}"
                                    else "Joined ${member.joinedAt.take(10)}",
                                    style = MaterialTheme.typography.labelSmall
                                )
                            }
                            if (member.role != "COMMUNITY_HEAD" && member.role != "HEAD") {
                                IconButton(onClick = { memberToRemove = member }) {
                                    Icon(Icons.Filled.PersonRemove, contentDescription = "Remove member", tint = DangerRed)
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    memberToRemove?.let { member ->
        ConfirmationDialog(
            title = "Remove Member",
            message = "Remove @${member.username}? Their content stays, but they cannot rejoin with an invite code.",
            confirmText = "Remove",
            isDangerous = true,
            onConfirm = { onRemoveMember(member.id); memberToRemove = null },
            onDismiss = { memberToRemove = null }
        )
    }
}
