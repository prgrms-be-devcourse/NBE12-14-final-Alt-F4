package com.team4.live_calendar.domain.room.controller

import com.team4.live_calendar.global.publicid.code
import com.team4.live_calendar.domain.calendar.entity.Calendar
import com.team4.live_calendar.domain.calendar.entity.CalendarGroup
import com.team4.live_calendar.domain.calendar.entity.CalendarRole
import com.team4.live_calendar.domain.calendar.entity.Subscribe
import com.team4.live_calendar.domain.calendar.repository.SubscribeRepository
import com.team4.live_calendar.domain.event.dto.EventCreateRequest
import com.team4.live_calendar.domain.event.entity.EventOption
import com.team4.live_calendar.domain.event.repository.EventRepository
import com.team4.live_calendar.domain.event.service.EventService
import com.team4.live_calendar.domain.room.dto.RoomCreateRequest
import com.team4.live_calendar.domain.room.dto.RoomDetailResponse
import com.team4.live_calendar.domain.room.dto.RoomEventRequest
import com.team4.live_calendar.domain.room.dto.SharedEventCreateRequest
import com.team4.live_calendar.domain.room.entity.RoomMessage
import com.team4.live_calendar.domain.room.entity.SchedulingRoom
import com.team4.live_calendar.domain.room.repository.RoomMemberRepository
import com.team4.live_calendar.domain.room.repository.RoomMessageRepository
import com.team4.live_calendar.domain.room.service.RoomEventService
import com.team4.live_calendar.domain.room.service.RoomInviteLinkService
import com.team4.live_calendar.domain.room.service.RoomMembership
import com.team4.live_calendar.domain.room.service.RoomService
import com.team4.live_calendar.domain.room.service.RoomSharedEventService
import com.team4.live_calendar.domain.user.entity.User
import com.team4.live_calendar.global.publicid.PublicIdKind
import com.team4.live_calendar.global.publicid.PublicIds
import com.team4.live_calendar.global.websocket.CalendarChangedEvent
import com.team4.live_calendar.global.websocket.DisplayChangedEvent
import com.team4.live_calendar.global.websocket.SyncType
import jakarta.persistence.EntityManager
import java.time.LocalDate
import java.time.LocalTime
import java.time.OffsetDateTime
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import org.hamcrest.Matchers.contains
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.http.MediaType
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken
import org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication
import org.springframework.test.context.event.ApplicationEvents
import org.springframework.test.context.event.RecordApplicationEvents
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.delete
import org.springframework.test.web.servlet.get
import org.springframework.test.web.servlet.post
import org.springframework.transaction.annotation.Transactional

