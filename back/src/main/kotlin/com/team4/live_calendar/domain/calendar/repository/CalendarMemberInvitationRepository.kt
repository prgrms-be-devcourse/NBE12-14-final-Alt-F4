package com.team4.live_calendar.domain.calendar.repository

import com.team4.live_calendar.domain.calendar.entity.CalendarMemberInvitation
import com.team4.live_calendar.domain.calendar.entity.CalendarMemberInvitationStatus
import jakarta.persistence.LockModeType
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Lock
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

    @Query(
        """
        select i from CalendarMemberInvitation i
        join fetch i.calendar
        join fetch i.inviter
        where i.invitee.id = :userId
          and i.status = :status
          and not exists (
              select 1 from Subscribe s
              where s.user.id = :userId and s.calendar = i.calendar
          )
        order by i.id desc
        """,
    )
    fun findReceivedByUserIdAndStatus(
        userId: Long,
        status: CalendarMemberInvitationStatus,
    ): List<CalendarMemberInvitation>

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select i from CalendarMemberInvitation i where i.id = :invitationId and i.invitee.id = :userId")
    fun findReceivedForUpdate(invitationId: Long, userId: Long): CalendarMemberInvitation?
}
