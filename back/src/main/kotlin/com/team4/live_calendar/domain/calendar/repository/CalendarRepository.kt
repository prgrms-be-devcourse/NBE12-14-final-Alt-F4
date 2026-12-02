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

    // 일정 수정·숨기기·보이기, 카테고리 숨기기·보이기: 캘린더 줄을 S로 먼저 잠근다 (for share)
    // 캘린더 삭제가 캘린더 X → 일정 X 순서라, 새 줄 INSERT(FK가 캘린더 줄 S)를 하는 쪽도 캘린더 줄부터 잠가 순서를 맞춘다
    // S끼리는 막지 않아 같은 캘린더의 수정·숨기기는 서로 기다리지 않는다. 캘린더가 지워졌으면 null
    @Lock(LockModeType.PESSIMISTIC_READ)
    @Query("select c from Calendar c where c.id = :calendarId")
    fun lockForShare(calendarId: Long): Calendar?

    // 캘린더 삭제: 마지막으로 캘린더 자체
    @Modifying
    @Query("delete from Calendar c where c.id = :calendarId")
    fun deleteCalendar(calendarId: Long): Int
}
