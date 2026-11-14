package com.vulnspace.app.presentation.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.vulnspace.app.data.supabase.SupabaseApi
import io.github.jan.supabase.functions.functions
import io.github.jan.supabase.gotrue.auth
import io.github.jan.supabase.postgrest.postgrest
import io.ktor.client.statement.bodyAsText
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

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
    val selectedCategory: String = ""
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

    fun submit(communityId: String) {
        if (_uiState.value.step == SubmitStep.ANALYZING_PAGE) return
        val url = _uiState.value.url.trim()
        if (!_uiState.value.isUrlValid) {
            _uiState.update { it.copy(errorMessage = "Please enter a valid URL starting with https://") }
            return
        }
        if (communityId.isBlank()) {
            _uiState.update { it.copy(errorMessage = "Community is still loading — try again in a moment.") }
            return
        }

        viewModelScope.launch {
            try {
                _uiState.update { it.copy(communityId = communityId, step = SubmitStep.ANALYZING_PAGE, errorMessage = null) }
                suspend fun analyze() = SupabaseApi.client.functions.invoke(
                    function = "submit-content-url",
                    body = buildJsonObject {
                        put("community_id", communityId)
                        put("url", url)
                        if (_uiState.value.selectedCategory.isNotBlank()) put("category", _uiState.value.selectedCategory)
                    }
                )
                var response = analyze()
                var polls = 0
                while (response.status.value == 202 && polls++ < 10) {
                    delay(2000)
                    response = analyze()
                }
                if (response.status.value == 202) {
                    _uiState.update { it.copy(step = SubmitStep.FAILED, errorMessage = "Still processing. Try again shortly to retrieve your draft.") }
                    return@launch
                }
                val responseText = try { response.bodyAsText() } catch (_: Exception) { "" }

                if (response.status.value !in 200..299) {
                    val serverMsg = runCatching {
                        val obj = Json.parseToJsonElement(responseText).jsonObject
                        obj["error"]?.jsonPrimitive?.contentOrNull ?: obj["message"]?.jsonPrimitive?.contentOrNull
                    }.getOrNull()
                    _uiState.update {
                        it.copy(
                            step = SubmitStep.FAILED,
                            errorMessage = serverMsg ?: "Could not process the link (HTTP ${response.status.value})."
                        )
                    }
                    return@launch
                }

                val json = Json.parseToJsonElement(responseText).jsonObject
                val resultStatus = json["status"]?.jsonPrimitive?.contentOrNull
                require(resultStatus in listOf("READY", "BLOCKED")) { "Unexpected processing response" }
                val contentId = json["content_id"]?.jsonPrimitive?.contentOrNull ?: ""
                if (resultStatus == "READY") require(contentId.isNotBlank())
                val metaObj = json["metadata"]?.jsonObject
                fun metaText(key: String) = metaObj?.get(key)?.jsonPrimitive?.contentOrNull ?: ""

                val metadata = ExtractedMetadata(
                    title = metaText("title"),
                    description = metaText("description"),
                    category = _uiState.value.selectedCategory.ifBlank { metaText("category") },
                    organizer = metaText("organizer"),
                    safetyStatus = metaText("safety_status")
                )

                val finalStep = when {
                    resultStatus == "BLOCKED" -> SubmitStep.BLOCKED
                    metaText("safety_status") == "NEEDS_REVIEW" -> SubmitStep.NEEDS_REVIEW
                    else -> SubmitStep.READY
                }

                _uiState.update {
                    it.copy(
                        step = finalStep,
                        contentId = contentId,
                        url = metaText("source_url").ifBlank { url },
                        metadata = metadata,
                        errorMessage = if (finalStep == SubmitStep.BLOCKED)
                            "This link was blocked by the safety check." else null
                    )
                }
            } catch (e: kotlinx.coroutines.CancellationException) { throw e
            } catch (e: Exception) {
                val raw = e.message.orEmpty()
                _uiState.update {
                    it.copy(
                        step = SubmitStep.FAILED,
                        errorMessage = if (raw.contains("network", true) || raw.contains("connect", true))
                            "Network error. Check your connection and try again."
                        else "Could not process the link. Please try again."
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
