package com.vulnspace.app

import com.vulnspace.app.ui.formatNotificationTime
import java.util.Locale
import java.util.TimeZone
import org.junit.Assert.assertEquals
import org.junit.Test

class NotificationTimeTest {
    private val india = TimeZone.getTimeZone("Asia/Kolkata")

    @Test fun convertsUtcAndPostgresFractionsToLocalTime() {
        listOf("2026-10-18T12:18:00Z", "2026-10-18T12:18:00.123456+00:00",
            "2026-10-18 12:18:00+00").forEach {
            assertEquals("18 Oct 2026, 17:48", formatNotificationTime(it, india, Locale.US))
        }
    }

    @Test fun respectsOffsetsAndDateRollover() {
        assertEquals("19 Oct 2026, 01:00",
            formatNotificationTime("2026-10-18T19:30:00+00:00", india, Locale.US))
        assertEquals("18 Oct 2026, 12:18",
            formatNotificationTime("2026-10-18T12:18:00+05:30", india, Locale.US))
    }

    @Test fun rejectsMalformedOrIncompleteDates() {
        assertEquals("", formatNotificationTime(""))
        listOf("invalid", "2026-02-30T12:00:00Z", "2026-10-18", "2026-10-18T12:00:00Zjunk").forEach {
            assertEquals("Time unavailable", formatNotificationTime(it, india, Locale.US))
        }
    }
}
