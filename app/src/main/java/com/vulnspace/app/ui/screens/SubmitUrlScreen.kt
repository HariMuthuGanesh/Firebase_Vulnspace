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
import com.vulnspace.app.data.ai.ExtractionQuality
import com.vulnspace.app.data.ai.ExtractionSource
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
    onPauseAnalysis: () -> Unit = {},
    onBack: () -> Unit
) {
    val owner = androidx.lifecycle.compose.LocalLifecycleOwner.current
    val pause by rememberUpdatedState(onPauseAnalysis)
    DisposableEffect(owner) {
        val observer = androidx.lifecycle.LifecycleEventObserver { _, event ->
            if (event == androidx.lifecycle.Lifecycle.Event.ON_STOP) pause()
        }
        owner.lifecycle.addObserver(observer)
        onDispose { owner.lifecycle.removeObserver(observer); pause() }
    }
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
                    enabled = !isAnalyzing && !state.isPublishing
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
                        extractionQuality = state.extractionQuality,
                        infoMessage = state.infoMessage,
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
                        text = if (state.step == SubmitStep.FAILED) "Retry extraction" else "Analyze Link",
                        onClick = onSubmit,
                        modifier = Modifier.fillMaxWidth(),
                        enabled = state.isUrlValid,
                        leadingIcon = Icons.Filled.Search
                    )
                    Spacer(Modifier.height(8.dp))
                    SecondaryCyberButton(text = "Add manually", onClick = onManual, modifier = Modifier.fillMaxWidth(), leadingIcon = Icons.Default.Edit)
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
            Text("Analyzing link", style = MaterialTheme.typography.titleMedium)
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
            Spacer(Modifier.height(16.dp))
            SecondaryCyberButton(text = "Try a different link", onClick = onReset, modifier = Modifier.fillMaxWidth())
        }
    }
}

@Composable
private fun MetadataPreviewCard(
    metadata: ExtractedMetadata,
    inferenceSource: ExtractionSource?,
    extractionQuality: ExtractionQuality? = null,
    infoMessage: String? = null,
    onMetadataChange: (ExtractedMetadata) -> Unit
) {
    CyberCard {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (inferenceSource != null) InferenceSourceBadge(inferenceSource)
                if (extractionQuality != null) ExtractionQualityBadge(extractionQuality)
            }

            if (!infoMessage.isNullOrBlank()) {
                Surface(
                    color = LightBlue.copy(alpha = 0.4f),
                    shape = RoundedCornerShape(8.dp),
                    border = BorderStroke(1.dp, BlueBorder),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(10.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.Top
                    ) {
                        Icon(Icons.Filled.Info, contentDescription = null, tint = PrimaryBlue, modifier = Modifier.size(18.dp))
                        Text(infoMessage, style = MaterialTheme.typography.bodySmall, color = TextPrimary)
                    }
                }
            }

            if (metadata.evidence.isNotBlank() || metadata.supplementarySourceUrl.isNotBlank()) {
                Surface(
                    color = LightBlue.copy(alpha = 0.5f),
                    shape = RoundedCornerShape(8.dp),
                    border = BorderStroke(1.dp, BlueBorder),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(10.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.Top
                    ) {
                        Icon(Icons.Filled.Verified, contentDescription = null, tint = PrimaryBlue, modifier = Modifier.size(18.dp))
                        Column {
                            Text("Verified Source Evidence", style = MaterialTheme.typography.labelMedium, color = PrimaryBlue)
                            if (metadata.evidence.isNotBlank()) {
                                Text(metadata.evidence, style = MaterialTheme.typography.bodySmall, color = TextPrimary)
                            }
                            if (metadata.supplementarySourceUrl.isNotBlank()) {
                                Text(
                                    "Supplementary source: ${metadata.supplementarySourceUrl}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = PrimaryBlue
                                )
                            }
                        }
                    }
                }
            }

            Text("Review details", style = MaterialTheme.typography.titleMedium)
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
            OutlinedCyberTextField(value = metadata.location,
                onValueChange = { onMetadataChange(metadata.copy(location = it)) }, label = "Location")
            var modeMenu by remember { mutableStateOf(false) }
            Box {
                OutlinedButton(onClick = { modeMenu = true }) { Text(metadata.mode.ifBlank { "Mode" }) }
                DropdownMenu(expanded = modeMenu, onDismissRequest = { modeMenu = false }) {
                    listOf("" to "Unspecified", "ONLINE" to "Online", "OFFLINE" to "In person").forEach { (value, label) ->
                        DropdownMenuItem(text = { Text(label) }, onClick = {
                            onMetadataChange(metadata.copy(mode = value)); modeMenu = false
                        })
                    }
                }
            }

            if (metadata.category in listOf("CTF", "HACKATHON", "INTERNSHIP", "CONFERENCE", "WORKSHOP")) {
                if (metadata.eligibility.isNotBlank() || metadata.eventPlatform.isNotBlank() || metadata.registrationUrl.isNotBlank()) {
                    Text("Event Intelligence", style = MaterialTheme.typography.titleSmall, color = PrimaryBlue)
                }
                if (metadata.eligibility.isNotBlank()) {
                    OutlinedCyberTextField(
                        value = metadata.eligibility,
                        onValueChange = { onMetadataChange(metadata.copy(eligibility = it)) },
                        label = "Eligibility (e.g. Open to all, Students)",
                        leadingIcon = Icons.Filled.School
                    )
                }
                if (metadata.eventPlatform.isNotBlank()) {
                    OutlinedCyberTextField(
                        value = metadata.eventPlatform,
                        onValueChange = { onMetadataChange(metadata.copy(eventPlatform = it)) },
                        label = "Platform (e.g. CTFd, CTFtime, Devpost)",
                        leadingIcon = Icons.Filled.Computer
                    )
                }
                if (metadata.registrationUrl.isNotBlank()) {
                    OutlinedCyberTextField(
                        value = metadata.registrationUrl,
                        onValueChange = { onMetadataChange(metadata.copy(registrationUrl = it)) },
                        label = "Registration Link",
                        leadingIcon = Icons.Filled.OpenInNew
                    )
                }

                Text("Event Dates & Deadlines", style = MaterialTheme.typography.titleSmall, color = PrimaryBlue)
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
        calendar.timeInMillis = java.time.OffsetDateTime.parse(value).toInstant().toEpochMilli()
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
fun InferenceSourceBadge(source: ExtractionSource) {
    val label = when (source) {
        ExtractionSource.ON_DEVICE -> "Analyzed on device"
        ExtractionSource.CLOUD -> "Analyzed in cloud"
    }
    Surface(color = LightBlue, shape = RoundedCornerShape(8.dp)) {
        Text(label, modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
            color = PrimaryBlue, style = MaterialTheme.typography.labelMedium)
    }
}

@Composable
fun ExtractionQualityBadge(quality: ExtractionQuality) {
    val (label, bg, fg) = when (quality) {
        ExtractionQuality.FULL_CONTENT -> Triple("Full page extracted", LightBlue, PrimaryBlue)
        ExtractionQuality.PARTIAL -> Triple("Partial content", LightBlue.copy(alpha = 0.6f), PrimaryBlue)
        ExtractionQuality.METADATA_ONLY -> Triple("Metadata only", LightBlue.copy(alpha = 0.4f), PrimaryBlue)
        ExtractionQuality.FAILED -> Triple("Extraction failed", LightBlue.copy(alpha = 0.2f), DangerRed)
    }
    Surface(color = bg, shape = RoundedCornerShape(8.dp)) {
        Text(label, modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
            color = fg, style = MaterialTheme.typography.labelMedium)
    }
}
