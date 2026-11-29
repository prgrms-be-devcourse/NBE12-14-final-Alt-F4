package com.team4.live_calendar.domain.calendar.service

import com.team4.live_calendar.domain.calendar.dto.CalendarMemberInvitationCreateRequest
import com.team4.live_calendar.domain.calendar.dto.CalendarMemberInvitationResponse
import com.team4.live_calendar.domain.calendar.entity.CalendarMemberInvitation
import com.team4.live_calendar.domain.calendar.entity.CalendarMemberInvitationStatus
import com.team4.live_calendar.domain.calendar.entity.CalendarRole
import com.team4.live_calendar.domain.calendar.repository.CalendarMemberInvitationRepository
import com.team4.live_calendar.domain.calendar.repository.CalendarRepository
import com.team4.live_calendar.domain.calendar.repository.SubscribeRepository
import com.team4.live_calendar.domain.user.repository.UserRepository
import com.team4.live_calendar.global.exception.BusinessException
import com.team4.live_calendar.global.exception.ErrorCode
import com.team4.live_calendar.global.publicid.PublicIds
import org.hibernate.exception.ConstraintViolationException
import org.springframework.dao.DataIntegrityViolationException
import org.springframework.data.repository.findByIdOrNull
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

@Service
class CalendarMemberInvitationService(
    private val calendarRepository: CalendarRepository,
    private val subscribeRepository: SubscribeRepository,
    private val userRepository: UserRepository,
    private val calendarMemberInvitationRepository: CalendarMemberInvitationRepository,
    private val publicIds: PublicIds,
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
        val invitee = userRepository.findByIdOrNull(inviteeId)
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
            val duplicateInvitation = generateSequence<Throwable>(e) { it.cause }
                .filterIsInstance<ConstraintViolationException>()
                .any { it.constraintName?.substringAfterLast('.') == "uk_cmi_pending" }

            if (duplicateInvitation) {
                throw BusinessException(ErrorCode.DUPLICATE_INVITATION)
            }
            throw e
        }

        return checkNotNull(saved.id)
    }

    @Transactional(readOnly = true)
    fun findPendingReceived(userId: Long): List<CalendarMemberInvitationResponse> =
        calendarMemberInvitationRepository.findReceivedByUserIdAndStatus(
            userId = userId,
            status = CalendarMemberInvitationStatus.PENDING,
        ).map { invitation -> CalendarMemberInvitationResponse.from(invitation) }
}
