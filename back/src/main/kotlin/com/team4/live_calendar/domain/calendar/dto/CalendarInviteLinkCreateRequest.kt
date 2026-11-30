package com.team4.live_calendar.domain.calendar.dto

import com.team4.live_calendar.domain.calendar.entity.CalendarRole
import jakarta.validation.constraints.NotNull

class CalendarInviteLinkCreateRequest(
    @field:NotNull
    val role: CalendarRole?,
)
