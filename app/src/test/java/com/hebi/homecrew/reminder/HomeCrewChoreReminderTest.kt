package com.hebi.homecrew.reminder

import java.time.ZonedDateTime
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HomeCrewChoreReminderTest {
    private val now = ZonedDateTime.parse("2026-12-12T20:05:00+09:00[Asia/Seoul]")
    @Test fun oneNotificationPerLocalDayAndNoOutdatedReminders() {
        val day = now.toLocalDate().toEpochDay()
        assertTrue(choreReminderDue("20:05", now, null))
        assertTrue(choreReminderDue("19:55", now, day - 1))
        assertFalse(choreReminderDue("20:06", now, null))
        assertFalse(choreReminderDue("20:00", now, day))
        assertFalse(choreReminderDue("18:05", now, null))
        assertFalse(choreReminderDue("30:00", now, null))
        assertFalse(choreReminderDue("23:55", now.plusHours(4), null))
    }
}
