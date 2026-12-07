package com.team4.live_calendar.domain.event.controller

import com.team4.live_calendar.global.publicid.PublicIdKind
import com.team4.live_calendar.global.publicid.code
import com.team4.live_calendar.domain.calendar.entity.Calendar
import com.team4.live_calendar.domain.calendar.entity.CalendarGroup
import com.team4.live_calendar.domain.calendar.entity.CalendarRole
import com.team4.live_calendar.domain.calendar.entity.Subscribe
import com.team4.live_calendar.domain.event.dto.EventCreateRequest
import com.team4.live_calendar.domain.event.dto.EventResponse
import com.team4.live_calendar.domain.event.service.EventService
import com.team4.live_calendar.domain.user.entity.User
import com.team4.live_calendar.global.idempotency.IdempotencyService
import com.team4.live_calendar.global.websocket.CalendarChangedEvent
import jakarta.persistence.EntityManager
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.http.MediaType
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken
import org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication
import org.springframework.test.context.event.ApplicationEvents
import org.springframework.test.context.event.RecordApplicationEvents
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.ResultActionsDsl
import org.springframework.test.web.servlet.patch
import org.springframework.test.web.servlet.post
import org.springframework.transaction.annotation.Transactional
import java.time.OffsetDateTime
import kotlin.test.assertEquals

