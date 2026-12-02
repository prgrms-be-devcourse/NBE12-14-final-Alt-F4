package com.team4.live_calendar.domain.calendar.service

import com.team4.live_calendar.domain.calendar.dto.CalendarInviteLinkAcceptRequest
import com.team4.live_calendar.domain.calendar.dto.CalendarInviteLinkAcceptResponse
import com.team4.live_calendar.domain.calendar.dto.CalendarInviteLinkCreateRequest
import com.team4.live_calendar.domain.calendar.dto.CalendarInviteLinkPreviewResponse
import com.team4.live_calendar.domain.calendar.dto.CalendarInviteLinkResponse
import com.team4.live_calendar.domain.calendar.entity.CalendarInvitation
import com.team4.live_calendar.domain.calendar.entity.CalendarRole
import com.team4.live_calendar.domain.calendar.entity.InvitationStatus
import com.team4.live_calendar.domain.calendar.entity.Subscribe
import com.team4.live_calendar.domain.calendar.repository.CalendarGroupRepository
import com.team4.live_calendar.domain.calendar.repository.CalendarInvitationRepository
import com.team4.live_calendar.domain.calendar.repository.CalendarRepository
import com.team4.live_calendar.domain.calendar.repository.SubscribeRepository
import com.team4.live_calendar.domain.room.realtime.SharedEventRoomSignals
import com.team4.live_calendar.global.exception.BusinessException
import com.team4.live_calendar.global.exception.ErrorCode
import com.team4.live_calendar.global.security.OpaqueToken
import com.team4.live_calendar.global.websocket.DisplayChangedEvent
import org.hibernate.exception.ConstraintViolationException
import org.springframework.context.ApplicationEventPublisher
import org.springframework.dao.DataIntegrityViolationException
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Duration
import java.time.Instant

@Service
@Transactional(readOnly = true)
class CalendarInviteLinkService(
    private val calendarRepository: CalendarRepository,
    private val subscribeRepository: SubscribeRepository,
    private val calendarInvitationRepository: CalendarInvitationRepository,
    private val calendarGroupRepository: CalendarGroupRepository,
    private val eventPublisher: ApplicationEventPublisher,
    private val sharedEventRoomSignals: SharedEventRoomSignals,
) {

    @Transactional
    fun issue(userId: Long, calendarId: Long, request: CalendarInviteLinkCreateRequest): CalendarInviteLinkResponse {
        val owner = findOwnerForUpdate(userId, calendarId)
        val role = requireNotNull(request.role)
        if (role !in INVITABLE_ROLES) {
            throw BusinessException(ErrorCode.INVALID_INPUT)
        }

        revokeActiveLinks(calendarId)

        val token = OpaqueToken.generate()
        val link = calendarInvitationRepository.save(
            CalendarInvitation.create(
                calendar = owner.calendar,
                user = owner.user,
                tokenHash = OpaqueToken.hash(token),
                expiresAt = Instant.now().plus(LINK_LIFETIME),
                role = role,
            ),
        )

        return CalendarInviteLinkResponse(
            token = token,
            role = link.role,
            expiresAt = link.expiresAt,
            createdAt = link.createdAt,
        )
    }

    @Transactional
    fun revoke(userId: Long, calendarId: Long) {
        findOwnerForUpdate(userId, calendarId)
        revokeActiveLinks(calendarId)
    }

    fun preview(userId: Long, token: String): CalendarInviteLinkPreviewResponse {
        val link = requireActiveLink(calendarInvitationRepository.findByTokenHash(OpaqueToken.hash(token)))
        val alreadyMember = subscribeRepository.existsByUserIdAndCalendarId(userId, requireNotNull(link.calendar.id))
        return CalendarInviteLinkPreviewResponse.from(link, alreadyMember)
    }

    @Transactional
    fun accept(userId: Long, token: String, request: CalendarInviteLinkAcceptRequest): CalendarInviteLinkAcceptResponse {
        // 폐기·재발급·삭제와 수락이 겹쳐도 잠금을 얻은 뒤 링크 상태를 확인한다
        val link = requireActiveLink(calendarInvitationRepository.findByTokenHashForUpdate(OpaqueToken.hash(token)))
        val calendarId = requireNotNull(link.calendar.id)
        val group = calendarGroupRepository.findByIdAndUserId(requireNotNull(request.groupId), userId)
            ?: throw BusinessException(ErrorCode.GROUP_NOT_FOUND)

        if (subscribeRepository.existsByUserIdAndCalendarId(userId, calendarId)) {
            return CalendarInviteLinkAcceptResponse(calendarId)
        }

        val relation = Subscribe.create(
            user = group.user,
            group = group,
            calendar = link.calendar,
            role = link.role,
            color = null,
        )
        try {
            subscribeRepository.saveAndFlush(relation)
        } catch (e: DataIntegrityViolationException) {
            val constraintName = generateSequence<Throwable>(e) { it.cause }
                .filterIsInstance<ConstraintViolationException>()
                .firstNotNullOfOrNull { it.constraintName?.substringAfterLast('.') }
            when (constraintName) {
                "uk_subscribes_user_calendar" -> throw BusinessException(ErrorCode.CALENDAR_RELATION_ALREADY_EXISTS)
                SUBSCRIBE_GROUP_FOREIGN_KEY -> throw BusinessException(ErrorCode.GROUP_NOT_FOUND)
                else -> throw e
            }
        }

        // 이 캘린더 일정을 예전에 조율방에 공유했으면 가려졌던 공유가 다시 보인다
        sharedEventRoomSignals.userCalendarChanged(userId, calendarId)
        eventPublisher.publishEvent(DisplayChangedEvent(userId))
        return CalendarInviteLinkAcceptResponse(calendarId)
    }

    // 같은 캘린더의 발급과 폐기는 소유자 이용 관계를 먼저 잠가 순서대로 처리한다
    private fun findOwnerForUpdate(userId: Long, calendarId: Long): Subscribe {
        val owner = subscribeRepository.findForUpdate(userId = userId, calendarId = calendarId)
        if (owner == null && !calendarRepository.existsById(calendarId)) {
            throw BusinessException(ErrorCode.CALENDAR_NOT_FOUND)
        }
        if (owner == null || owner.role != CalendarRole.OWNER) {
            throw BusinessException(ErrorCode.FORBIDDEN)
        }
        return owner
    }

    private fun revokeActiveLinks(calendarId: Long) {
        calendarInvitationRepository.findAllByCalendarIdAndStatus(calendarId, InvitationStatus.ACTIVE)
            .forEach { it.revoke() }
    }

    private fun requireActiveLink(link: CalendarInvitation?): CalendarInvitation =
        link?.takeIf { it.isActiveAt(Instant.now()) && it.role in INVITABLE_ROLES }
            ?: throw BusinessException(ErrorCode.INVITE_LINK_NOT_FOUND)

    companion object {
        // Flyway V1에서 정의한 subscribes.group_id 외래 키
        private const val SUBSCRIBE_GROUP_FOREIGN_KEY = "FKocd0jil2ebixrdh3qvh0b2kgn"
        private val LINK_LIFETIME = Duration.ofDays(7)
        private val INVITABLE_ROLES = setOf(CalendarRole.VIEWER, CalendarRole.EDITOR)
    }
}
