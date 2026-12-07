package com.team4.live_calendar.global.websocket

import com.team4.live_calendar.global.publicid.pk
import com.team4.live_calendar.global.publicid.code
import com.team4.live_calendar.domain.calendar.entity.CalendarGroup
import com.team4.live_calendar.domain.calendar.entity.CalendarRole
import com.team4.live_calendar.domain.calendar.repository.CalendarGroupRepository
import com.team4.live_calendar.domain.calendar.repository.CalendarRepository
import com.team4.live_calendar.domain.calendar.repository.SubscribeRepository
import com.team4.live_calendar.domain.category.dto.CategoryCreateRequest
import com.team4.live_calendar.domain.category.service.CategoryService
import com.team4.live_calendar.domain.event.dto.EventCreateRequest
import com.team4.live_calendar.domain.event.dto.EventUpdateRequest
import com.team4.live_calendar.domain.event.dto.RecurrenceScope
import com.team4.live_calendar.domain.event.service.EventService
import com.team4.live_calendar.domain.room.dto.RoomCreateRequest
import com.team4.live_calendar.domain.room.dto.RoomDetailResponse
import com.team4.live_calendar.domain.room.dto.RoomMessageRequest
import com.team4.live_calendar.domain.room.dto.SharedEventCreateRequest
import com.team4.live_calendar.domain.room.realtime.RoomSignalListener
import com.team4.live_calendar.domain.room.realtime.RoomSignalType
import com.team4.live_calendar.domain.room.repository.RoomMemberRepository
import com.team4.live_calendar.domain.room.repository.RoomMessageRepository
import com.team4.live_calendar.domain.room.repository.RoomSharedEventRepository
import com.team4.live_calendar.domain.room.repository.SchedulingRoomRepository
import com.team4.live_calendar.domain.room.service.RoomMembership
import com.team4.live_calendar.domain.room.service.RoomMessageService
import com.team4.live_calendar.domain.room.service.RoomService
import com.team4.live_calendar.domain.room.service.RoomSharedEventService
import com.team4.live_calendar.domain.user.entity.User
import com.team4.live_calendar.global.exception.BusinessException
import com.team4.live_calendar.global.publicid.PublicIdKind
import java.time.LocalDate
import java.time.LocalTime
import java.time.OffsetDateTime
import kotlin.test.assertEquals
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.slf4j.LoggerFactory
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.data.domain.PageRequest
import org.springframework.data.repository.findByIdOrNull
import org.springframework.transaction.support.TransactionTemplate

// 조율방 신호·채팅이 실제 STOMP 연결에 도착하는지 본다 (서비스를 테스트 트랜잭션 없이 불러 커밋된다)
class RoomSyncStompTest : StompTestSupport() {

    @Autowired private lateinit var roomService: RoomService
    @Autowired private lateinit var roomMembership: RoomMembership
    @Autowired private lateinit var roomMessageService: RoomMessageService
    @Autowired private lateinit var roomMessageRepository: RoomMessageRepository
    @Autowired private lateinit var transactionTemplate: TransactionTemplate
    @Autowired private lateinit var schedulingRoomRepository: SchedulingRoomRepository
    @Autowired private lateinit var roomMemberRepository: RoomMemberRepository
    @Autowired private lateinit var subscribeRepository: SubscribeRepository
    @Autowired private lateinit var calendarGroupRepository: CalendarGroupRepository
    @Autowired private lateinit var calendarRepository: CalendarRepository
    @Autowired private lateinit var roomSharedEventRepository: RoomSharedEventRepository
    @Autowired private lateinit var roomSharedEventService: RoomSharedEventService
    @Autowired private lateinit var eventService: EventService
    @Autowired private lateinit var categoryService: CategoryService

    private fun roomCode(room: RoomDetailResponse) = code(PublicIdKind.ROOM, room.id)

    private val rooms = mutableListOf<RoomDetailResponse>()
    private val roomUsers = mutableListOf<User>()
    private val roomGroups = mutableListOf<CalendarGroup>()

    private val log = LoggerFactory.getLogger(javaClass)

