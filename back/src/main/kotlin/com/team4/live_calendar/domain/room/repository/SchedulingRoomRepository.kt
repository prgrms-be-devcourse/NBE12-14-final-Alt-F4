package com.team4.live_calendar.domain.room.repository

import com.team4.live_calendar.domain.room.entity.SchedulingRoom
import jakarta.persistence.LockModeType
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Lock
import org.springframework.data.jpa.repository.Query

interface SchedulingRoomRepository : JpaRepository<SchedulingRoom, Long> {

    // 이 캘린더를 공통 캘린더로 쓰는 조율방이 있는지 (있으면 캘린더 삭제를 막는다)
    fun existsByCalendarId(calendarId: Long): Boolean

    // 방 삭제와 참여 수락을 차례로 처리한다 (같은 방의 요청은 이 줄을 먼저 잠근다)
    // 잠금 읽기라 다른 트랜잭션이 방금 커밋한 삭제(deleted_at)까지 본다
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select r from SchedulingRoom r where r.id = :roomId")
    fun findForUpdate(roomId: Long): SchedulingRoom?

    // WHERE도 최신 잠금 읽기로 검사한다. 같은 트랜잭션에서 미리 읽은 삭제 전 엔티티를 믿지 않는다.
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select r from SchedulingRoom r where r.id = :roomId and r.deletedAt is null")
    fun findActiveForUpdate(roomId: Long): SchedulingRoom?

    // 내가 지금 참여 중인 방 (나간 방·삭제된 방 제외), 최근에 만든 방부터
    @Query(
        """
        select r from SchedulingRoom r
        join RoomMember m on m.room = r
        where m.user.id = :userId
          and m.leftAt is null
          and r.deletedAt is null
        order by r.id desc
        """,
    )
    fun findActiveRoomsOf(userId: Long): List<SchedulingRoom>
}
