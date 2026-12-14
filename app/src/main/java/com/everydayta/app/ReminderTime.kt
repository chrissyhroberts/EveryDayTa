package com.everydayta.app

import java.time.ZonedDateTime

/** Compute the next local daily reminder, respecting the device's current time zone. */
internal fun nextReminder(now: ZonedDateTime, hour: Int, minute: Int): ZonedDateTime {
    require(hour in 0..23 && minute in 0..59)
    val time = java.time.LocalTime.of(hour, minute)
    var at = AppDay.scheduledAt(AppDay.forTime(now), time, now.zone)
    if (!at.isAfter(now)) at = AppDay.scheduledAt(AppDay.forTime(now).plusDays(1), time, now.zone)
    return at
}
