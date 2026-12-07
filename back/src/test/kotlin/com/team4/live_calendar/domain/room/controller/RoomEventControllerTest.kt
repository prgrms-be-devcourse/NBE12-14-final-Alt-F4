package com.team4.live_calendar.domain.room.controller

import com.team4.live_calendar.global.publicid.code
import com.team4.live_calendar.domain.calendar.entity.CalendarGroup
import com.team4.live_calendar.domain.event.dto.EventResponse
import com.team4.live_calendar.domain.room.dto.RoomCreateRequest
import com.team4.live_calendar.domain.room.dto.RoomDetailResponse
import com.team4.live_calendar.domain.room.dto.RoomEventRequest
import com.team4.live_calendar.domain.room.entity.SchedulingRoom
import com.team4.live_calendar.domain.room.service.RoomEventService
import com.team4.live_calendar.domain.room.service.RoomMembership
import com.team4.live_calendar.domain.room.service.RoomService
import com.team4.live_calendar.domain.user.entity.User
import com.team4.live_calendar.global.idempotency.IdempotencyService
import com.team4.live_calendar.global.publicid.PublicIdKind
import com.team4.live_calendar.global.publicid.PublicIds
import jakarta.persistence.EntityManager
import java.time.LocalDate
import java.time.LocalTime
import java.time.OffsetDateTime
import java.util.UUID
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.http.MediaType
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken
import org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.delete
import org.springframework.test.web.servlet.get
import org.springframework.test.web.servlet.patch
import org.springframework.test.web.servlet.post
import org.springframework.transaction.annotation.Transactional

