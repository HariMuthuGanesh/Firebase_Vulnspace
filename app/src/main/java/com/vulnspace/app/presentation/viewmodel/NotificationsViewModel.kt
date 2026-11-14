package com.vulnspace.app.presentation.viewmodel

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.vulnspace.app.data.supabase.SupabaseApi
import com.vulnspace.app.domain.model.AppNotification
import com.vulnspace.app.domain.model.ContentDates
import com.vulnspace.app.notifications.PushNotifications
import io.github.jan.supabase.gotrue.auth
import io.github.jan.supabase.postgrest.postgrest
import io.github.jan.supabase.realtime.PostgresAction
import io.github.jan.supabase.realtime.channel
import io.github.jan.supabase.realtime.postgresChangeFlow
import io.github.jan.supabase.realtime.realtime
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.launch
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive

data class NotificationsUiState(
    val notifications: List<AppNotification> = emptyList(),
    val isLoading: Boolean = false,
    val errorMessage: String? = null,
    val unreadCount: Int = 0
) {
    fun withReadAlerts(ids: Set<String>, readAt: String): NotificationsUiState {
        val updated = notifications.map { if (it.id in ids) it.copy(readAt = readAt) else it }
        return copy(notifications = updated, unreadCount = updated.count { !it.isRead })
    }
}

class NotificationsViewModel(application: Application) : AndroidViewModel(application) {

    private var realtimeJob: kotlinx.coroutines.Job? = null
    private var notificationChannel: io.github.jan.supabase.realtime.RealtimeChannel? = null
    private val _uiState = MutableStateFlow(NotificationsUiState())
    val uiState: StateFlow<NotificationsUiState> = _uiState.asStateFlow()

    private val notifiedNotificationIds = mutableSetOf<String>()
    private var initialLoadCompleted = false

    init {
        load()
        startRealtime()
    }

    fun load() {
        val uid = SupabaseApi.client.auth.currentUserOrNull()?.id ?: return
        viewModelScope.launch {
            _uiState.update { it.copy(isLoading = if (!initialLoadCompleted) true else it.isLoading, errorMessage = null) }
            try {
                val result = SupabaseApi.client.postgrest["notifications"]
                    .select {
                        filter {
                            eq("recipient_user_id", uid)
                        }
                    }
                    .decodeList<AppNotification>()
                    .sortedByDescending { it.createdAt }

                val unread = result.count { !it.isRead }

                // Check for new notifications to show phone alerts
                if (initialLoadCompleted) {
                    for (item in result) {
                        if (!item.isRead && !notifiedNotificationIds.contains(item.id)) {
                            notifiedNotificationIds.add(item.id)
                            PushNotifications.showNotification(
                                context = getApplication(),
                                notificationId = item.id,
                                title = item.title.ifBlank { "New Community Content" },
                                body = item.body,
                                contentId = item.contentId,
                                userId = uid
                            )
                        }
                    }
                } else {
                    result.forEach { notifiedNotificationIds.add(it.id) }
                    initialLoadCompleted = true
                }

                _uiState.update { it.copy(isLoading = false, notifications = result, unreadCount = unread) }
            } catch (e: Exception) {
                android.util.Log.e("NotificationsViewModel", "Failed to load notifications: ${e.message}", e)
                _uiState.update { it.copy(isLoading = false, errorMessage = "Unable to load alerts. Tap refresh to try again.") }
            }
        }
    }

    fun markRead(notificationId: String) {
        val uid = SupabaseApi.client.auth.currentUserOrNull()?.id ?: return
        viewModelScope.launch {
            try {
                val now = ContentDates.nowIso()
                SupabaseApi.client.postgrest["notifications"]
                    .update(mapOf("read_at" to now)) {
                        filter {
                            eq("id", notificationId)
                            eq("recipient_user_id", uid)
                        }
                    }
                _uiState.update { state ->
                    val updatedList = state.notifications.map { n ->
                        if (n.id == notificationId) n.copy(readAt = now) else n
                    }
                    state.copy(
                        notifications = updatedList,
                        unreadCount = updatedList.count { !it.isRead }
                    )
                }
            } catch (e: Exception) {
                _uiState.update { it.copy(errorMessage = "Could not mark alert as read. Please retry.") }
            }
        }
    }

    fun markAllRead() {
        val uid = SupabaseApi.client.auth.currentUserOrNull()?.id ?: return
        viewModelScope.launch {
            val unreadIds = _uiState.value.notifications
                .filter { !it.isRead }
                .map { it.id }
            if (unreadIds.isEmpty()) return@launch

            try {
                val now = ContentDates.nowIso()
                SupabaseApi.client.postgrest["notifications"]
                    .update(mapOf("read_at" to now)) {
                        filter {
                            isIn("id", unreadIds)
                            eq("recipient_user_id", uid)
                        }
                    }
                _uiState.update { state ->
                    state.withReadAlerts(unreadIds.toSet(), now)
                }
            } catch (e: Exception) {
                _uiState.update { it.copy(errorMessage = "Could not mark alerts as read. Please retry.") }
            }
        }
    }

    fun startRealtime() {
        if (realtimeJob?.isActive == true) return
        realtimeJob = viewModelScope.launch {
            try {
                val uid = SupabaseApi.client.auth.currentUserOrNull()?.id ?: return@launch
                val channel = SupabaseApi.client.realtime.channel("user-notifications-$uid")
                val changes = channel.postgresChangeFlow<PostgresAction>(schema = "public") {
                    table = "notifications"
                }
                notificationChannel = channel
                changes.onEach { action ->
                    if (action is PostgresAction.Insert) {
                        try {
                            val record = action.record
                            val id = record["id"]?.jsonPrimitive?.contentOrNull ?: java.util.UUID.randomUUID().toString()
                            val recipient = record["recipient_user_id"]?.jsonPrimitive?.contentOrNull
                            val title = record["title"]?.jsonPrimitive?.contentOrNull ?: "New Community Alert"
                            val body = record["body"]?.jsonPrimitive?.contentOrNull ?: ""
                            val contentId = record["content_id"]?.jsonPrimitive?.contentOrNull

                            if ((recipient == null || recipient == uid) && !notifiedNotificationIds.contains(id)) {
                                notifiedNotificationIds.add(id)
                                PushNotifications.showNotification(
                                    context = getApplication(),
                                    notificationId = id,
                                    title = title,
                                    body = body,
                                    contentId = contentId,
                                    userId = uid
                                )
                            }
                        } catch (e: Exception) {
                            android.util.Log.w("NotificationsViewModel", "Error handling realtime notification insert: ${e.message}")
                        }
                    }
                    load()
                }.launchIn(this)
                channel.subscribe()
            } catch (e: Exception) {
                android.util.Log.w("NotificationsViewModel", "Realtime channel inactive: ${e.message}")
            }
        }
    }

    fun stopRealtime() {
        realtimeJob?.cancel()
        realtimeJob = null
        val channel = notificationChannel
        notificationChannel = null
        if (channel != null) kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.IO).launch {
            runCatching { SupabaseApi.client.realtime.removeChannel(channel) }
        }
    }

    override fun onCleared() {
        stopRealtime()
        super.onCleared()
    }
}
