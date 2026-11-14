package com.vulnspace.app.domain.model

data class ContentDraft(
    val title: String = "",
    val description: String = "",
    val category: String = "",
    val organizer: String = "",
    val registrationDeadline: String = "",
    val startDate: String = "",
    val endDate: String = "",
    val mode: String = "",
    val location: String = "",
    val tags: String = "",
    val safetyStatus: String = ""
)

