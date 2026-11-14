package com.vulnspace.app.data.repository

import com.vulnspace.app.data.supabase.SupabaseApi
import io.github.jan.supabase.gotrue.auth
import io.github.jan.supabase.postgrest.postgrest
import io.github.jan.supabase.postgrest.rpc
import kotlinx.serialization.json.*

class ReminderRepository {
    suspend fun enabled(id: String): Boolean {
        val uid = SupabaseApi.client.auth.currentUserOrNull()?.id ?: return false
        return SupabaseApi.client.postgrest["event_reminders"].select {
            filter { eq("user_id", uid); eq("content_id", id) }
        }.decodeList<JsonObject>().isNotEmpty()
    }
    suspend fun set(id: String, enabled: Boolean) {
        SupabaseApi.client.postgrest.rpc("set_event_reminder", buildJsonObject {
            put("p_content_id", id); put("p_enabled", enabled)
        })
    }
}
