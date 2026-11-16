package com.vulnspace.app.data.repository

import com.vulnspace.app.data.supabase.SupabaseApi
import com.vulnspace.app.domain.model.ContentDraft
import io.github.jan.supabase.postgrest.postgrest
import io.github.jan.supabase.postgrest.rpc
import kotlinx.serialization.json.*

class ContentRepository {
    suspend fun save(communityId: String, contentId: String, url: String, metadata: ContentDraft) {
        require(metadata.title.trim().isNotEmpty()) { "Enter a title." }
        require(metadata.category.isNotEmpty()) { "Choose a category." }
        require(metadata.mode in listOf("", "ONLINE", "OFFLINE")) { "Choose a valid mode." }
        if (url.isNotBlank()) com.vulnspace.app.data.ai.PublicPagePolicy.url(url.trim())
        listOf(metadata.registrationDeadline, metadata.startDate, metadata.endDate).filter { it.isNotBlank() }.forEach {
            require(runCatching { java.time.OffsetDateTime.parse(it) }.isSuccess) { "Check the event dates." }
        }
        SupabaseApi.client.postgrest.rpc("save_content", buildJsonObject {
            put("p_community_id", communityId)
            put("p_content_id", contentId.ifBlank { null })
            put("p_fields", buildJsonObject {
                put("title", metadata.title.trim()); put("description", metadata.description)
                put("category", metadata.category); put("source_url", url.trim())
                put("organizer", metadata.organizer)
                put("location", metadata.location)
                put("is_online", when (metadata.mode) { "ONLINE" -> JsonPrimitive(true); "OFFLINE" -> JsonPrimitive(false); else -> JsonNull })
                put("registration_deadline", metadata.registrationDeadline)
                put("start_at", metadata.startDate); put("end_at", metadata.endDate)
                put("tags", JsonArray(metadata.tags.split(',').map { it.trim() }.filter { it.isNotEmpty() }.distinct().map { JsonPrimitive(it) }))
            })
        })
    }
    suspend fun remove(id: String) {
        SupabaseApi.client.postgrest.rpc("remove_content", buildJsonObject { put("p_content_id", id) })
    }
}
