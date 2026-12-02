package com.team4.live_calendar.domain.calendar.service

import com.team4.live_calendar.domain.calendar.dto.CalendarMemberInvitationAcceptRequest
import com.team4.live_calendar.domain.calendar.dto.CalendarMemberInvitationCreateRequest
import com.team4.live_calendar.domain.calendar.dto.CalendarMemberInvitationResponse
import com.team4.live_calendar.domain.calendar.entity.CalendarMemberInvitation
import com.team4.live_calendar.domain.calendar.entity.CalendarMemberInvitationStatus
import com.team4.live_calendar.domain.calendar.entity.CalendarRole
import com.team4.live_calendar.domain.calendar.entity.Subscribe
import com.team4.live_calendar.domain.calendar.repository.CalendarGroupRepository
import com.team4.live_calendar.domain.calendar.repository.CalendarMemberInvitationRepository
import com.team4.live_calendar.domain.calendar.repository.CalendarRepository
import com.team4.live_calendar.domain.calendar.repository.SubscribeRepository
import com.team4.live_calendar.domain.room.realtime.SharedEventRoomSignals
import com.team4.live_calendar.domain.user.repository.UserRepository
import com.team4.live_calendar.global.exception.BusinessException
import com.team4.live_calendar.global.exception.ErrorCode
import com.team4.live_calendar.global.publicid.PublicIds
import com.team4.live_calendar.global.websocket.DisplayChangedEvent
import org.hibernate.exception.ConstraintViolationException
import org.springframework.context.ApplicationEventPublisher
import org.springframework.dao.DataIntegrityViolationException
import org.springframework.data.repository.findByIdOrNull
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Instant

