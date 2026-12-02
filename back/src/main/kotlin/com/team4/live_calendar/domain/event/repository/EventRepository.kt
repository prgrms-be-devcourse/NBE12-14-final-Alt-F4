package com.team4.live_calendar.domain.event.repository

import com.team4.live_calendar.domain.event.entity.Event
import jakarta.persistence.LockModeType
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Lock
import org.springframework.data.jpa.repository.Modifying
import org.springframework.data.jpa.repository.Query
import java.time.Instant

interface EventRepository : JpaRepository<Event, Long> {

    // 일정 수정·삭제: 일정 줄을 잠가 같은 일정의 동시 요청을 차례로 처리한다. 휴지통 일정은 없는 것으로 본다
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select e from Event e where e.id = :id and e.deletedAt is null")
    fun findForUpdate(id: Long): Event?

    // 캘린더 줄을 먼저 잠그려고 일정의 캘린더 id만 읽는다 (잠그지 않는 일반 조회. 엔티티가 아니라 1차 캐시에 일정이 남지 않는다)
    // 일정 id로 캘린더만 잠그는 조인 잠금(for share of 캘린더)은 일정 쪽을 일반 조회로 읽어 read view를 만들어서 쓰지 않는다
    @Query("select e.calendar.id from Event e where e.id = :id")
    fun findCalendarIdById(id: Long): Long?

    // 조율방 공유: 캘린더 잠금 뒤 최신 활성 일정들을 읽고 FK INSERT가 끝날 때까지 지킨다.
    @Query("select distinct e.calendar.id from Event e where e.id in :ids")
    fun findCalendarIdsByIds(ids: Collection<Long>): List<Long>

    @Lock(LockModeType.PESSIMISTIC_READ)
    @Query("select e from Event e where e.id in :ids and e.deletedAt is null order by e.id")
    fun findActiveForShare(ids: Collection<Long>): List<Event>

    // 휴지통 복원·영구 삭제: 만료 전(deletedAt >= cutoff) 휴지통 일정만 잠가 읽는다
    // is not null은 읽기 쉽게 둔 중복이다 (SQL에서 NULL >= ?는 거짓)
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select e from Event e where e.id = :id and e.deletedAt is not null and e.deletedAt >= :cutoff")
    fun findTrashedForUpdate(id: Long, cutoff: Instant): Event?

    // 자동 삭제: 만료된(deletedAt < cutoff) 휴지통 일정만 잠가 읽는다
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select e from Event e where e.id = :id and e.deletedAt < :cutoff")
    fun findExpiredForUpdate(id: Long, cutoff: Instant): Event?

    // 자동 삭제 대상 id (잠그지 않는다. 하나씩 따로 잠가 지운다)
    @Query("select e.id from Event e where e.deletedAt < :cutoff order by e.id")
    fun findExpiredTrashIds(cutoff: Instant): List<Long>

    // 만료 회차 정리: 휴지통 여부와 상관없이 일정 줄만 잠근다 (시리즈가 휴지통에 있어도 회차는 정리한다)
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select e.id from Event e where e.id = :id")
    fun lockById(id: Long): Long?

    // 캘린더 휴지통 목록: 만료 전 일정, 최근 삭제순
    @Query(
        """
        select e from Event e
        where e.calendar.id = :calendarId
          and e.deletedAt >= :cutoff
        order by e.deletedAt desc, e.id desc
        """,
    )
    fun findTrashInCalendar(calendarId: Long, cutoff: Instant): List<Event>

    // 캘린더 삭제: 이 캘린더의 일정 줄을 id 순으로 잠근다 (일정 수정과 같은 순서로 잠가 데드락을 막는다). 휴지통 일정도 포함
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select e.id from Event e where e.calendar.id = :calendarId order by e.id")
    fun lockAllInCalendar(calendarId: Long): List<Long>

    // [from, to) 기간과 조금이라도 겹치는 반복 없는 일정
    @Query(
        """
        select e from Event e
        where e.calendar.id in :calendarIds
          and e.rrule is null
          and e.deletedAt is null
          and e.startAt < :to
          and e.endAt > :from
        order by e.startAt, e.id
        """,
    )
    fun findSingleOverlapping(calendarIds: Collection<Long>, from: Instant, to: Instant): List<Event>

    // [from, to) 기간에 회차가 있을 수 있는 반복 일정 (recurUntil이 null이면 끝없이 반복)
    @Query(
        """
        select e from Event e
        where e.calendar.id in :calendarIds
          and e.rrule is not null
          and e.deletedAt is null
          and e.startAt < :to
          and (e.recurUntil is null or e.recurUntil > :from)
        """,
    )
    fun findRecurringCandidates(calendarIds: Collection<Long>, from: Instant, to: Instant): List<Event>

    // 캘린더 삭제: 이 캘린더의 일정 (카테고리보다 먼저). 휴지통 일정도 포함
    @Modifying
    @Query("delete from Event e where e.calendar.id = :calendarId")
    fun deleteAllInCalendar(calendarId: Long): Int

    // 카테고리 삭제: 일정은 남기고 카테고리 칸만 비운다 (반복 일정 포함). 휴지통 일정도 포함
    // 벌크 update라 Auditing을 거치지 않아 updated_at은 바뀌지 않는다. version은 올린다
    // (열린 수정 폼이 엉뚱한 400 대신 409를 받도록)
    @Modifying
    @Query("update Event e set e.category = null, e.version = e.version + 1 where e.category.id = :categoryId")
    fun clearCategory(categoryId: Long): Int
}
