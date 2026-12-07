package com.team4.live_calendar.domain.event.controller

import com.team4.live_calendar.global.publicid.PublicIdKind
import com.team4.live_calendar.global.publicid.code
import com.team4.live_calendar.global.publicid.pk
import com.team4.live_calendar.domain.calendar.entity.Calendar
import com.team4.live_calendar.domain.calendar.entity.CalendarGroup
import com.team4.live_calendar.domain.calendar.entity.CalendarRole
import com.team4.live_calendar.domain.calendar.entity.Subscribe
import com.team4.live_calendar.domain.event.dto.EventCreateRequest
import com.team4.live_calendar.domain.event.dto.EventResponse
import com.team4.live_calendar.domain.event.service.EventService
import com.team4.live_calendar.domain.user.entity.User
import jakarta.persistence.EntityManager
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
import org.springframework.test.web.servlet.put
import org.springframework.transaction.annotation.Transactional
import java.time.OffsetDateTime
import kotlin.test.assertNotEquals
import com.team4.live_calendar.global.idempotency.IdempotencyService
import java.util.UUID

@SpringBootTest
@AutoConfigureMockMvc
@Transactional
class EventControllerTest(
    @Autowired private val mockMvc: MockMvc,
    @Autowired private val eventService: EventService,
    @Autowired private val em: EntityManager,
) {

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

    // 로그인 API가 아직 없어서, Authentication.name = 회원 ID 인 인증 상태를 직접 넣는다
    private fun loginAs(user: User) =
        authentication(UsernamePasswordAuthenticationToken(user.id.toString(), null, emptyList()))

    private fun timedEventJson(title: String = "팀 회의") = """
        {"calendarId": "${code(PublicIdKind.CALENDAR, calendar.id)}", "title": "$title",
         "startAt": "2026-11-18T14:00:00+09:00", "endAt": "2026-11-18T15:00:00+09:00"}
    """

    private fun createEvent(): EventResponse =
        eventService.create(
            owner.id!!,
            EventCreateRequest(
                calendarId = calendar.id!!,
                categoryId = null,
                title = "팀 회의",
                description = null,
                location = null,
                startAt = OffsetDateTime.parse("2026-11-18T14:00:00+09:00"),
                endAt = OffsetDateTime.parse("2026-11-18T15:00:00+09:00"),
            ),
        )

    // ===== 생성 =====

    @Test
    fun `일정을 생성하면 201과 UTC 시간으로 바뀐 일정을 반환한다`() {
        // when
        val result = mockMvc.post("/api/v1/events") {
            header(IdempotencyService.HEADER, UUID.randomUUID().toString())
            with(loginAs(owner))
            contentType = MediaType.APPLICATION_JSON
            content = timedEventJson()
        }

        // then
        result.andExpect {
            status { isCreated() }
            jsonPath("$.id") { exists() }
            jsonPath("$.title") { value("팀 회의") }
            jsonPath("$.calendarId") { value(code(PublicIdKind.CALENDAR, calendar.id)) }
            jsonPath("$.userId") { doesNotHaveJsonPath() }
            jsonPath("$.isAllDay") { value(false) }
            jsonPath("$.startAt") { value("2026-11-18T05:00:00Z") }
            jsonPath("$.endAt") { value("2026-11-18T06:00:00Z") }
            jsonPath("$.timezone") { value("UTC") }
        }
    }

    @Test
    fun `종일 일정은 보낸 날짜 그대로 UTC 자정으로 저장된다`() {
        // when
        val result = mockMvc.post("/api/v1/events") {
            header(IdempotencyService.HEADER, UUID.randomUUID().toString())
            with(loginAs(owner))
            contentType = MediaType.APPLICATION_JSON
            content = """
                {"calendarId": "${code(PublicIdKind.CALENDAR, calendar.id)}", "title": "워크숍", "isAllDay": true,
                 "startDate": "2026-11-18", "endDate": "2026-11-19"}
            """
        }

        // then
        result.andExpect {
            status { isCreated() }
            jsonPath("$.isAllDay") { value(true) }
            jsonPath("$.startAt") { value("2026-11-18T00:00:00Z") }
            jsonPath("$.endAt") { value("2026-11-20T00:00:00Z") }
        }
    }

    @Test
    fun `제목이 비어 있으면 400 INVALID_INPUT`() {
        // when
        val result = mockMvc.post("/api/v1/events") {
            header(IdempotencyService.HEADER, UUID.randomUUID().toString())
            with(loginAs(owner))
            contentType = MediaType.APPLICATION_JSON
            content = timedEventJson(title = "  ")
        }

        // then
        result.andExpect {
            status { isBadRequest() }
            jsonPath("$.code") { value("INVALID_INPUT") }
            jsonPath("$.errors[0].field") { value("title") }
        }
    }

    @Test
    fun `VIEWER가 일정을 생성하면 403 FORBIDDEN`() {
        // when
        val result = mockMvc.post("/api/v1/events") {
            header(IdempotencyService.HEADER, UUID.randomUUID().toString())
            with(loginAs(viewer))
            contentType = MediaType.APPLICATION_JSON
            content = timedEventJson()
        }

        // then
        result.andExpect {
            status { isForbidden() }
            jsonPath("$.code") { value("FORBIDDEN") }
        }
    }

    @Test
    fun `로그인하지 않으면 일정 API를 호출할 수 없다`() {
        // when
        val result = mockMvc.post("/api/v1/events") {
            header(IdempotencyService.HEADER, UUID.randomUUID().toString())
            contentType = MediaType.APPLICATION_JSON
            content = timedEventJson()
        }

        // then
        result.andExpect { status { isUnauthorized() } }
    }

    // ===== 조회 =====

    @Test
    fun `일정 상세를 조회한다`() {
        // given
        val created = createEvent()

        // when
        val result = mockMvc.get("/api/v1/events/${code(PublicIdKind.EVENT, created.id)}") { with(loginAs(viewer)) }

        // then
        result.andExpect {
            status { isOk() }
            jsonPath("$.id") { value(code(PublicIdKind.EVENT, created.id)) }
            jsonPath("$.userId") { doesNotHaveJsonPath() }
            jsonPath("$.title") { value("팀 회의") }
        }
    }

    @Test
    fun `없는 일정을 조회하면 404 EVENT_NOT_FOUND`() {
        // when
        val result = mockMvc.get("/api/v1/events/-1") { with(loginAs(owner)) }

        // then
        result.andExpect {
            status { isNotFound() }
            jsonPath("$.code") { value("EVENT_NOT_FOUND") }
        }
    }

    @Test
    fun `기간과 겹치는 일정 목록을 조회한다`() {
        // given
        val created = createEvent()

        // when: 쿼리 파라미터의 +는 공백으로 바뀌므로 UTC(Z) 형식으로 보낸다
        val result = mockMvc.get("/api/v1/events") {
            with(loginAs(owner))
            param("from", "2026-11-17T15:00:00Z")
            param("to", "2026-11-18T15:00:00Z")
            param("calendarIds", code(PublicIdKind.CALENDAR, calendar.id))
        }

        // then
        result.andExpect {
            status { isOk() }
            jsonPath("$.length()") { value(1) }
            jsonPath("$[0].id") { value(code(PublicIdKind.EVENT, created.id)) }
        }
    }

    @Test
    fun `조회 기간이 잘못되면 400 INVALID_DATE_RANGE`() {
        // when
        val result = mockMvc.get("/api/v1/events") {
            with(loginAs(owner))
            param("from", "2026-11-18T00:00:00Z")
            param("to", "2026-11-17T00:00:00Z")
        }

        // then
        result.andExpect {
            status { isBadRequest() }
            jsonPath("$.code") { value("INVALID_DATE_RANGE") }
        }
    }

    // ===== 수정 / 삭제 =====

    @Test
    fun `일정을 수정하면 200과 수정된 일정을 반환한다`() {
        // given
        val created = createEvent()

        // when
        val result = mockMvc.patch("/api/v1/events/${code(PublicIdKind.EVENT, created.id)}") {
            header(IdempotencyService.HEADER, UUID.randomUUID().toString())
            with(loginAs(owner))
            contentType = MediaType.APPLICATION_JSON
            content = """
                {"title": "제목 변경",
                 "startAt": "2026-11-18T14:00:00+09:00", "endAt": "2026-11-18T16:00:00+09:00", "version": 0}
            """
        }

        // then
        result.andExpect {
            status { isOk() }
            jsonPath("$.title") { value("제목 변경") }
            jsonPath("$.endAt") { value("2026-11-18T07:00:00Z") }
        }
    }

    @Test
    fun `수정 본문에 version이 없으면 400 INVALID_INPUT`() {
        // given
        val created = createEvent()

        // when
        val result = mockMvc.patch("/api/v1/events/${code(PublicIdKind.EVENT, created.id)}") {
            header(IdempotencyService.HEADER, UUID.randomUUID().toString())
            with(loginAs(owner))
            contentType = MediaType.APPLICATION_JSON
            content = """
                {"title": "제목 변경",
                 "startAt": "2026-11-18T14:00:00+09:00", "endAt": "2026-11-18T16:00:00+09:00"}
            """
        }

        // then
        result.andExpect {
            status { isBadRequest() }
            jsonPath("$.code") { value("INVALID_INPUT") }
            jsonPath("$.errors[0].field") { value("version") }
        }
    }

    @Test
    fun `다른 곳에서 먼저 수정해 version이 다르면 409 EVENT_VERSION_CONFLICT`() {
        // given: 먼저 고쳐 version 1
        val created = createEvent()
        val body = """
            {"title": "제목 변경",
             "startAt": "2026-11-18T14:00:00+09:00", "endAt": "2026-11-18T16:00:00+09:00", "version": 0}
        """
        mockMvc.patch("/api/v1/events/${code(PublicIdKind.EVENT, created.id)}") {
            header(IdempotencyService.HEADER, UUID.randomUUID().toString())
            with(loginAs(owner))
            contentType = MediaType.APPLICATION_JSON
            content = body
        }.andExpect {
            status { isOk() }
            jsonPath("$.version") { value(1) }
        }

        // when: 옛 version 0으로 다시 고친다
        val result = mockMvc.patch("/api/v1/events/${code(PublicIdKind.EVENT, created.id)}") {
            header(IdempotencyService.HEADER, UUID.randomUUID().toString())
            with(loginAs(owner))
            contentType = MediaType.APPLICATION_JSON
            content = body
        }

        // then
        result.andExpect {
            status { isConflict() }
            jsonPath("$.code") { value("EVENT_VERSION_CONFLICT") }
        }
    }

    @Test
    fun `일정을 삭제하면 204를 반환하고 다시 조회하면 404`() {
        // given
        val created = createEvent()

        // when
        val result = mockMvc.delete("/api/v1/events/${code(PublicIdKind.EVENT, created.id)}") {
            with(loginAs(owner))
            param("version", created.version.toString())
        }

        // then
        result.andExpect { status { isNoContent() } }
        mockMvc.get("/api/v1/events/${code(PublicIdKind.EVENT, created.id)}") { with(loginAs(owner)) }
            .andExpect { status { isNotFound() } }
    }

    @Test
    fun `일정을 version 없이 삭제하면 400 INVALID_INPUT이고 일정은 남는다`() {
        // given
        val created = createEvent()

        // when
        val result = mockMvc.delete("/api/v1/events/${code(PublicIdKind.EVENT, created.id)}") { with(loginAs(owner)) }

        // then
        result.andExpect {
            status { isBadRequest() }
            jsonPath("$.code") { value("INVALID_INPUT") }
        }
        mockMvc.get("/api/v1/events/${code(PublicIdKind.EVENT, created.id)}") { with(loginAs(owner)) }
            .andExpect { status { isOk() } }
    }

    @Test
    fun `다른 곳에서 먼저 고친 일정을 옛 version으로 삭제하면 409 EVENT_VERSION_CONFLICT이고 일정은 남는다`() {
        // given
        val created = createEvent()

        // when
        val result = mockMvc.delete("/api/v1/events/${code(PublicIdKind.EVENT, created.id)}") {
            with(loginAs(owner))
            param("version", (created.version + 1).toString())
        }

        // then
        result.andExpect {
            status { isConflict() }
            jsonPath("$.code") { value("EVENT_VERSION_CONFLICT") }
        }
        mockMvc.get("/api/v1/events/${code(PublicIdKind.EVENT, created.id)}") { with(loginAs(owner)) }
            .andExpect { status { isOk() } }
    }

    // 지금 일정의 version (상세 조회 응답의 값)
    private fun versionOf(id: Long): Long = eventService.get(owner.id!!, id).version

    // ===== 반복 일정 =====

    private fun recurringEventJson(rrule: String) = """
        {"calendarId": "${code(PublicIdKind.CALENDAR, calendar.id)}", "title": "주간 회의",
         "startAt": "2026-11-16T08:00:00+09:00", "endAt": "2026-11-16T09:00:00+09:00",
         "timezone": "Asia/Seoul", "rrule": "$rrule"}
    """

    private fun createRecurringEvent(): Long {
        val body = mockMvc.post("/api/v1/events") {
            header(IdempotencyService.HEADER, UUID.randomUUID().toString())
            with(loginAs(owner))
            contentType = MediaType.APPLICATION_JSON
            content = recurringEventJson("FREQ=WEEKLY;BYDAY=MO")
        }.andReturn().response.contentAsString
        return pk(PublicIdKind.EVENT, Regex(""""id":"(\w+)"""").find(body)!!.groupValues[1])
    }

    @Test
    fun `반복 일정을 JSON으로 생성하면 정리된 rrule과 occurrenceStart를 반환한다`() {
        // when
        val result = mockMvc.post("/api/v1/events") {
            header(IdempotencyService.HEADER, UUID.randomUUID().toString())
            with(loginAs(owner))
            contentType = MediaType.APPLICATION_JSON
            content = recurringEventJson("rrule:byday=MO;freq=weekly")
        }

        // then
        result.andExpect {
            status { isCreated() }
            jsonPath("$.rrule") { value("FREQ=WEEKLY;BYDAY=MO") }
            jsonPath("$.timezone") { value("Asia/Seoul") }
            jsonPath("$.startAt") { value("2026-11-15T23:00:00Z") }
            jsonPath("$.occurrenceStart") { value("2026-11-15T23:00:00Z") }
        }
    }

    @Test
    fun `잘못된 반복 규칙으로 생성하면 400 INVALID_RECURRENCE`() {
        // when
        val result = mockMvc.post("/api/v1/events") {
            header(IdempotencyService.HEADER, UUID.randomUUID().toString())
            with(loginAs(owner))
            contentType = MediaType.APPLICATION_JSON
            content = recurringEventJson("FREQ=HOURLY")
        }

        // then
        result.andExpect {
            status { isBadRequest() }
            jsonPath("$.code") { value("INVALID_RECURRENCE") }
        }
    }

    @Test
    fun `반복 일정을 JSON으로 수정하면 규칙과 시간대가 바뀐다`() {
        // given
        val id = createRecurringEvent()

        // when: 뉴욕 시간 화요일 10시 매주
        val result = mockMvc.patch("/api/v1/events/${code(PublicIdKind.EVENT, id)}") {
            header(IdempotencyService.HEADER, UUID.randomUUID().toString())
            with(loginAs(owner))
            param("scope", "ALL")
            contentType = MediaType.APPLICATION_JSON
            content = """
                {"title": "주간 회의",
                 "startAt": "2026-11-17T10:00:00-05:00", "endAt": "2026-11-17T11:00:00-05:00",
                 "timezone": "America/New_York", "rrule": "FREQ=WEEKLY;BYDAY=TU;COUNT=2", "version": 0}
            """
        }

        // then
        result.andExpect {
            status { isOk() }
            jsonPath("$.rrule") { value("FREQ=WEEKLY;COUNT=2;BYDAY=TU") }
            jsonPath("$.timezone") { value("America/New_York") }
            jsonPath("$.startAt") { value("2026-11-17T15:00:00Z") }
        }
    }

    @Test
    fun `기간 조회는 반복 일정을 회차마다 펼쳐 반환한다`() {
        // given
        val id = createRecurringEvent()

        // when: 한국 11/16 ~ 11/30 (+09:00은 param으로 넣으면 그대로 전달된다)
        val result = mockMvc.get("/api/v1/events") {
            with(loginAs(viewer))
            param("from", "2026-11-16T00:00:00+09:00")
            param("to", "2026-11-30T00:00:00+09:00")
            param("timezone", "Asia/Seoul")
        }

        // then: 11/16, 11/23 (11/30 08:00은 범위 밖)
        result.andExpect {
            status { isOk() }
            jsonPath("$.length()") { value(2) }
            jsonPath("$[0].id") { value(code(PublicIdKind.EVENT, id)) }
            jsonPath("$[1].id") { value(code(PublicIdKind.EVENT, id)) }
            jsonPath("$[0].occurrenceStart") { value("2026-11-15T23:00:00Z") }
            jsonPath("$[1].startAt") { value("2026-11-22T23:00:00Z") }
            jsonPath("$[1].occurrenceStart") { value("2026-11-22T23:00:00Z") }
            jsonPath("$[1].endAt") { value("2026-11-23T00:00:00Z") }
            jsonPath("$[1].rrule") { value("FREQ=WEEKLY;BYDAY=MO") }
        }
    }

    @Test
    fun `반복 일정의 이 일정만 수정하면 바뀐 회차를 반환한다`() {
        // given: 매주 월요일 한국 08:00
        val id = createRecurringEvent()

        // when: 11/23 회차만 10시로 (+09:00은 param으로 넣으면 그대로 전달된다)
        val result = mockMvc.patch("/api/v1/events/${code(PublicIdKind.EVENT, id)}") {
            header(IdempotencyService.HEADER, UUID.randomUUID().toString())
            with(loginAs(owner))
            param("scope", "THIS")
            param("occurrenceStart", "2026-11-23T08:00:00+09:00")
            contentType = MediaType.APPLICATION_JSON
            content = """
                {"title": "변경된 회의",
                 "startAt": "2026-11-23T10:00:00+09:00", "endAt": "2026-11-23T11:00:00+09:00",
                 "rrule": "FREQ=WEEKLY;BYDAY=MO", "version": 0}
            """
        }

        // then
        result.andExpect {
            status { isOk() }
            jsonPath("$.id") { value(code(PublicIdKind.EVENT, id)) }
            jsonPath("$.title") { value("변경된 회의") }
            jsonPath("$.startAt") { value("2026-11-23T01:00:00Z") }
            jsonPath("$.occurrenceStart") { value("2026-11-22T23:00:00Z") }
        }
    }

    @Test
    fun `반복 일정의 이 일정만 삭제하면 204이고 그 회차만 조회에서 빠진다`() {
        // given
        val id = createRecurringEvent()

        // when
        val result = mockMvc.delete("/api/v1/events/${code(PublicIdKind.EVENT, id)}") {
            with(loginAs(owner))
            param("version", versionOf(id).toString())
            param("scope", "THIS")
            param("occurrenceStart", "2026-11-22T23:00:00Z")
        }

        // then
        result.andExpect { status { isNoContent() } }
        mockMvc.get("/api/v1/events") {
            with(loginAs(owner))
            param("from", "2026-11-16T00:00:00+09:00")
            param("to", "2026-12-01T00:00:00+09:00")
            param("timezone", "Asia/Seoul")
        }.andExpect {
            jsonPath("$.length()") { value(2) }
            jsonPath("$[1].occurrenceStart") { value("2026-11-29T23:00:00Z") }
        }
    }

    @Test
    fun `반복 일정의 이 일정과 이후 수정하면 새 일정을 반환한다`() {
        // given: 매주 월요일 한국 08:00
        val id = createRecurringEvent()

        // when: 12/7 회차부터 10시로
        val body = mockMvc.patch("/api/v1/events/${code(PublicIdKind.EVENT, id)}") {
            header(IdempotencyService.HEADER, UUID.randomUUID().toString())
            with(loginAs(owner))
            param("scope", "THIS_AND_FOLLOWING")
            param("occurrenceStart", "2026-12-07T08:00:00+09:00")
            contentType = MediaType.APPLICATION_JSON
            content = """
                {"title": "새 회의",
                 "startAt": "2026-12-07T10:00:00+09:00", "endAt": "2026-12-07T11:00:00+09:00",
                 "timezone": "Asia/Seoul", "rrule": "FREQ=WEEKLY;BYDAY=MO", "version": 0}
            """
        }.andExpect {
            status { isOk() }
            jsonPath("$.title") { value("새 회의") }
            jsonPath("$.startAt") { value("2026-12-07T01:00:00Z") }
        }.andReturn().response.contentAsString

        // then: 새 일정이라 id가 다르다
        val newId = pk(PublicIdKind.EVENT, Regex(""""id":"(\w+)"""").find(body)!!.groupValues[1])
        assertNotEquals(id, newId)
    }

    @Test
    fun `이 일정과 이후 수정에서 앞 회차가 끝나기 전에 시작하면 400 INVALID_INPUT`() {
        // given: 매주 월요일 한국 08:00
        val id = createRecurringEvent()

        // when: 12/7 회차부터인데 새 시작이 앞 회차(11/30 08:00~09:00) 도중
        val result = mockMvc.patch("/api/v1/events/${code(PublicIdKind.EVENT, id)}") {
            header(IdempotencyService.HEADER, UUID.randomUUID().toString())
            with(loginAs(owner))
            param("scope", "THIS_AND_FOLLOWING")
            param("occurrenceStart", "2026-12-07T08:00:00+09:00")
            contentType = MediaType.APPLICATION_JSON
            content = """
                {"title": "새 회의",
                 "startAt": "2026-11-30T08:30:00+09:00", "endAt": "2026-11-30T09:30:00+09:00",
                 "timezone": "Asia/Seoul", "rrule": "FREQ=WEEKLY;BYDAY=MO", "version": 0}
            """
        }

        // then: version이 빠져서 난 400이 아니다
        result.andExpect {
            status { isBadRequest() }
            jsonPath("$.code") { value("INVALID_INPUT") }
            jsonPath("$.errors") { doesNotExist() }
        }
    }

    @Test
    fun `반복 일정의 이 일정과 이후 삭제하면 204이다`() {
        // given
        val id = createRecurringEvent()

        // when
        val result = mockMvc.delete("/api/v1/events/${code(PublicIdKind.EVENT, id)}") {
            with(loginAs(owner))
            param("version", versionOf(id).toString())
            param("scope", "THIS_AND_FOLLOWING")
            param("occurrenceStart", "2026-12-06T23:00:00Z")
        }

        // then
        result.andExpect { status { isNoContent() } }
    }

    @Test
    fun `반복 일정을 scope 없이 삭제하면 400 RECURRENCE_SCOPE_REQUIRED`() {
        // given
        val id = createRecurringEvent()

        // when
        val result = mockMvc.delete("/api/v1/events/${code(PublicIdKind.EVENT, id)}") {
            with(loginAs(owner))
            param("version", versionOf(id).toString())
        }

        // then
        result.andExpect {
            status { isBadRequest() }
            jsonPath("$.code") { value("RECURRENCE_SCOPE_REQUIRED") }
        }
    }

    @Test
    fun `기간 조회의 timezone이 잘못되면 400 INVALID_INPUT`() {
        // when
        val result = mockMvc.get("/api/v1/events") {
            with(loginAs(owner))
            param("from", "2026-11-16T00:00:00Z")
            param("to", "2026-11-17T00:00:00Z")
            param("timezone", "Mars/Base")
        }

        // then
        result.andExpect {
            status { isBadRequest() }
            jsonPath("$.code") { value("INVALID_INPUT") }
        }
    }

    @Test
    fun `VIEWER가 일정을 삭제하면 403 FORBIDDEN`() {
        // given
        val created = createEvent()

        // when
        val result = mockMvc.delete("/api/v1/events/${code(PublicIdKind.EVENT, created.id)}") {
            with(loginAs(viewer))
            param("version", created.version.toString())
        }

        // then
        result.andExpect {
            status { isForbidden() }
            jsonPath("$.code") { value("FORBIDDEN") }
        }
    }

    // ===== 숨김·복원·숨긴 목록 =====

    @Test
    fun `일정을 숨기면 204이고 숨긴 목록에 나오며 복원하면 204이고 목록에서 빠진다`() {
        // given
        val created = createEvent()

        // when
        val hide = mockMvc.put("/api/v1/events/${code(PublicIdKind.EVENT, created.id)}/hidden") { with(loginAs(viewer)) }
        val listAfterHide = mockMvc.get("/api/v1/events/hidden") { with(loginAs(viewer)) }
        val show = mockMvc.delete("/api/v1/events/${code(PublicIdKind.EVENT, created.id)}/hidden") { with(loginAs(viewer)) }
        val listAfterShow = mockMvc.get("/api/v1/events/hidden") { with(loginAs(viewer)) }

        // then
        hide.andExpect { status { isNoContent() } }
        listAfterHide.andExpect {
            status { isOk() }
            jsonPath("$.length()") { value(1) }
            jsonPath("$[0].id") { value(code(PublicIdKind.EVENT, created.id)) }
        }
        show.andExpect { status { isNoContent() } }
        listAfterShow.andExpect {
            status { isOk() }
            jsonPath("$.length()") { value(0) }
        }
    }

    @Test
    fun `없는 일정을 숨기거나 복원하면 404 EVENT_NOT_FOUND`() {
        // when
        val hide = mockMvc.put("/api/v1/events/-1/hidden") { with(loginAs(owner)) }
        val show = mockMvc.delete("/api/v1/events/-1/hidden") { with(loginAs(owner)) }

        // then
        listOf(hide, show).forEach {
            it.andExpect {
                status { isNotFound() }
                jsonPath("$.code") { value("EVENT_NOT_FOUND") }
            }
        }
    }

    @Test
    fun `이용하지 않는 캘린더의 일정을 숨기거나 복원하면 403`() {
        // given
        val created = createEvent()
        val stranger = persist(User.signUp("stranger@mail.com", "{bcrypt}hash", "남"))

        // when
        val hide = mockMvc.put("/api/v1/events/${code(PublicIdKind.EVENT, created.id)}/hidden") { with(loginAs(stranger)) }
        val show = mockMvc.delete("/api/v1/events/${code(PublicIdKind.EVENT, created.id)}/hidden") { with(loginAs(stranger)) }

        // then
        listOf(hide, show).forEach {
            it.andExpect {
                status { isForbidden() }
                jsonPath("$.code") { value("FORBIDDEN") }
            }
        }
    }

    @Test
    fun `로그인하지 않으면 숨김 API를 호출할 수 없다`() {
        // given
        val created = createEvent()

        // when & then
        mockMvc.put("/api/v1/events/${code(PublicIdKind.EVENT, created.id)}/hidden").andExpect {
            status { isUnauthorized() }
            jsonPath("$.code") { value("UNAUTHORIZED") }
        }
        mockMvc.delete("/api/v1/events/${code(PublicIdKind.EVENT, created.id)}/hidden").andExpect { status { isUnauthorized() } }
        mockMvc.get("/api/v1/events/hidden").andExpect { status { isUnauthorized() } }
    }

    // ===== 입력 검증 =====

    private fun postEvent(body: String) =
        mockMvc.post("/api/v1/events") {
            header(IdempotencyService.HEADER, UUID.randomUUID().toString())
            with(loginAs(owner))
            contentType = MediaType.APPLICATION_JSON
            content = body
        }

    private fun descriptionJson(description: String) = """
        {"calendarId": "${code(PublicIdKind.CALENDAR, calendar.id)}", "title": "팀 회의", "description": "$description",
         "startAt": "2026-11-18T14:00:00+09:00", "endAt": "2026-11-18T15:00:00+09:00"}
    """

    @Test
    fun `일정 설명은 5,000자까지 만들 수 있고 5,001자면 400 INVALID_INPUT`() {
        // when & then: 영문·한글 5,000자는 만들어진다 (한글 5,000자는 TEXT 64KB 안)
        postEvent(descriptionJson("a".repeat(5000))).andExpect { status { isCreated() } }
        postEvent(descriptionJson("가".repeat(5000))).andExpect { status { isCreated() } }
        postEvent(descriptionJson("가".repeat(5001))).andExpect {
            status { isBadRequest() }
            jsonPath("$.code") { value("INVALID_INPUT") }
            jsonPath("$.errors[0].field") { value("description") }
        }
    }

    @Test
    fun `일정 수정에서 설명이 5,001자면 400 INVALID_INPUT이고 5,000자는 200`() {
        // given
        val created = createEvent()
        fun patch(description: String, version: Long) = mockMvc.patch("/api/v1/events/${code(PublicIdKind.EVENT, created.id)}") {
            header(IdempotencyService.HEADER, UUID.randomUUID().toString())
            with(loginAs(owner))
            contentType = MediaType.APPLICATION_JSON
            content = """
                {"title": "팀 회의", "description": "$description",
                 "startAt": "2026-11-18T14:00:00+09:00", "endAt": "2026-11-18T15:00:00+09:00", "version": $version}
            """
        }

        // when & then
        patch("가".repeat(5001), 0).andExpect {
            status { isBadRequest() }
            jsonPath("$.code") { value("INVALID_INPUT") }
        }
        patch("가".repeat(5000), 0).andExpect { status { isOk() } }
    }

    @Test
    fun `시간 일정의 끝이 시작과 같으면 400 INVALID_EVENT_TIME`() {
        // when
        val result = postEvent(
            """
            {"calendarId": "${code(PublicIdKind.CALENDAR, calendar.id)}", "title": "팀 회의",
             "startAt": "2026-11-18T14:00:00+09:00", "endAt": "2026-11-18T14:00:00+09:00"}
            """,
        )

        // then
        result.andExpect {
            status { isBadRequest() }
            jsonPath("$.code") { value("INVALID_EVENT_TIME") }
            jsonPath("$.detail") { value("종료 일시는 시작 일시보다 뒤여야 합니다.") }
        }
    }

    @Test
    fun `종일 일정은 시작과 끝 날짜가 같아도 만들 수 있다`() {
        // when
        val result = postEvent(
            """
            {"calendarId": "${code(PublicIdKind.CALENDAR, calendar.id)}", "title": "워크숍", "isAllDay": true,
             "startDate": "2026-11-18", "endDate": "2026-11-18"}
            """,
        )

        // then
        result.andExpect {
            status { isCreated() }
            jsonPath("$.startAt") { value("2026-11-18T00:00:00Z") }
            jsonPath("$.endAt") { value("2026-11-19T00:00:00Z") }
        }
    }

    // ===== 연도 범위 (1900~2200년) =====

    private fun allDayJson(date: String) = """
        {"calendarId": "${code(PublicIdKind.CALENDAR, calendar.id)}", "title": "종일", "isAllDay": true, "startDate": "$date", "endDate": "$date"}
    """

    private fun timedJson(start: String, end: String, rrule: String? = null) = """
        {"calendarId": "${code(PublicIdKind.CALENDAR, calendar.id)}", "title": "회의", "startAt": "$start", "endAt": "$end",
         "timezone": "Asia/Seoul"${rrule?.let { ", \"rrule\": \"$it\"" } ?: ""}}
    """

    @Test
    fun `종일 일정은 2200년 12월 31일까지 만들 수 있고 2201년 1월 1일은 400 INVALID_EVENT_TIME`() {
        // when & then
        postEvent(allDayJson("2200-12-31")).andExpect {
            status { isCreated() }
            jsonPath("$.endAt") { value("2201-01-01T00:00:00Z") }
        }
        postEvent(allDayJson("2201-01-01")).andExpect {
            status { isBadRequest() }
            jsonPath("$.code") { value("INVALID_EVENT_TIME") }
            jsonPath("$.detail") { value("1900년부터 2200년까지의 일정만 만들 수 있습니다.") }
        }
        postEvent(allDayJson("1899-12-31")).andExpect { status { isBadRequest() } }
        postEvent(allDayJson("9999-12-31")).andExpect {
            status { isBadRequest() }
            jsonPath("$.code") { value("INVALID_EVENT_TIME") }
        }
    }

    @Test
    fun `한국 1900년 1월 1일 0시 시간 일정은 UTC로 1899년이어도 만들 수 있고 9999년은 400 INVALID_EVENT_TIME`() {
        // when & then
        postEvent(timedJson("1900-01-01T00:00:00+09:00", "1900-01-01T01:00:00+09:00")).andExpect {
            status { isCreated() }
            jsonPath("$.startAt") { value("1899-12-31T15:00:00Z") }
        }
        listOf(
            "9999-12-31T10:00:00+09:00" to "9999-12-31T11:00:00+09:00",
            "2026-11-18T10:00:00+09:00" to "9999-12-31T11:00:00+09:00",
            "+10000-01-01T10:00:00+09:00" to "+10000-01-01T11:00:00+09:00",
        ).forEach { (start, end) ->
            postEvent(timedJson(start, end)).andExpect {
                status { isBadRequest() }
                jsonPath("$.code") { value("INVALID_EVENT_TIME") }
            }
        }
    }

    @Test
    fun `반복 UNTIL은 2200년 12월 31일까지 쓸 수 있고 넘으면 400 INVALID_RECURRENCE`() {
        // given
        fun allDayRepeat(until: String) = """
            {"calendarId": "${code(PublicIdKind.CALENDAR, calendar.id)}", "title": "매년", "isAllDay": true, "startDate": "2026-11-18", "endDate": "2026-11-18",
             "rrule": "FREQ=YEARLY;UNTIL=$until"}
        """

        // when & then
        postEvent(allDayRepeat("22001231")).andExpect { status { isCreated() } }
        listOf("22010101", "99991231").forEach { until ->
            postEvent(allDayRepeat(until)).andExpect {
                status { isBadRequest() }
                jsonPath("$.code") { value("INVALID_RECURRENCE") }
            }
        }
        postEvent(timedJson("2026-11-18T10:00:00+09:00", "2026-11-18T11:00:00+09:00", "FREQ=YEARLY;UNTIL=99991231T235959Z")).andExpect {
            status { isBadRequest() }
            jsonPath("$.code") { value("INVALID_RECURRENCE") }
        }
    }

    @Test
    fun `없는 날짜의 종일 UNTIL은 ical4j처럼 그달 마지막 날로 읽고 9999년이면 400 INVALID_RECURRENCE`() {
        // given
        fun allDayRepeat(until: String) = """
            {"calendarId": "${code(PublicIdKind.CALENDAR, calendar.id)}", "title": "매일", "isAllDay": true, "startDate": "2026-02-01", "endDate": "2026-02-01",
             "rrule": "FREQ=DAILY;UNTIL=$until"}
        """

        // when & then: 2026-02-30 → 2026-02-28 (500이 아님)
        postEvent(allDayRepeat("20260230")).andExpect { status { isCreated() } }
        postEvent(allDayRepeat("99990230")).andExpect {
            status { isBadRequest() }
            jsonPath("$.code") { value("INVALID_RECURRENCE") }
            jsonPath("$.detail") { value("반복 종료일은 1900년부터 2200년까지만 쓸 수 있습니다.") }
        }
    }

    @Test
    fun `기간 조회는 2200년 12월 월 보기 범위까지 200이고 9999년은 400 INVALID_DATE_RANGE`() {
        // when & then: 2200년 12월 월 보기(42칸)의 마지막 화면
        mockMvc.get("/api/v1/events") {
            with(loginAs(owner))
            param("from", "2200-11-30T00:00:00+09:00")
            param("to", "2201-01-11T00:00:00+09:00")
            param("timezone", "Asia/Seoul")
        }.andExpect { status { isOk() } }
        mockMvc.get("/api/v1/events") {
            with(loginAs(owner))
            param("from", "2200-12-01T00:00:00Z")
            param("to", "2201-01-13T00:00:00Z")
        }.andExpect { status { isOk() } }
        listOf(
            "9999-12-01T00:00:00Z" to "9999-12-31T00:00:00Z",
            "1899-11-01T00:00:00Z" to "1899-11-30T00:00:00Z",
            "2201-01-20T00:00:00Z" to "2201-02-02T00:00:00Z",
        ).forEach { (from, to) ->
            mockMvc.get("/api/v1/events") {
                with(loginAs(owner))
                param("from", from)
                param("to", to)
            }.andExpect {
                status { isBadRequest() }
                jsonPath("$.code") { value("INVALID_DATE_RANGE") }
            }
        }
    }
}
