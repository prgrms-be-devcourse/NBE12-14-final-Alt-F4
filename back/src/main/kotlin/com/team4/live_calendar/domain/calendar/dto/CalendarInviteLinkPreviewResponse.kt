package com.team4.live_calendar.domain.calendar.dto

import com.team4.live_calendar.domain.calendar.entity.CalendarInvitation
import com.team4.live_calendar.domain.calendar.entity.CalendarRole
import java.time.Instant

data class CalendarInviteLinkPreviewResponse(
    val calendarId: Long,
    val calendarName: String,
    val role: CalendarRole,
    val expiresAt: Instant,
    val alreadyMember: Boolean,
) {
    companion object {
        fun from(link: CalendarInvitation, alreadyMember: Boolean): CalendarInviteLinkPreviewResponse =
            CalendarInviteLinkPreviewResponse(
                calendarId = requireNotNull(link.calendar.id),
                calendarName = link.calendar.name,
                role = link.role,
                expiresAt = link.expiresAt,
                alreadyMember = alreadyMember,
            )
    }
}
