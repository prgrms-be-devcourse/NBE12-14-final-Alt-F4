package com.team4.live_calendar.domain.room.service

import com.team4.live_calendar.domain.calendar.entity.CalendarGroup
import com.team4.live_calendar.domain.calendar.entity.CalendarRole
import com.team4.live_calendar.domain.calendar.entity.Subscribe
import com.team4.live_calendar.domain.calendar.repository.CalendarGroupRepository
import com.team4.live_calendar.domain.calendar.repository.SubscribeRepository
import com.team4.live_calendar.domain.category.repository.CategoryOptionRepository
import com.team4.live_calendar.domain.event.repository.EventOptionRepository
import com.team4.live_calendar.domain.room.entity.RoomMember
import com.team4.live_calendar.domain.room.entity.SchedulingRoom
import com.team4.live_calendar.domain.room.realtime.RoomSignalType
import com.team4.live_calendar.domain.room.realtime.RoomSignals
import com.team4.live_calendar.domain.room.realtime.SharedEventRoomSignals
import com.team4.live_calendar.domain.room.repository.RoomInvitationRepository
import com.team4.live_calendar.domain.room.repository.RoomMemberRepository
import com.team4.live_calendar.domain.room.repository.RoomSharedEventRepository
import com.team4.live_calendar.domain.user.entity.User
import com.team4.live_calendar.global.exception.BusinessException
import com.team4.live_calendar.global.exception.ErrorCode
import com.team4.live_calendar.global.websocket.DisplayChangedEvent
import org.springframework.context.ApplicationEventPublisher
import org.springframework.stereotype.Component
import java.time.Instant

// 방 참여와 공통 캘린더 이용 관계(subscribes)를 함께 맞춘다. 부르는 서비스의 트랜잭션 안에서 쓴다
@Component
class RoomMembership(
    private val roomMemberRepository: RoomMemberRepository,
    private val subscribeRepository: SubscribeRepository,
    private val calendarGroupRepository: CalendarGroupRepository,
    private val roomSharedEventRepository: RoomSharedEventRepository,
    private val eventOptionRepository: EventOptionRepository,
    private val categoryOptionRepository: CategoryOptionRepository,
    private val roomSignals: RoomSignals,
    private val roomInvitationRepository: RoomInvitationRepository,
    private val sharedEventRoomSignals: SharedEventRoomSignals,
    private val eventPublisher: ApplicationEventPublisher,
) {

    // 공통 캘린더를 넣을 내 그룹. 남의 그룹은 없는 그룹과 같게 404 (#33 CalendarGroupService와 같은 규칙)
    fun myGroup(userId: Long, groupId: Long): CalendarGroup =
        calendarGroupRepository.findByIdAndUserId(groupId, userId)
            ?: throw BusinessException(ErrorCode.GROUP_NOT_FOUND)

    // 이미 참여 중이면 그대로 돌려준다 (중복 수락해도 참여 행이 늘지 않는다)
    fun join(room: SchedulingRoom, user: User, group: CalendarGroup): RoomMember {
        val existing = roomMemberRepository.findByRoomIdAndUserId(requireNotNull(room.id), requireNotNull(user.id))
        if (existing != null && existing.isActive()) return existing

        val now = Instant.now()
        val member = existing?.also { it.rejoin(now) }
            ?: roomMemberRepository.save(RoomMember.create(room, user))
        // 링크로 들어와도 대기 초대가 남지 않게 닫는다 (나간 뒤 그 초대로 새 초대 없이 돌아오지 못하게)
        roomInvitationRepository.closePending(requireNotNull(room.id), requireNotNull(user.id), now)
        showRoomCalendar(room, user, group)
        // 내 다른 탭·기기의 사이드바에도 공통 캘린더가 생기도록 표시 신호를 보낸다 (커밋 뒤 전송. 나가기는 RoomService.leave가 보낸다)
        eventPublisher.publishEvent(DisplayChangedEvent(requireNotNull(user.id)))
        // 다시 참여: 이 방 확정 일정을 다른 방에 공유해 뒀으면 그 공유가 다시 보인다
        sharedEventRoomSignals.userCalendarChanged(requireNotNull(user.id), room.calendarId())
        roomSignals.publish(room, RoomSignalType.MEMBERS_CHANGED)
        return member
    }

    // 참여 행은 남기고(채팅이 참조) 내 공유 일정과 공통 캘린더 이용 관계를 지운다
    fun leave(member: RoomMember) {
        member.leave(Instant.now())
        roomSharedEventRepository.deleteAllByMemberId(requireNotNull(member.id))
        hideRoomCalendar(requireNotNull(member.user.id), member.room.calendarId())
        // 이 방 확정 일정을 다른 방에 공유해 뒀으면 그 공유가 가려진다 (이 방에는 공통 캘린더 일정을 공유할 수 없다)
        sharedEventRoomSignals.userCalendarChanged(requireNotNull(member.user.id), member.room.calendarId())
        // 나간 사람의 공유 일정도 같이 빠진다. 화면은 참여자 목록과 공유 일정을 다시 부른다
        roomSignals.publish(member.room, RoomSignalType.MEMBERS_CHANGED)
    }

    // 방 삭제: 모든 참여자(방장 포함)의 달력에서 공통 캘린더를 뺀다
    fun clearForRoomDeletion(room: SchedulingRoom) {
        // 잠금 읽기: 방 줄 잠금을 기다리는 동안 커밋된 수락의 이용 관계까지 본다 (일반 조회는 옛 스냅샷이라 놓칠 수 있다)
        subscribeRepository.findAllByCalendarIdForUpdate(room.calendarId()).forEach(::removeSubscribe)
        roomSharedEventRepository.deleteAllInRoom(requireNotNull(room.id))
        // 다른 방의 공유 관계와 신호는 뒤이어 캘린더를 지우는 CalendarService가 처리한다.
    }

    // 확정 일정이 내 달력에 뜨도록 공통 캘린더를 내가 고른 그룹에 넣는다
    // 표시용 관계라 방장도 VIEWER: EDITOR면 /api/v1/events로 조율 범위 검사를 건너뛰고,
    // SUBSCRIBER면 구독 취소 API로 이 관계만 지워진다. 방 권한은 RoomAccess가 따로 판단한다
    private fun showRoomCalendar(room: SchedulingRoom, user: User, group: CalendarGroup) {
        val calendar = room.requireCalendar()
        if (subscribeRepository.findByUserIdAndCalendarId(
                requireNotNull(user.id),
                requireNotNull(calendar.id)
            ) != null
        ) return
        subscribeRepository.save(Subscribe.create(user, group, calendar, CalendarRole.VIEWER, color = null))
    }

    // showRoomCalendar의 반대. 구독 취소(SubscribeService.cancel)와 같은 순서지만, 그쪽은 SUBSCRIBER만 찾아서
    // VIEWER인 이 관계는 여기서 지운다
    private fun hideRoomCalendar(userId: Long, calendarId: Long) {
        subscribeRepository.findForUpdate(userId, calendarId)?.let(::removeSubscribe)
    }

    private fun removeSubscribe(subscribe: Subscribe) {
        val subscribeId = requireNotNull(subscribe.id)
        // FK: 이용 관계보다 그 관계의 개인 표시 설정부터 지운다
        eventOptionRepository.deleteAllBySubscribeId(subscribeId)
        categoryOptionRepository.deleteAllBySubscribeId(subscribeId)
        subscribeRepository.delete(subscribe)
    }
}