@SpringBootTest
@AutoConfigureMockMvc
@Transactional
class RoomEventControllerTest(
    @Autowired private val mockMvc: MockMvc,
    @Autowired private val roomService: RoomService,
    @Autowired private val roomMembership: RoomMembership,
    @Autowired private val roomEventService: RoomEventService,
    @Autowired private val publicIds: PublicIds,
    @Autowired private val em: EntityManager,
) {

    private lateinit var owner: User
    private lateinit var guest: User
    private lateinit var ownerGroup: CalendarGroup
    private lateinit var room: RoomDetailResponse

    @BeforeEach
    fun setUp() {
        owner = persist(User.signUp("owner@mail.com", "{bcrypt}hash", "방장"))
        guest = persist(User.signUp("guest@mail.com", "{bcrypt}hash", "손님"))
        ownerGroup = persist(CalendarGroup.create(owner, "모임", null))
        room = createRoom("친구 모임")
        join(room, guest)
    }

    private fun <T : Any> persist(entity: T): T = entity.also { em.persist(it) }

    private fun loginAs(user: User) =
        authentication(UsernamePasswordAuthenticationToken(user.id.toString(), null, emptyList()))

    // 기본: 11/24~28, 매일 09:00~18:00 (서울)
    private fun createRoom(
        name: String,
        endDate: String? = "2026-11-28",
        dailyStart: String = "09:00",
        dailyEnd: String = "18:00",
    ): RoomDetailResponse =
        roomService.create(
            requireNotNull(owner.id),
            RoomCreateRequest(
                name = name,
                startDate = LocalDate.parse("2026-11-24"),
                endDate = endDate?.let(LocalDate::parse),
                dailyStartTime = LocalTime.parse(dailyStart),
                dailyEndTime = LocalTime.parse(dailyEnd),
                timezone = "Asia/Seoul",
                groupId = requireNotNull(ownerGroup.id),
            ),
        )

    // 응답의 id는 방 코드라서 디코딩해서 엔티티를 찾는다
    private fun roomEntity(room: RoomDetailResponse): SchedulingRoom =
        em.find(SchedulingRoom::class.java, room.id)

    private fun join(room: RoomDetailResponse, user: User) {
        roomMembership.join(roomEntity(room), user, persist(CalendarGroup.create(user, "모임", null)))
    }

    private fun json(title: String, start: String, end: String, version: Long? = null) =
        """{"title": "$title", "startAt": "$start", "endAt": "$end"${version?.let { ", \"version\": $it" } ?: ""}}"""

    private fun confirm(
        by: User = guest,
        start: String = "2026-11-25T14:00:00+09:00",
        end: String = "2026-11-25T15:00:00+09:00",
    ): EventResponse =
        roomEventService.confirm(
            requireNotNull(by.id),
            room.id,
            RoomEventRequest("저녁 약속", OffsetDateTime.parse(start), OffsetDateTime.parse(end)),
        )

    private fun postEvent(roomId: Long, by: User, body: String) =
        mockMvc.post("/api/v1/rooms/{roomId}/events", publicIds.encode(PublicIdKind.ROOM, roomId)) {
            header(IdempotencyService.HEADER, UUID.randomUUID().toString())
            with(loginAs(by))
            contentType = MediaType.APPLICATION_JSON
            content = body
        }

    private fun patchEvent(eventId: Long, by: User, body: String) =
        mockMvc.patch("/api/v1/rooms/${code(PublicIdKind.ROOM, room.id)}/events/${code(PublicIdKind.EVENT, eventId)}") {
            header(IdempotencyService.HEADER, UUID.randomUUID().toString())
            with(loginAs(by))
            contentType = MediaType.APPLICATION_JSON
            content = body
        }

    // 방 확정 일정 조회. 기본은 조율 기간(11/24~28 서울)을 덮는 구간
    private fun roomEvents(user: User, from: String = "2026-11-23T15:00:00Z", to: String = "2026-11-28T15:00:00Z") =
        mockMvc.get("/api/v1/rooms/${code(PublicIdKind.ROOM, room.id)}/events") {
            with(loginAs(user))
            param("from", from)
            param("to", to)
        }

    private fun myCalendar(user: User) = mockMvc.get("/api/v1/events") {
        with(loginAs(user))
        param("from", "2026-11-24T00:00:00Z")
        param("to", "2026-11-29T00:00:00Z")
    }

    // ===== 확정 =====

    @Test
    fun `방장이 아닌 참여자도 일정을 확정할 수 있다`() {
        // when
        val result = postEvent(room.id, guest, json("저녁 약속", "2026-11-25T14:00:00+09:00", "2026-11-25T15:00:00+09:00"))

        // then
        result.andExpect {
            status { isCreated() }
            jsonPath("$.calendarId") { value(code(PublicIdKind.CALENDAR, room.calendarId)) }
            jsonPath("$.timezone") { value("Asia/Seoul") }
            jsonPath("$.startAt") { value("2026-11-25T05:00:00Z") }
        }
    }

    @Test
    fun `한 시간과 두 시간 일정을 각각 확정하면 모든 참여자의 달력에 뜬다`() {
        // given
        confirm(start = "2026-11-25T10:00:00+09:00", end = "2026-11-25T11:00:00+09:00")
        confirm(start = "2026-11-26T13:00:00+09:00", end = "2026-11-26T15:00:00+09:00")

        // when
        val result = myCalendar(owner)

        // then
        result.andExpect {
            status { isOk() }
            jsonPath("$.length()") { value(2) }
        }
    }

    @Test
    fun `늦게 참여한 회원도 기존 확정 일정을 내 달력에서 본다`() {
        // given
        confirm()
        val late = persist(User.signUp("late@mail.com", "{bcrypt}hash", "늦은회원"))
        join(room, late)

        // when
        val result = myCalendar(late)

        // then
        result.andExpect { jsonPath("$[0].title") { value("저녁 약속") } }
    }

    @Test
    fun `그날 시간 범위 밖이면 400 OUT_OF_ROOM_RANGE`() {
        // when
        val result = postEvent(room.id, guest, json("아침", "2026-11-25T08:30:00+09:00", "2026-11-25T10:00:00+09:00"))

        // then
        result.andExpect {
            status { isBadRequest() }
            jsonPath("$.code") { value("OUT_OF_ROOM_RANGE") }
        }
    }

    @Test
    fun `조율 기간 밖의 날짜면 400 OUT_OF_ROOM_RANGE`() {
        // when
        val result = postEvent(room.id, guest, json("다음 주", "2026-11-30T10:00:00+09:00", "2026-11-30T11:00:00+09:00"))

        // then
        result.andExpect { jsonPath("$.code") { value("OUT_OF_ROOM_RANGE") } }
    }

    @Test
    fun `끝 날짜 없는 방은 몇 달 뒤에도 확정할 수 있다`() {
        // given: 11/24부터 끝 없이, 매일 20:00~22:00
        val openRoom = createRoom("스터디", endDate = null, dailyStart = "20:00", dailyEnd = "22:00")

        // when
        val result = postEvent(openRoom.id, owner, json("스터디", "2027-03-10T20:00:00+09:00", "2027-03-10T21:00:00+09:00"))

        // then
        result.andExpect { status { isCreated() } }
    }

    @Test
    fun `공통 캘린더에 일반 일정 API로 일정을 만들면 403 FORBIDDEN`() {
        // when: 조율 범위 밖 시간을 /api/v1/events로 우회해서 넣으려는 경우
        val result = mockMvc.post("/api/v1/events") {
            header(IdempotencyService.HEADER, UUID.randomUUID().toString())
            with(loginAs(owner))
            contentType = MediaType.APPLICATION_JSON
            content = """
                {"calendarId": "${code(PublicIdKind.CALENDAR, room.calendarId)}", "title": "우회", "timezone": "Asia/Seoul",
                 "startAt": "2026-12-25T20:00:00+09:00", "endAt": "2026-12-25T21:00:00+09:00"}
            """
        }

        // then
        result.andExpect {
            status { isForbidden() }
            jsonPath("$.code") { value("FORBIDDEN") }
        }
    }

    @Test
    fun `참여하지 않은 회원이 확정하면 404 ROOM_NOT_FOUND`() {
        // given
        val stranger = persist(User.signUp("stranger@mail.com", "{bcrypt}hash", "모르는회원"))

        // when
        val result = postEvent(room.id, stranger, json("저녁 약속", "2026-11-25T14:00:00+09:00", "2026-11-25T15:00:00+09:00"))

        // then
        result.andExpect {
            status { isNotFound() }
            jsonPath("$.code") { value("ROOM_NOT_FOUND") }
        }
    }

    @Test
    fun `범위가 자정을 넘는 방에서는 자정을 넘는 일정을 확정할 수 있다`() {
        // given: 매일 22:00~02:00
        val nightRoom = createRoom("밤 모임", dailyStart = "22:00", dailyEnd = "02:00")

        // when
        val result = postEvent(nightRoom.id, owner, json("야식", "2026-11-24T23:30:00+09:00", "2026-11-25T00:30:00+09:00"))

        // then
        result.andExpect { status { isCreated() } }
    }

    @Test
    fun `범위가 09시부터 18시인 방에서 자정을 넘는 일정은 400 OUT_OF_ROOM_RANGE`() {
        // when
        val result = postEvent(room.id, guest, json("야식", "2026-11-24T23:30:00+09:00", "2026-11-25T00:30:00+09:00"))

        // then
        result.andExpect { jsonPath("$.code") { value("OUT_OF_ROOM_RANGE") } }
    }

    @Test
    fun `UTC로 보내도 방 시간대로 바꿔서 범위를 본다`() {
        // when: 00:00Z = 서울 09:00
        val result = postEvent(room.id, guest, json("아침 회의", "2026-11-25T00:00:00Z", "2026-11-25T01:00:00Z"))

        // then
        result.andExpect { status { isCreated() } }
    }

    // ===== 기간 조회 =====

    @Test
    fun `확정 일정 목록은 보낸 구간과 겹치는 것만 시간 순으로 준다`() {
        // given: 11/25, 11/27 두 개
        confirm(start = "2026-11-27T10:00:00+09:00", end = "2026-11-27T11:00:00+09:00")
        confirm(start = "2026-11-25T10:00:00+09:00", end = "2026-11-25T11:00:00+09:00")

        // when: 서울 11/24 0시 ~ 11/26 0시
        val result = roomEvents(owner, from = "2026-11-23T15:00:00Z", to = "2026-11-25T15:00:00Z")

        // then
        result.andExpect {
            status { isOk() }
            jsonPath("$.length()") { value(1) }
            jsonPath("$[0].startAt") { value("2026-11-25T01:00:00Z") }
        }
    }

    @Test
    fun `확정 일정 조회 구간이 93일을 넘으면 400 INVALID_DATE_RANGE`() {
        // when
        val result = roomEvents(owner, from = "2026-11-01T00:00:00Z", to = "2027-03-01T00:00:00Z")

        // then
        result.andExpect {
            status { isBadRequest() }
            jsonPath("$.code") { value("INVALID_DATE_RANGE") }
        }
    }

    // ===== 수정·취소 =====

    @Test
    fun `참여자가 확정 일정을 수정하면 바뀐 시간이 된다`() {
        // given
        val event = confirm(by = owner)

        // when
        val result = patchEvent(event.id, guest, json("저녁 약속 (변경)", "2026-11-26T16:00:00+09:00", "2026-11-26T17:00:00+09:00", event.version))

        // then
        result.andExpect {
            status { isOk() }
            jsonPath("$.title") { value("저녁 약속 (변경)") }
            jsonPath("$.startAt") { value("2026-11-26T07:00:00Z") }
            jsonPath("$.timezone") { value("Asia/Seoul") }
        }
    }

    @Test
    fun `다른 참여자가 먼저 고친 일정을 옛 version으로 고치면 409 EVENT_VERSION_CONFLICT`() {
        // given: 둘 다 같은 version을 들고 있다가 방장이 먼저 고친다
        val event = confirm()
        patchEvent(event.id, owner, json("방장이 바꿈", "2026-11-26T16:00:00+09:00", "2026-11-26T17:00:00+09:00", event.version))
            .andExpect { status { isOk() } }

        // when
        val result = patchEvent(event.id, guest, json("손님이 바꿈", "2026-11-27T10:00:00+09:00", "2026-11-27T11:00:00+09:00", event.version))

        // then
        result.andExpect {
            status { isConflict() }
            jsonPath("$.code") { value("EVENT_VERSION_CONFLICT") }
        }
    }

    @Test
    fun `범위 밖으로 수정하면 400 OUT_OF_ROOM_RANGE`() {
        // given
        val event = confirm()

        // when
        val result = patchEvent(event.id, guest, json("밤", "2026-11-26T20:00:00+09:00", "2026-11-26T21:00:00+09:00", event.version))

        // then
        result.andExpect { jsonPath("$.code") { value("OUT_OF_ROOM_RANGE") } }
    }

    @Test
    fun `version 없이 수정하면 400 INVALID_INPUT`() {
        // given
        val event = confirm()

        // when
        val result = patchEvent(event.id, guest, json("변경", "2026-11-26T16:00:00+09:00", "2026-11-26T17:00:00+09:00"))

        // then
        result.andExpect {
            status { isBadRequest() }
            jsonPath("$.code") { value("INVALID_INPUT") }
        }
    }

    @Test
    fun `취소하면 확정 일정 목록과 달력에서 사라진다`() {
        // given
        val event = confirm()

        // when
        mockMvc.delete("/api/v1/rooms/${code(PublicIdKind.ROOM, room.id)}/events/${code(PublicIdKind.EVENT, event.id)}") { with(loginAs(guest)); header(IdempotencyService.HEADER, UUID.randomUUID().toString()) }
            .andExpect { status { isNoContent() } }

        // then
        roomEvents(owner).andExpect { jsonPath("$.length()") { value(0) } }
        myCalendar(owner).andExpect { jsonPath("$.length()") { value(0) } }
    }

    @Test
    fun `다른 방의 일정을 이 방 API로 수정하면 404 ROOM_EVENT_NOT_FOUND`() {
        // given: 방장이 만든 다른 방의 확정 일정
        val otherRoom = createRoom("다른 방")
        val otherEvent = roomEventService.confirm(
            requireNotNull(owner.id),
            otherRoom.id,
            RoomEventRequest("다른 약속", OffsetDateTime.parse("2026-11-25T10:00:00+09:00"), OffsetDateTime.parse("2026-11-25T11:00:00+09:00")),
        )

        // when
        val result = patchEvent(otherEvent.id, owner, json("바꿈", "2026-11-25T10:00:00+09:00", "2026-11-25T11:00:00+09:00", otherEvent.version))

        // then
        result.andExpect {
            status { isNotFound() }
            jsonPath("$.code") { value("ROOM_EVENT_NOT_FOUND") }
        }
    }

    @Test
    fun `참여하지 않은 회원이 취소하면 404 ROOM_NOT_FOUND`() {
        // given
        val event = confirm()
        val stranger = persist(User.signUp("stranger@mail.com", "{bcrypt}hash", "모르는회원"))

        // when
        val result = mockMvc.delete("/api/v1/rooms/${code(PublicIdKind.ROOM, room.id)}/events/${code(PublicIdKind.EVENT, event.id)}") { with(loginAs(stranger)); header(IdempotencyService.HEADER, UUID.randomUUID().toString()) }

        // then
        result.andExpect {
            status { isNotFound() }
            jsonPath("$.code") { value("ROOM_NOT_FOUND") }
        }
    }

    @Test
    fun `24시간 방은 자정을 넘는 일정을 확정하고 수정할 수 있다`() {
        room = createRoom("24시간", dailyStart = "00:00", dailyEnd = "00:00")
        postEvent(room.id, owner, json("밤 약속", "2026-11-25T23:00:00+09:00", "2026-11-26T01:00:00+09:00"))
            .andExpect { status { isCreated() } }
        val event = confirm(owner, "2026-11-25T10:00:00+09:00", "2026-11-25T11:00:00+09:00")
        patchEvent(event.id, owner, json("수정", "2026-11-26T23:00:00+09:00", "2026-11-27T01:00:00+09:00", event.version))
            .andExpect { status { isOk() } }
        postEvent(room.id, owner, json("범위 밖", "2026-11-28T23:00:00+09:00", "2026-11-29T01:00:00+09:00"))
            .andExpect { status { isBadRequest() }; jsonPath("$.code") { value("OUT_OF_ROOM_RANGE") } }
    }

}
