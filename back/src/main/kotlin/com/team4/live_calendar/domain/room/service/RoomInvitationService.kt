package com.team4.live_calendar.domain.room.service

import com.team4.live_calendar.domain.room.dto.RoomInvitationCreateRequest
import com.team4.live_calendar.domain.room.dto.RoomInvitationResponse
import com.team4.live_calendar.domain.room.dto.RoomJoinRequest
import com.team4.live_calendar.domain.room.dto.RoomJoinResponse
import com.team4.live_calendar.domain.room.entity.RoomInvitation
import com.team4.live_calendar.domain.room.entity.RoomInvitationStatus
import com.team4.live_calendar.domain.room.repository.RoomInvitationRepository
import com.team4.live_calendar.domain.room.repository.RoomMemberRepository
import com.team4.live_calendar.domain.user.repository.UserRepository
import com.team4.live_calendar.global.exception.BusinessException
import com.team4.live_calendar.global.exception.ErrorCode
import com.team4.live_calendar.global.publicid.PublicIds
import org.hibernate.exception.ConstraintViolationException
import org.springframework.dao.DataIntegrityViolationException
import org.springframework.data.repository.findByIdOrNull
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Instant

@Service
@Transactional(readOnly = true)
class RoomInvitationService(
    private val roomInvitationRepository: RoomInvitationRepository,
    private val roomMemberRepository: RoomMemberRepository,
    private val userRepository: UserRepository,
    private val roomAccess: RoomAccess,
    private val publicIds: PublicIds,
    private val roomMembership: RoomMembership,
    private val roomLocks: RoomLocks,
) {

    @Transactional
    // roomId는 방 코드(Sqids), inviteeTag는 회원 태그(Sqids)
    fun invite(userId: Long, roomId: String, request: RoomInvitationCreateRequest): RoomInvitationResponse {
        val room = roomAccess.ownedRoom(roomId, userId)
        val roomPk = requireNotNull(room.id)
        // 못 읽는 태그, 탈퇴한 회원도 없는 회원과 같은 404
        val inviteeId = publicIds.user.decode(request.inviteeTag)
            ?: throw BusinessException(ErrorCode.USER_NOT_FOUND)
        val invitee = userRepository.findByIdAndDeletedAtIsNull(inviteeId)
            ?: throw BusinessException(ErrorCode.USER_NOT_FOUND)

        // 나갔던 회원은 현재 참여자가 아니므로 다시 초대할 수 있다
        if (roomMemberRepository.findCurrentMember(roomPk, inviteeId) != null) {
            throw BusinessException(ErrorCode.ALREADY_ROOM_MEMBER)
        }
        if (roomInvitationRepository.existsByRoomIdAndInviteeIdAndStatus(
                roomPk,
                inviteeId,
                RoomInvitationStatus.PENDING
            )
        ) {
            throw BusinessException(ErrorCode.DUPLICATE_INVITATION)
        }

        // 위 확인과 저장 사이에 같은 초대가 동시에 들어오면 대기 초대 UNIQUE(V14)가 막는다
        val invitation = try {
            roomInvitationRepository.saveAndFlush(RoomInvitation.create(room, room.owner, invitee))
        } catch (e: DataIntegrityViolationException) {
            if (e.violatesConstraint(PENDING_UNIQUE)) throw BusinessException(ErrorCode.DUPLICATE_INVITATION)
            throw e
        }
        return RoomInvitationResponse.from(invitation, publicIds)
    }

    // 알림 기능이 생기기 전까지 프론트는 이 목록으로 "받은 초대"를 보여 준다
    fun findPendingReceived(userId: Long): List<RoomInvitationResponse> =
        roomInvitationRepository.findPendingReceivedBy(userId).map { RoomInvitationResponse.from(it, publicIds) }

    @Transactional
    fun accept(userId: Long, invitationId: Long, request: RoomJoinRequest): RoomJoinResponse {
        // 초대 → 방 줄 순서로 잠그고 나서 삭제 여부를 본다 (링크 수락과 같은 순서, 방 삭제와 겹치면 차례로)
        val invitation = roomInvitationRepository.findForUpdate(invitationId)
        // 남에게 온 초대도 "없는 초대"로 답한다 (초대 ID를 바꿔 가며 남의 초대를 확인하지 못하게)
        if (invitation == null || invitation.invitee.id != userId) {
            throw BusinessException(ErrorCode.INVITATION_NOT_FOUND)
        }
        // 탈퇴해도 받은 초대는 남는다. 남은 Access Token으로 수락하면 나갈 수 없는 참여자가 남는다
        if (invitation.invitee.deletedAt != null) throw BusinessException(ErrorCode.USER_NOT_FOUND)
        val room = roomLocks.lockActive(requireNotNull(invitation.room.id))
            ?: throw BusinessException(ErrorCode.INVITATION_NOT_FOUND)
        val roomCode = publicIds.room.encode(requireNotNull(room.id))
        val group = roomMembership.myGroup(userId, request.groupId)

        when (invitation.status) {
            RoomInvitationStatus.PENDING -> invitation.accept(Instant.now())
            // 수락 버튼을 두 번 누른 경우는 성공으로. 수락 후 나간 회원은 새 초대가 필요하다
            RoomInvitationStatus.ACCEPTED ->
                if (roomMemberRepository.findCurrentMember(requireNotNull(room.id), userId) != null) {
                    return RoomJoinResponse(roomCode)
                } else {
                    throw BusinessException(ErrorCode.INVITATION_ALREADY_RESPONDED)
                }

            RoomInvitationStatus.DECLINED -> throw BusinessException(ErrorCode.INVITATION_ALREADY_RESPONDED)
        }

        roomMembership.join(room, invitation.invitee, group)
        return RoomJoinResponse(roomCode)
    }

    private fun DataIntegrityViolationException.violatesConstraint(constraintName: String): Boolean =
        generateSequence<Throwable>(this) { it.cause }
            .filterIsInstance<ConstraintViolationException>()
            .any { it.constraintName?.substringAfterLast('.') == constraintName }

    companion object {
        private const val PENDING_UNIQUE = "uk_room_invitations_pending"
    }

}
