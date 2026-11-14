package com.vulnspace.app.presentation.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.vulnspace.app.data.supabase.SupabaseApi
import com.vulnspace.app.domain.model.Content
import com.vulnspace.app.domain.model.ContentDates
import io.github.jan.supabase.gotrue.auth
import io.github.jan.supabase.postgrest.postgrest
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject

data class ContentDetailUiState(
    val content: Content? = null,
    val isLoading: Boolean = false,
    val isBookmarked: Boolean = false,
    val error: String? = null,
    val reminderEnabled: Boolean = false,
    val reminderBusy: Boolean = false,
    val reported: Boolean = false
)

class ContentDetailViewModel : ViewModel() {

    private val _uiState = MutableStateFlow(ContentDetailUiState())
    val uiState: StateFlow<ContentDetailUiState> = _uiState.asStateFlow()

    private var contentId: String = ""

    fun load(contentId: String) {
        if (contentId.isBlank()) return
        this.contentId = contentId
        viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true, error = null) }
            try {
                val content = SupabaseApi.client.postgrest["content"]
                    .select { filter { eq("id", contentId) } }
                    .decodeList<Content>()
                    .firstOrNull()
                    ?.let { it.copy(daysLeft = ContentDates.daysUntil(it.registrationDeadline)) }

                val uid = SupabaseApi.client.auth.currentUserOrNull()?.id
                val isBookmarked = if (!uid.isNullOrBlank() && content != null) {
                    try {
                        SupabaseApi.client.postgrest["bookmarks"]
                            .select {
                                filter {
                                    eq("user_id", uid)
                                    eq("content_id", contentId)
                                }
                            }
                            .decodeList<JsonObject>()
                            .isNotEmpty()
                    } catch (_: Exception) { false }
                } else false

                val reminderEnabled = if (content?.contentType == "EVENT") {
                    try {
                        com.vulnspace.app.data.repository.ReminderRepository().enabled(contentId)
                    } catch (_: Exception) { false }
                } else false

                _uiState.update {
                    it.copy(
                        isLoading = false,
                        content = content,
                        reminderEnabled = reminderEnabled,
                        isBookmarked = isBookmarked,
                        error = if (content == null) "Content not found or no longer available." else null
                    )
                }
            } catch (e: Exception) {
                android.util.Log.e("ContentDetailViewModel", "Failed to load content: ${e.message}", e)
                _uiState.update { it.copy(isLoading = false, error = "Could not load this content. Please try again.") }
            }
        }
    }

    fun retry() = load(contentId)

    fun toggleReminder() {
        if (_uiState.value.reminderBusy) return
        val enabled = !_uiState.value.reminderEnabled
        viewModelScope.launch {
            _uiState.update { it.copy(reminderBusy = true, error = null) }
            try {
                com.vulnspace.app.data.repository.ReminderRepository().set(contentId, enabled)
                _uiState.update { it.copy(reminderEnabled = enabled) }
            } catch (_: Exception) {
                _uiState.update { it.copy(error = "Could not update reminder. Check that the deadline is still upcoming.") }
            } finally { _uiState.update { it.copy(reminderBusy = false) } }
        }
    }

    fun toggleBookmark() {
        val uid = SupabaseApi.client.auth.currentUserOrNull()?.id ?: return
        if (contentId.isBlank()) return
        val currentlyBookmarked = _uiState.value.isBookmarked
        _uiState.update { it.copy(isBookmarked = !currentlyBookmarked) } // optimistic
        viewModelScope.launch {
            try {
                if (currentlyBookmarked) {
                    SupabaseApi.client.postgrest["bookmarks"].delete {
                        filter {
                            eq("user_id", uid)
                            eq("content_id", contentId)
                        }
                    }
                } else {
                    SupabaseApi.client.postgrest["bookmarks"].insert(
                        mapOf("user_id" to uid, "content_id" to contentId)
                    )
                }
            } catch (_: Exception) {
                _uiState.update { it.copy(isBookmarked = currentlyBookmarked) } // revert
            }
        }
    }

    fun report() {
        val uid = SupabaseApi.client.auth.currentUserOrNull()?.id ?: return
        if (contentId.isBlank() || _uiState.value.reported) return
        viewModelScope.launch {
            try {
                SupabaseApi.client.postgrest["reports"].insert(
                    mapOf(
                        "content_id" to contentId,
                        "reported_by" to uid,
                        "reason" to "Flagged by a community member from the app."
                    )
                )
                _uiState.update { it.copy(reported = true) }
            } catch (_: Exception) {
                // Reporting is fire-and-forget from the UI's perspective
            }
        }
    }

    fun removeContent(onSuccess: () -> Unit) {
        if (contentId.isBlank()) return
        viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true) }
            try {
                com.vulnspace.app.data.repository.ContentRepository().remove(contentId)
                _uiState.update { it.copy(isLoading = false) }
                onSuccess()
            } catch (e: Exception) {
                _uiState.update { it.copy(isLoading = false, error = "Could not remove content. Try again.") }
            }
        }
    }
}