@SpringBootTest
@AutoConfigureMockMvc
@Transactional
@RecordApplicationEvents
class RoomLeaveDeleteControllerTest(
    @Autowired private val mockMvc: MockMvc,
    @Autowired private val roomService: RoomService,
    @Autowired private val roomMembership: RoomMembership,
    @Autowired private val roomSharedEventService: RoomSharedEventService,
    @Autowired private val roomEventService: RoomEventService,
    @Autowired private val roomInviteLinkService: RoomInviteLinkService,
    @Autowired private val roomMemberRepository: RoomMemberRepository,
    @Autowired private val roomMessageRepository: RoomMessageRepository,
    @Autowired private val subscribeRepository: SubscribeRepository,
    @Autowired private val eventRepository: EventRepository,
    @Autowired private val eventService: EventService,
    @Autowired private val publicIds: PublicIds,
    @Autowired private val em: EntityManager,
) {

    // 생성자 주입은 안 된다 (테스트 인스턴스를 만든 뒤에 등록된다)
    @Autowired
    lateinit var events: ApplicationEvents

    private lateinit var owner: User
    private lateinit var guest: User
    private lateinit var guestGroup: CalendarGroup
    private lateinit var guestCalendar: Calendar
    private lateinit var room: RoomDetailResponse

    @BeforeEach
    fun setUp() {
        owner = persist(User.signUp("owner@mail.com", "{bcrypt}hash", "방장"))
        guest = persist(User.signUp("guest@mail.com", "{bcrypt}hash", "손님"))
        guestCalendar = persist(Calendar.create("회사", null, null))
        guestGroup = persist(CalendarGroup.create(guest, "내 캘린더", null))
        persist(Subscribe.create(guest, guestGroup, guestCalendar, CalendarRole.OWNER, null))
        val ownerGroup = persist(CalendarGroup.create(owner, "모임", null))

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
        // 준비 중의 방 만들기·참여 신호는 세지 않는다 (테스트는 그 뒤의 동작만 본다)
        events.clear()
    }

    private fun <T : Any> persist(entity: T): T = entity.also { em.persist(it) }

    // 응답의 id는 방 코드라서 디코딩해서 엔티티를 찾는다
    private fun roomEntity(): SchedulingRoom =
        em.find(SchedulingRoom::class.java, room.id)

    private fun loginAs(user: User) =
        authentication(UsernamePasswordAuthenticationToken(user.id.toString(), null, emptyList()))

    private fun guestShares() {
        val eventId = eventService.create(
            requireNotNull(guest.id),
            EventCreateRequest(
                calendarId = requireNotNull(guestCalendar.id), categoryId = null, title = "회의", description = null, location = null,
                startAt = OffsetDateTime.parse("2026-11-25T10:00:00+09:00"), endAt = OffsetDateTime.parse("2026-11-25T11:00:00+09:00"),
            ),
        ).id
        roomSharedEventService.share(requireNotNull(guest.id), room.id, SharedEventCreateRequest(listOf(eventId)))
    }

    private fun confirm(by: User): Long =
        roomEventService.confirm(
            requireNotNull(by.id),
            room.id,
            RoomEventRequest("저녁 약속", OffsetDateTime.parse("2026-11-25T14:00:00+09:00"), OffsetDateTime.parse("2026-11-25T15:00:00+09:00")),
        ).id

    private fun leave(user: User) =
        mockMvc.delete("/api/v1/rooms/${code(PublicIdKind.ROOM, room.id)}/members/me") { with(loginAs(user)) }

    // 조율 기간(11/24~28 서울)을 덮는 조회 구간 (공유 일정·빈 시간은 from·to가 필요하다, PR4·5)
    private fun sharedEvents(user: User) = mockMvc.get("/api/v1/rooms/${code(PublicIdKind.ROOM, room.id)}/shared-events") {
        with(loginAs(user))
        param("from", "2026-11-23T15:00:00Z")
        param("to", "2026-11-28T15:00:00Z")
    }

    private fun freeTimes(user: User) = mockMvc.get("/api/v1/rooms/${code(PublicIdKind.ROOM, room.id)}/free-times") {
        with(loginAs(user))
        param("from", "2026-11-23T15:00:00Z")
        param("to", "2026-11-28T15:00:00Z")
    }

    private fun myCalendar(user: User) = mockMvc.get("/api/v1/events") {
        with(loginAs(user))
        param("from", "2026-11-24T00:00:00Z")
        param("to", "2026-11-29T00:00:00Z")
    }

    // ===== 나가기 =====

    @Test
    fun `나가면 방 목록에서 빠지고 상세는 없는 방과 같은 404다`() {
        // when
        leave(guest).andExpect { status { isNoContent() } }

        // then
        mockMvc.get("/api/v1/rooms") { with(loginAs(guest)) }
            .andExpect { jsonPath("$.length()") { value(0) } }
        mockMvc.get("/api/v1/rooms/${code(PublicIdKind.ROOM, room.id)}") { with(loginAs(guest)) }
            .andExpect {
                status { isNotFound() }
                jsonPath("$.code") { value("ROOM_NOT_FOUND") }
            }
    }

    @Test
    fun `나가면 내 공유 일정이 방과 빈 시간 계산에서 빠진다`() {
        // given
        guestShares()

        // when
        leave(guest)

        // then
        sharedEvents(owner)
            .andExpect { jsonPath("$.length()") { value(0) } }
        freeTimes(owner)
            .andExpect { jsonPath("$.freeTimes.length()") { value(5) } }
    }

    @Test
    fun `나가면 확정 일정이 내 달력에서만 사라지고 내가 확정한 일정은 방에 남는다`() {
        // given
        confirm(by = guest)

        // when
        leave(guest)

        // then
        myCalendar(guest).andExpect { jsonPath("$.length()") { value(0) } }
        myCalendar(owner).andExpect { jsonPath("$.length()") { value(1) } }
    }

    @Test
    fun `나가도 내가 보낸 채팅은 남는다`() {
        // given
        val member = requireNotNull(roomMemberRepository.findCurrentMember(room.id, requireNotNull(guest.id)))
        roomMessageRepository.save(RoomMessage.create(member, "안녕하세요", "client-1"))

        // when
        leave(guest)

        // then
        assertEquals(1, roomMessageRepository.count())
    }

    @Test
    fun `확정 일정을 숨긴 상태에서도 나갈 수 있다`() {
        // given - 손님이 확정 일정을 숨겨 둠 (event_options 행이 생김)
        val eventId = confirm(by = owner)
        val subscribe = requireNotNull(subscribeRepository.findByUserIdAndCalendarId(requireNotNull(guest.id), room.calendarId))
        val event = eventRepository.getReferenceById(eventId)
        persist(EventOption.create(subscribe, event, subscribe.calendar, isVisible = false))

        // when
        val result = leave(guest)

        // then
        result.andExpect { status { isNoContent() } }
        assertNull(subscribeRepository.findByUserIdAndCalendarId(requireNotNull(guest.id), room.calendarId))
    }

    @Test
    fun `다시 참여하면 확정 일정은 다시 보이고 이전 공유 일정은 돌아오지 않는다`() {
        // given
        guestShares()
        confirm(by = owner)
        leave(guest)
        val token = roomInviteLinkService.issue(requireNotNull(owner.id), room.id).token

        // when
        mockMvc.post("/api/v1/invite-links/$token/accept") {
            with(loginAs(guest))
            contentType = MediaType.APPLICATION_JSON
            content = """{"groupId": "${code(PublicIdKind.GROUP, guestGroup.id)}"}"""
        }.andExpect { status { isOk() } }

        // then
        // 손님 달력에는 내 "회의"도 있으므로 공통 캘린더 일정만 센다
        myCalendar(guest).andExpect { jsonPath("$[?(@.calendarId == '${code(PublicIdKind.CALENDAR, room.calendarId)}')].title") { value(contains("저녁 약속")) } }
        sharedEvents(owner)
            .andExpect { jsonPath("$.length()") { value(0) } }
    }

    @Test
    fun `나가면 나에게만 표시 신호를 보낸다`() {
        // when
        leave(guest).andExpect { status { isNoContent() } }

        // then
        assertEquals(listOf(guest.id), events.stream(DisplayChangedEvent::class.java).map { it.userId }.toList())
        assertEquals(0, events.stream(CalendarChangedEvent::class.java).count())
    }

    @Test
    fun `방장은 나갈 수 없다 409 ROOM_OWNER_CANNOT_LEAVE`() {
        // when
        val result = leave(owner)

        // then
        result.andExpect {
            status { isConflict() }
            jsonPath("$.code") { value("ROOM_OWNER_CANNOT_LEAVE") }
        }
    }

    // ===== 삭제 =====

    @Test
    fun `방장이 삭제하면 참여자 전원의 목록과 달력에서 사라진다`() {
        // given
        confirm(by = guest)

        // when
        mockMvc.delete("/api/v1/rooms/${code(PublicIdKind.ROOM, room.id)}") { with(loginAs(owner)) }
            .andExpect { status { isNoContent() } }

        // then
        mockMvc.get("/api/v1/rooms") { with(loginAs(guest)) }
            .andExpect { jsonPath("$.length()") { value(0) } }
        myCalendar(guest).andExpect { jsonPath("$.length()") { value(0) } }
        myCalendar(owner).andExpect { jsonPath("$.length()") { value(0) } }
        mockMvc.get("/api/v1/rooms/${code(PublicIdKind.ROOM, room.id)}") { with(loginAs(owner)) }
            .andExpect { status { isNotFound() } }
    }

    @Test
    fun `방을 삭제하면 공통 캘린더에 캘린더 삭제 신호를 보낸다`() {
        // when
        mockMvc.delete("/api/v1/rooms/${code(PublicIdKind.ROOM, room.id)}") { with(loginAs(owner)) }
            .andExpect { status { isNoContent() } }

        // then
        val signals = events.stream(CalendarChangedEvent::class.java).toList()
        assertEquals(1, signals.size)
        assertEquals(SyncType.CALENDAR_DELETED, signals[0].type)
        assertEquals(room.calendarId, signals[0].calendarId)
    }

    @Test
    fun `삭제된 방의 초대 링크로는 참여할 수 없다`() {
        // given
        val token = roomInviteLinkService.issue(requireNotNull(owner.id), room.id).token
        roomService.delete(requireNotNull(owner.id), room.id)
        val newcomer = persist(User.signUp("new@mail.com", "{bcrypt}hash", "새회원"))
        val newcomerGroup = persist(CalendarGroup.create(newcomer, "모임", null))

        // when
        val result = mockMvc.post("/api/v1/invite-links/$token/accept") {
            with(loginAs(newcomer))
            contentType = MediaType.APPLICATION_JSON
            content = """{"groupId": "${code(PublicIdKind.GROUP, newcomerGroup.id)}"}"""
        }

        // then
        result.andExpect { status { isNotFound() } }
    }

    @Test
    fun `참여자가 방을 삭제하면 403 NOT_ROOM_OWNER`() {
        // when
        val result = mockMvc.delete("/api/v1/rooms/${code(PublicIdKind.ROOM, room.id)}") { with(loginAs(guest)) }

        // then
        result.andExpect {
            status { isForbidden() }
            jsonPath("$.code") { value("NOT_ROOM_OWNER") }
        }
    }

    @Test
    fun `방 삭제는 캘린더와 확정 일정을 지우고 방과 채팅은 보존한다`() {
        val id = confirm(guest)
        guestShares()
        val member = requireNotNull(roomMemberRepository.findCurrentMember(room.id, requireNotNull(guest.id)))
        persist(RoomMessage.create(member, "남겨 둘 대화", "archive-test"))
        em.flush()
        roomService.delete(requireNotNull(owner.id), room.id)
        em.flush()
        em.clear()
        val archived = roomEntity()
        assertNotNull(archived.deletedAt)
        assertNull(archived.calendar)
        assertNull(em.find(Calendar::class.java, room.calendarId))
        assertFalse(eventRepository.existsById(id))
        assertEquals(1, roomMessageRepository.findRecent(requireNotNull(archived.id), null, org.springframework.data.domain.PageRequest.of(0, 50)).size)
        assertNotNull(em.find(Calendar::class.java, guestCalendar.id))
        assertEquals(1, eventRepository.findSingleOverlapping(listOf(requireNotNull(guestCalendar.id)),
            OffsetDateTime.parse("2026-11-24T00:00:00Z").toInstant(), OffsetDateTime.parse("2026-11-29T00:00:00Z").toInstant()).size)
    }

    @Test
    fun `확정 일정 취소는 휴지통에 남기지 않고 영구 삭제한다`() {
        val id = confirm(guest)
        roomEventService.cancel(requireNotNull(guest.id), room.id, id)
        em.flush()
        em.clear()
        assertFalse(eventRepository.existsById(id))
        assertNotNull(em.find(Calendar::class.java, room.calendarId))
    }

    @Test
    fun `방장은 삭제 응답 유실 뒤 다시 삭제해도 성공하고 신호는 한 번이다`() {
        events.clear()
        repeat(2) {
            mockMvc.delete("/api/v1/rooms/${code(PublicIdKind.ROOM, room.id)}") { with(loginAs(owner)) }
                .andExpect { status { isNoContent() } }
        }
        assertEquals(1, events.stream(CalendarChangedEvent::class.java).count().toInt())
        mockMvc.delete("/api/v1/rooms/${code(PublicIdKind.ROOM, room.id)}") { with(loginAs(guest)) }
            .andExpect { status { isNotFound() } }
    }

    @Test
    fun `나가기 응답이 유실돼 다시 나가도 성공하고 공유는 남지 않는다`() {
        guestShares()
        repeat(2) { leave(guest).andExpect { status { isNoContent() } } }
        assertNull(subscribeRepository.findByUserIdAndCalendarId(requireNotNull(guest.id), room.calendarId))
    }

}
