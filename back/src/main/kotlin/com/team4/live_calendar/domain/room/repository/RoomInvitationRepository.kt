package com.team4.live_calendar.domain.room.repository

import com.team4.live_calendar.domain.room.entity.RoomInvitation
import com.team4.live_calendar.domain.room.entity.RoomInvitationStatus
import jakarta.persistence.LockModeType
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Lock
import org.springframework.data.jpa.repository.Modifying
import org.springframework.data.jpa.repository.Query
import java.time.Instant

interface RoomInvitationRepository : JpaRepository<RoomInvitation, Long> {

    fun existsByRoomIdAndInviteeIdAndStatus(roomId: Long, inviteeId: Long, status: RoomInvitationStatus): Boolean

    // 초대 수락: 방 줄을 잠그기 전의 읽기도 잠금 읽기로 (링크 수락과 같은 이유)
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select i from RoomInvitation i where i.id = :invitationId")
    fun findForUpdate(invitationId: Long): RoomInvitation?

    // 참여하면(지정 초대·링크 어느 쪽이든) 이 방의 내 대기 초대를 수락으로 닫는다
    // 남겨 두면 나간 뒤 다시 보여서 새 초대 없이 돌아올 수 있다
    @Modifying
    @Query(
        """
        update RoomInvitation i set i.status = com.team4.live_calendar.domain.room.entity.RoomInvitationStatus.ACCEPTED,
            i.respondedAt = :now, i.updatedAt = :now
        where i.room.id = :roomId and i.invitee.id = :userId
          and i.status = com.team4.live_calendar.domain.room.entity.RoomInvitationStatus.PENDING
        """,
    )
    fun closePending(roomId: Long, userId: Long, now: Instant): Int

    // 내가 받은 대기 중 초대 (삭제된 방, 이미 참여 중인 방 제외). 화면에 방 이름·초대한 사람 닉네임을 쓰므로 같이 가져온다
    @Query(
        """
        select i from RoomInvitation i
        join fetch i.room r
        join fetch i.inviter
        where i.invitee.id = :userId
          and i.status = com.team4.live_calendar.domain.room.entity.RoomInvitationStatus.PENDING
          and r.deletedAt is null
          and not exists (
              select 1 from RoomMember m
              where m.room = r and m.user.id = :userId and m.leftAt is null
          )
        order by i.id desc
        """,
    )
    fun findPendingReceivedBy(userId: Long): List<RoomInvitation>
}
