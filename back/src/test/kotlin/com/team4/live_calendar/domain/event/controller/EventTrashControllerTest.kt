package com.team4.live_calendar.domain.event.controller

import com.team4.live_calendar.global.publicid.PublicIdKind
import com.team4.live_calendar.global.publicid.code
import com.team4.live_calendar.domain.calendar.entity.Calendar
import com.team4.live_calendar.domain.calendar.entity.CalendarGroup
import com.team4.live_calendar.domain.calendar.entity.CalendarRole
import com.team4.live_calendar.domain.calendar.entity.Subscribe
import com.team4.live_calendar.domain.event.dto.EventCreateRequest
import com.team4.live_calendar.domain.event.dto.EventResponse
import com.team4.live_calendar.domain.event.dto.RecurrenceScope
import com.team4.live_calendar.domain.event.repository.EventRepository
import com.team4.live_calendar.domain.event.service.EventService
import com.team4.live_calendar.domain.user.entity.User
import jakarta.persistence.EntityManager
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken
import org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.delete
import org.springframework.test.web.servlet.get
import org.springframework.test.web.servlet.post
import org.springframework.transaction.annotation.Transactional
import java.time.OffsetDateTime

@SpringBootTest
@AutoConfigureMockMvc
@Transactional
class EventTrashControllerTest(
    @Autowired private val mockMvc: MockMvc,
    @Autowired private val eventService: EventService,
    @Autowired private val eventRepository: EventRepository,
    @Autowired private val em: EntityManager,
) {

    // 지금 저장된 일정의 version (삭제는 상세 창을 열 때 받은 version을 보낸다)
    private fun versionOf(eventId: Long): Long = eventRepository.findById(eventId).get().version

    private lateinit var owner: User
    private lateinit var viewer: User
    private lateinit var calendar: Calendar

    @BeforeEach
    fun setUp() {
        owner = persist(User.signUp("owner@mail.com", "{bcrypt}hash", "소유자"))
        viewer = persist(User.signUp("viewer@mail.com", "{bcrypt}hash", "보기만"))
        calendar = persist(Calendar.create("팀 캘린더", null, null))
        subscribe(owner, CalendarRole.OWNER)
        subscribe(viewer, CalendarRole.VIEWER)
    }

    private fun <T : Any> persist(entity: T): T = entity.also { em.persist(it) }

    private fun subscribe(user: User, role: CalendarRole): Subscribe {
        val group = persist(CalendarGroup.create(user, "내 캘린더", null))
        return persist(Subscribe.create(user, group, calendar, role, null))
    }

    private fun loginAs(user: User) =
        authentication(UsernamePasswordAuthenticationToken(user.id.toString(), null, emptyList()))

    private fun trashedEvent(): EventResponse {
        val created = eventService.create(
            owner.id!!,
            EventCreateRequest(
                calendarId = calendar.id!!, categoryId = null, title = "팀 회의", description = null, location = null,
                startAt = OffsetDateTime.parse("2026-11-18T14:00:00+09:00"),
                endAt = OffsetDateTime.parse("2026-11-18T15:00:00+09:00"),
            ),
        )
        eventService.delete(owner.id!!, created.id, versionOf(created.id))
        return created
    }

    @Test
    fun `휴지통 목록은 200과 지운 사람을 담은 일정 목록을 반환한다`() {
        // given
        val event = trashedEvent()

        // when
        val result = mockMvc.get("/api/v1/calendars/${code(PublicIdKind.CALENDAR, calendar.id)}/trash") { with(loginAs(owner)) }

        // then
        result.andExpect {
            status { isOk() }
            jsonPath("$[0].kind") { value("EVENT") }
            jsonPath("$[0].occurrenceStart") { value(null) }
            jsonPath("$[0].id") { value(code(PublicIdKind.EVENT, event.id)) }
            jsonPath("$[0].calendarId") { value(code(PublicIdKind.CALENDAR, calendar.id)) }
            jsonPath("$[0].title") { value("팀 회의") }
            jsonPath("$[0].startAt") { value("2026-11-18T05:00:00Z") }
            jsonPath("$[0].isAllDay") { value(false) }
            jsonPath("$[0].rrule") { value(null) }
            jsonPath("$[0].deletedAt") { exists() }
            jsonPath("$[0].deletedBy.id") { doesNotHaveJsonPath() }
            jsonPath("$[0].deletedBy.nickname") { value("소유자") }
        }
    }

    @Test
    fun `VIEWER가 휴지통 목록을 보면 404 CALENDAR_NOT_FOUND다`() {
        mockMvc.get("/api/v1/calendars/${code(PublicIdKind.CALENDAR, calendar.id)}/trash") { with(loginAs(viewer)) }
            .andExpect {
                status { isNotFound() }
                jsonPath("$.code") { value("CALENDAR_NOT_FOUND") }
            }
    }

    @Test
    fun `복원하면 200과 version이 오른 일정을 반환하고 다시 조회된다`() {
        // given
        val event = trashedEvent()

        // when
        val result = mockMvc.post("/api/v1/events/${code(PublicIdKind.EVENT, event.id)}/restore") { with(loginAs(owner)) }

        // then
        result.andExpect {
            status { isOk() }
            jsonPath("$.id") { value(code(PublicIdKind.EVENT, event.id)) }
            jsonPath("$.version") { value(2) }
        }
        mockMvc.get("/api/v1/events/${code(PublicIdKind.EVENT, event.id)}") { with(loginAs(owner)) }.andExpect { status { isOk() } }
    }

    @Test
    fun `휴지통에 없는 일정을 복원하거나 VIEWER가 복원하면 404 EVENT_NOT_FOUND다`() {
        // given
        val event = trashedEvent()

        // when, then
        mockMvc.post("/api/v1/events/${code(PublicIdKind.EVENT, event.id)}/restore") { with(loginAs(viewer)) }
            .andExpect {
                status { isNotFound() }
                jsonPath("$.code") { value("EVENT_NOT_FOUND") }
            }
        mockMvc.post("/api/v1/events/-1/restore") { with(loginAs(owner)) }
            .andExpect { status { isNotFound() } }
    }

    @Test
    fun `영구 삭제하면 204를 반환하고 다시 영구 삭제하면 404다`() {
        // given
        val event = trashedEvent()

        // when
        val result = mockMvc.delete("/api/v1/events/${code(PublicIdKind.EVENT, event.id)}/permanent") { with(loginAs(owner)) }

        // then
        result.andExpect { status { isNoContent() } }
        mockMvc.delete("/api/v1/events/${code(PublicIdKind.EVENT, event.id)}/permanent") { with(loginAs(owner)) }
            .andExpect {
                status { isNotFound() }
                jsonPath("$.code") { value("EVENT_NOT_FOUND") }
            }
    }

    @Test
    fun `회차는 kind OCCURRENCE로 나오고 occurrenceStart 쿼리로 복원·영구 삭제한다`() {
        // given: 매주 월요일 반복의 11/23 회차를 이 일정만 삭제
        val created = eventService.create(
            owner.id!!,
            EventCreateRequest(
                calendarId = calendar.id!!, categoryId = null, title = "주간 회의", description = null, location = null,
                startAt = OffsetDateTime.parse("2026-11-16T08:00:00+09:00"),
                endAt = OffsetDateTime.parse("2026-11-16T09:00:00+09:00"),
                timezone = "Asia/Seoul", rrule = "FREQ=WEEKLY;BYDAY=MO",
            ),
        )
        eventService.delete(
            owner.id!!, created.id, versionOf(created.id), RecurrenceScope.THIS,
            OffsetDateTime.parse("2026-11-23T08:00:00+09:00"),
        )

        // when, then: 목록
        mockMvc.get("/api/v1/calendars/${code(PublicIdKind.CALENDAR, calendar.id)}/trash") { with(loginAs(owner)) }.andExpect {
            status { isOk() }
            jsonPath("$[0].kind") { value("OCCURRENCE") }
            jsonPath("$[0].id") { value(code(PublicIdKind.EVENT, created.id)) }
            jsonPath("$[0].occurrenceStart") { value("2026-11-22T23:00:00Z") }
            jsonPath("$[0].startAt") { value("2026-11-22T23:00:00Z") }
            jsonPath("$[0].endAt") { value("2026-11-23T00:00:00Z") }
            jsonPath("$[0].title") { value("주간 회의") }
            jsonPath("$[0].rrule") { value("FREQ=WEEKLY;BYDAY=MO") }
            jsonPath("$[0].expiresAt") { exists() }
        }
        // 복원
        mockMvc.post("/api/v1/events/${code(PublicIdKind.EVENT, created.id)}/restore") {
            with(loginAs(owner))
            param("occurrenceStart", "2026-11-23T08:00:00+09:00")
        }.andExpect {
            status { isOk() }
            jsonPath("$.id") { value(code(PublicIdKind.EVENT, created.id)) }
            jsonPath("$.startAt") { value("2026-11-22T23:00:00Z") }
            jsonPath("$.occurrenceStart") { value("2026-11-22T23:00:00Z") }
            jsonPath("$.version") { value(2) }
        }
        // 다시 복원·휴지통에 없는 회차 영구 삭제는 404 OCCURRENCE_NOT_FOUND
        mockMvc.post("/api/v1/events/${code(PublicIdKind.EVENT, created.id)}/restore") {
            with(loginAs(owner))
            param("occurrenceStart", "2026-11-23T08:00:00+09:00")
        }.andExpect {
            status { isNotFound() }
            jsonPath("$.code") { value("OCCURRENCE_NOT_FOUND") }
        }
        // 다시 지우고 영구 삭제
        eventService.delete(
            owner.id!!, created.id, versionOf(created.id), RecurrenceScope.THIS,
            OffsetDateTime.parse("2026-11-23T08:00:00+09:00"),
        )
        mockMvc.delete("/api/v1/events/${code(PublicIdKind.EVENT, created.id)}/permanent") {
            with(loginAs(owner))
            param("occurrenceStart", "2026-11-22T23:00:00Z")
        }.andExpect { status { isNoContent() } }
        mockMvc.get("/api/v1/calendars/${code(PublicIdKind.CALENDAR, calendar.id)}/trash") { with(loginAs(owner)) }.andExpect {
            status { isOk() }
            jsonPath("$.length()") { value(0) }
        }
    }

    @Test
    fun `범위 밖 occurrenceStart로 회차를 복원·영구 삭제하면 404 OCCURRENCE_NOT_FOUND다`() {
        // given
        val created = eventService.create(
            owner.id!!,
            EventCreateRequest(
                calendarId = calendar.id!!, categoryId = null, title = "주간 회의", description = null, location = null,
                startAt = OffsetDateTime.parse("2026-11-16T08:00:00+09:00"),
                endAt = OffsetDateTime.parse("2026-11-16T09:00:00+09:00"),
                timezone = "Asia/Seoul", rrule = "FREQ=WEEKLY;BYDAY=MO",
            ),
        )

        listOf("9999-12-27T08:00:00+09:00", "+10000-01-03T08:00:00+09:00", "1800-01-06T08:00:00+09:00").forEach { start ->
            // when & then
            mockMvc.post("/api/v1/events/${code(PublicIdKind.EVENT, created.id)}/restore") {
                with(loginAs(owner))
                param("occurrenceStart", start)
            }.andExpect {
                status { isNotFound() }
                jsonPath("$.code") { value("OCCURRENCE_NOT_FOUND") }
            }
            mockMvc.delete("/api/v1/events/${code(PublicIdKind.EVENT, created.id)}/permanent") {
                with(loginAs(owner))
                param("occurrenceStart", start)
            }.andExpect {
                status { isNotFound() }
                jsonPath("$.code") { value("OCCURRENCE_NOT_FOUND") }
            }
        }
    }

    @Test
    fun `로그인하지 않으면 휴지통 API는 401이다`() {
        mockMvc.get("/api/v1/calendars/${code(PublicIdKind.CALENDAR, calendar.id)}/trash").andExpect { status { isUnauthorized() } }
        mockMvc.post("/api/v1/events/1/restore").andExpect { status { isUnauthorized() } }
        mockMvc.delete("/api/v1/events/1/permanent").andExpect { status { isUnauthorized() } }
    }
}
