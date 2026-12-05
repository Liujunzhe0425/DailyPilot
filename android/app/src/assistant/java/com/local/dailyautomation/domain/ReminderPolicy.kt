package com.local.dailyautomation.domain

import java.time.Instant
import java.time.ZoneId

object ReminderPolicy {
    fun due(id: String, anchor: Long?, minutes: Int, now: Long, zone: ZoneId): Long? {
        if (anchor == null || minutes !in 1..1439) return null
        fun day(at: Long) = Instant.ofEpochMilli(at).atZone(zone).toLocalDate().toString()
        val at = anchor + minutes * 60_000L
        return at.takeIf { day(anchor) == id && day(now) == id && day(at) == id }
    }
}
