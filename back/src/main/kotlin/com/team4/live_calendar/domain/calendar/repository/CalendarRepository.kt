package com.team4.live_calendar.domain.calendar.repository

import com.team4.live_calendar.domain.calendar.entity.Calendar
import jakarta.persistence.LockModeType
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Lock
import org.springframework.data.jpa.repository.Modifying
import org.springframework.data.jpa.repository.Query

interface CalendarRepository : JpaRepository<Calendar, Long> {

    // 이용 관계를 빼거나 캘린더를 지우기 전에 캘린더 줄을 잠근다 (같은 캘린더의 요청을 차례로 처리)
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select c from Calendar c where c.id = :calendarId")
    fun findForUpdate(calendarId: Long): Calendar?

    // 캘린더 삭제: 마지막으로 캘린더 자체
    @Modifying
    @Query("delete from Calendar c where c.id = :calendarId")
    fun deleteCalendar(calendarId: Long): Int
}
