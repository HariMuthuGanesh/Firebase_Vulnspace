package com.vulnspace.app.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.*
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.ClipboardManager
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.vulnspace.app.presentation.viewmodel.*
import com.vulnspace.app.ui.components.*
import com.vulnspace.app.ui.theme.*

@Composable
fun SubmitUrlScreen(
    state: SubmitUrlUiState,
    onUrlChange: (String) -> Unit,
    onSubmit: () -> Unit,
    onManual: () -> Unit,
    onConfirmPublish: () -> Unit,
    onReset: () -> Unit,
    onMetadataChange: (ExtractedMetadata) -> Unit,
    onToggleInferenceSource: () -> Unit = {},
    onBack: () -> Unit
) {
    val clipboard: ClipboardManager = LocalClipboardManager.current
    val isAnalyzing = state.step != SubmitStep.IDLE && state.step != SubmitStep.READY
        && state.step != SubmitStep.FAILED && state.step != SubmitStep.BLOCKED && state.step != SubmitStep.NEEDS_REVIEW

    BackHandler(enabled = state.manual && !state.editing) {
        onReset()
    }

    Box(modifier = Modifier.fillMaxSize().background(AppBackground)) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
        ) {
            CyberTopBar(
                title = "Submit URL",
                subtitle = "Paste a link: we handle the rest",
                navigationIcon = {
                    IconButton(onClick = {
                        if (state.manual && !state.editing) {
                            onReset()
                        } else {
                            onBack()
                        }
                    }) {
                        Icon(Icons.Filled.ArrowBack, contentDescription = "Back")
                    }
                }
            )
            HorizontalDivider(color = BlueBorder)

            Column(modifier = Modifier.padding(16.dp)) {
                // Persistent Hybrid AI Engine status card (tap anytime to switch badge mode)
                InferenceSourceBadge(
                    source = state.inferenceSource,
                    onToggle = onToggleInferenceSource
                )
                Spacer(Modifier.height(14.dp))

                if (state.step == SubmitStep.IDLE || state.step == SubmitStep.FAILED) {
                    SecondaryCyberButton(text = "Add manually", onClick = onManual, modifier = Modifier.fillMaxWidth(), leadingIcon = Icons.Default.Edit)
                    Spacer(Modifier.height(16.dp))
                }
                // URL input
                OutlinedCyberTextField(
                    value = state.url,
                    onValueChange = onUrlChange,
                    label = if (state.manual) "Source URL (optional)" else "Link URL",
                    placeholder = "https://ctftime.org/event/...",
                    leadingIcon = Icons.Filled.Link,
                    trailingContent = {
                        IconButton(onClick = {
                            val text = clipboard.getText()?.text ?: ""
                            if (text.isNotBlank()) onUrlChange(text)
                        }) {
                            Icon(Icons.Filled.ContentPaste, contentDescription = "Paste", tint = PrimaryBlue)
                        }
                    },
                    keyboardType = KeyboardType.Uri,
                    isError = state.errorMessage != null,
                    errorMessage = state.errorMessage,
                    enabled = !isAnalyzing
                )

                Spacer(Modifier.height(12.dp))

                // Analysis progress
                if (isAnalyzing) {
                    AnalysisProgressCard()
                    Spacer(Modifier.height(16.dp))
                }

                // Blocked result
                if (state.step == SubmitStep.BLOCKED) {
                    BlockedUrlCard(onReset)
                } else if ((state.step == SubmitStep.READY || state.step == SubmitStep.NEEDS_REVIEW) && state.metadata != null) {
                    MetadataPreviewCard(
                        metadata = state.metadata,
                        inferenceSource = state.inferenceSource,
                        onToggleInferenceSource = onToggleInferenceSource,
                        onMetadataChange = onMetadataChange
                    )
                    Spacer(Modifier.height(16.dp))
                    PrimaryCyberButton(
                        text = if (state.editing) "Save changes" else "Publish to community",
                        onClick = onConfirmPublish,
                        modifier = Modifier.fillMaxWidth(),
                        isLoading = state.isPublishing,
                        enabled = !state.isPublishing,
                        leadingIcon = Icons.Filled.Publish
                    )
                    Spacer(Modifier.height(8.dp))
                    SecondaryCyberButton(text = "Submit another link", onClick = onReset, modifier = Modifier.fillMaxWidth())
                } else if (!isAnalyzing) {
                    PrimaryCyberButton(
                        text = "Analyze Link",
                        onClick = onSubmit,
                        modifier = Modifier.fillMaxWidth(),
                        enabled = state.isUrlValid,
                        leadingIcon = Icons.Filled.Search
                    )
                }
            }
        }
    }
}

