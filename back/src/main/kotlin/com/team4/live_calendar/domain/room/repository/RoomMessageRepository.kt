package com.team4.live_calendar.domain.room.repository

import com.team4.live_calendar.domain.room.entity.RoomMessage
import org.springframework.data.domain.Pageable
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Query

interface RoomMessageRepository : JpaRepository<RoomMessage, Long> {

    // 최신순. before가 있으면 그 메시지보다 오래된 것만 (위로 스크롤해 더 불러오기)
    // 응답에 보낸 사람의 닉네임을 쓰므로 같이 가져온다
    @Query(
        """
        select m from RoomMessage m
        join fetch m.member mem
        join fetch mem.user
        where mem.room.id = :roomId
          and (:before is null or m.id < :before)
        order by m.id desc
        """,
    )
    fun findRecent(roomId: Long, before: Long?, pageable: Pageable): List<RoomMessage>

    // 같은 사람이 같은 클라이언트 id로 이미 보낸 메시지 (다시 보낸 요청)
    fun findByMemberIdAndClientMessageId(memberId: Long, clientMessageId: String): RoomMessage?
}
