package com.vulnspace.app.domain.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

enum class ContentType { EVENT, RESOURCE }

object ContentDates {
    fun daysUntil(isoTimestamp: String?): Int? = runCatching {
        val target = java.time.OffsetDateTime.parse(isoTimestamp).toInstant()
        val now = java.time.Instant.now()
        if (target <= now) null else java.time.Duration.between(now, target).toDays().toInt()
    }.getOrNull()

    fun isPast(isoTimestamp: String?): Boolean = runCatching {
        java.time.OffsetDateTime.parse(isoTimestamp).toInstant() <= java.time.Instant.now()
    }.getOrDefault(false)

    fun nowIso(): String = java.time.Instant.now().toString()
}

/**
 * Matches the public.content table (snake_case columns).
 * Extra UI-only fields carry defaults so they don't need to exist server-side.
 */
@Serializable
data class Content(
    val id: String,
    @SerialName("community_id") val communityId: String = "",
    @SerialName("submitted_by") val submittedBy: String = "",
    val title: String = "",
    val description: String? = null,
    @SerialName("source_url") val sourceUrl: String = "",
    @SerialName("source_domain") val sourceDomain: String? = null,
    @SerialName("content_type") val contentType: String = "",   // "EVENT" | "RESOURCE"
    val category: String = "",                                  // content_category enum value
    val status: String = "",                                    // PROCESSING, PUBLISHED, PROCESSING_FAILED, EXPIRED, ARCHIVED, REMOVED
    @SerialName("safety_status") val safetyStatus: String? = null, // LOW_RISK, NEEDS_REVIEW, BLOCKED, UNKNOWN
    val organizer: String? = null,
    @SerialName("registration_deadline") val registrationDeadline: String? = null,
    @SerialName("start_at") val startDate: String? = null,
    @SerialName("end_at") val endDate: String? = null,
    val location: String? = null,
    @SerialName("is_online") val isOnline: Boolean? = null,
    @SerialName("registration_url") val registrationLink: String? = null,
    @SerialName("rules_url") val rulesLink: String? = null,
    val tags: List<String> = emptyList(),
    val priority: Int = 100,
    @SerialName("created_at") val createdAt: String = "",
    // UI-only (populated client-side, never read from the server)
    val daysLeft: Int? = null,
    val submittedByUsername: String? = null,
    val isBookmarked: Boolean = false,
    val isReminderEnabled: Boolean = false
) {
    /** Returns true if the event has concluded or registration is closed. */
    val isEnded: Boolean
        get() {
            if (contentType != "EVENT") return false
            if (status.equals("EXPIRED", ignoreCase = true) || status.equals("ARCHIVED", ignoreCase = true)) return true
            if (!registrationDeadline.isNullOrBlank() && ContentDates.isPast(registrationDeadline)) return true
            if (!endDate.isNullOrBlank()) return ContentDates.isPast(endDate)
            if (!startDate.isNullOrBlank() && registrationDeadline.isNullOrBlank()) return ContentDates.isPast(startDate)
            if (!registrationDeadline.isNullOrBlank()) return ContentDates.isPast(registrationDeadline)
            return false
        }

    /** Derived from the is_online flag. The DB has no mode column. */
    val mode: String?
        get() = isOnline?.let { if (it) "ONLINE" else "OFFLINE" }
}
