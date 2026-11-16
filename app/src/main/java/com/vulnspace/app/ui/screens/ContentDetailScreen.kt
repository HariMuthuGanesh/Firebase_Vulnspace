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
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vulnspace.app.domain.model.Content
import com.vulnspace.app.ui.components.*
import com.vulnspace.app.ui.theme.*

@Composable
fun ContentDetailScreen(
    content: Content?,
    isLoading: Boolean,
    isBookmarked: Boolean,
    onBookmark: () -> Unit,
    onReport: () -> Unit,
    isHead: Boolean = false,
    canEdit: Boolean = false,
    reminderEnabled: Boolean = false,
    reminderBusy: Boolean = false,
    onNotify: () -> Unit = {},
    error: String? = null,
    onRetry: () -> Unit = {},
    onEdit: () -> Unit = {},
    onRemoveContent: () -> Unit = {},
    onBack: () -> Unit
) {
    val uriHandler = LocalUriHandler.current
    var showOpenLinkDialog by remember { mutableStateOf(false) }
    var showRemoveDialog by remember { mutableStateOf(false) }

    Box(modifier = Modifier.fillMaxSize().background(AppBackground)) {
        Column {
            CyberTopBar(
                title = if (content?.contentType == "EVENT") "Event Details" else "Resource Details",
                navigationIcon = {
                    IconButton(onClick = onBack) { Icon(Icons.Filled.ArrowBack, contentDescription = "Back") }
                },
                actions = {
                    if (content != null) {
                        IconButton(onClick = onBookmark) {
                            Icon(
                                if (isBookmarked) Icons.Filled.Bookmark else Icons.Filled.BookmarkBorder,
                                contentDescription = "Bookmark",
                                tint = if (isBookmarked) PrimaryBlue else TextSecondary
                            )
                        }
                        IconButton(onClick = onReport) {
                            Icon(Icons.Filled.Flag, contentDescription = "Report", tint = TextSecondary)
                        }
                    }
                }
            )
            HorizontalDivider(color = BlueBorder)

            if (isLoading) {
                LoadingState(modifier = Modifier.fillMaxSize())
                return@Column
            }
            if (content == null) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center
                ) {
                    Icon(
                        Icons.Filled.Info,
                        contentDescription = null,
                        tint = PrimaryBlue,
                        modifier = Modifier.size(52.dp)
                    )
                    Spacer(Modifier.height(16.dp))
                    Text(
                        text = "Content Unavailable",
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                        color = TextPrimary
                    )
                    Spacer(Modifier.height(8.dp))
                    Text(
                        text = error ?: "This content is no longer available or was removed from the community.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = TextSecondary,
                        textAlign = androidx.compose.ui.text.style.TextAlign.Center
                    )
                    Spacer(Modifier.height(24.dp))
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        SecondaryCyberButton(
                            text = "Back to Alerts",
                            onClick = onBack
                        )
                        PrimaryCyberButton(
                            text = "Try Again",
                            onClick = onRetry
                        )
                    }
                }
                return@Column
            }

            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                if (error != null) Text(error, color = MaterialTheme.colorScheme.error)
                // Header card
                CyberCard {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        val category = try { ContentCategory.valueOf(content.category) } catch (_: Exception) { ContentCategory.OTHER_RESOURCE }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            CategoryChip(category)
                            SafetyBadge(content.safetyStatus ?: "UNKNOWN")
                        }
                        Text(content.title, style = MaterialTheme.typography.titleLarge, color = TextPrimary)
                        if (content.description != null) {
                            Text(content.description, style = MaterialTheme.typography.bodyMedium)
                        }
                    }
                }

                // Event-specific details
                if (content.contentType == "EVENT") {
                    CyberCard {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            DetailRow(Icons.Filled.Business, "Organizer", content.organizer ?: "Unknown")
                            if (content.registrationDeadline != null) {
                                DetailRow(Icons.Filled.Schedule, "Registration Deadline", content.registrationDeadline)
                                if (content.daysLeft != null) DeadlineBadge(content.daysLeft)
                            }
                            if (content.startDate != null) DetailRow(Icons.Filled.CalendarToday, "Start Date", content.startDate)
                            if (content.endDate != null) DetailRow(Icons.Filled.CalendarViewWeek, "End Date", content.endDate)
                            content.mode?.let { mode -> DetailRow(Icons.Filled.Videocam, "Mode", mode) }
                            if (content.location != null) DetailRow(Icons.Filled.LocationOn, "Location", content.location)
                        }
                    }
                }

                // Source info
                CyberCard {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (content.sourceDomain != null) {
                            DetailRow(Icons.Filled.Link, "Source", content.sourceDomain)
                        }
                        if (content.tags.isNotEmpty()) {
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
                                content.tags.forEach { tag ->
                                    Box(
                                        modifier = Modifier
                                            .background(LightBlue, androidx.compose.foundation.shape.RoundedCornerShape(4.dp))
                                            .padding(horizontal = 8.dp, vertical = 3.dp)
                                    ) {
                                        Text("#$tag", style = MaterialTheme.typography.labelSmall, color = PrimaryBlue)
                                    }
                                }
                            }
                        }
                        if (content.submittedByUsername != null) {
                            DetailRow(Icons.Filled.Person, "Submitted by", "@${content.submittedByUsername}")
                        }
                    }
                }

                if (content.contentType == "EVENT") {
                    com.vulnspace.app.notifications.NotificationAccess()
                    SecondaryCyberButton(
                        text = if (reminderEnabled) "Turn off reminder" else "Notify me",
                        onClick = onNotify,
                        enabled = !reminderBusy && (reminderEnabled || listOf(content.registrationDeadline, content.startDate).any { date ->
                            !date.isNullOrBlank() && !com.vulnspace.app.domain.model.ContentDates.isPast(date)
                        }),
                        modifier = Modifier.fillMaxWidth(),
                        leadingIcon = Icons.Default.Notifications
                    )
                    if (content.registrationDeadline.isNullOrBlank() && content.startDate.isNullOrBlank()) {
                        Text("No dates configured for this event", style = MaterialTheme.typography.bodySmall, color = TextSecondary)
                    } else if (reminderEnabled) {
                        Text("Reminder enabled", style = MaterialTheme.typography.bodySmall, color = PrimaryBlue)
                    }
                }
                // Open link button
                if (content.sourceUrl.isNotBlank()) {
                    PrimaryCyberButton(
                        text = "Open Original Link",
                        onClick = { showOpenLinkDialog = true },
                        modifier = Modifier.fillMaxWidth(),
                        leadingIcon = Icons.Filled.OpenInBrowser
                    )
                }

                if (canEdit) {
                    SecondaryCyberButton(text = "Edit content", onClick = onEdit, modifier = Modifier.fillMaxWidth(), leadingIcon = Icons.Default.Edit)
                    Spacer(Modifier.height(4.dp))
                    OutlinedButton(
                        onClick = { showRemoveDialog = true },
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = DangerRed),
                        border = androidx.compose.foundation.BorderStroke(1.dp, DangerRed),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(Icons.Filled.Delete, contentDescription = null, tint = DangerRed)
                        Spacer(Modifier.width(8.dp))
                        Text("Remove from Community")
                    }
                }
            }
        }
    }

    if (showOpenLinkDialog) {
        ConfirmationDialog(
            title = "Open External Link",
            message = "You are about to open:\n${content?.sourceDomain ?: content?.sourceUrl}\n\nThis will open in your browser.",
            confirmText = "Open",
            cancelText = "Cancel",
            isDangerous = false,
            onConfirm = {
                showOpenLinkDialog = false
                content?.sourceUrl?.let { uriHandler.openUri(it) }
            },
            onDismiss = { showOpenLinkDialog = false }
        )
    }

    if (showRemoveDialog) {
        ConfirmationDialog(
            title = "Remove Content",
            message = "Are you sure you want to remove \"${content?.title}\" from the community feed?",
            confirmText = "Remove",
            cancelText = "Cancel",
            isDangerous = true,
            onConfirm = {
                showRemoveDialog = false
                onRemoveContent()
            },
            onDismiss = { showRemoveDialog = false }
        )
    }
}

@Composable
private fun DetailRow(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, value: String) {
    Row(verticalAlignment = Alignment.Top, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Icon(icon, contentDescription = label, tint = PrimaryBlue, modifier = Modifier.size(18.dp))
        Column {
            Text(label, style = MaterialTheme.typography.labelSmall, color = TextSecondary)
            Text(value, style = MaterialTheme.typography.bodyMedium, color = TextPrimary, overflow = TextOverflow.Ellipsis)
        }
    }
}