    // 부모의 cleanUp(회원 삭제)보다 먼저 돈다. 공통 캘린더는 캘린더 삭제 API가 409라 FK 순서대로 직접 지운다
    @AfterEach
    fun cleanUpRooms() {
        rooms.forEach { room ->
            val roomPk = room.id
            runCatching {
                // 공유 줄이 참여 행을 참조한다 (원본 일정은 부모 정리의 캘린더 삭제가 지운다)
                roomUsers.mapNotNull { roomMemberRepository.findByRoomIdAndUserId(roomPk, requireNotNull(it.id)) }
                    .forEach { roomSharedEventRepository.deleteAll(roomSharedEventRepository.findAllByMemberId(requireNotNull(it.id))) }
                roomMessageRepository.deleteAll(roomMessageRepository.findRecent(roomPk, null, PageRequest.of(0, 1000)))
                roomUsers.mapNotNull { roomMemberRepository.findByRoomIdAndUserId(roomPk, requireNotNull(it.id)) }
                    .let(roomMemberRepository::deleteAll)
                schedulingRoomRepository.deleteById(roomPk)
                subscribeRepository.deleteAll(subscribeRepository.findAllByCalendarId(room.calendarId))
                calendarRepository.deleteById(room.calendarId)
            }.onFailure { log.warn("테스트 정리: 조율방 {} 삭제 실패, 데이터가 남을 수 있다", room.id, it) }
        }
        runCatching { calendarGroupRepository.deleteAll(roomGroups) }
            .onFailure { log.warn("테스트 정리: 그룹 삭제 실패, 데이터가 남을 수 있다", it) }
    }

    @Test
    fun `방을 삭제하면 공통 캘린더를 구독한 참여자 연결이 캘린더 삭제 신호를 받는다`() {
        // given: 참여자가 공통 캘린더를 구독하고 있다
        val owner = newRoomUser()
        val guest = newRoomUser()
        val room = createRoom(owner)
        joinRoom(room, guest)
        val destination = "/topic/calendars/${code(PublicIdKind.CALENDAR, room.calendarId)}"
        val received = connect(tokenOf(guest)).subscribeTo(destination)
        assertReceives(destination, received)

        // when
        roomService.delete(requireNotNull(owner.id), room.id)

        // then: 이용 관계를 지운 뒤에도 브로커 구독은 남아 신호가 간다
        val signal = awaitSignal(received, SyncType.CALENDAR_DELETED)
        assertEquals(room.calendarId, pk(PublicIdKind.CALENDAR, signal["calendarId"] as String))
        assertNoRealSignal(received)
    }

    @Test
    fun `나가면 나에게만 표시 신호가 가고 남은 참여자는 받지 않는다`() {
        // given
        val owner = newRoomUser()
        val guest = newRoomUser()
        val room = createRoom(owner)
        joinRoom(room, guest)
        val guestDisplay = connect(tokenOf(guest)).subscribeTo(DISPLAY)
        val ownerDisplay = connect(tokenOf(owner)).subscribeTo(DISPLAY)
        assertReceivesDisplay(guest, guestDisplay)
        assertReceivesDisplay(owner, ownerDisplay)

        // when
        roomService.leave(requireNotNull(guest.id), room.id)

        // then
        awaitSignal(guestDisplay, SyncType.DISPLAY_CHANGED)
        assertNoRealSignal(guestDisplay)
        assertNoRealSignal(ownerDisplay)
    }

    @Test
    fun `참여자는 방 주소를 구독해 다른 참여자가 보낸 채팅을 받는다`() {
        // given
        val owner = newRoomUser()
        val guest = newRoomUser()
        val room = createRoom(owner)
        joinRoom(room, guest)
        val destination = "${RoomSignalListener.ROOM_TOPIC_PREFIX}${roomCode(room)}"
        val received = connect(tokenOf(guest)).subscribeTo(destination)
        assertReceives(destination, received)

        // when
        roomMessageService.send(requireNotNull(owner.id), room.id, RoomMessageRequest("안녕하세요", "client-1"))

        // then
        val signal = awaitSignal(received, RoomSignalType.CHAT_MESSAGE)
        assertEquals(roomCode(room), signal["roomId"])
        @Suppress("UNCHECKED_CAST")
        val message = signal["message"] as Map<String, Any?>
        assertEquals("안녕하세요", message["content"])
        assertNoRealSignal(received)
    }

