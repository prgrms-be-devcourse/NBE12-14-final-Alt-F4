package com.team4.live_calendar.domain.room.realtime

import com.team4.live_calendar.domain.calendar.entity.Calendar
import com.team4.live_calendar.domain.calendar.entity.CalendarGroup
import com.team4.live_calendar.domain.calendar.entity.CalendarRole
import com.team4.live_calendar.domain.calendar.entity.Subscribe
import com.team4.live_calendar.domain.event.dto.EventCreateRequest
import com.team4.live_calendar.domain.event.service.EventService
import com.team4.live_calendar.domain.room.dto.RoomCreateRequest
import com.team4.live_calendar.domain.room.dto.RoomDetailResponse
import com.team4.live_calendar.domain.room.dto.RoomEventRequest
import com.team4.live_calendar.domain.room.dto.RoomEventUpdateRequest
import com.team4.live_calendar.domain.room.dto.SharedEventCreateRequest
import com.team4.live_calendar.domain.room.dto.SharedEventDisplayModeRequest
import com.team4.live_calendar.domain.room.entity.SchedulingRoom
import com.team4.live_calendar.domain.room.entity.SharedEventDisplayMode
import com.team4.live_calendar.domain.room.service.RoomEventService
import com.team4.live_calendar.domain.room.service.RoomMembership
import com.team4.live_calendar.domain.room.service.RoomService
import com.team4.live_calendar.domain.room.service.RoomSharedEventService
import com.team4.live_calendar.domain.user.entity.User
import com.team4.live_calendar.global.publicid.PublicIdKind
import com.team4.live_calendar.global.publicid.PublicIds
import com.team4.live_calendar.global.publicid.code
import jakarta.persistence.EntityManager
import java.time.LocalDate
import java.time.LocalTime
import java.time.OffsetDateTime
import kotlin.test.assertEquals
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.test.context.event.ApplicationEvents
import org.springframework.test.context.event.RecordApplicationEvents
import org.springframework.transaction.annotation.Transactional

// 방을 바꾸는 동작마다 방 신호를 하나씩 발행하는지 본다 (실제 전송은 RoomSyncStompTest)
@SpringBootTest
@Transactional
@RecordApplicationEvents
class RoomSignalPublishTest(
    @Autowired private val roomService: RoomService,
    @Autowired private val roomMembership: RoomMembership,
    @Autowired private val roomSharedEventService: RoomSharedEventService,
    @Autowired private val roomEventService: RoomEventService,
    @Autowired private val eventService: EventService,
    @Autowired private val publicIds: PublicIds,
    @Autowired private val em: EntityManager,
) {

    // 생성자 주입은 안 된다 (테스트 인스턴스를 만든 뒤에 등록된다)
    @Autowired
    lateinit var events: ApplicationEvents

    private lateinit var owner: User
    private lateinit var guest: User
    private lateinit var guestCalendar: Calendar
    private lateinit var room: RoomDetailResponse

    @BeforeEach
    fun setUp() {
        owner = persist(User.signUp("owner@mail.com", "{bcrypt}hash", "방장"))
        guest = persist(User.signUp("guest@mail.com", "{bcrypt}hash", "손님"))
        val ownerGroup = persist(CalendarGroup.create(owner, "모임", null))
        val guestGroup = persist(CalendarGroup.create(guest, "내 캘린더", null))
        guestCalendar = persist(Calendar.create("회사", null, null))
        persist(Subscribe.create(guest, guestGroup, guestCalendar, CalendarRole.OWNER, null))
        room = roomService.create(
            requireNotNull(owner.id),
            RoomCreateRequest(
                name = "친구 모임",
                startDate = LocalDate.parse("2026-11-24"),
                endDate = LocalDate.parse("2026-11-28"),
                dailyStartTime = LocalTime.parse("09:00"),
                dailyEndTime = LocalTime.parse("18:00"),
                timezone = "Asia/Seoul",
                groupId = requireNotNull(ownerGroup.id),
            ),
        )
        roomMembership.join(roomEntity(), guest, guestGroup)
        events.clear()
    }

    private fun <T : Any> persist(entity: T): T = entity.also { em.persist(it) }

    private fun roomEntity(): SchedulingRoom =
        em.find(SchedulingRoom::class.java, room.id)

    private fun signals(): List<RoomSignalType> =
        events.stream(RoomSignal::class.java).filter { it.roomId == code(PublicIdKind.ROOM, room.id) }.map { it.type }.toList()

    private fun guestEventId(): Long =
        eventService.create(
            requireNotNull(guest.id),
            EventCreateRequest(
                calendarId = requireNotNull(guestCalendar.id), categoryId = null, title = "회의", description = null, location = null,
                startAt = OffsetDateTime.parse("2026-11-25T10:00:00+09:00"), endAt = OffsetDateTime.parse("2026-11-25T11:00:00+09:00"),
            ),
        ).id

    private fun confirm(): Long =
        roomEventService.confirm(
            requireNotNull(guest.id),
            room.id,
            RoomEventRequest("저녁 약속", OffsetDateTime.parse("2026-11-25T14:00:00+09:00"), OffsetDateTime.parse("2026-11-25T15:00:00+09:00")),
        ).id

    @Test
    fun `공유하기·표시 방식 바꾸기·공유 빼기는 공유 일정 신호를 하나씩 보낸다`() {
        // given
        val eventId = guestEventId()

        // when
        val shared = roomSharedEventService.share(requireNotNull(guest.id), room.id, SharedEventCreateRequest(listOf(eventId))).single()
        roomSharedEventService.changeDisplayMode(
            requireNotNull(guest.id), room.id, shared.id, SharedEventDisplayModeRequest(SharedEventDisplayMode.CALENDAR_NAME_AND_TIME),
        )
        roomSharedEventService.unshare(requireNotNull(guest.id), room.id, shared.id)

        // then
        assertEquals(List(3) { RoomSignalType.SHARED_EVENTS_CHANGED }, signals())
    }

    @Test
    fun `확정·수정·취소는 확정 일정 신호를 하나씩 보낸다`() {
        // given
        val eventId = confirm()

        // when
        val updated = roomEventService.update(
            requireNotNull(owner.id), room.id, eventId,
            RoomEventUpdateRequest("저녁 약속", OffsetDateTime.parse("2026-11-26T14:00:00+09:00"), OffsetDateTime.parse("2026-11-26T15:00:00+09:00"), 0),
        )
        roomEventService.cancel(requireNotNull(owner.id), room.id, updated.id)

        // then
        assertEquals(List(3) { RoomSignalType.ROOM_EVENTS_CHANGED }, signals())
    }

    @Test
    fun `나가면 참여자 신호, 방을 지우면 방 삭제 신호를 보낸다`() {
        // when
        roomService.leave(requireNotNull(guest.id), room.id)
        roomService.delete(requireNotNull(owner.id), room.id)

        // then
        assertEquals(listOf(RoomSignalType.MEMBERS_CHANGED, RoomSignalType.ROOM_DELETED), signals())
    }

    @Test
    fun `이미 참여 중인 회원이 다시 참여해도 참여자 신호를 보내지 않는다`() {
        // when
        roomMembership.join(roomEntity(), guest, CalendarGroup.create(guest, "그룹", null))

        // then
        assertEquals(emptyList(), signals())
    }

}
