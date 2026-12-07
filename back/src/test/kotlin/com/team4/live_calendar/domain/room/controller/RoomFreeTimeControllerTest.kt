package com.team4.live_calendar.domain.room.controller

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
import com.team4.live_calendar.domain.room.entity.SchedulingRoom
import com.team4.live_calendar.domain.room.service.RoomEventService
import com.team4.live_calendar.domain.room.service.RoomMembership
import com.team4.live_calendar.domain.room.service.RoomService
import com.team4.live_calendar.domain.room.service.RoomSharedEventService
import com.team4.live_calendar.domain.user.entity.User
import com.team4.live_calendar.global.publicid.PublicIdKind
import com.team4.live_calendar.global.publicid.PublicIds
import jakarta.persistence.EntityManager
import java.time.LocalDate
import java.time.LocalTime
import java.time.OffsetDateTime
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken
import org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.get
import org.springframework.transaction.annotation.Transactional

@SpringBootTest
@AutoConfigureMockMvc
@Transactional
class RoomFreeTimeControllerTest(
    @Autowired private val mockMvc: MockMvc,
    @Autowired private val roomService: RoomService,
    @Autowired private val roomMembership: RoomMembership,
    @Autowired private val roomSharedEventService: RoomSharedEventService,
    @Autowired private val eventService: EventService,
    @Autowired private val roomEventService: RoomEventService,
    @Autowired private val publicIds: PublicIds,
    @Autowired private val em: EntityManager,
) {

    private lateinit var owner: User
    private lateinit var guest: User
    private lateinit var guestGroup: CalendarGroup
    private lateinit var guestCalendar: Calendar
    private lateinit var ownerGroup: CalendarGroup
    private lateinit var room: RoomDetailResponse

    @BeforeEach
    fun setUp() {
        owner = persist(User.signUp("owner@mail.com", "{bcrypt}hash", "방장"))
        guest = persist(User.signUp("guest@mail.com", "{bcrypt}hash", "손님"))
        guestCalendar = persist(Calendar.create("회사", null, null))
        guestGroup = persist(CalendarGroup.create(guest, "내 캘린더", null))
        persist(Subscribe.create(guest, guestGroup, guestCalendar, CalendarRole.OWNER, null))
        ownerGroup = persist(CalendarGroup.create(owner, "모임", null))

        // 11/24~25 이틀, 매일 09:00~18:00 (서울)
        room = createRoom("친구 모임", "2026-11-24", "2026-11-25", "09:00", "18:00")
        roomMembership.join(roomEntity(room.id), guest, guestGroup)
    }

    private fun <T : Any> persist(entity: T): T = entity.also { em.persist(it) }

    private fun createRoom(name: String, startDate: String, endDate: String?, dailyStart: String, dailyEnd: String) =
        roomService.create(
            requireNotNull(owner.id),
            RoomCreateRequest(
                name = name,
                startDate = LocalDate.parse(startDate),
                endDate = endDate?.let(LocalDate::parse),
                dailyStartTime = LocalTime.parse(dailyStart),
                dailyEndTime = LocalTime.parse(dailyEnd),
                timezone = "Asia/Seoul",
                groupId = requireNotNull(ownerGroup.id),
            ),
        )

    // 응답의 id는 방 코드라서 디코딩해서 엔티티를 찾는다
    private fun roomEntity(roomId: Long): SchedulingRoom =
        em.find(SchedulingRoom::class.java, roomId)

    private fun loginAs(user: User) =
        authentication(UsernamePasswordAuthenticationToken(user.id.toString(), null, emptyList()))

    // 손님이 일정을 만들어 방에 공유한다
    private fun share(request: EventCreateRequest, roomId: Long = room.id) {
        val eventId = eventService.create(requireNotNull(guest.id), request).id
        roomSharedEventService.share(requireNotNull(guest.id), roomId, SharedEventCreateRequest(listOf(eventId)))
    }

    private fun timed(start: String, end: String) = EventCreateRequest(
        calendarId = requireNotNull(guestCalendar.id), categoryId = null, title = "회의", description = null, location = null,
        startAt = OffsetDateTime.parse(start), endAt = OffsetDateTime.parse(end),
    )

    private fun allDay(date: String) = EventCreateRequest(
        calendarId = requireNotNull(guestCalendar.id), categoryId = null, title = "휴가", description = null, location = null,
        isAllDay = true, startDate = LocalDate.parse(date), endDate = LocalDate.parse(date),
    )

    // 기본은 조율 기간(11/24~25 서울)을 덮는 조회 구간
    private fun freeTimes(
        user: User,
        roomId: Long = room.id,
        from: String = "2026-11-23T15:00:00Z",
        to: String = "2026-11-25T15:00:00Z",
    ) = mockMvc.get("/api/v1/rooms/{roomId}/free-times", publicIds.encode(PublicIdKind.ROOM, roomId)) {
        with(loginAs(user))
        param("from", from)
        param("to", to)
    }

    @Test
    fun `공유 일정이 없으면 날짜마다 시간 범위 전체가 빈 시간이다`() {
        // when
        val result = freeTimes(owner)

        // then: 서울 09:00~18:00 = UTC 00:00~09:00
        result.andExpect {
            status { isOk() }
            jsonPath("$.windows.length()") { value(2) }
            jsonPath("$.freeTimes.length()") { value(2) }
            jsonPath("$.freeTimes[0].startAt") { value("2026-11-24T00:00:00Z") }
            jsonPath("$.freeTimes[0].endAt") { value("2026-11-24T09:00:00Z") }
            jsonPath("$.freeTimes[1].startAt") { value("2026-11-25T00:00:00Z") }
        }
    }

    @Test
    fun `끝 없는 방은 조회 구간 끝까지 날마다 범위를 계산한다`() {
        // given: 11/24부터 끝 없이, 매일 09:00~18:00
        val openRoom = createRoom("스터디", "2026-11-24", null, "09:00", "18:00")

        // when: 서울 11/24 0시 ~ 12/1 0시 (한 주)
        val result = freeTimes(
            owner,
            roomId = openRoom.id,
            from = "2026-11-23T15:00:00Z",
            to = "2026-11-30T15:00:00Z",
        )

        // then: 7일 모두 범위, 마지막은 11/30 09:00~18:00 (UTC 00:00~09:00)
        result.andExpect {
            status { isOk() }
            jsonPath("$.windows.length()") { value(7) }
            jsonPath("$.freeTimes.length()") { value(7) }
            jsonPath("$.windows[6].startAt") { value("2026-11-30T00:00:00Z") }
        }
    }

    @Test
    fun `참여자가 공유한 일정 시간은 빈 시간에서 빠진다`() {
        // given: 11/24 10:00~11:00 (서울)
        share(timed("2026-11-24T10:00:00+09:00", "2026-11-24T11:00:00+09:00"))

        // when
        val result = freeTimes(owner)

        // then: 11/24 09~10, 11~18 + 11/25 09~18
        result.andExpect {
            status { isOk() }
            jsonPath("$.windows.length()") { value(2) }
            jsonPath("$.freeTimes.length()") { value(3) }
            jsonPath("$.freeTimes[0].endAt") { value("2026-11-24T01:00:00Z") }
            jsonPath("$.freeTimes[1].startAt") { value("2026-11-24T02:00:00Z") }
            jsonPath("$.freeTimes[2].startAt") { value("2026-11-25T00:00:00Z") }
        }
    }

    private fun confirm(
        roomId: Long = room.id,
        start: String = "2026-11-24T10:00:00+09:00",
        end: String = "2026-11-24T11:00:00+09:00",
    ) = roomEventService.confirm(
        requireNotNull(owner.id), roomId,
        RoomEventRequest("모임", OffsetDateTime.parse(start), OffsetDateTime.parse(end)),
    )

    @Test
    fun `공유하지 않은 확정 일정도 모든 참여자의 빈 시간에서 빠진다`() {
        confirm()

        for (user in listOf(owner, guest)) {
            freeTimes(user).andExpect {
                status { isOk() }
                jsonPath("$.windows.length()") { value(2) }
                jsonPath("$.freeTimes.length()") { value(3) }
                jsonPath("$.freeTimes[0].endAt") { value("2026-11-24T01:00:00Z") }
                jsonPath("$.freeTimes[1].startAt") { value("2026-11-24T02:00:00Z") }
            }
        }
    }

    @Test
    fun `공유 일정과 확정 일정이 겹치면 합친 시간을 제외한다`() {
        share(timed("2026-11-24T10:00:00+09:00", "2026-11-24T12:00:00+09:00"))
        confirm(start = "2026-11-24T11:00:00+09:00", end = "2026-11-24T13:00:00+09:00")

        freeTimes(owner).andExpect {
            status { isOk() }
            jsonPath("$.freeTimes.length()") { value(3) }
            jsonPath("$.freeTimes[0].endAt") { value("2026-11-24T01:00:00Z") }
            jsonPath("$.freeTimes[1].startAt") { value("2026-11-24T04:00:00Z") }
        }
    }

    @Test
    fun `확정 시간을 수정하면 이전 시간은 비고 새 시간을 제외한다`() {
        val event = confirm()
        roomEventService.update(
            requireNotNull(guest.id), room.id, event.id,
            RoomEventUpdateRequest(
                "바뀐 모임", OffsetDateTime.parse("2026-11-24T13:00:00+09:00"),
                OffsetDateTime.parse("2026-11-24T14:00:00+09:00"), event.version,
            ),
        )

        freeTimes(owner).andExpect {
            status { isOk() }
            jsonPath("$.freeTimes.length()") { value(3) }
            jsonPath("$.freeTimes[0].startAt") { value("2026-11-24T00:00:00Z") }
            jsonPath("$.freeTimes[0].endAt") { value("2026-11-24T04:00:00Z") }
            jsonPath("$.freeTimes[1].startAt") { value("2026-11-24T05:00:00Z") }
        }
    }

    @Test
    fun `같은 시간의 별도 확정은 허용하고 마지막 일정 취소 뒤에야 다시 빈다`() {
        val first = confirm()
        val second = confirm()
        roomEventService.cancel(requireNotNull(owner.id), room.id, first.id)

        freeTimes(owner).andExpect {
            status { isOk() }
            jsonPath("$.freeTimes.length()") { value(3) }
            jsonPath("$.freeTimes[0].endAt") { value("2026-11-24T01:00:00Z") }
            jsonPath("$.freeTimes[1].startAt") { value("2026-11-24T02:00:00Z") }
        }

        roomEventService.cancel(requireNotNull(guest.id), room.id, second.id)
        freeTimes(owner).andExpect {
            status { isOk() }
            jsonPath("$.freeTimes.length()") { value(2) }
            jsonPath("$.freeTimes[0].startAt") { value("2026-11-24T00:00:00Z") }
            jsonPath("$.freeTimes[0].endAt") { value("2026-11-24T09:00:00Z") }
        }
    }

    @Test
    fun `내 달력에서 숨긴 확정 일정도 빈 시간에서 제외한다`() {
        val event = confirm()
        eventService.hide(requireNotNull(guest.id), event.id)

        freeTimes(guest).andExpect {
            status { isOk() }
            jsonPath("$.freeTimes.length()") { value(3) }
            jsonPath("$.freeTimes[0].endAt") { value("2026-11-24T01:00:00Z") }
            jsonPath("$.freeTimes[1].startAt") { value("2026-11-24T02:00:00Z") }
        }
    }

    @Test
    fun `다른 방의 확정 일정은 그 방에 공유해야 빈 시간에서 제외한다`() {
        val other = createRoom("다른 모임", "2026-11-24", "2026-11-25", "09:00", "18:00")
        val event = confirm(roomId = other.id)

        freeTimes(owner).andExpect {
            status { isOk() }
            jsonPath("$.freeTimes.length()") { value(2) }
            jsonPath("$.freeTimes[0].endAt") { value("2026-11-24T09:00:00Z") }
        }

        roomSharedEventService.share(requireNotNull(owner.id), room.id, SharedEventCreateRequest(listOf(event.id)))
        freeTimes(owner).andExpect {
            status { isOk() }
            jsonPath("$.freeTimes.length()") { value(3) }
            jsonPath("$.freeTimes[0].endAt") { value("2026-11-24T01:00:00Z") }
        }
    }

    @Test
    fun `자정을 넘는 확정 일정은 조회 구간과 겹치는 부분만 제외한다`() {
        val night = createRoom("밤 모임", "2026-11-24", "2026-11-24", "22:00", "02:00")
        confirm(night.id, "2026-11-24T23:30:00+09:00", "2026-11-25T00:30:00+09:00")

        freeTimes(owner, night.id, from = "2026-11-24T15:00:00Z", to = "2026-11-24T17:00:00Z").andExpect {
            status { isOk() }
            jsonPath("$.freeTimes.length()") { value(1) }
            jsonPath("$.freeTimes[0].startAt") { value("2026-11-24T15:30:00Z") }
            jsonPath("$.freeTimes[0].endAt") { value("2026-11-24T17:00:00Z") }
        }
    }

    @Test
    fun `종일 일정을 공유하면 그날은 빈 시간이 없고 범위는 그대로다`() {
        // given: 11/25 하루 종일
        share(allDay("2026-11-25"))

        // when
        val result = freeTimes(owner)

        // then: 범위는 이틀 그대로, 빈 시간은 11/24만
        result.andExpect {
            status { isOk() }
            jsonPath("$.windows.length()") { value(2) }
            jsonPath("$.freeTimes.length()") { value(1) }
            jsonPath("$.freeTimes[0].startAt") { value("2026-11-24T00:00:00Z") }
        }
    }

    @Test
    fun `자정을 넘는 범위에서 다음 날 종일 일정은 자정 이후만 막는다`() {
        // given: 11/24 하루, 매일 22:00~02:00 방에 11/25 종일 일정 공유
        val nightRoom = createRoom("밤 모임", "2026-11-24", "2026-11-24", "22:00", "02:00")
        roomMembership.join(roomEntity(nightRoom.id), guest, guestGroup)
        share(allDay("2026-11-25"), roomId = nightRoom.id)

        // when
        val result = freeTimes(owner, roomId = nightRoom.id)

        // then: 범위 11/24 22:00~11/25 02:00 중 서울 11/25 0시 전까지만 빈다
        // (종일 일정을 서울 하루로 바꾸지 않으면 11/25 09:00부터 막혀서 범위 전체가 비어 버린다)
        result.andExpect {
            status { isOk() }
            jsonPath("$.windows.length()") { value(1) }
            jsonPath("$.windows[0].startAt") { value("2026-11-24T13:00:00Z") }
            jsonPath("$.windows[0].endAt") { value("2026-11-24T17:00:00Z") }
            jsonPath("$.freeTimes.length()") { value(1) }
            jsonPath("$.freeTimes[0].startAt") { value("2026-11-24T13:00:00Z") }
            jsonPath("$.freeTimes[0].endAt") { value("2026-11-24T15:00:00Z") }
        }
    }

    @Test
    fun `조회 구간 안의 날짜만 계산한다`() {
        // when: 11/25 하루만 본다
        val result = freeTimes(owner, from = "2026-11-24T15:00:00Z", to = "2026-11-25T15:00:00Z")

        // then
        result.andExpect {
            status { isOk() }
            jsonPath("$.windows.length()") { value(1) }
            jsonPath("$.freeTimes.length()") { value(1) }
            jsonPath("$.freeTimes[0].startAt") { value("2026-11-25T00:00:00Z") }
        }
    }

    @Test
    fun `조회 구간이 93일을 넘으면 400 INVALID_DATE_RANGE`() {
        // when: 94일
        val result = freeTimes(owner, from = "2026-11-23T15:00:00Z", to = "2027-02-25T15:00:00Z")

        // then
        result.andExpect {
            status { isBadRequest() }
            jsonPath("$.code") { value("INVALID_DATE_RANGE") }
        }
    }

    @Test
    fun `참여하지 않은 회원이 조회하면 없는 방과 같은 404 ROOM_NOT_FOUND`() {
        // given
        val stranger = persist(User.signUp("stranger@mail.com", "{bcrypt}hash", "모르는회원"))

        // when
        val result = freeTimes(stranger)

        // then
        result.andExpect {
            status { isNotFound() }
            jsonPath("$.code") { value("ROOM_NOT_FOUND") }
        }
    }
}
