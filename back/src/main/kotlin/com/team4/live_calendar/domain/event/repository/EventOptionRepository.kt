package com.team4.live_calendar.domain.event.repository

import com.team4.live_calendar.domain.event.entity.Event
import com.team4.live_calendar.domain.event.entity.EventOption
import jakarta.persistence.LockModeType
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Lock
import org.springframework.data.jpa.repository.Modifying
import org.springframework.data.jpa.repository.Query

interface EventOptionRepository : JpaRepository<EventOption, Long> {

    // 이용 관계(subscribe)별로 숨김 처리한 일정 ID
    @Query("select o.event.id from EventOption o where o.subscribe.id in :subscribeIds and o.isVisible = false")
    fun findHiddenEventIds(subscribeIds: Collection<Long>): List<Long>

    // 파생 삭제의 선행 SELECT도 잠금 읽기로 해서 대기 중 커밋된 참조 줄을 놓치지 않는다.
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    fun deleteAllByEventId(eventId: Long)

    fun findBySubscribeIdAndEventId(subscribeId: Long, eventId: Long): EventOption?

    // 일정 숨김 복원: 이 이용 관계의 줄만 (다른 사람의 숨김은 그대로). 줄이 없으면 0행
    @Modifying
    @Query("delete from EventOption o where o.subscribe.id = :subscribeId and o.event.id = :eventId")
    fun deleteOfSubscribe(subscribeId: Long, eventId: Long): Int

    // 이 회원이 숨긴 일정 (모든 이용 관계, 반복 일정은 시리즈)
    @Query(
        """
        select o.event from EventOption o
        where o.subscribe.user.id = :userId and o.isVisible = false
          and o.event.deletedAt is null
        order by o.event.startAt, o.event.id
        """,
    )
    fun findHiddenEventsOfUser(userId: Long): List<Event>

    // 이 일정을 숨긴 설정 (이 일정과 이후 수정에서 새 일정으로 복사)
    @Query("select o from EventOption o where o.event.id = :eventId and o.isVisible = false")
    fun findHiddenByEventId(eventId: Long): List<EventOption>

    // "이후" 수정의 복사용: 잠금 조회(for share)라 트랜잭션의 읽기 기준과 상관없이 최신 커밋 값을 읽는다
    // 수정은 캘린더 줄을 잠그기 전 일반 조회로 읽기 기준이 정해져서, 일반 조회면 기다리는 사이 생기거나 지워진 숨김을 놓친다
    @Lock(LockModeType.PESSIMISTIC_READ)
    @Query("select o from EventOption o where o.event.id = :eventId and o.isVisible = false")
    fun findHiddenByEventIdForShare(eventId: Long): List<EventOption>

    fun deleteAllBySubscribeId(subscribeIds: Long)

    // 캘린더 삭제: 이 캘린더 일정의 숨김 설정
    // 숨김 설정의 일정·이용 관계·캘린더가 같은 캘린더라는 가정에 기대어 calendar_id로만 지운다 (스키마가 보장하지는 않음)
    @Modifying
    @Query("delete from EventOption o where o.calendar.id = :calendarId")
    fun deleteAllInCalendar(calendarId: Long): Int
}
