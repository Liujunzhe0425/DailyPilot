package com.local.dailyautomation.domain

import java.time.ZoneId
import java.time.ZonedDateTime
import org.junit.Assert.*
import org.junit.Test

class ReminderPolicyTest {
    private val zone = ZoneId.of("Asia/Shanghai")
    private val day = "2026-12-05"
    private fun at(time: String) = ZonedDateTime.parse("${day}T${time}+08:00").toInstant().toEpochMilli()
    @Test fun onlyAfterDeferralAndBeforeMidnight() {
        assertNull(ReminderPolicy.due(day, null, 60, at("14:30"), zone))
        assertEquals(at("15:30"), ReminderPolicy.due(day, at("14:30"), 60, at("14:31"), zone))
        assertEquals(at("23:59"), ReminderPolicy.due(day, at("23:54"), 5, at("23:55"), zone))
        assertNull(ReminderPolicy.due(day, at("23:00"), 60, at("23:05"), zone))
        assertNull(ReminderPolicy.due(day, at("22:00"), 5, at("23:59")+60_000, zone))
        assertNull(ReminderPolicy.due(day, at("10:00"), 60, at("12:00"), ZoneId.of("Pacific/Honolulu")))
    }
}