    @Test
    fun `참여하지 않은 회원과 와일드카드의 방 주소 구독은 조용히 버려진다`() {
        // given
        val owner = newRoomUser()
        val stranger = newRoomUser()
        val room = createRoom(owner)
        val destination = "${RoomSignalListener.ROOM_TOPIC_PREFIX}${roomCode(room)}"
        val strangerSession = connect(tokenOf(stranger))
        val ownerSession = connect(tokenOf(owner))
        val strangerRoom = strangerSession.subscribeTo(destination)
        val ownerWildcard = ownerSession.subscribeTo("${RoomSignalListener.ROOM_TOPIC_PREFIX}*")

        // when: 거절된 구독 뒤에 허용되는 구독을 해서 앞 요청이 처리됐는지 확인한다 (연결도 끊기지 않았다)
        val strangerDisplay = strangerSession.subscribeTo(DISPLAY)
        val ownerRoom = ownerSession.subscribeTo(destination)
        assertReceivesDisplay(stranger, strangerDisplay)
        assertReceives(destination, ownerRoom)

        // then
        sendSignal(destination)
        assertNothingReceived(strangerRoom)
        assertNothingReceived(ownerWildcard)
    }

    @Test
    fun `방을 삭제하면 방 주소로도 방 삭제 신호가 간다`() {
        // given
        val owner = newRoomUser()
        val guest = newRoomUser()
        val room = createRoom(owner)
        joinRoom(room, guest)
        val destination = "${RoomSignalListener.ROOM_TOPIC_PREFIX}${roomCode(room)}"
        val received = connect(tokenOf(guest)).subscribeTo(destination)
        assertReceives(destination, received)

        // when
        roomService.delete(requireNotNull(owner.id), room.id)

        // then
        val signal = awaitSignal(received, RoomSignalType.ROOM_DELETED)
        assertEquals(roomCode(room), signal["roomId"])
    }

    @Test
    fun `공유한 일정을 고치면 방 주소로 공유 일정 신호가 간다`() {
        // given: 참여자가 자기 캘린더 일정을 방에 공유했다
        val owner = newRoomUser()
        val guest = newRoomUser()
        val room = createRoom(owner)
        joinRoom(room, guest)
        val calendar = newCalendar().also { join(guest, it, CalendarRole.OWNER) }
        val event = eventService.create(requireNotNull(guest.id), eventRequest(requireNotNull(calendar.id)))
        roomSharedEventService.share(requireNotNull(guest.id), room.id, SharedEventCreateRequest(listOf(event.id)))
        val destination = "${RoomSignalListener.ROOM_TOPIC_PREFIX}${roomCode(room)}"
        val received = connect(tokenOf(owner)).subscribeTo(destination)
        assertReceives(destination, received)

        // when
        eventService.update(
            requireNotNull(guest.id), event.id,
            EventUpdateRequest(null, "회의", null, null, startAt = kst("2026-11-25T13:00"), endAt = kst("2026-11-25T14:00"), version = event.version),
        )

        // then
        val signal = awaitSignal(received, RoomSignalType.SHARED_EVENTS_CHANGED)
        assertEquals(roomCode(room), signal["roomId"])
        assertNoRealSignal(received)
    }

    @Test
    fun `검증에 걸려 롤백된 수정은 방 주소로 신호가 가지 않는다`() {
        // given: 반복 일정을 공유했다
        val owner = newRoomUser()
        val guest = newRoomUser()
        val room = createRoom(owner)
        joinRoom(room, guest)
        val calendar = newCalendar().also { join(guest, it, CalendarRole.OWNER) }
        val calendarId = requireNotNull(calendar.id)
        val event = eventService.create(requireNotNull(guest.id), eventRequest(calendarId, rrule = "FREQ=DAILY;COUNT=3"))
        val category = categoryService.create(requireNotNull(guest.id), CategoryCreateRequest(calendarId, "업무", null))
        roomSharedEventService.share(requireNotNull(guest.id), room.id, SharedEventCreateRequest(listOf(event.id)))
        val destination = "${RoomSignalListener.ROOM_TOPIC_PREFIX}${roomCode(room)}"
        val received = connect(tokenOf(owner)).subscribeTo(destination)
        assertReceives(destination, received)

        // when: 이 일정만 수정에서 카테고리를 바꾸면 400 (신호 발행 뒤에 검사한다)
        assertThrows<BusinessException> {
            eventService.update(
                requireNotNull(guest.id), event.id,
                EventUpdateRequest(category.id, "회의", null, null, startAt = kst("2026-11-25T13:00"), endAt = kst("2026-11-25T14:00"), version = event.version),
                RecurrenceScope.THIS, kst("2026-11-25T10:00"),
            )
        }

        // then
        assertNoRealSignal(received)
    }

