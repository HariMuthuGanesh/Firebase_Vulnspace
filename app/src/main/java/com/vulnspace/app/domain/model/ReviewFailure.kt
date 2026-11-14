package com.vulnspace.app.domain.model

import kotlinx.serialization.json.*

data class ReviewFailure(val message: String, val conflictName: String? = null, val canReplace: Boolean = false)

fun parseReviewFailure(raw: String, fallback: String): ReviewFailure {
    val json = runCatching { Json.parseToJsonElement(raw.substring(raw.indexOf('{'), raw.lastIndexOf('}') + 1)).jsonObject }.getOrNull()
    val code = json?.get("code")?.jsonPrimitive?.contentOrNull
    val approvedCodes = setOf("EXISTING_APPROVAL", "ALREADY_REVIEWED", "ALREADY_HEAD", "NOT_FOUND", "FORBIDDEN", "REVIEW_UNAVAILABLE")
    val message = if (code in approvedCodes) json?.get("error")?.jsonPrimitive?.contentOrNull ?: fallback else fallback
    return ReviewFailure(
        message = message,
        conflictName = if (code == "EXISTING_APPROVAL") json?.get("existingCommunityName")?.jsonPrimitive?.contentOrNull else null,
        canReplace = code == "EXISTING_APPROVAL" && json?.get("canReplace")?.jsonPrimitive?.booleanOrNull == true
    )
}
