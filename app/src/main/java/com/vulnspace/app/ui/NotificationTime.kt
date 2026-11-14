package com.vulnspace.app.ui

import java.text.ParsePosition
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone

/** Parses Postgres timestamptz values without requiring Android API 26. */
fun formatNotificationTime(
    timestamp: String,
    timeZone: TimeZone = TimeZone.getDefault(),
    locale: Locale = Locale.getDefault()
): String {
    if (timestamp.isBlank()) return ""
    val normalized = timestamp.trim().replace(' ', 'T')
        .replace(Regex("\\.\\d+(?=Z|[+-]\\d{2}(?::?\\d{2})?$)"), "")
        .replace(Regex("([+-]\\d{2})$"), "$1:00")
    val parser = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ssXXX", Locale.US).apply {
        isLenient = false
    }
    val position = ParsePosition(0)
    val date = parser.parse(normalized, position)
    if (date == null || position.index != normalized.length) return "Time unavailable"
    return SimpleDateFormat("d MMM yyyy, HH:mm", locale).apply {
        this.timeZone = timeZone
    }.format(date)
}
