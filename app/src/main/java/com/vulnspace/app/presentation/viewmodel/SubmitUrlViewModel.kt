package com.vulnspace.app.presentation.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.vulnspace.app.data.ai.*
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch

enum class SubmitStep {
    IDLE, URL_RECEIVED, CHECKING_FORMAT, ANALYZING_PAGE,
    EXTRACTING_DETAILS, CHECKING_SAFETY, PREPARING_CARD,
    READY, FAILED, BLOCKED, NEEDS_REVIEW
}

typealias ExtractedMetadata = com.vulnspace.app.domain.model.ContentDraft

data class SubmitUrlUiState(
    val url: String = "",
    val communityId: String = "",
    val manual: Boolean = false,
    val editing: Boolean = false,
    val isUrlValid: Boolean = false,
    val step: SubmitStep = SubmitStep.IDLE,
    val contentId: String = "",
    val isPublishing: Boolean = false,
    val metadata: ExtractedMetadata? = null,
    val errorMessage: String? = null,
    val infoMessage: String? = null,
    val inferenceSource: ExtractionSource? = null,
    val extractionQuality: ExtractionQuality? = null
)

class SubmitUrlViewModel(private val extractor: ContentExtractor = HybridContentExtractor()) : ViewModel() {
    private var extractionJob: Job? = null
    private val _uiState = MutableStateFlow(SubmitUrlUiState())
    val uiState: StateFlow<SubmitUrlUiState> = _uiState.asStateFlow()

    fun startManual(communityId: String) {
        extractionJob?.cancel()
        _uiState.value = SubmitUrlUiState(url = _uiState.value.url, communityId = communityId, manual = true, step = SubmitStep.READY, metadata = ExtractedMetadata())
    }
    fun edit(content: com.vulnspace.app.domain.model.Content) {
        extractionJob?.cancel()
        _uiState.value = SubmitUrlUiState(
            communityId = content.communityId, contentId = content.id, url = content.sourceUrl,
            manual = true, editing = true, step = SubmitStep.READY,
            metadata = ExtractedMetadata(title = content.title, description = content.description.orEmpty(), category = content.category,
                organizer = content.organizer.orEmpty(), registrationDeadline = content.registrationDeadline.orEmpty(),
                startDate = content.startDate.orEmpty(), endDate = content.endDate.orEmpty(),
                mode = content.mode.orEmpty(), location = content.location.orEmpty(), tags = content.tags.joinToString(", "), safetyStatus = content.safetyStatus.orEmpty())
        )
    }

    fun onUrlChange(url: String) {
        if (_uiState.value.isPublishing) return
        extractionJob?.cancel()
        val valid = runCatching { PublicPagePolicy.url(url.trim()) }.isSuccess
        _uiState.update {
            if (it.manual) it.copy(url = url, isUrlValid = valid, errorMessage = null, infoMessage = null)
            else it.copy(url = url, isUrlValid = valid, errorMessage = null, infoMessage = null,
                step = SubmitStep.IDLE, metadata = null, inferenceSource = null, extractionQuality = null)
        }
    }

    fun onMetadataChange(metadata: ExtractedMetadata) {
        if (!_uiState.value.isPublishing) _uiState.update { it.copy(metadata = metadata) }
    }

    fun pauseAnalysis() {
        if (_uiState.value.step == SubmitStep.ANALYZING_PAGE) {
            extractionJob?.cancel()
            _uiState.update { it.copy(step = SubmitStep.IDLE, errorMessage = null) }
        }
    }

