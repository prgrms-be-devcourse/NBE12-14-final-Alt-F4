package com.team4.live_calendar.domain.calendar.service

import com.team4.live_calendar.domain.calendar.dto.CalendarGroupRequest
import com.team4.live_calendar.domain.calendar.dto.SubscribeBatchRequest
import com.team4.live_calendar.domain.calendar.entity.CalendarRole
import com.team4.live_calendar.domain.calendar.entity.Subscribe
import com.team4.live_calendar.domain.calendar.repository.CalendarGroupRepository
import com.team4.live_calendar.domain.calendar.repository.CalendarRepository
import com.team4.live_calendar.domain.calendar.repository.SubscribeRepository
import com.team4.live_calendar.domain.category.repository.CategoryOptionRepository
import com.team4.live_calendar.domain.event.repository.EventOptionRepository
import com.team4.live_calendar.domain.room.realtime.SharedEventRoomSignals
import com.team4.live_calendar.domain.share.repository.ShareCalendarConnectionRepository
import com.team4.live_calendar.global.exception.BusinessException
import com.team4.live_calendar.global.exception.ErrorCode
import com.team4.live_calendar.global.websocket.DisplayChangedEvent
import com.team4.live_calendar.domain.user.entity.User
import jakarta.persistence.EntityManager
import jakarta.persistence.LockModeType
import org.hibernate.exception.ConstraintViolationException
import org.springframework.context.ApplicationEventPublisher
import org.springframework.dao.DataIntegrityViolationException
import org.springframework.data.repository.findByIdOrNull
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import kotlin.jvm.java

@Service
class SubscribeService(
    private val groupRepository: CalendarGroupRepository,
    private val calendarRepository: CalendarRepository,
    private val subscribeRepository: SubscribeRepository,
    private val eventOptionRepository: EventOptionRepository,
    private val categoryOptionRepository: CategoryOptionRepository,
    private val shareCalendarConnectionRepository: ShareCalendarConnectionRepository,
    private val calendarService: CalendarService,
    private val calendarGroupService: CalendarGroupService,
    private val entityManager: EntityManager,
    private val eventPublisher: ApplicationEventPublisher,
    private val sharedEventRoomSignals: SharedEventRoomSignals,
) {
    @Transactional
    fun subscribe(userId: Long, groupId: Long, calendarId: Long): Long {
        val group = groupRepository.findByIdAndUserId(groupId, userId)
            ?: throw BusinessException(ErrorCode.FORBIDDEN)
        val calendar = calendarRepository.findByIdOrNull(calendarId)
            ?: throw BusinessException(ErrorCode.CALENDAR_NOT_FOUND)
        val existingRelation = subscribeRepository.findByUserIdAndCalendarId(userId, calendarId)
        if (existingRelation != null) {
            throw BusinessException(ErrorCode.CALENDAR_RELATION_ALREADY_EXISTS)
        }

        val subscription = Subscribe.create(
            user = group.user,
            group = group,
            calendar = calendar,
            role = CalendarRole.SUBSCRIBER,
            color = null,
        )

        val saved = try {
            subscribeRepository.saveAndFlush(subscription)
        } catch (e: DataIntegrityViolationException) {
            val duplicateRelation = generateSequence<Throwable>(e) { it.cause }
                .filterIsInstance<ConstraintViolationException>()
                .any { it.constraintName?.substringAfterLast('.') == "uk_subscribes_user_calendar" }
            if (duplicateRelation) {
                throw BusinessException(ErrorCode.CALENDAR_RELATION_ALREADY_EXISTS)
            }
            throw e
        }
        // 다시 구독하면 전에 조율방에 공유해 둔 이 캘린더 일정이 다시 보인다 (공유 페이지 일괄 구독도 여기를 지난다)
        sharedEventRoomSignals.userCalendarChanged(userId, calendarId)
        return checkNotNull(saved.id)
    }

    @Transactional
    fun cancel(userId: Long, calendarId: Long) {
        // 마지막 두 구독자가 동시에 취소해도 한 쪽이 아래에서 캘린더를 지우도록 캘린더 줄부터 잠근다
        calendarService.lockForLeave(calendarId)
        val subscription = subscribeRepository.findByUserIdAndCalendarIdAndRole(
            userId = userId,
            calendarId = calendarId,
            role = CalendarRole.SUBSCRIBER,
        ) ?: throw BusinessException(ErrorCode.SUBSCRIPTION_NOT_FOUND)

        val subscriptionId = checkNotNull(subscription.id)
        eventOptionRepository.deleteAllBySubscribeId(subscriptionId)
        categoryOptionRepository.deleteAllBySubscribeId(subscriptionId)
        subscribeRepository.delete(subscription)
        // 내가 조율방에 공유한 이 캘린더 일정이 가려진다. 캘린더가 지워질 수 있는 deleteIfUnused보다 먼저 방을 찾는다
        sharedEventRoomSignals.userCalendarChanged(userId, calendarId)
        // 주인이 탈퇴한 캘린더에서 마지막 구독자가 빠지면 아무도 지울 수 없는 캘린더가 남지 않게 지운다
        calendarService.deleteIfUnused(calendarId)
        eventPublisher.publishEvent(DisplayChangedEvent(userId))
    }

    // 알림 켜고 끄기도 내 화면 설정이라 내 다른 기기에 표시 신호를 보낸다 (그룹 조회의 notificationEnabled가 바뀐다)
    @Transactional
    fun changeNotificationEnabled(userId: Long, calendarId: Long, enabled: Boolean) {
        val subscription = subscribeRepository.findForUpdate(userId, calendarId)
            ?: throw BusinessException(ErrorCode.SUBSCRIPTION_NOT_FOUND)
        eventPublisher.publishEvent(DisplayChangedEvent(userId))
        subscription.changeNotificationEnabled(enabled)
    }

    @Transactional
    fun subscribeBatchFromShare(
        userId: Long,
        shareId: Long,
        request: SubscribeBatchRequest,
    ): List<Long> {
        val groupName = request.groupName
        val calendarIds = request.calendarIds.distinct()

        if (shareId <= 0) {
            throw BusinessException(ErrorCode.PUBLIC_SHARE_CALENDAR_NOT_FOUND)
        }
        if (calendarIds.any { it <= 0 }) {
            throw BusinessException(ErrorCode.INVALID_INPUT)
        }

        entityManager.find(User::class.java, userId, LockModeType.PESSIMISTIC_WRITE)
            ?: throw BusinessException(ErrorCode.USER_NOT_FOUND)

        val sharedCalendarCount = shareCalendarConnectionRepository.countPublicShareCalendars(
            shareId = shareId,
            calendarIds = calendarIds,
        )
        if (sharedCalendarCount != calendarIds.size.toLong()) {
            throw BusinessException(ErrorCode.PUBLIC_SHARE_CALENDAR_NOT_FOUND)
        }

        val existingGroupId = groupRepository.findFirstByUserIdAndNameOrderByIdAsc(userId, groupName)?.id
        val groupId = existingGroupId ?: calendarGroupService.create(userId, CalendarGroupRequest(name = groupName)).id

        val subscriptionIds = calendarIds.map { calendarId ->
            subscribe(userId = userId, groupId = groupId, calendarId = calendarId)
        }
        // 새 그룹을 만들 때는 CalendarGroupService가 같은 트랜잭션에서 발행한다.
        if (existingGroupId != null) eventPublisher.publishEvent(DisplayChangedEvent(userId))
        return subscriptionIds
    }
}
