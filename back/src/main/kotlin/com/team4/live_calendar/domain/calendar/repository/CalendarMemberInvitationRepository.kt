package com.team4.live_calendar.domain.calendar.repository

import com.team4.live_calendar.domain.calendar.entity.CalendarMemberInvitation
import com.team4.live_calendar.domain.calendar.entity.CalendarMemberInvitationStatus
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Modifying
import org.springframework.data.jpa.repository.Query

interface CalendarMemberInvitationRepository : JpaRepository<CalendarMemberInvitation, Long> {

    fun existsByCalendarIdAndInviteeIdAndStatus(
        calendarId: Long,
        inviteeId: Long,
        status: CalendarMemberInvitationStatus,
    ): Boolean

    @Modifying
    @Query("delete from CalendarMemberInvitation i where i.calendar.id = :calendarId")
    fun deleteAllInCalendar(calendarId: Long): Int
}