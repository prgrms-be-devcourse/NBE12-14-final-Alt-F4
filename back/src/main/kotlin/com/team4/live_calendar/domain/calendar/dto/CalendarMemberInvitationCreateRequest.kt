package com.team4.live_calendar.domain.calendar.dto

import com.team4.live_calendar.domain.calendar.entity.CalendarRole
import com.team4.live_calendar.global.publicid.PublicId
import com.team4.live_calendar.global.publicid.PublicIdKind

class CalendarMemberInvitationCreateRequest(
    @PublicId(PublicIdKind.USER) val inviteeTag: Long,
    val role: CalendarRole,
)