@Service
@Transactional(readOnly = true)
class CalendarMemberInvitationService(
    private val calendarRepository: CalendarRepository,
    private val subscribeRepository: SubscribeRepository,
    private val calendarGroupRepository: CalendarGroupRepository,
    private val userRepository: UserRepository,
    private val calendarMemberInvitationRepository: CalendarMemberInvitationRepository,
    private val publicIds: PublicIds,
    private val eventPublisher: ApplicationEventPublisher,
    private val sharedEventRoomSignals: SharedEventRoomSignals,
) {

    @Transactional
    fun invite(
        userId: Long,
        calendarId: Long,
        request: CalendarMemberInvitationCreateRequest,
    ): Long {
        val calendar = calendarRepository.findByIdOrNull(calendarId)
            ?: throw BusinessException(ErrorCode.CALENDAR_NOT_FOUND)

        val owner = subscribeRepository.findByUserIdAndCalendarIdAndRole(
            userId = userId,
            calendarId = calendarId,
            role = CalendarRole.OWNER,
        ) ?: throw BusinessException(ErrorCode.FORBIDDEN)

        if (request.role != CalendarRole.VIEWER && request.role != CalendarRole.EDITOR) {
            throw BusinessException(ErrorCode.INVALID_INPUT)
        }

        val inviteeId = publicIds.user.decode(request.inviteeTag)
            ?: throw BusinessException(ErrorCode.USER_NOT_FOUND)
        val invitee = userRepository.findByIdAndDeletedAtIsNull(inviteeId)
            ?: throw BusinessException(ErrorCode.USER_NOT_FOUND)

        if (subscribeRepository.existsByUserIdAndCalendarId(inviteeId, calendarId)) {
            throw BusinessException(ErrorCode.CALENDAR_RELATION_ALREADY_EXISTS)
        }

        val pendingInvitationExists = calendarMemberInvitationRepository.existsByCalendarIdAndInviteeIdAndStatus(
            calendarId = calendarId,
            inviteeId = inviteeId,
            status = CalendarMemberInvitationStatus.PENDING,
        )
        if (pendingInvitationExists) {
            throw BusinessException(ErrorCode.DUPLICATE_INVITATION)
        }

        val invitation = CalendarMemberInvitation.create(
            calendar = calendar,
            inviter = owner.user,
            invitee = invitee,
            role = request.role,
        )

        val saved = try {
            calendarMemberInvitationRepository.saveAndFlush(invitation)
        } catch (e: DataIntegrityViolationException) {
            if (e.violatesConstraint("uk_cmi_pending")) {
                throw BusinessException(ErrorCode.DUPLICATE_INVITATION)
            }
            throw e
        }

        return checkNotNull(saved.id)
    }

    fun findPendingReceived(userId: Long): List<CalendarMemberInvitationResponse> =
        calendarMemberInvitationRepository.findReceivedByUserIdAndStatus(
            userId = userId,
            status = CalendarMemberInvitationStatus.PENDING,
        ).map { invitation -> CalendarMemberInvitationResponse.from(invitation) }

    @Transactional
    fun accept(userId: Long, invitationId: Long, request: CalendarMemberInvitationAcceptRequest) {
        val invitation = findMyInvitationForUpdate(userId, invitationId)
        val calendarId = checkNotNull(invitation.calendar.id)

        when (invitation.status) {
            CalendarMemberInvitationStatus.PENDING -> Unit
            CalendarMemberInvitationStatus.ACCEPTED -> {
                if (subscribeRepository.existsByUserIdAndCalendarId(userId, calendarId)) return
                throw BusinessException(ErrorCode.INVITATION_ALREADY_RESPONDED)
            }
            CalendarMemberInvitationStatus.DECLINED ->
                throw BusinessException(ErrorCode.INVITATION_ALREADY_RESPONDED)
        }

        val group = calendarGroupRepository.findByIdAndUserId(requireNotNull(request.groupId), userId)
            ?: throw BusinessException(ErrorCode.GROUP_NOT_FOUND)

        if (subscribeRepository.existsByUserIdAndCalendarId(userId, calendarId)) {
            throw BusinessException(ErrorCode.CALENDAR_RELATION_ALREADY_EXISTS)
        }

        val relation = Subscribe.create(
            user = invitation.invitee,
            group = group,
            calendar = invitation.calendar,
            role = invitation.role,
            color = null,
        )
        try {
            subscribeRepository.saveAndFlush(relation)
        } catch (e: DataIntegrityViolationException) {
            if (e.violatesConstraint("uk_subscribes_user_calendar")) {
                throw BusinessException(ErrorCode.CALENDAR_RELATION_ALREADY_EXISTS)
            }
            throw e
        }

        invitation.accept(Instant.now())
        // 이 캘린더 일정을 예전에 조율방에 공유했으면 가려졌던 공유가 다시 보인다
        sharedEventRoomSignals.userCalendarChanged(userId, calendarId)
        eventPublisher.publishEvent(DisplayChangedEvent(userId))
    }

    @Transactional
    fun decline(userId: Long, invitationId: Long) {
        val invitation = findMyInvitationForUpdate(userId, invitationId)
        when (invitation.status) {
            CalendarMemberInvitationStatus.PENDING -> invitation.decline(Instant.now())
            CalendarMemberInvitationStatus.DECLINED -> Unit
            CalendarMemberInvitationStatus.ACCEPTED ->
                throw BusinessException(ErrorCode.INVITATION_ALREADY_RESPONDED)
        }
    }

    private fun findMyInvitationForUpdate(userId: Long, invitationId: Long): CalendarMemberInvitation =
        calendarMemberInvitationRepository.findReceivedForUpdate(invitationId = invitationId, userId = userId)
            ?: throw BusinessException(ErrorCode.INVITATION_NOT_FOUND)

    private fun DataIntegrityViolationException.violatesConstraint(constraintName: String): Boolean =
        generateSequence<Throwable>(this) { it.cause }
            .filterIsInstance<ConstraintViolationException>()
            .any { it.constraintName?.substringAfterLast('.') == constraintName }
}
