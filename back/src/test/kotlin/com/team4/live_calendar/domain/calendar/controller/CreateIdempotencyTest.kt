package com.team4.live_calendar.domain.calendar.controller

import com.team4.live_calendar.global.publicid.PublicIdKind
import com.team4.live_calendar.global.publicid.code
import com.team4.live_calendar.domain.calendar.entity.Calendar
import com.team4.live_calendar.domain.calendar.entity.CalendarGroup
import com.team4.live_calendar.domain.calendar.entity.CalendarRole
import com.team4.live_calendar.domain.calendar.entity.Subscribe
import com.team4.live_calendar.domain.user.entity.User
import com.team4.live_calendar.global.idempotency.IdempotencyService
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
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.post
import org.springframework.transaction.annotation.Transactional
import kotlin.test.assertEquals

// 캘린더·그룹·카테고리 만들기에 같은 Idempotency-Key를 다시 보내면 하나만 생기고 처음 응답을 돌려준다 (키 필수)
@SpringBootTest
@AutoConfigureMockMvc
@Transactional
class CreateIdempotencyTest(
    @Autowired private val mockMvc: MockMvc,
    @Autowired private val em: EntityManager,
    @Autowired private val jdbcTemplate: JdbcTemplate,
) {

    private lateinit var me: User

    @BeforeEach
    fun setUp() {
        me = persist(User.signUp("me@mail.com", "{bcrypt}hash", "나"))
    }

    private fun <T : Any> persist(entity: T): T = entity.also { em.persist(it) }

    private fun loginAs(user: User) =
        authentication(UsernamePasswordAuthenticationToken(user.id.toString(), null, emptyList()))

    // 같은 키로 두 번 보내고 두 응답 본문을 돌려준다
    private fun postTwice(path: String, json: String): Pair<String, String> {
        fun send() = mockMvc.post(path) {
            with(loginAs(me))
            header(IdempotencyService.HEADER, "create-key")
            contentType = MediaType.APPLICATION_JSON
            content = json
        }.andExpect { status { isCreated() } }.andReturn().response.getContentAsString(Charsets.UTF_8)
        return send() to send()
    }

    private fun count(sql: String): Int {
        em.flush()
        return jdbcTemplate.queryForObject(sql, Int::class.java, me.id)!!
    }

    private fun myCalendarCount() = count("select count(*) from subscribes where user_id = ?")
    private fun myGroupCount() = count("select count(*) from calendar_groups where user_id = ?")

    @Test
    fun `같은 키로 캘린더를 두 번 만들면 하나만 생기고 기본 그룹도 하나다`() {
        // given: 그룹이 없는 회원, groupId 없이 보낸다

        // when
        val (first, second) = postTwice("/api/v1/calendars", """{"name": "야구"}""")

        // then
        assertEquals(first, second)
        assertEquals(1, myCalendarCount())
        assertEquals(1, myGroupCount())
    }

    @Test
    fun `같은 키로 그룹을 두 번 만들면 하나만 생긴다`() {
        // when
        val (first, second) = postTwice("/api/v1/groups", """{"name": "운동"}""")

        // then
        assertEquals(first, second)
        assertEquals(1, myGroupCount())
    }

    @Test
    fun `같은 키로 카테고리를 두 번 만들면 하나만 생긴다`() {
        // given
        val calendar = persist(Calendar.create("야구", null, null))
        persist(Subscribe.create(me, persist(CalendarGroup.create(me, "내 그룹", 0)), calendar, CalendarRole.OWNER, null))

        // when
        val (first, second) = postTwice("/api/v1/categories", """{"calendarId": "${code(PublicIdKind.CALENDAR, calendar.id)}", "name": "경기"}""")

        // then
        assertEquals(first, second)
        em.flush()
        assertEquals(1, jdbcTemplate.queryForObject("select count(*) from event_categories where calendar_id = ?", Int::class.java, calendar.id))
    }

    @Test
    fun `키 없이 캘린더·그룹·카테고리를 만들면 400 IDEMPOTENCY_KEY_REQUIRED이고 아무것도 생기지 않는다`() {
        // given
        val calendar = persist(Calendar.create("야구", null, null))
        persist(Subscribe.create(me, persist(CalendarGroup.create(me, "내 그룹", 0)), calendar, CalendarRole.OWNER, null))
        val requests = listOf(
            "/api/v1/calendars" to """{"name": "축구"}""",
            "/api/v1/groups" to """{"name": "운동"}""",
            "/api/v1/categories" to """{"calendarId": "${code(PublicIdKind.CALENDAR, calendar.id)}", "name": "경기"}""",
        )

        // when & then
        requests.forEach { (path, json) ->
            mockMvc.post(path) {
                with(loginAs(me))
                contentType = MediaType.APPLICATION_JSON
                content = json
            }.andExpect {
                status { isBadRequest() }
                jsonPath("$.code") { value("IDEMPOTENCY_KEY_REQUIRED") }
            }
        }
        assertEquals(1, myCalendarCount())
        assertEquals(1, myGroupCount())
        em.flush()
        assertEquals(0, jdbcTemplate.queryForObject("select count(*) from event_categories where calendar_id = ?", Int::class.java, calendar.id))
    }
}
