package com.team4.live_calendar.domain.calendar.dto

import jakarta.validation.constraints.NotNull
import jakarta.validation.constraints.Positive

class CalendarMemberInvitationAcceptRequest(
    @field:NotNull
    @field:Positive
    val groupId: Long?,
)
