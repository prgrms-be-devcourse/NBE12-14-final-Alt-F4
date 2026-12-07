package com.team4.live_calendar.domain.calendar.dto

import com.team4.live_calendar.domain.calendar.entity.CalendarMemberInvitation
import com.team4.live_calendar.domain.calendar.entity.CalendarMemberInvitationStatus
import com.team4.live_calendar.domain.calendar.entity.CalendarRole
import com.team4.live_calendar.global.publicid.PublicId
import com.team4.live_calendar.global.publicid.PublicIdKind
import java.time.Instant

data class CalendarMemberInvitationResponse(
    @PublicId(PublicIdKind.CALENDAR_INVITATION) val id: Long,
    @PublicId(PublicIdKind.CALENDAR) val calendarId: Long,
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
