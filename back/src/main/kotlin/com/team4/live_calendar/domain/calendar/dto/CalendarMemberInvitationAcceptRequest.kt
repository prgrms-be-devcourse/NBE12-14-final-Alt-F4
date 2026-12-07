package com.team4.live_calendar.domain.calendar.dto

import com.team4.live_calendar.global.publicid.PublicId
import com.team4.live_calendar.global.publicid.PublicIdKind
import jakarta.validation.constraints.NotNull
import jakarta.validation.constraints.Positive

class CalendarMemberInvitationAcceptRequest(
    @field:NotNull
    @field:Positive
    @PublicId(PublicIdKind.GROUP) val groupId: Long?,
)