    fun submit(communityId: String) {
        if (_uiState.value.step == SubmitStep.ANALYZING_PAGE || _uiState.value.isPublishing) return
        val url = _uiState.value.url.trim()
        if (!_uiState.value.isUrlValid) {
            _uiState.update { it.copy(errorMessage = "Please enter a valid URL starting with https://") }
            return
        }
        if (communityId.isBlank()) {
            _uiState.update { it.copy(errorMessage = "Community is still loading. Try again in a moment.") }
            return
        }

        _uiState.update { it.copy(communityId = communityId, step = SubmitStep.ANALYZING_PAGE, errorMessage = null, infoMessage = null) }
        extractionJob = viewModelScope.launch {
            try {
                val extractionResult = extractor.extract(url)
                kotlinx.coroutines.currentCoroutineContext().ensureActive()
                extractionResult.onSuccess { result ->
                    val extracted = result.details
                    if (_uiState.value.url.trim() != url) return@onSuccess
                    val metadata = ExtractedMetadata(
                        title = extracted.title,
                        description = extracted.description,
                        category = extracted.category.name,
                        organizer = extracted.organizer,
                        registrationDeadline = extracted.registrationDeadline.orEmpty(),
                        startDate = extracted.startDate.orEmpty(),
                        endDate = extracted.endDate.orEmpty(),
                        mode = extracted.isOnline?.let { if (it) "ONLINE" else "OFFLINE" }.orEmpty(),
                        location = extracted.location,
                        tags = extracted.tags.joinToString(", "),
                        safetyStatus = "UNKNOWN",
                        eligibility = extracted.eligibility,
                        eventPlatform = extracted.eventPlatform,
                        registrationUrl = extracted.registrationUrl,
                        evidence = extracted.evidence,
                        extractionQuality = result.extractionQuality.name,
                        supplementarySourceUrl = result.supplementarySourceUrl.orEmpty()
                    )
                    val isEvent = extracted.category in setOf(
                        ExtractionCategory.CTF, ExtractionCategory.HACKATHON,
                        ExtractionCategory.INTERNSHIP, ExtractionCategory.CONFERENCE, ExtractionCategory.WORKSHOP
                    )
                    val hasAnyEventDate = !extracted.startDate.isNullOrBlank() || !extracted.endDate.isNullOrBlank()
                    val needsReview = result.extractionQuality == ExtractionQuality.METADATA_ONLY ||
                        (isEvent && !hasAnyEventDate && result.extractionQuality != ExtractionQuality.FULL_CONTENT)
                    val finalStep = if (needsReview) SubmitStep.NEEDS_REVIEW else SubmitStep.READY
                    val infoMsg = when {
                        result.hasConflictingDates ->
                            "Conflicting event dates were found across public sources. Please verify dates before publishing."
                        needsReview ->
                            "Webpage has dynamic content. Basic details recovered; please review and add event dates."
                        isEvent && hasAnyEventDate && extracted.registrationDeadline.isNullOrBlank() ->
                            "Event details recovered, but the registration deadline could not be verified."
                        else -> null
                    }
                    ExtractionLogger.log(
                        "VIEWMODEL_STATE",
                        "FINAL_STEP=$finalStep, Source=${result.inferenceSource}, Quality=${result.extractionQuality}, HasDates=$hasAnyEventDate, HasDeadline=${!extracted.registrationDeadline.isNullOrBlank()}"
                    )
                    _uiState.update {
                        it.copy(
                            step = finalStep,
                            url = url,
                            metadata = metadata,
                            inferenceSource = result.inferenceSource,
                            extractionQuality = result.extractionQuality,
                            errorMessage = null,
                            infoMessage = infoMsg
                        )
                    }
                }.onFailure { failure ->
                    val rootCause = failure.cause ?: failure
                    ExtractionLogger.logError("VIEWMODEL_STATE_FAILED", rootCause)
                    _uiState.update {
                        it.copy(
                            step = SubmitStep.FAILED,
                            errorMessage = when (failure) {
                                is InferenceFailedException -> userFacingInferenceError(failure)
                                is PageFetchException -> failure.message ?: "Could not read this page. Retry or add details manually."
                                else -> "Could not read this page. Retry or add details manually."
                            }
                        )
                    }
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                ExtractionLogger.logError("VIEWMODEL_STATE_FAILED", e)
                _uiState.update {
                    it.copy(
                        step = SubmitStep.FAILED,
                        errorMessage = "Could not read this page. Retry or add details manually."
                    )
                }
            }
        }
    }

    fun confirmPublish(onSuccess: () -> Unit) {
        val current = _uiState.value
        val metadata = current.metadata ?: return
        if (current.isPublishing || current.step !in listOf(SubmitStep.READY, SubmitStep.NEEDS_REVIEW)) return
        _uiState.update { it.copy(isPublishing = true, errorMessage = null) }
        viewModelScope.launch {
            try {
                com.vulnspace.app.data.repository.ContentRepository().save(current.communityId, current.contentId, current.url, metadata)
                _uiState.value = SubmitUrlUiState()
                onSuccess()
            } catch (e: kotlinx.coroutines.CancellationException) { throw e
            } catch (e: IllegalArgumentException) {
                _uiState.update { it.copy(isPublishing = false, errorMessage = e.message) }
            } catch (_: Exception) {
                _uiState.update { it.copy(isPublishing = false, errorMessage = "Could not save. Check dates, category and duplicate links, then retry.") }
            }
        }
    }

    fun reset() {
        if (_uiState.value.isPublishing) return
        extractionJob?.cancel()
        _uiState.value = SubmitUrlUiState()
    }

    internal fun userFacingInferenceError(failure: InferenceFailedException): String {
        val cause = failure.cause ?: return "AI extraction failed. Retry or add details manually."
        if (isAppCheckFailure(cause)) {
            return if (com.vulnspace.app.BuildConfig.DEBUG) {
                "App verification failed (App Check). Register this device's debug token in Firebase Console, then retry or add details manually."
            } else {
                "App verification failed. Update the app or add details manually."
            }
        }
        val className = cause.javaClass.simpleName
        return when {
            className.contains("APINotConfigured") || className.contains("ServiceDisabled") ->
                "Firebase AI Logic API is not enabled for this project. Add details manually."
            className.contains("QuotaExceeded") ->
                "AI extraction quota exceeded. Retry shortly or add details manually."
            className.contains("RequestTimeout") || className.contains("Timeout") ->
                "AI extraction timed out. Retry extraction or add details manually."
            className.contains("UnsupportedUserLocation") ->
                "AI extraction is unavailable in this region. Add details manually."
            else -> "AI extraction failed. Retry or add details manually."
        }
    }
}
