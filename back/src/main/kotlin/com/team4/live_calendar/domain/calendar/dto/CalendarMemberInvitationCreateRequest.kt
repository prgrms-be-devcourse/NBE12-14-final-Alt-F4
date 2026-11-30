package com.team4.live_calendar.domain.calendar.dto

import com.team4.live_calendar.domain.calendar.entity.CalendarRole
import jakarta.validation.constraints.NotBlank

class CalendarMemberInvitationCreateRequest(
    @field:NotBlank
    val inviteeTag: String,
    val role: CalendarRole,
)