// 일정 만들기·수정에 같은 Idempotency-Key를 다시 보내면 다시 처리하지 않고 처음 응답을 돌려준다 (키 필수, IdempotencyService는 #82)
@SpringBootTest
@AutoConfigureMockMvc
@Transactional
@RecordApplicationEvents
class EventIdempotencyTest(
    @Autowired private val mockMvc: MockMvc,
    @Autowired private val eventService: EventService,
    @Autowired private val em: EntityManager,
    @Autowired private val jdbcTemplate: JdbcTemplate,
) {

    // 생성자 주입은 안 된다 (테스트 인스턴스를 만든 뒤에 등록된다)
    @Autowired
    lateinit var events: ApplicationEvents

    private lateinit var owner: User
    private lateinit var calendar: Calendar

    @BeforeEach
    fun setUp() {
        owner = persist(User.signUp("owner@mail.com", "{bcrypt}hash", "소유자"))
        calendar = persist(Calendar.create("팀 캘린더", null, null))
        val group = persist(CalendarGroup.create(owner, "내 캘린더", null))
        persist(Subscribe.create(owner, group, calendar, CalendarRole.OWNER, null))
    }

    private fun <T : Any> persist(entity: T): T = entity.also { em.persist(it) }

    private fun loginAs(user: User) =
        authentication(UsernamePasswordAuthenticationToken(user.id.toString(), null, emptyList()))

    private fun createJson(title: String = "팀 회의") = """
        {"calendarId": "${code(PublicIdKind.CALENDAR, calendar.id)}", "title": "$title",
         "startAt": "2026-11-18T14:00:00+09:00", "endAt": "2026-11-18T15:00:00+09:00"}
    """

    private fun postEvent(key: String?, json: String = createJson()): ResultActionsDsl =
        mockMvc.post("/api/v1/events") {
            with(loginAs(owner))
            if (key != null) header(IdempotencyService.HEADER, key)
            contentType = MediaType.APPLICATION_JSON
            content = json
        }

    private fun patchEvent(id: Long, key: String, json: String, scope: String? = null, occurrenceStart: String? = null): ResultActionsDsl =
        mockMvc.patch("/api/v1/events/${code(PublicIdKind.EVENT, id)}") {
            with(loginAs(owner))
            header(IdempotencyService.HEADER, key)
            if (scope != null) param("scope", scope)
            if (occurrenceStart != null) param("occurrenceStart", occurrenceStart)
            contentType = MediaType.APPLICATION_JSON
            content = json
        }

    private fun ResultActionsDsl.body(): String = andReturn().response.getContentAsString(Charsets.UTF_8)

    private fun count(sql: String): Int {
        em.flush()
        return jdbcTemplate.queryForObject(sql, Int::class.java, calendar.id)!!
    }

    private fun eventCount() = count("select count(*) from events where calendar_id = ?")
    private fun historyCount() = count("select count(*) from event_histories where calendar_id = ?")
    private fun outboxCount() =
        count("select count(*) from notification_outbox o join event_histories h on h.id = o.history_id where h.calendar_id = ?")
    private fun exceptionCount() =
        count("select count(*) from event_exceptions x join events e on e.id = x.event_id where e.calendar_id = ?")
    private fun signalCount() = events.stream(CalendarChangedEvent::class.java).count()

    private fun kst(dateTime: String) = OffsetDateTime.parse("${dateTime}:00+09:00")

    private fun createSingle(): EventResponse = eventService.create(
        owner.id!!,
        EventCreateRequest(
            calendarId = calendar.id!!, categoryId = null, title = "팀 회의", description = null, location = null,
            startAt = kst("2026-11-18T14:00"), endAt = kst("2026-11-18T15:00"),
        ),
    )

    // 매주 월요일 한국 08:00~09:00 반복 (11/16부터)
    private fun createWeekly(): EventResponse = eventService.create(
        owner.id!!,
        EventCreateRequest(
            calendarId = calendar.id!!, categoryId = null, title = "주간 회의", description = null, location = null,
            startAt = kst("2026-11-16T08:00"), endAt = kst("2026-11-16T09:00"),
            timezone = "Asia/Seoul", rrule = "FREQ=WEEKLY;BYDAY=MO",
        ),
    )

    private fun updateJson(title: String, start: String, end: String, version: Long, rrule: String? = null) = """
        {"title": "$title", "startAt": "$start", "endAt": "$end", "version": $version
         ${if (rrule != null) ""","rrule": "$rrule"""" else ""}}
    """

    // ===== 만들기 =====

    @Test
    fun `같은 키로 일정을 두 번 만들면 하나만 생기고 두 응답이 같다`() {
        // when
        val first = postEvent("create-key").andExpect { status { isCreated() } }.body()
        val second = postEvent("create-key").andExpect { status { isCreated() } }.body()

        // then
        assertEquals(first, second)
        assertEquals(1, eventCount())
        assertEquals(1, historyCount())
        assertEquals(1, outboxCount())
        assertEquals(1, signalCount())
    }

    @Test
    fun `작성자 ID가 담긴 이전 응답을 재전송해도 작성자 ID는 반환하지 않는다`() {
        // given
        val key = "legacy-create-key"
        val first = postEvent(key).andExpect { status { isCreated() } }.body()
        em.flush()
        assertEquals(
            1,
            jdbcTemplate.update(
                "update idempotency_keys set response_body = json_set(response_body, '$.userId', ?) where user_id = ? and idem_key = ?",
                owner.id, owner.id, key,
            ),
        )
        em.clear()

        // when
        val replay = postEvent(key).andExpect {
            status { isCreated() }
            jsonPath("$.userId") { doesNotHaveJsonPath() }
        }.body()

        // then
        assertEquals(first, replay)
        assertEquals(1, eventCount())
    }

    @Test
    fun `키 없이 만들면 400 IDEMPOTENCY_KEY_REQUIRED이고 일정이 생기지 않는다`() {
        // when
        val result = postEvent(null)

        // then
        result.andExpect {
            status { isBadRequest() }
            jsonPath("$.code") { value("IDEMPOTENCY_KEY_REQUIRED") }
        }
        assertEquals(0, eventCount())
    }

    @Test
    fun `같은 키에 제목만 다르게 보내면 422 IDEMPOTENCY_KEY_REUSED`() {
        // given
        postEvent("create-key", createJson("팀 회의")).andExpect { status { isCreated() } }

        // when
        val result = postEvent("create-key", createJson("다른 회의"))

        // then
        result.andExpect {
            status { isUnprocessableContent() }
            jsonPath("$.code") { value("IDEMPOTENCY_KEY_REUSED") }
        }
        assertEquals(1, eventCount())
    }

    @Test
    fun `키가 100자를 넘으면 400이고 일정이 생기지 않는다`() {
        // when
        val result = postEvent("k".repeat(101))

        // then
        result.andExpect { status { isBadRequest() } }
        assertEquals(0, eventCount())
    }

    @Test
    fun `키를 붙여도 입력 검증에 걸리면 400이고 키 줄이 남지 않는다`() {
        // when: 제목이 비었다 (@Valid는 컨트롤러에 들어오기 전에 막는다)
        val result = postEvent("invalid-body-key", createJson(""))

        // then
        result.andExpect { status { isBadRequest() } }
        em.flush()
        assertEquals(0, jdbcTemplate.queryForObject("select count(*) from idempotency_keys where user_id = ?", Int::class.java, owner.id))
        assertEquals(0, eventCount())
    }

    // ===== 수정 =====

    @Test
    fun `반복 없는 일정을 같은 키로 두 번 고치면 version은 1만 오르고 두 응답이 같다`() {
        // given
        val event = createSingle()
        val json = updateJson("고친 회의", "2026-11-18T14:00:00+09:00", "2026-11-18T16:00:00+09:00", version = 0)

        // when
        val first = patchEvent(event.id, "update-key", json).andExpect { status { isOk() } }.body()
        val second = patchEvent(event.id, "update-key", json).andExpect { status { isOk() } }.body()

        // then
        assertEquals(first, second)
        assertEquals(1L, jdbcTemplate.queryForObject("select version from events where id = ?", Long::class.java, event.id))
        assertEquals(2, historyCount()) // 만들기 1 + 수정 1
    }

    @Test
    // 개수만 보면 안 된다: 키가 없어도 두 번째는 version 409로 끝나 예외 줄이 똑같이 하나다. 두 번째도 200인지 본다
    fun `반복 일정의 이 일정만 수정을 같은 키로 두 번 보내면 둘 다 200이고 응답이 같으며 예외 줄은 하나다`() {
        // given
        val event = createWeekly()
        val json = updateJson("옮긴 회의", "2026-11-23T10:00:00+09:00", "2026-11-23T11:00:00+09:00", version = 0)

        // when
        val first = patchEvent(event.id, "this-key", json, "THIS", "2026-11-22T23:00:00Z").andExpect { status { isOk() } }.body()
        val second = patchEvent(event.id, "this-key", json, "THIS", "2026-11-22T23:00:00Z").andExpect { status { isOk() } }.body()

        // then
        assertEquals(first, second)
        assertEquals(1, exceptionCount())
    }

    @Test
    // 두 응답이 같다 = 같은 새 일정 id (키가 없으면 두 번째는 409)
    fun `반복 일정의 이 일정과 이후 수정을 같은 키로 두 번 보내면 둘 다 200이고 같은 새 일정을 돌려주며 새 일정은 하나다`() {
        // given: 11/30 회차부터 10시로
        val event = createWeekly()
        val json = updateJson("새 주간 회의", "2026-11-30T10:00:00+09:00", "2026-11-30T11:00:00+09:00", version = 0, rrule = "FREQ=WEEKLY;BYDAY=MO")

        // when
        val first = patchEvent(event.id, "following-key", json, "THIS_AND_FOLLOWING", "2026-11-29T23:00:00Z").andExpect { status { isOk() } }.body()
        val second = patchEvent(event.id, "following-key", json, "THIS_AND_FOLLOWING", "2026-11-29T23:00:00Z").andExpect { status { isOk() } }.body()

        // then
        assertEquals(first, second)
        assertEquals(2, eventCount()) // 원래 반복 + 새 일정 1개
    }

    @Test
    fun `같은 키인데 occurrenceStart만 다르면 422`() {
        // given
        val event = createWeekly()
        val json = updateJson("옮긴 회의", "2026-11-23T10:00:00+09:00", "2026-11-23T11:00:00+09:00", version = 0)
        patchEvent(event.id, "this-key", json, "THIS", "2026-11-22T23:00:00Z").andExpect { status { isOk() } }

        // when
        val result = patchEvent(event.id, "this-key", json, "THIS", "2026-11-29T23:00:00Z")

        // then
        result.andExpect {
            status { isUnprocessableContent() }
            jsonPath("$.code") { value("IDEMPOTENCY_KEY_REUSED") }
        }
        assertEquals(1, exceptionCount())
    }
}
