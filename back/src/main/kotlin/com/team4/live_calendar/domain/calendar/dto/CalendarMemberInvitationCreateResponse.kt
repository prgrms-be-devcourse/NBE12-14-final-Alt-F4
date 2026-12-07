package com.team4.live_calendar.domain.calendar.dto

import com.team4.live_calendar.global.publicid.PublicId
import com.team4.live_calendar.global.publicid.PublicIdKind

data class CalendarMemberInvitationCreateResponse(
    @PublicId(PublicIdKind.CALENDAR_INVITATION) val id: Long,
)
