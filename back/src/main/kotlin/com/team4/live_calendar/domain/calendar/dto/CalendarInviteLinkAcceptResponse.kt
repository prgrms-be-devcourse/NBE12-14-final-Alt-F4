package com.team4.live_calendar.domain.calendar.dto

import com.team4.live_calendar.global.publicid.PublicId
import com.team4.live_calendar.global.publicid.PublicIdKind

data class CalendarInviteLinkAcceptResponse(
    @PublicId(PublicIdKind.CALENDAR) val calendarId: Long,
)