    @Test
    fun `나간 회원의 모든 기존 연결은 이후 채팅을 받지 않는다`() {
        val owner = newRoomUser()
        val guest = newRoomUser()
        val room = createRoom(owner)
        joinRoom(room, guest)
        val destination = "${RoomSignalListener.ROOM_TOPIC_PREFIX}${roomCode(room)}"
        val firstSession = connect(tokenOf(guest))
        val first = firstSession.subscribeTo(destination)
        val second = connect(tokenOf(guest)).subscribeTo(destination)
        val ownerMessages = connect(tokenOf(owner)).subscribeTo(destination)
        assertReceives(destination, first)
        assertReceives(destination, second)
        assertReceives(destination, ownerMessages)

        roomService.leave(requireNotNull(guest.id), room.id)
        awaitSignal(ownerMessages, RoomSignalType.MEMBERS_CHANGED)
        assertThrows<BusinessException> { roomMessageService.findRecent(requireNotNull(guest.id), room.id, null) }
        assertThrows<BusinessException> {
            roomMessageService.send(requireNotNull(guest.id), room.id, RoomMessageRequest("차단", "guest-left"))
        }
        val rejected = firstSession.subscribeTo(destination)
        val display = firstSession.subscribeTo(DISPLAY)
        assertReceivesDisplay(guest, display)

        roomMessageService.send(requireNotNull(owner.id), room.id, RoomMessageRequest("나간 뒤 메시지", "after-leave"))
        val signal = awaitSignal(ownerMessages, RoomSignalType.CHAT_MESSAGE)
        assertEquals("나간 뒤 메시지", (signal["message"] as Map<*, *>)["content"])
        assertNothingReceived(rejected)
        assertNoRealSignal(first)
        assertNoRealSignal(second)
    }

    @Test
    fun `한 방에서 나가도 같은 연결의 다른 방 채팅은 받는다`() {
        val owner = newRoomUser()
        val guest = newRoomUser()
        val leftRoom = createRoom(owner)
        val activeRoom = createRoom(owner)
        joinRoom(leftRoom, guest)
        joinRoom(activeRoom, guest)
        val session = connect(tokenOf(guest))
        val leftTopic = "${RoomSignalListener.ROOM_TOPIC_PREFIX}${roomCode(leftRoom)}"
        val activeTopic = "${RoomSignalListener.ROOM_TOPIC_PREFIX}${roomCode(activeRoom)}"
        val leftMessages = session.subscribeTo(leftTopic)
        val activeMessages = session.subscribeTo(activeTopic)
        assertReceives(leftTopic, leftMessages)
        assertReceives(activeTopic, activeMessages)

        roomService.leave(requireNotNull(guest.id), leftRoom.id)
        roomMessageService.send(requireNotNull(owner.id), leftRoom.id, RoomMessageRequest("나간 방", "left-room"))
        roomMessageService.send(requireNotNull(owner.id), activeRoom.id, RoomMessageRequest("참여 중인 방", "active-room"))

        val signal = awaitSignal(activeMessages, RoomSignalType.CHAT_MESSAGE)
        assertEquals(roomCode(activeRoom), signal["roomId"])
        assertNoRealSignal(leftMessages)
    }

    @Test
    fun `나가기가 롤백되면 기존 연결로 채팅을 계속 받는다`() {
        val owner = newRoomUser()
        val guest = newRoomUser()
        val room = createRoom(owner)
        joinRoom(room, guest)
        val destination = "${RoomSignalListener.ROOM_TOPIC_PREFIX}${roomCode(room)}"
        val received = connect(tokenOf(guest)).subscribeTo(destination)
        assertReceives(destination, received)

        transactionTemplate.executeWithoutResult { status ->
            roomService.leave(requireNotNull(guest.id), room.id)
            status.setRollbackOnly()
        }
        roomMessageService.send(requireNotNull(owner.id), room.id, RoomMessageRequest("유지된 참여", "rollback-leave"))

        awaitSignal(received, RoomSignalType.CHAT_MESSAGE)
        assertNoRealSignal(received)
    }

