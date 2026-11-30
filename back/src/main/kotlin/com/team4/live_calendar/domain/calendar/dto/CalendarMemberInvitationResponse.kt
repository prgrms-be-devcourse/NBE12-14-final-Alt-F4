package com.team4.live_calendar.domain.calendar.dto

import com.team4.live_calendar.domain.calendar.entity.CalendarMemberInvitation
import com.team4.live_calendar.domain.calendar.entity.CalendarMemberInvitationStatus
import com.team4.live_calendar.domain.calendar.entity.CalendarRole
import java.time.Instant

data class CalendarMemberInvitationResponse(
    val id: Long,
    val calendarId: Long,
    val calendarName: String,
    val inviterNickname: String,
    val role: CalendarRole,
    val status: CalendarMemberInvitationStatus,
    val createdAt: Instant,
) {
    companion object {
        fun from(invitation: CalendarMemberInvitation): CalendarMemberInvitationResponse =
            CalendarMemberInvitationResponse(
                id = requireNotNull(invitation.id),
                calendarId = requireNotNull(invitation.calendar.id),
                calendarName = invitation.calendar.name,
                inviterNickname = invitation.inviter.nickname,
                role = invitation.role,
                status = invitation.status,
                createdAt = invitation.createdAt,
            )
    }
}
