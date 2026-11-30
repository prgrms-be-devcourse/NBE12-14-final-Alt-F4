package com.team4.live_calendar.domain.calendar.dto

import com.team4.live_calendar.domain.calendar.entity.CalendarRole
import java.time.Instant

data class CalendarInviteLinkResponse(
    val token: String,
    val role: CalendarRole,
    val expiresAt: Instant,
    val createdAt: Instant,
)