@Composable
private fun AnalysisProgressCard() {
    CyberCard {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
            Text("Analyzing link?", style = MaterialTheme.typography.titleMedium)
        }
    }
}

@Composable
private fun BlockedUrlCard(onReset: () -> Unit) {
    CyberCard {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Icon(Icons.Filled.Block, contentDescription = null, tint = DangerRed, modifier = Modifier.size(40.dp))
            Spacer(Modifier.height(12.dp))
            Text("Link cannot be published", style = MaterialTheme.typography.titleMedium, color = DangerRed)
            Spacer(Modifier.height(8.dp))
            Text(
                "This link has been flagged as potentially unsafe and cannot be shared in your community. " +
                "If you believe this is incorrect, you can report the issue.",
                style = MaterialTheme.typography.bodyMedium
            )
            Spacer(Modifier.height(16.dp))
            SecondaryCyberButton(text = "Try a different link", onClick = onReset, modifier = Modifier.fillMaxWidth())
        }
    }
}

@Composable
private fun MetadataPreviewCard(
    metadata: ExtractedMetadata,
    inferenceSource: String,
    onToggleInferenceSource: () -> Unit,
    onMetadataChange: (ExtractedMetadata) -> Unit
) {
    CyberCard {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            InferenceSourceBadge(source = inferenceSource, onToggle = onToggleInferenceSource)

            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Icon(Icons.Filled.CheckCircle, contentDescription = null, tint = SuccessGreen, modifier = Modifier.size(20.dp))
                Text("Content extracted: review & edit", style = MaterialTheme.typography.titleMedium)
            }
            when (inferenceSource) {
                "ON_DEVICE" -> {
                    Surface(
                        shape = RoundedCornerShape(6.dp),
                        color = SuccessGreen.copy(alpha = 0.12f),
                        border = BorderStroke(1.dp, SuccessGreen)
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Icon(Icons.Filled.Bolt, contentDescription = null, tint = SuccessGreen, modifier = Modifier.size(16.dp))
                            Text(
                                "⚡ Analyzed On-Device with Gemini Nano (Private & Offline)",
                                style = MaterialTheme.typography.labelMedium,
                                color = SuccessGreen
                            )
                        }
                    }
                }
                "IN_CLOUD" -> {
                    Surface(
                        shape = RoundedCornerShape(6.dp),
                        color = PrimaryBlue.copy(alpha = 0.12f),
                        border = BorderStroke(1.dp, PrimaryBlue)
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Icon(Icons.Filled.Cloud, contentDescription = null, tint = PrimaryBlue, modifier = Modifier.size(16.dp))
                            Text(
                                "☁️ Cloud Fallback Active (Gemini Flash)",
                                style = MaterialTheme.typography.labelMedium,
                                color = PrimaryBlue
                            )
                        }
                    }
                }
            }
            if (metadata.safetyStatus.isNotBlank()) {
                SafetyBadge(metadata.safetyStatus)
            }
            OutlinedCyberTextField(
                value = metadata.title,
                onValueChange = { onMetadataChange(metadata.copy(title = it)) },
                label = "Title *",
                leadingIcon = Icons.Filled.Title,
                singleLine = false, maxLines = 3
            )
            OutlinedCyberTextField(
                value = metadata.description,
                onValueChange = { onMetadataChange(metadata.copy(description = it)) },
                label = "Description",
                singleLine = false,
                maxLines = 4
            )
            var categoryMenu by remember { mutableStateOf(false) }
            Box {
                OutlinedButton(onClick = { categoryMenu = true }, modifier = Modifier.fillMaxWidth()) {
                    Text(metadata.category.ifBlank { "Choose category *" }.replace('_', ' '))
                }
                DropdownMenu(expanded = categoryMenu, onDismissRequest = { categoryMenu = false }) {
                    ContentCategory.entries.forEach { category ->
                        DropdownMenuItem(text = { Text(category.name.replace('_', ' ')) }, onClick = {
                            onMetadataChange(metadata.copy(category = category.name)); categoryMenu = false
                        })
                    }
                }
            }
            OutlinedCyberTextField(value = metadata.tags, onValueChange = { onMetadataChange(metadata.copy(tags = it)) }, label = "Tags (comma-separated)")
            OutlinedCyberTextField(
                value = metadata.organizer,
                onValueChange = { onMetadataChange(metadata.copy(organizer = it)) },
                label = "Organizer",
                leadingIcon = Icons.Filled.Business
            )
            if (metadata.category in listOf("CTF", "HACKATHON", "INTERNSHIP", "CONFERENCE", "WORKSHOP")) {
                DateTimeField(value = metadata.registrationDeadline, onChange = { onMetadataChange(metadata.copy(registrationDeadline = it)) }, label = "Registration deadline")
                DateTimeField(value = metadata.startDate, onChange = { onMetadataChange(metadata.copy(startDate = it)) }, label = "Starts")
                DateTimeField(value = metadata.endDate, onChange = { onMetadataChange(metadata.copy(endDate = it)) }, label = "Ends")
            }

        }
    }
}

