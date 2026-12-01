package com.team4.live_calendar.domain.room.repository

import com.team4.live_calendar.domain.room.entity.RoomInviteLink
import jakarta.persistence.LockModeType
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Lock
import org.springframework.data.jpa.repository.Query

interface RoomInviteLinkRepository : JpaRepository<RoomInviteLink, Long> {
    // 재발급·폐기할 때 쓰던 링크 (보통 1개)
    fun findAllByRoomIdAndRevokedAtIsNull(roomId: Long): List<RoomInviteLink>

    fun findByTokenHashAndRevokedAtIsNull(tokenHash: String): RoomInviteLink?

    // 링크 수락: 방 줄을 잠그기 전의 읽기도 잠금 읽기로 해서, 방 잠금 뒤의 일반 조회가 최신 커밋을 보게 한다
    // (InnoDB REPEATABLE READ는 첫 일반 조회 때 읽기 기준을 정한다)
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select l from RoomInviteLink l where l.tokenHash = :tokenHash and l.revokedAt is null")
    fun findActiveForUpdate(tokenHash: String): RoomInviteLink?
    
}
