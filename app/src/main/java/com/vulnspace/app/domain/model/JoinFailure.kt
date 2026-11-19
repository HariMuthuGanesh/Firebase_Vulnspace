package com.vulnspace.app.domain.model

/** Only known public messages may cross the backend/UI boundary. */
object JoinFailure {
    fun authentication(code: String?): String = when (code) {
        "anonymous_provider_disabled", "signup_disabled" -> "Account registration is unavailable. Contact your community head."
        "over_request_rate_limit", "over_email_send_rate_limit" -> "Too many attempts. Wait a moment and try again."
        "weak_password" -> "Choose a stronger password with at least 12 characters."
        else -> "Could not start your account. Check your connection and try again."
    }

    fun invitation(details: String?): String {
        val known = listOf(
            "Invalid or expired invite code.",
            "This community is unavailable.",
            "Contact the community head to restore your membership.",
            "This invite code has reached its limit.",
            "That username is already used in this community."
        )
        return known.firstOrNull { details?.contains(it) == true }
            ?: "Could not validate the invite. Check your connection and try again."
    }
}