@Composable
private fun DateTimeField(value: String, onChange: (String) -> Unit, label: String) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val calendar = java.util.Calendar.getInstance()
    if (value.isNotBlank()) runCatching {
        val format = java.text.SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss", java.util.Locale.US)
        format.timeZone = java.util.TimeZone.getTimeZone("UTC")
        calendar.time = format.parse(value.take(19))!!
    }
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(label, style = MaterialTheme.typography.labelMedium)
        Row(verticalAlignment = Alignment.CenterVertically) {
            OutlinedButton(modifier = Modifier.weight(1f), onClick = {
                android.app.DatePickerDialog(context, { _, year, month, day ->
                    calendar.set(java.util.Calendar.YEAR, year); calendar.set(java.util.Calendar.MONTH, month); calendar.set(java.util.Calendar.DAY_OF_MONTH, day)
                    android.app.TimePickerDialog(context, { _, hour, minute ->
                        calendar.set(java.util.Calendar.HOUR_OF_DAY, hour); calendar.set(java.util.Calendar.MINUTE, minute)
                        calendar.set(java.util.Calendar.SECOND, 0); calendar.set(java.util.Calendar.MILLISECOND, 0)
                        val format = java.text.SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", java.util.Locale.US)
                        format.timeZone = java.util.TimeZone.getTimeZone("UTC"); onChange(format.format(calendar.time))
                    }, calendar.get(java.util.Calendar.HOUR_OF_DAY), calendar.get(java.util.Calendar.MINUTE), false).show()
                }, calendar.get(java.util.Calendar.YEAR), calendar.get(java.util.Calendar.MONTH), calendar.get(java.util.Calendar.DAY_OF_MONTH)).show()
            }) {
                Icon(Icons.Default.CalendarMonth, null); Spacer(Modifier.width(8.dp))
                Text(if (value.isBlank()) "Set date and time" else java.text.SimpleDateFormat("d MMM yyyy, h:mm a", java.util.Locale.getDefault()).format(calendar.time))
            }
            if (value.isNotBlank()) IconButton(onClick = { onChange("") }) { Icon(Icons.Default.Close, contentDescription = "Clear $label") }
        }
    }
}

@Composable
fun InferenceSourceBadge(
    source: String,
    onToggle: (() -> Unit)? = null
) {
    val config = when (source) {
        "ON_DEVICE" -> BadgeConfig(
            background = SuccessBackground,
            border = SuccessGreen,
            text = SuccessGreen,
            label = "Analyzed On-Device with Gemini Nano (Private & Offline)",
            icon = Icons.Filled.Bolt
        )
        "IN_CLOUD" -> BadgeConfig(
            background = LightBlue,
            border = PrimaryBlue,
            text = PrimaryBlue,
            label = "Cloud Fallback Active (Firebase AI Logic)",
            icon = Icons.Filled.Cloud
        )
        else -> BadgeConfig(
            background = WarningBackground,
            border = WarningAmber,
            text = WarningAmber,
            label = "Local Triage Active",
            icon = Icons.Filled.Security
        )
    }

    Surface(
        color = config.background,
        shape = RoundedCornerShape(8.dp),
        border = BorderStroke(1.dp, config.border),
        modifier = Modifier
            .fillMaxWidth()
            .then(if (onToggle != null) Modifier.clickable { onToggle() } else Modifier)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Icon(
                imageVector = config.icon,
                contentDescription = null,
                tint = config.text,
                modifier = Modifier.size(18.dp)
            )
            Text(
                text = config.label,
                color = config.text,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold,
                modifier = Modifier.weight(1f)
            )
            if (onToggle != null) {
                Icon(
                    imageVector = Icons.Filled.SwapHoriz,
                    contentDescription = "Toggle mode",
                    tint = config.text,
                    modifier = Modifier.size(18.dp)
                )
            }
        }
    }
}

private data class BadgeConfig(
    val background: androidx.compose.ui.graphics.Color,
    val border: androidx.compose.ui.graphics.Color,
    val text: androidx.compose.ui.graphics.Color,
    val label: String,
    val icon: androidx.compose.ui.graphics.vector.ImageVector
)

