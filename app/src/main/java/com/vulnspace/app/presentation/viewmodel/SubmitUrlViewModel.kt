package com.vulnspace.app.presentation.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.vulnspace.app.data.ai.HybridContentExtractor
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
    val selectedCategory: String = "",
    val inferenceSource: String = "ON_DEVICE"
)

class SubmitUrlViewModel : ViewModel() {
    private val _uiState = MutableStateFlow(SubmitUrlUiState())
    val uiState: StateFlow<SubmitUrlUiState> = _uiState.asStateFlow()

    fun startManual(communityId: String) {
        _uiState.value = SubmitUrlUiState(communityId = communityId, manual = true, step = SubmitStep.READY, metadata = ExtractedMetadata())
    }
    fun edit(content: com.vulnspace.app.domain.model.Content) {
        _uiState.value = SubmitUrlUiState(
            communityId = content.communityId, contentId = content.id, url = content.sourceUrl,
            manual = true, editing = true, step = SubmitStep.READY,
            metadata = ExtractedMetadata(title = content.title, description = content.description.orEmpty(), category = content.category,
                organizer = content.organizer.orEmpty(), registrationDeadline = content.registrationDeadline.orEmpty(),
                startDate = content.startDate.orEmpty(), endDate = content.endDate.orEmpty(), tags = content.tags.joinToString(", "), safetyStatus = content.safetyStatus.orEmpty())
        )
    }

    fun onUrlChange(url: String) {
        val valid = runCatching { java.net.URI(url.trim()).let { it.scheme in listOf("http", "https") && !it.host.isNullOrBlank() && it.rawUserInfo == null } }.getOrDefault(false)
        _uiState.update { it.copy(url = url, isUrlValid = valid, errorMessage = null) }
    }

    fun onCategoryChange(cat: String) = _uiState.update { it.copy(selectedCategory = cat) }

    fun onMetadataChange(metadata: ExtractedMetadata) = _uiState.update { it.copy(metadata = metadata) }

    fun toggleInferenceSource() {
        val next = when (_uiState.value.inferenceSource) {
            "ON_DEVICE" -> "IN_CLOUD"
            "IN_CLOUD" -> "FALLBACK"
            else -> "ON_DEVICE"
        }
        _uiState.update { it.copy(inferenceSource = next) }
    }

    fun submit(communityId: String) {
        if (_uiState.value.step == SubmitStep.ANALYZING_PAGE) return
        val url = _uiState.value.url.trim()
        if (!_uiState.value.isUrlValid) {
            _uiState.update { it.copy(errorMessage = "Please enter a valid URL starting with https://") }
            return
        }
        if (communityId.isBlank()) {
            _uiState.update { it.copy(errorMessage = "Community is still loading. Try again in a moment.") }
            return
        }

        viewModelScope.launch {
            try {
                _uiState.update { it.copy(communityId = communityId, step = SubmitStep.ANALYZING_PAGE, errorMessage = null) }
                val extractionResult = HybridContentExtractor.extract(url)
                extractionResult.onSuccess { extracted ->
                    val metadata = ExtractedMetadata(
                        title = extracted.title,
                        description = extracted.description,
                        category = _uiState.value.selectedCategory.ifBlank { extracted.category },
                        organizer = extracted.organizer,
                        registrationDeadline = extracted.registrationDeadline,
                        startDate = extracted.startDate,
                        endDate = extracted.endDate,
                        mode = extracted.mode,
                        location = extracted.location,
                        tags = extracted.tags,
                        safetyStatus = "SAFE"
                    )
                    _uiState.update {
                        it.copy(
                            step = SubmitStep.READY,
                            url = url,
                            metadata = metadata,
                            inferenceSource = extracted.inferenceSource,
                            errorMessage = null
                        )
                    }
                }.onFailure { err ->
                    _uiState.update {
                        it.copy(
                            step = SubmitStep.FAILED,
                            errorMessage = err.message ?: "Could not process the link. Please try again."
                        )
                    }
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                _uiState.update {
                    it.copy(
                        step = SubmitStep.FAILED,
                        errorMessage = "Could not process the link: ${e.message}"
                    )
                }
            }
        }
    }

    fun confirmPublish(onSuccess: () -> Unit) {
        val current = _uiState.value
        val metadata = current.metadata ?: return
        if (current.isPublishing) return
        viewModelScope.launch {
            _uiState.update { it.copy(isPublishing = true, errorMessage = null) }
            try {
                com.vulnspace.app.data.repository.ContentRepository().save(current.communityId, current.contentId, current.url, metadata)
                reset()
                onSuccess()
            } catch (e: kotlinx.coroutines.CancellationException) { throw e
            } catch (e: IllegalArgumentException) {
                _uiState.update { it.copy(isPublishing = false, errorMessage = e.message) }
            } catch (_: Exception) {
                _uiState.update { it.copy(isPublishing = false, errorMessage = "Could not save. Check dates, category and duplicate links, then retry.") }
            }
        }
    }

    fun reset() = _uiState.update { SubmitUrlUiState() }
}
