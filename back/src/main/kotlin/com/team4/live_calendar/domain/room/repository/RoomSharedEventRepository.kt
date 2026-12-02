package com.team4.live_calendar.domain.room.repository

import com.team4.live_calendar.domain.room.entity.RoomSharedEvent
import com.team4.live_calendar.domain.room.entity.SchedulingRoom
import jakarta.persistence.LockModeType
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Lock
import org.springframework.data.jpa.repository.Modifying
import org.springframework.data.jpa.repository.Query

interface RoomSharedEventRepository : JpaRepository<RoomSharedEvent, Long> {

    // 파생 삭제의 선행 SELECT도 최신 잠금 읽기로 수행한다.
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    fun deleteAllByEventId(eventId: Long)

    fun findAllByMemberId(memberId: Long): List<RoomSharedEvent>

    // 나간 참여자의 공유 일정 정리 (다시 참여해도 이전 공유는 돌아오지 않는다)
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    fun deleteAllByMemberId(memberId: Long)

    // 방 삭제 시 개인 원본 일정은 유지하고 이 방에 올린 공유 관계만 정리한다.
    @Modifying
    @Query("delete from RoomSharedEvent s where s.member.room.id = :roomId")
    fun deleteAllInRoom(roomId: Long): Int

    // 현재 참여자가 공유한 것만 (나간 회원 것은 나가기에서 지우지만 한 번 더 거른다)
    // 공유한 사람이 지금도 그 캘린더를 이용 중인 것만 (구독 해지·다른 방 나가기로 못 보게 된 캘린더의 일정은 뺀다)
    // 응답에 닉네임·캘린더 이름을 쓰므로 같이 가져온다
    @Query(
        """
        select s from RoomSharedEvent s
        join fetch s.member m
        join fetch m.user
        join fetch s.event e
        join fetch e.calendar
        where m.room.id = :roomId
          and m.leftAt is null
          and e.deletedAt is null
          and exists (
              select 1 from Subscribe sub
              where sub.user = m.user and sub.calendar = e.calendar
          )
        """,
    )
    fun findAllActiveInRoom(roomId: Long): List<RoomSharedEvent>

    // 이 일정의 조율방 공유 (이 일정과 이후 수정에서 새 일정으로 복사)
    fun findAllByEventId(eventId: Long): List<RoomSharedEvent>

    // 위와 같지만 잠금 조회(for share)로 최신 커밋 값을 읽는다 ("이후" 수정의 복사용, EventOptionRepository.findHiddenByEventIdForShare와 같은 이유)
    @Lock(LockModeType.PESSIMISTIC_READ)
    @Query("select s from RoomSharedEvent s where s.event.id = :eventId")
    fun findAllByEventIdForShare(eventId: Long): List<RoomSharedEvent>

    // 캘린더 삭제: 이 캘린더 일정의 조율방 공유 (다른 사람의 방에 공유한 것도 포함)
    @Modifying
    @Query("delete from RoomSharedEvent r where r.event.id in (select e.id from Event e where e.calendar.id = :calendarId)")
    fun deleteAllInCalendar(calendarId: Long): Int

    // 방 공유 일정 신호(SharedEventRoomSignals)를 보낼 방: 나간 참여자·삭제된 방만 뺀다
    // 일정 휴지통·이용 관계는 보지 않는다 (휴지통 이동 직후·복원 직전·이용 관계 삭제 직후에도 찾아야 한다)

    // 이 일정을 공유한 방
    @Query(
        """
        select distinct m.room from RoomSharedEvent s
        join s.member m
        where s.event.id = :eventId
          and m.leftAt is null
          and m.room.deletedAt is null
        """,
    )
    fun findRoomsSharingEvent(eventId: Long): List<SchedulingRoom>

    // 이 캘린더 일정을 공유한 방
    @Query(
        """
        select distinct m.room from RoomSharedEvent s
        join s.member m
        where s.event.calendar.id = :calendarId
          and m.leftAt is null
          and m.room.deletedAt is null
        """,
    )
    fun findRoomsSharingCalendar(calendarId: Long): List<SchedulingRoom>

    // 이 사람이 이 캘린더 일정을 공유한 방
    @Query(
        """
        select distinct m.room from RoomSharedEvent s
        join s.member m
        where m.user.id = :userId
          and s.event.calendar.id = :calendarId
          and m.leftAt is null
          and m.room.deletedAt is null
        """,
    )
    fun findRoomsSharingUserCalendar(userId: Long, calendarId: Long): List<SchedulingRoom>
}
