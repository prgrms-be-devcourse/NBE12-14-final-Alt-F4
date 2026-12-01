package com.team4.live_calendar.domain.event.repository

import com.team4.live_calendar.domain.event.entity.EventException
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Modifying
import org.springframework.data.jpa.repository.Query
import java.time.Instant

interface EventExceptionRepository : JpaRepository<EventException, Long> {

    fun deleteAllByEventId(eventId: Long)

    // 이 일정과 이후: 자른 지점(recurrenceId) 이후 회차의 예외 삭제
    fun deleteAllByEventIdAndRecurrenceIdGreaterThanEqual(eventId: Long, recurrenceId: Instant)

    // 회차 하나의 예외 (recurrenceId = 원래 회차 시작). 유일 제약으로 한 줄뿐이다
    fun findByEventIdAndRecurrenceId(eventId: Long, recurrenceId: Instant): EventException?

    // 펼친 회차 시작 범위 [from, to] 안의 예외 (기간 조회에서 펼친 회차를 빼는 데 사용)
    @Query(
        """
        select x from EventException x
        where x.event.id in :eventIds
          and x.recurrenceId >= :from
          and x.recurrenceId <= :to
        """,
    )
    fun findAllInRecurrenceRange(eventIds: Collection<Long>, from: Instant, to: Instant): List<EventException>

    // [from, to) 기간과 겹치도록 바뀐 회차 (다른 날로 옮긴 회차 포함)
    @Query(
        """
        select x from EventException x
        join fetch x.event e
        where e.calendar.id in :calendarIds
          and x.type = com.team4.live_calendar.domain.event.entity.EventExceptionType.MODIFIED
          and e.deletedAt is null
          and x.startAt < :to
          and x.endAt > :from
        """,
    )
    fun findModifiedOverlapping(calendarIds: Collection<Long>, from: Instant, to: Instant): List<EventException>

    // 캘린더 휴지통 목록의 회차: 휴지통에 없는 시리즈의 만료 전 휴지통 회차, 최근 삭제순
    // 시리즈가 휴지통에 있으면 빼고 시리즈를 먼저 복원하게 한다 (복원하면 다시 나온다)
    @Query(
        """
        select x from EventException x
        join fetch x.event e
        where e.calendar.id = :calendarId
          and e.deletedAt is null
          and x.type = com.team4.live_calendar.domain.event.entity.EventExceptionType.DELETED
          and x.deletedAt >= :cutoff
        order by x.deletedAt desc, x.id desc
        """,
    )
    fun findTrashedOccurrencesInCalendar(calendarId: Long, cutoff: Instant): List<EventException>

    // 만료 회차 정리 대상 (잠그지 않는다. 하나씩 시리즈 줄을 잠가 비운다)
    @Query(
        """
        select new com.team4.live_calendar.domain.event.repository.ExpiredOccurrence(x.id, x.event.id)
        from EventException x
        where x.type = com.team4.live_calendar.domain.event.entity.EventExceptionType.DELETED
          and x.deletedAt < :cutoff
        order by x.event.id, x.id
        """,
    )
    fun findExpiredTrashedOccurrences(cutoff: Instant): List<ExpiredOccurrence>

    // "모든 일정"에서 글자만 바꿀 때: 내용이 있는 예외(start_at 있음) 가운데 그 칸이 시리즈의 옛 값과 같은 줄만 새 값으로
    // 일부러 다른 글자로 바꾼 회차는 그대로 둔다. 내용 없는 DELETED 줄은 건드리지 않는다 (복원 때 "바꾼 내용 있음"으로 보이지 않게)
    // 일괄 UPDATE라 Auditing을 거치지 않아 updated_at을 직접 넣는다
    // clearAutomatically는 쓰지 않는다 (같은 트랜잭션의 일정이 분리되면 안 된다). 영속성 컨텍스트에 이미 불러온 예외 줄은 옛 값이 남는다
    // (ALL 경로는 예외를 불러오지 않는다. 첫 회차 "이후"는 그 회차 줄을 불러오고, 그 회차를 옮겨 둔 경우 일괄 UPDATE가 그 줄도 바꾼다.
    //  이 트랜잭션에서 그 줄을 다시 읽거나 고치지 않으므로 무해)
    @Modifying
    @Query(
        """
        update EventException x set x.title = :newTitle, x.updatedAt = :now
        where x.event.id = :eventId and x.startAt is not null and x.title = :oldTitle
        """,
    )
    fun updateTitleOfUnchanged(eventId: Long, oldTitle: String, newTitle: String, now: Instant): Int

    // null도 같은 값으로 본다 (설명이 없던 시리즈에 설명을 넣으면 설명을 안 바꾼 회차에도)
    @Modifying
    @Query(
        """
        update EventException x set x.description = :newDescription, x.updatedAt = :now
        where x.event.id = :eventId and x.startAt is not null
          and (x.description = :oldDescription or (x.description is null and :oldDescription is null))
        """,
    )
    fun updateDescriptionOfUnchanged(eventId: Long, oldDescription: String?, newDescription: String?, now: Instant): Int

    @Modifying
    @Query(
        """
        update EventException x set x.location = :newLocation, x.updatedAt = :now
        where x.event.id = :eventId and x.startAt is not null
          and (x.location = :oldLocation or (x.location is null and :oldLocation is null))
        """,
    )
    fun updateLocationOfUnchanged(eventId: Long, oldLocation: String?, newLocation: String?, now: Instant): Int

    // 캘린더 삭제: 이 캘린더 일정의 회차 예외
    @Modifying
    @Query("delete from EventException x where x.event.id in (select e.id from Event e where e.calendar.id = :calendarId)")
    fun deleteAllInCalendar(calendarId: Long): Int
}

// 만료된 휴지통 회차 (예외 줄 id, 시리즈 일정 id)
data class ExpiredOccurrence(val exceptionId: Long, val eventId: Long)