    @Test
    fun `나간 회원은 방 삭제 신호도 받지 않는다`() {
        val owner = newRoomUser()
        val guest = newRoomUser()
        val room = createRoom(owner)
        joinRoom(room, guest)
        val destination = "${RoomSignalListener.ROOM_TOPIC_PREFIX}${roomCode(room)}"
        val received = connect(tokenOf(guest)).subscribeTo(destination)
        val ownerMessages = connect(tokenOf(owner)).subscribeTo(destination)
        assertReceives(destination, received)
        assertReceives(destination, ownerMessages)

        roomService.leave(requireNotNull(guest.id), room.id)
        awaitSignal(ownerMessages, RoomSignalType.MEMBERS_CHANGED)
        roomService.delete(requireNotNull(owner.id), room.id)

        awaitSignal(ownerMessages, RoomSignalType.ROOM_DELETED)
        assertNoRealSignal(received)
    }

    @Test
    fun `정상적으로 재참여하면 기존 연결로 다시 채팅을 받는다`() {
        val owner = newRoomUser()
        val guest = newRoomUser()
        val room = createRoom(owner)
        joinRoom(room, guest)
        val destination = "${RoomSignalListener.ROOM_TOPIC_PREFIX}${roomCode(room)}"
        val received = connect(tokenOf(guest)).subscribeTo(destination)
        val ownerMessages = connect(tokenOf(owner)).subscribeTo(destination)
        assertReceives(destination, received)
        assertReceives(destination, ownerMessages)

        roomService.leave(requireNotNull(guest.id), room.id)
        awaitSignal(ownerMessages, RoomSignalType.MEMBERS_CHANGED)
        assertNoRealSignal(received)
        joinRoom(room, guest)
        awaitSignal(received, RoomSignalType.MEMBERS_CHANGED)
        roomMessageService.send(requireNotNull(owner.id), room.id, RoomMessageRequest("재참여 후", "after-rejoin"))

        awaitSignal(received, RoomSignalType.CHAT_MESSAGE)
        assertNoRealSignal(received)
    }

    private fun kst(dateTime: String) = OffsetDateTime.parse("${dateTime}:00+09:00")

    private fun eventRequest(calendarId: Long, rrule: String? = null) = EventCreateRequest(
        calendarId = calendarId, categoryId = null, title = "회의", description = null, location = null,
        startAt = kst("2026-11-25T10:00"), endAt = kst("2026-11-25T11:00"),
        timezone = rrule?.let { "Asia/Seoul" }, rrule = rrule,
    )

    private fun newRoomUser(): User =
        newUser().also { user ->
            roomUsers += user
            roomGroups += calendarGroupRepository.save(CalendarGroup.create(user, "모임", 0))
        }

    private fun groupOf(user: User): CalendarGroup = roomGroups.first { it.user.id == user.id }

    private fun createRoom(owner: User): RoomDetailResponse =
        roomService.create(
            requireNotNull(owner.id),
            RoomCreateRequest(
                name = "실시간 확인",
                startDate = LocalDate.parse("2026-11-24"),
                endDate = LocalDate.parse("2026-11-28"),
                dailyStartTime = LocalTime.parse("09:00"),
                dailyEndTime = LocalTime.parse("18:00"),
                timezone = "Asia/Seoul",
                groupId = requireNotNull(groupOf(owner).id),
            ),
        ).also { rooms += it }

    // 방 엔티티의 지연 로딩을 쓰므로 트랜잭션 안에서 참여시킨다 (초대 수락과 같은 처리)
    private fun joinRoom(room: RoomDetailResponse, user: User) {
        transactionTemplate.executeWithoutResult {
            val entity = requireNotNull(schedulingRoomRepository.findByIdOrNull(room.id))
            roomMembership.join(entity, user, groupOf(user))
        }
    }

    companion object {
        private const val DISPLAY = SyncSignalListener.USER_DISPLAY_QUEUE
    }

}
